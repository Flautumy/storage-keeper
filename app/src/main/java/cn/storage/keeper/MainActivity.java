package cn.storage.keeper;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.*;
import android.os.storage.StorageManager;
import android.provider.Settings;
import android.text.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static cn.storage.keeper.Art.*;

public final class MainActivity extends Ui {
    static final int HOME=0,APPS=1,CLEAN=2,DETAIL=3,SETTINGS=4,GROUP=5,BIN=6,PACK=7,FOLDERS=8,PROTECT=9,QUICK=10,RECEIPT=11;
    static final int APP_SPACE=12,APP_MATCHES=13,APP_FILES=14;
    final AppPanel panel=new AppPanel(this);
    int page=HOME,sort,group,days=7,limit=24;
    String query="",activeKey="",fileStatus="",error="",outcome="";
    final Deque<Integer> stack=new ArrayDeque<>();
    final Set<Review.Item> selected=new LinkedHashSet<>();
    List<Vault.Entry> trash=new ArrayList<>();
    List<File> unindexed=new ArrayList<>();
    List<PackJournal.Pending> interrupted=new ArrayList<>();
    History.Snapshot snap=new History.Snapshot();
    List<History.Point> points=new ArrayList<>();
    Review.Report report;
    boolean reading,scanning,mutating,hasUsage,hasFiles,scanOnGrant,fresh,dbLoaded,includeSystem=false;
    boolean binLoading,packingNow;
    boolean quickBusy;
    String cacheResult="",batchId="";
    long beforeCache=-1;
    final AtomicBoolean stopBatch=new AtomicBoolean();
    private final SharedPreferences.OnSharedPreferenceChangeListener changes=(p,k)->{
        if("lastBackground".equals(k))main(()->{
            if(hasUsage)readLatest(false);
            if(page==SETTINGS)render(true);
        });
        if("removalChecked".equals(k)&&!mutating)main(()->{
            if(hasUsage)readLatest(false);
            if(page==HOME||page==CLEAN)render(true);
        });
    };
    long free,total;
    AtomicBoolean cancel=new AtomicBoolean();
    int pendingGroup=-1,renderTicket;
    SharedPreferences prefs;
    TextView progressLabel;
    final Handler ui=new Handler(Looper.getMainLooper());
    private final Runnable periodic=new Runnable(){
        public void run(){
            if(hasUsage && interval()>0 && !reading && !mutating && !scanning){
                if(System.currentTimeMillis()-snap.time>=interval()*60_000L)refresh(true);
                else if(page==HOME)readLatest(false);
            }
            ui.postDelayed(this,60_000);
        }
    };
    int interval(){return Monitor.interval(this);}
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);prefs=Monitor.prefs(this);batchId=prefs.getString("lastBatch","");
        if(saved!=null)beforeCache=saved.getLong("cacheBefore",-1);
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,this::back);
        total=Monitor.total(this);free=Monitor.avail();
        if(saved!=null){
            page=saved.getInt("tab");sort=saved.getInt("sort");includeSystem=saved.getBoolean("system");
        }else route(getIntent());
    }
    private void route(Intent i){
        String show=i.getStringExtra("show");
        if("growth".equals(show)){page=APPS;sort=1;}
        else if("residual".equals(show))page=CLEAN;
        else if("low".equals(show))page=HOME;
    }
    @Override protected void onNewIntent(Intent i){
        super.onNewIntent(i);if(mutating)return;
        setIntent(i);int was=page;route(i);
        if(was!=page){panel.close();stack.clear();}
        render(false);
    }
    @Override protected void onSaveInstanceState(Bundle b){
        b.putLong("cacheBefore",beforeCache);
        b.putInt("tab",page<=CLEAN?page:page==DETAIL?APPS:page==SETTINGS?HOME:CLEAN);
        b.putInt("sort",sort);b.putBoolean("system",includeSystem);super.onSaveInstanceState(b);
    }
    @Override protected void onResume(){
        super.onResume();
        prefs.registerOnSharedPreferenceChangeListener(changes);
        boolean oldUsage=hasUsage,oldFiles=hasFiles;
        hasUsage=Monitor.usage(this);hasFiles=Monitor.files(this);
        if(!hasFiles){report=null;trash.clear();unindexed.clear();selected.clear();cancel.set(true);}
        if(!hasUsage){snap=new History.Snapshot();dbLoaded=false;}
        Monitor.schedule(this);
        free=Monitor.avail();
        panel.resume();
        render(oldUsage==hasUsage && oldFiles==hasFiles);
        if(hasUsage && !reading){
            if(fresh || !oldUsage && dbLoaded)refresh(true);
            else readLatest(true);
        }
        fresh=false;
        if(hasFiles && !mutating)loadBin();
        if(scanOnGrant && hasFiles && !scanning){scanOnGrant=false;startScan();}
        if(scanOnGrant && !hasFiles && Build.VERSION.SDK_INT>=30)scanOnGrant=false;
        ui.removeCallbacks(periodic);ui.postDelayed(periodic,60_000);
    }
    @Override protected void onPause(){super.onPause();prefs.unregisterOnSharedPreferenceChangeListener(changes);ui.removeCallbacks(periodic);}
    @Override protected void onDestroy(){cancel.set(true);panel.close();super.onDestroy();}
    @Override public void onBackPressed(){back();}
    @Override void back(){
        if(mutating){toast("正在核对文件，请稍候");return;}
        closeKeyboard();
        if(page==APP_SPACE)panel.close();
        if(page==APP_MATCHES)selected.clear();
        if(page==QUICK && report!=null)report.quick.retainAll(selected);
        if(page==GROUP||page==QUICK)selected.clear();
        if(!stack.isEmpty()){page=stack.pop();render(false);return;}
        if(page!=HOME){tab(HOME);return;}
        if(scanning){confirm("停止本次扫描？","停止后不会改动文件。","停止扫描",()->cancel.set(true));return;}
        moveTaskToBack(true);
    }
    @Override void tab(int pos){
        if(mutating)return;
        if(page>=APP_SPACE)panel.close();
        closeKeyboard();stack.clear();page=pos;limit=24;selected.clear();render(false);
    }
    void go(int target){
        if(mutating)return;
        closeKeyboard();
        if(page!=target)stack.push(page);
        page=target;limit=24;render(false);
    }
    void main(Runnable r){ui.post(()->{if(!isDestroyed()&&!isFinishing())r.run();});}
    void readLatest(boolean auto){
        boolean first=!dbLoaded;
        Monitor.IO.execute(()->{
            try{
                History.Snapshot last=History.get(this).latest();
                main(()->{
                    if(!hasUsage)return;
                    dbLoaded=true;
                    if(last.time!=snap.time){snap=last;render(true);}
                    if(auto && !reading && interval()>0 && (last.time==0 || System.currentTimeMillis()-last.time>=Math.min(15,interval())*60_000L))refresh(true);
                    else if(first && last.time==0)render(true);
                });
            }catch(RuntimeException e){main(()->{error="本地记录暂不可用";render(true);});}
        });
    }
    void refresh(boolean silent){
        if(!hasUsage){askUsage();return;}
        if(reading)return;
        reading=true;error="";render(true);
        Monitor.IO.execute(()->{
            try{
                History.Snapshot s=Monitor.sample(this);
                main(()->{
                    reading=false;if(!hasUsage)return;
                    dbLoaded=true;snap=s;free=Monitor.avail();
                    if(page==DETAIL)loadSeries();
                    if(!silent)toast("已更新应用占用");
                    render(true);
                });
            }catch(Exception e){main(()->{reading=false;error="无法更新，请检查使用情况访问权限";render(true);});}
        });
    }
    void render(boolean keep){
        int ticket=++renderTicket,sy=keep?scroll.getScrollY():0;
        progressLabel=null;
        top.removeAllViews();body.removeAllViews();foot.removeAllViews();nav.removeAllViews();
        body.setPadding(dp(space()),dp(3),dp(space()),dp(24));foot.setPadding(0,0,0,0);
        foot.setBackgroundColor(0);nav.setVisibility(page<=CLEAN?View.VISIBLE:View.GONE);
        switch(page){
            case HOME:home();break;
            case APPS:apps();break;
            case CLEAN:clean();break;
            case DETAIL:detail();break;
            case GROUP:filesPage();break;
            case SETTINGS:settings();break;
            case BIN:recycle();break;
            case PACK:packing();break;
            case FOLDERS:distribution();break;
            case PROTECT:protection();break;
            case QUICK:quickList();break;
            case RECEIPT:receipt();break;
            case APP_SPACE:panel.render();break;
            case APP_MATCHES:panel.copies();break;
            case APP_FILES:panel.files();break;
        }
        if(page<=CLEAN)bottom(page);
        scroll.post(()->{if(ticket==renderTicket)scroll.scrollTo(0,sy);});
    }
    void home(){
        title("存储优化",false,"settings","设置",()->go(SETTINGS));
        FrameLayout hero=new FrameLayout(this);
        hero.addView(new Meter(this,free,total),new FrameLayout.LayoutParams(MATCH,MATCH));
        LinearLayout content=col();content.setGravity(Gravity.CENTER_VERTICAL);
        content.setPadding(dp(22),dp(22),0,dp(22));content.setMinimumHeight(dp(205));
        add(content,txt("可用空间",14,0xffc5e7df,false),WRAP,WRAP);
        String value=Fmt.size(free);int pos=value.lastIndexOf(' ');
        LinearLayout size=row();size.setGravity(Gravity.BOTTOM);size.setBaselineAligned(true);
        TextView digits=txt(value.substring(0,pos),38,WHITE,true);
        digits.setAutoSizeTextTypeUniformWithConfiguration(22,38,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        digits.setSingleLine();add(size,digits,WRAP,54);
        gap(size,5);TextView unit=txt(value.substring(pos+1),17,0xffdaeee6,true);unit.setPadding(0,0,0,dp(7));add(size,unit,WRAP,WRAP);
        place(content,size,2);
        place(content,txt("共 "+Fmt.size(total),14,0xffc9e8e1,false),3);
        gap(content,19);
        LinearLayout scan=row();scan.setGravity(Gravity.CENTER);scan.setMinimumHeight(dp(46));pad(scan,15,6);
        add(scan,icon("scan",0xff134d43),19,19);gap(scan,7);
        add(scan,txt(scanning?"查看进度":report!=null?"扫描结果":"扫描文件",15,0xff134d43,true),WRAP,WRAP);
        touch(scan,0xffb9f6ce,25,()->{tab(CLEAN);if(!scanning&&report==null)requestScan(-1);});
        add(content,scan,WRAP,WRAP);
        hero.addView(content,new FrameLayout.LayoutParams(WRAP,WRAP,Gravity.START|Gravity.CENTER_VERTICAL));
        add(body,hero,MATCH,(int)(213+Math.max(0,getResources().getConfiguration().fontScale-1)*112));
        if(Monitor.low(free,total)){
            LinearLayout banner=row();pad(banner,13,11);add(banner,icon("info",COPPER),20,20);gap(banner,8);
            long gap=Math.max(1000*Review.MB,total/20)-free;
            flex(banner,txt(gap>=Review.MB?"再腾出 "+Fmt.size(gap)+" 可达到建议余量":"空间偏低，建议先查看占用较大的应用",13,COPPER,true));add(banner,icon("next",COPPER),15,15);
            touch(banner,0xffffeddb,13,()->showApps(0));place(body,banner,10);
        }
        if(!hasUsage){
            LinearLayout c=card(13,16),head=row();
            add(head,badge("trend",JADE,LIGHT,42,22),42,42);gap(head,12);
            flex(head,words("看看哪些应用在变大","授权后记录占用和缓存变化"));add(c,head,MATCH,WRAP);
            place(c,primary("开启应用监控",this::askUsage),15);
        }else{
            LinearLayout status=row();
            add(status,icon(interval()>0?"clock":"pause",JADE),17,17);gap(status,7);
            String mode=interval()==0?"手动记录":Monitor.scheduled(this)?intervalName(interval())+"记录":"等待后台调度";
            flex(status,one(reading?"正在统计应用占用…":mode+"  ·  "+Fmt.when(snap.time),13,MID,false));
            add(status,iconButton("refresh","刷新占用",()->refresh(false)),44,44);place(body,status,3);
            if(!error.isEmpty())hint(error);
        }
        section("清理建议","查看全部",()->tab(CLEAN));
        LinearLayout tiles=row();
        flex(tiles,tile("cache","应用缓存",hasUsage && snap.time>0?Fmt.size(snap.cache()):"查看排行",JADE,LIGHT,()->showApps(2)));
        gap(tiles,11);
        flex(tiles,tile("box","卸载残留",hasFiles && report!=null?report.groups.get(0).size()+" 个待核对":prefs.getBoolean("hint",false)?"有新发现":"检查文件",COPPER,PALES[0],()->openGroup(0)));
        add(body,tiles,MATCH,WRAP);
        for(History.App app:snap.apps)if(app.pkg.equals(AppSources.WECHAT)&&app.group==1){
            option(card(10,0),"apps","微信空间",Fmt.size(app.total())+" · 分析缓存与重复文件",()->panel.open(AppSources.WECHAT,"微信"));break;
        }
        if(hasUsage && !snap.apps.isEmpty()){
            ArrayList<History.App> list=ordered(1,"",false);
            boolean growth=!list.isEmpty()&&list.get(0).change()>=Review.MB;
            if(!growth)list=ordered(0,"",false);
            if(list.isEmpty())list=ordered(0,"",true);
            final int s=growth?1:0;
            section(growth?"近期增长":"占用较多","全部应用",()->showApps(s));
            LinearLayout c=card(0,0);
            for(int i=0;i<Math.min(3,list.size());i++){
                if(growth && list.get(i).change()<Review.MB)break;
                appRow(c,list.get(i),s);
            }
        }else if(!hasUsage){
            hint("仅在本机分析，不上传文件。清理前由你确认。");
        }
        if(!trash.isEmpty())recycleShortcut();
    }
    LinearLayout tile(String ico,String label,String sub,int color,int pale,Runnable r){
        LinearLayout c=col();pad(c,14,14);LinearLayout h=row();add(h,badge(ico,color,pale,36,20),36,36);
        flex(h,new Space(this));add(h,icon("next",DIM),16,16);add(c,h,MATCH,WRAP);
        place(c,txt(label,16,INK,true),11);place(c,one(sub,14,MID,false),4);touch(c,WHITE,19,r);return c;
    }
    void showApps(int s){sort=s;query="";includeSystem=s==2;tab(APPS);}
    String intervalName(int n){return n==0?"仅手动":n==15?"每 15 分钟":n==60?"每小时":n==360?"每 6 小时":"每天";}
    ArrayList<History.App> ordered(int mode,String q,boolean all){
        ArrayList<History.App> out=new ArrayList<>();
        String needle=Review.lower(q.trim());
        for(History.App a:snap.apps)if((!a.system||all||!needle.isEmpty()) && (needle.isEmpty()||Review.lower(a.label+" "+a.pkg).contains(needle)))out.add(a);
        if(mode==1)out.sort((a,b)->Long.compare(b.change(),a.change()));
        else if(mode==2)out.sort((a,b)->Long.compare(b.cache,a.cache));
        return out;
    }
    void appRow(LinearLayout parent,History.App a,int mode){
        if(parent.getChildCount()!=0)line(parent);
        LinearLayout r=row();pad(r,14,13);add(r,logo(a.pkg),42,42);gap(r,11);
        LinearLayout text=col();add(text,one(a.label,16,INK,true),MATCH,WRAP);
        String sub=mode==2?"共 "+Fmt.size(a.total()):"缓存 "+Fmt.size(a.cache);
        if(mode==1)sub=a.baseTime==0?"已建立基线":a.change()>0?a.source()+"增长最多":"自 "+Fmt.when(a.baseTime);
        place(text,one(sub,12,DIM,false),4);flex(r,text);gap(r,6);
        int color=mode==1 && a.change()!=0?(a.change()>0?COPPER:JADE):INK;
        String v=mode==0?Fmt.size(a.total()):mode==2?Fmt.size(a.cache):a.baseTime==0?"待对比":Fmt.change(a.change());
        add(r,txt(v,14,color,true),WRAP,WRAP);gap(r,6);add(r,icon("next",DIM),15,15);
        touch(r,0,18,()->{activeKey=a.key;points.clear();days=7;go(DETAIL);loadSeries();});add(parent,r,MATCH,WRAP);
    }
    void apps(){
        title("应用占用",false,"refresh","更新占用",()->refresh(false));
        if(!hasUsage){
            empty("trend","查看每个应用的变化","允许查看使用情况后，就能按占用、增长和缓存排序。只在手机上保存最近 30 天的空间记录。","去授权",this::askUsage);return;
        }
        if(snap.apps.isEmpty()){
            empty("clock",reading?"正在建立首次记录":"暂无应用记录",error.isEmpty()?"首次统计可能需要一点时间。之后可以查看每个应用的变化。":error,reading?null:"重新读取",reading?null:()->refresh(false));return;
        }
        LinearLayout search=row();pad(search,14,2);search.setBackground(shape(WHITE,16));
        add(search,icon("search",DIM),20,20);gap(search,9);
        EditText input=new EditText(this);input.setTextSize(15);input.setTextColor(INK);input.setHintTextColor(DIM);input.setHint("搜索应用名称或包名");input.setBackground(null);
        input.setSingleLine();input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);input.setText(query);input.setSelection(query.length());
        input.setMinHeight(dp(44));input.setOnEditorActionListener((t,action,e)->{closeKeyboard();return true;});
        flex(search,input);FrameLayout clear=iconButton("close","清空搜索",()->input.setText(""));
        clear.setVisibility(query.isEmpty()?View.GONE:View.VISIBLE);add(search,clear,42,42);place(body,search,1);gap(body,12);
        choices(body,new String[]{"占用大小","近期增长","缓存大小"},sort,i->{sort=i;limit=24;render(false);});
        if(sort==1)hint("优先对比近 24 小时内最早的记录。若只有本次记录，最多回看 36 小时。点开应用可查看对比时间。");
        if(sort==2 && Build.VERSION.SDK_INT>=30 && hasFiles){
            LinearLayout c=card(10,0);
            option(c,"cache","请求系统清理外部缓存","缓存总量含私有缓存，实际可清量由系统决定",this::systemCache);
            if(!cacheResult.isEmpty())hint(cacheResult);
        }
        LinearLayout row=row();TextView count=one("",13,MID,false);flex(row,count);
        add(row,link(includeSystem?"隐藏系统组件":"显示系统组件",()->{includeSystem=!includeSystem;limit=24;render(false);}),WRAP,WRAP);
        place(body,row,3);LinearLayout items=card(0,0);
        Runnable show=()->{
            items.removeAllViews();
            List<History.App> list=ordered(sort,query,includeSystem);
            count.setText(reading?"正在更新…":list.size()+" 项  ·  "+Fmt.when(snap.time));
            if(list.isEmpty())option(items,"search","没有找到应用",query.isEmpty()?"试试包含系统组件":"请换个名称搜索",null);
            for(int i=0;i<Math.min(limit,list.size());i++)appRow(items,list.get(i),sort);
            if(limit<list.size()){line(items);add(items,link("再看 24 项",()->{limit+=24;render(true);}),MATCH,WRAP);}
        };
        show.run();
        input.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence a,int b,int c,int d){}
            public void onTextChanged(CharSequence a,int b,int c,int d){}
            public void afterTextChanged(Editable x){query=x.toString();limit=24;clear.setVisibility(query.isEmpty()?View.GONE:View.VISIBLE);show.run();}
        });
        if(!error.isEmpty())hint(error);
        hint("同一用户标识下的应用合并统计。"+(snap.missed>0?"另有 "+snap.missed+" 个应用暂时无法读取。":""));
    }
    void loadSeries(){
        final String key=activeKey;final int period=days;
        Monitor.IO.execute(()->{
            try{
                List<History.Point> series=History.get(this).series(key,period);
                main(()->{if(page==DETAIL && key.equals(activeKey)&&period==days){points=series;render(true);}});
            }catch(Exception ignored){}
        });
    }
    void detail(){
        title("应用详情",true,"refresh","刷新",()->refresh(false));
        History.App a=snap.find(activeKey);
        if(a==null){empty("info","暂时无法读取","请确认应用仍在本机，并允许查看使用情况。","返回列表",this::back);return;}
        LinearLayout c=card(0,17),r=row();
        add(r,logo(a.pkg),50,50);gap(r,12);LinearLayout w=col();
        add(w,one(a.label,19,INK,true),MATCH,WRAP);
        place(w,one(a.group>1?"共用统计的 "+a.group+" 个应用":a.pkg,12,MID,false),4);flex(r,w);
        add(c,r,MATCH,WRAP);place(c,txt(Fmt.size(a.total()),32,INK,true),16);
        LinearLayout bar=row();
        long[] values={a.code,a.user(),a.cache};String[] names={"应用本体","用户数据","应用缓存"};int[] hues={JADE,BLUE,0xffe49b4a};
        for(int i=0;i<3;i++){if(values[i]==0)continue;View v=new View(this);v.setBackgroundColor(hues[i]);bar.addView(v,new LinearLayout.LayoutParams(0,dp(8),values[i]/(float)Math.max(1,a.total())));}
        bar.setBackground(shape(LINE,6));bar.setClipToOutline(true);place(c,bar,12);
        for(int i=0;i<3;i++){
            LinearLayout rr=row();View dot=new View(this);dot.setBackground(shape(hues[i],5));add(rr,dot,9,9);gap(rr,8);
            flex(rr,txt(names[i],14,MID,false));add(rr,txt(Fmt.size(values[i]),15,INK,true),WRAP,WRAP);place(c,rr,13);
        }
        if(a.baseTime>0){
            String why="自 "+Fmt.when(a.baseTime)+"，总占用 "+Fmt.change(a.change())+"，缓存 "+Fmt.change(a.cache-a.baseCache)+"。";
            place(c,note(why),15);
            if(a.change()>=Review.MB){
                String kind=a.source();
                String suggestion="用户数据".equals(kind)?"请检查应用内的下载、聊天附件或离线内容。":
                    "缓存".equals(kind)?"可从系统设置清缓存，使用后可能重新生成。":"可检查近期更新，清缓存对这部分帮助有限。";
                place(c,txt(kind+"增长最多。"+suggestion,14,JADE,true),10);
            }
        }
        if(a.group==1 && !a.system)appManager(a);
        LinearLayout chart=card(13,16);add(chart,txt("占用趋势",17,INK,true),MATCH,WRAP);gap(chart,13);
        choices(chart,new String[]{"24 小时","7 天","30 天"},days==1?0:days==7?1:2,i->{days=new int[]{1,7,30}[i];points.clear();render(true);loadSeries();});
        if(points.size()>=2){
            History.Point first=points.get(0),last=points.get(points.size()-1);
            place(chart,note("期间变化  "+Fmt.change(last.total-first.total)+"   ·   "+points.size()+" 次记录"),13);
            Art.Chart graph=new Art.Chart(this,points);graph.setContentDescription("起点 "+Fmt.size(first.total)+"，终点 "+Fmt.size(last.total));
            add(chart,graph,MATCH,118);LinearLayout dates=row();String pat=last.t-first.t<60000?"HH:mm:ss":days==1?"HH:mm":"MM/dd HH:mm";
            flex(dates,txt(Fmt.date(first.t,pat),12,DIM,false));add(dates,txt(Fmt.date(last.t,pat),12,DIM,false),WRAP,WRAP);
            add(chart,dates,MATCH,WRAP);
        }else place(chart,note("已记录 "+Fmt.when(a.time)+" 的占用。下次记录后就能看到变化。"),16);
        if(a.group==1){
            archiveAdvice(a);
            hint("在系统页面选择「存储占用」或「存储和缓存」→「清除缓存」。请勿误点「清除数据」，以免丢失聊天记录或账号信息。");
            place(body,primary("前往应用设置",()->openApp(a.pkg)),14);
        }else hint("系统合并提供这组应用的数据，无法将占用准确分配给其中某个应用。");
    }
    void appManager(History.App a){
        if(a.pkg.equals(getPackageName()))return;
        boolean wechat=a.pkg.equals(AppSources.WECHAT);
        LinearLayout c=card(12,0);
        option(c,"apps",wechat?"微信空间":"分析应用空间","拆分缓存、检查重复文件、对比清理前后",()->panel.open(a.pkg,a.label));
    }
    String folderLabel(String folder){
        switch(Review.lower(folder)){
            case "dcim":return "相机";
            case "pictures":return "图片";
            case "movies":return "视频";
            case "music":return "音乐";
            case "documents":return "文档";
            case "download":case "downloads":return "下载";
            case "recordings":return "录音";
            case "podcasts":return "播客";
            default:return folder;
        }
    }
    void distribution(){
        title("公共目录占用",true,null,null,null);
        if(report==null){empty("scan","需要重新扫描","扫描后可查看公共目录的占用。","返回清理页",()->tab(CLEAN));return;}
        LinearLayout c=card(0,17);
        add(c,txt(Fmt.size(report.publicBytes),27,INK,true),MATCH,WRAP);
        place(c,note(Fmt.when(report.time)+" 的扫描结果，仅统计已检查的公共目录。"),5);
        List<Map.Entry<String,Long>> dirs=new ArrayList<>(report.folders.entrySet());
        dirs.sort((a,b)->Long.compare(b.getValue(),a.getValue()));
        for(Map.Entry<String,Long> dir:dirs){
            LinearLayout label=row();
            flex(label,txt(folderLabel(dir.getKey())+"  ·  "+dir.getKey(),14,INK,true));
            add(label,txt(Fmt.size(dir.getValue()),14,INK,true),WRAP,WRAP);place(c,label,16);
            LinearLayout bar=row();bar.setBackground(shape(LINE,5));bar.setClipToOutline(true);
            float part=dir.getValue()/(float)Math.max(1,report.publicBytes);
            View fill=new View(this);fill.setBackground(shape(JADE,5));bar.addView(fill,new LinearLayout.LayoutParams(0,dp(7),Math.max(.01f,part)));
            bar.addView(new Space(this),new LinearLayout.LayoutParams(0,dp(7),1-part));place(c,bar,6);
        }
        if(!report.largest.isEmpty()){
            section("较大的文件",null,null);
            LinearLayout large=card(0,0);
            List<Review.Item> biggest=new ArrayList<>(report.largest);biggest.sort((a,b)->Long.compare(b.bytes,a.bytes));
            for(Review.Item item:biggest){
                if(large.getChildCount()!=0)line(large);
                LinearLayout group=col();pad(group,15,14);
                LinearLayout row=row();flex(row,one(Fmt.clean(item.file.getName()),15,INK,true));gap(row,9);
                add(row,txt(Fmt.size(item.bytes),14,JADE,true),WRAP,WRAP);add(group,row,MATCH,WRAP);
                place(group,note(path(item.file)),5);add(large,group,MATCH,WRAP);
            }
        }
        hint("这里仅展示位置和大小，不会删除照片或视频。最多展示 15 个不小于 1 MB 的文件。");
    }
    void protectItem(Review.Item item){
        if(mutating || scanning)return;
        File file=item.file;
        String name=Review.rel(base(),file),folder=Review.rel(base(),file.getParentFile());
        new AlertDialog.Builder(this).setTitle("以后扫描时跳过")
          .setItems(new String[]{"这个文件","所在目录和子目录"},(dlg,i)->{
              String value=i==0?name:folder;
              confirm("添加到保护名单？",Fmt.clean(value)+"\n\n当前选择会清空。以后扫描将跳过此位置，可以在设置里取消保护。","添加保护",()->{
                  Set<String> paths=Monitor.exclusions(this);paths.add(value);prefs.edit().putStringSet("exclude",paths).apply();
                  report=null;selected.clear();tab(CLEAN);requestScan(-1);
              });
          }).setNegativeButton("取消",null).show();
    }
    void protection(){
        title("保护名单",true,null,null,null);
        List<String> list=new ArrayList<>(Monitor.exclusions(this));
        Collections.sort(list);
        if(list.isEmpty()){
            empty("shield","暂无手动保护项目","在清理分类里点文件旁的「保护」，就可以跳过这个文件或它所在的整个目录。","查看文件清理",()->tab(CLEAN));return;
        }
        hint("按文件路径保护。即使换成同名文件，仍会跳过。取消保护后，下一次扫描才会重新检查。");
        LinearLayout c=card(14,0);
        for(String p:list)option(c,"shield",Fmt.clean(p),"点按取消保护",()->confirm("取消保护？",Fmt.clean(p)+"\n\n下次扫描将重新检查此位置。","取消保护",()->{
            Set<String> set=Monitor.exclusions(this);set.remove(p);prefs.edit().putStringSet("exclude",set).apply();render(true);
        }));
    }

    void archiveAdvice(History.App a){
        if(a.pkg.equals(getPackageName()) || a.system)return;
        boolean game=false,can=false;
        try{
            ApplicationInfo info=getPackageManager().getApplicationInfo(a.pkg,0);
            game=info.category==ApplicationInfo.CATEGORY_GAME||(info.flags&ApplicationInfo.FLAG_IS_GAME)!=0;
            if(Build.VERSION.SDK_INT>=35)can=getPackageManager().isAppArchivable(a.pkg);
        }catch(Exception ignored){}
        if(can){
            LinearLayout c=card(12,0);
            option(c,"box",game?"这款游戏支持系统归档":"此应用支持系统归档","若近期不用，可在应用信息中选择「归档」。保留用户数据，移除安装文件和缓存。恢复需原应用商店仍能提供该应用，请先确认账号或存档已同步。",()->openApp(a.pkg));
        }else if(game||a.total()>=500*Review.MB){
            LinearLayout c=card(12,0);
            String s=game?"请在游戏内检查可选语音包、地图和旧资源。":"优先在应用内检查离线内容和下载。";
            option(c,"box",game?"游戏资源管理":"大应用管理",s+"当前未检测到可用的系统归档。私有资源不能直接压缩。",null);
        }
    }
    String packSummary(){
        if(report==null)return "先估算可节省的空间，再决定是否压缩";
        if(!interrupted.isEmpty())return interrupted.size()+" 份未完成的临时副本待检查";
        long n=0;int archived=0;
        for(Packing.Plan p:report.packing)if(p.packed)archived++;else n+=p.bytes-p.estimated;
        if(n==0 && archived>0)return "已有 "+archived+" 份压缩包可还原";
        String s=n>0?"预计可省 "+Fmt.size(n):"暂无合适的文件";
        return archived>0?s+" · "+archived+" 份可还原":s;
    }
    void packing(){
        title("无损压缩",true,null,null,null);
        if(report==null){empty("scan","请先扫描文件","查看下载和文档目录内适合压缩的闲置文件。","返回清理页",()->tab(CLEAN));return;}
        LinearLayout head=card(0,16);
        add(head,txt(packSummary(),17,INK,true),MATCH,WRAP);
        place(head,note("检查下载和文档中超过 7 天、1 MB 至 4 GB 的部分文件，含已导出的数据包。预计可省 18% 以上才建议压缩。"),8);
        place(head,note("ZIP 需还原后再使用。游戏和应用内部的文件不会被改动。"),8);
        if(!outcome.isEmpty())hint(outcome);
        if(packingNow){
            ProgressBar progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
            progress.setIndeterminate(true);place(head,progress,12);
            place(head,note("正在处理并核对内容，请保持应用打开…"),6);return;
        }
        for(PackJournal.Pending item:interrupted){
            LinearLayout c=card(12,16);
            add(c,txt("上次处理未完成",16,INK,true),MATCH,WRAP);
            place(c,note("源文件仍在 · "+path(item.src)),5);
            place(c,btn("清理临时副本  "+Fmt.size(item.bytes),LIGHT,JADE,()->confirm("删除未完成的副本？",
                    "仅删除本应用上次中断留下的临时文件。会再次核对源文件及副本。\n\n"+path(item.temp),
                    "删除临时副本",()->discardTemporary(item))),10);
        }
        ArrayList<Packing.Plan> plans=new ArrayList<>(report.packing);
        plans.sort((a,b)->a.packed!=b.packed?Boolean.compare(a.packed,b.packed):Long.compare(b.bytes-b.estimated,a.bytes-a.estimated));
        if(plans.isEmpty()&&interrupted.isEmpty())empty("check","没有值得压缩的文件","照片、视频、安装包等通常已经压缩，重复压缩收益很小。","查看应用占用",()->showApps(0));
        for(int i=0;i<Math.min(limit,plans.size());i++){
            Packing.Plan plan=plans.get(i);LinearLayout c=card(12,16);
            add(c,txt(Fmt.clean(plan.plain.getName()),16,INK,true),MATCH,WRAP);
            place(c,note(path(plan.packed?plan.zip:plan.plain)),6);
            String sizes=Fmt.size(plan.bytes)+" → "+(plan.packed?"":"约 ")+Fmt.size(plan.estimated);
            place(c,txt(sizes+"   ·   "+(plan.packed?"已省 ":"预计省 ")+Fmt.size(plan.bytes-plan.estimated),14,JADE,true),11);
            place(c,btn(plan.packed?"还原文件":"压缩保存",LIGHT,JADE,()->askPack(plan)),14);
        }
        if(plans.size()>limit)place(body,link("查看更多",()->{limit+=24;render(true);}),12);
        hint("实际压缩后若节省不足 10%，将保留原文件。操作时为手机预留至少 512 MB，不会覆盖同名文件。");
    }
    void discardTemporary(PackJournal.Pending item){
        if(mutating||!Monitor.files(this))return;
        mutating=true;packingNow=true;outcome="";render(false);
        Monitor.FILES.execute(()->{
            boolean done=false;
            try{item.discard();done=true;}catch(IOException|RuntimeException ignored){}
            boolean ok=done;
            main(()->{
                mutating=false;packingNow=false;free=Monitor.avail();
                interrupted.remove(item);
                outcome=ok?"已清理临时副本，源文件保留。":"文件状态或权限有变化，已跳过，请重新扫描。";
                render(false);
            });
        });
    }
    void askPack(Packing.Plan plan){
        String msg=plan.packed?"将还原到原目录，校验通过后移除 ZIP。需约 "+Fmt.size(plan.bytes)+" 临时空间。":
            "将用同目录的 ZIP 替换原文件。逐字节校验通过后才移除原件，不经过回收站。需要使用时先在此还原。请确认文件当前未被使用，重要内容已备份。";
        confirm(plan.packed?"还原文件？":"用压缩包替换原件？",Fmt.clean(plan.plain.getName())+"\n\n"+msg,plan.packed?"还原":"压缩并替换",()->replaceFile(plan));
    }
    void replaceFile(Packing.Plan plan){
        if(mutating||!Monitor.files(this))return;
        mutating=true;packingNow=true;outcome="";render(false);
        Monitor.FILES.execute(()->{
            try{
                File root=base().getCanonicalFile();
                File actual=plan.packed?plan.zip:plan.plain;
                if(QuickClean.excluded(root,actual,Monitor.exclusions(this))||!MediaSafety.canTouch(this,actual,false)
                    ||!plan.packed&&(QuickClean.sensitive(Review.rel(root,actual))||AppReview.wechatPath(Review.rel(root,actual))||AppSources.protectedAtAction(this,actual,false)))
                    throw new IOException("文件已受保护或当前状态无法核实");
                long saved=Packing.replace(root,getFilesDir(),plan);
                try{MediaScannerConnection.scanFile(getApplicationContext(),new String[]{plan.plain.getAbsolutePath(),plan.zip.getAbsolutePath()},null,null);}catch(RuntimeException ignored){}
                Packing.Plan next=Packing.inspect(root,plan.packed?plan.plain:plan.zip,System.currentTimeMillis());
                main(()->{
                    mutating=false;packingNow=false;free=Monitor.avail();
                    if(report!=null){
                        report.packing.remove(plan);
                        if(next!=null)report.packing.add(next);
                        report.groups.get(Review.BIG).removeIf(x->x.file.equals(plan.plain));
                    }
                    outcome=plan.packed?"已还原并核对原始内容。":"已压缩并核对内容，文件缩小 "+Fmt.size(saved)+"。";
                    render(false);
                });
            }catch(Exception e){
                main(()->{
                    mutating=false;packingNow=false;
                    String msg=e.getMessage();
                    outcome="未完成操作。"+(msg!=null && msg.matches("[\\p{IsHan}A-Za-z0-9 ，。%]+")?msg:"请检查剩余空间和文件权限，再重新扫描。");
                    render(false);
                });
            }
        });
    }
    void clean(){
        title("文件清理",false,"bin","回收站",()->go(BIN));
        if(quickBusy){batchProgress();return;}
        LinearLayout head=card(0,19);
        if(scanning){
            add(head,txt("正在检查共享文件",19,INK,true),MATCH,WRAP);
            ProgressBar p=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);p.setIndeterminate(true);place(head,p,10);
            progressLabel=note(fileStatus);place(head,progressLabel,8);
            place(head,btn("停止扫描",LIGHT,JADE,()->cancel.set(true)),15);
        }else if(report==null){
            add(head,txt("找出占空间的文件",19,INK,true),MATCH,WRAP);
            place(head,note("扫描后会区分可一键处理和需要你核对的文件。扫描不会删除内容。"),7);
            place(head,primary("开始扫描",()->requestScan(-1)),16);
        }else scanSummary(head);
        if(!outcome.isEmpty())hint(outcome);
        if(!recent().isEmpty()){
            LinearLayout last=card(10,0);
            option(last,"bin","上次清理 · 可撤销",recent().size()+" 项仍在回收站，可单独释放空间",()->{outcome="";go(RECEIPT);});
        }
        if(report!=null && !scanning && Build.VERSION.SDK_INT>=30 && hasFiles){
            LinearLayout sys=card(12,0);
            option(sys,"cache","一键清理外部缓存",(hasUsage&&snap.time!=0?"缓存共 "+Fmt.size(snap.cache())+"，仅部分可清。":"")+"系统确认后清理，不进回收站，可能需要重新下载。",this::systemCache);
            if(!cacheResult.isEmpty())hint(cacheResult);
        }
        if(!unindexed.isEmpty()){
            LinearLayout lost=card(10,0);
            option(lost,"bin","发现 "+unindexed.size()+" 份可能的旧回收文件","只允许核对和找回",()->go(BIN));
        }
        LinearLayout packCard=card(12,0);
        option(packCard,"apps","微信空间","检查公开副本 · 保留聊天记录和原图",()->{
            if(scanning){toast("请先完成或停止当前扫描");return;}
            panel.open(AppSources.WECHAT,"微信");
        });
        option(packCard,"box","无损压缩",packSummary(),()->{if(report!=null)go(PACK);else if(!scanning)requestScan(Review.COUNT);});
        section(report==null?"分类检查":"分类明细",report!=null&&report.publicBytes>0?"公共目录占用":null,report!=null&&report.publicBytes>0?()->go(FOLDERS):null);
        LinearLayout c=card(0,0);
        for(int i=0;i<Review.COUNT;i++){
            if(i>0)line(c);int type=i;LinearLayout r=row();pad(r,15,15);
            add(r,badge(SYMBOLS[i],HUES[i],PALES[i],42,22),42,42);gap(r,12);
            String[] desc={"卸载后的旧临时文件","内容一致的多个副本","下载超过 7 天的 APK","下载目录中 100 MB 以上"};
            flex(r,words(Review.TITLES[i],report==null?desc[i]:report.groups.get(i).size()+" 个待核对"));
            if(report!=null)add(r,txt(Fmt.size(report.sum(i)),14,INK,true),WRAP,WRAP);
            gap(r,6);add(r,icon("next",DIM),16,16);touch(r,0,17,()->openGroup(type));add(c,r,MATCH,WRAP);
        }
        LinearLayout extra=card(13,0);
        option(extra,"cache","应用缓存",hasUsage&&snap.time!=0?Fmt.size(snap.cache())+" · 由系统管理":"查看应用缓存排行",()->showApps(2));
        option(extra,"bin","回收站",trash.isEmpty()?"恢复文件或彻底删除":trash.size()+" 项 · 仍占 "+Fmt.size(trashSize()),()->go(BIN));
        hint("只查看当前用户可访问的公共目录。应用的私有数据和系统文件不会被扫描。");
    }
    void scanSummary(LinearLayout head){
        int n=report.quick.size();
        LinearLayout status=row();
        flex(status,one("已查 "+report.files+" 个文件 · "+Fmt.when(report.time),13,MID,false));
        add(status,link("重新扫描",()->requestScan(-1)),WRAP,WRAP);
        add(head,status,MATCH,WRAP);
        long bytes=0;int copies=0;
        for(Review.Item item:report.quick){bytes+=item.bytes;if(item.kind==Review.COPY)copies++;}
        if(n>0){
            LinearLayout amount=row();
            flex(amount,txt(Fmt.size(bytes),29,JADE,true));
            add(amount,link("查看 "+n+" 项",this::showQuick),WRAP,WRAP);
            place(head,amount,2);
            String label=(copies>0?copies+" 份重复安装包":"")+(n>copies?(copies>0?"、":"")+(n-copies)+" 份未完成缓存":"");
            place(head,note(label+"。只移入回收站，确认彻底删除后才释放空间。"),6);
            place(head,primary("一键清理 · 可撤销",()->stage(new ArrayList<>(report.quick),true)),15);
        }else{
            String title=report.mediaUnknown||report.limited?"本次暂停一键清理":"没有适合一键清理的文件";
            place(head,txt(title,19,INK,true),2);
            String why=report.mediaUnknown?"未能完整核对文件来源、收藏或写入状态。":report.limited?"已达到扫描上限。":"只自动选出可核实的重复安装包和已卸载应用的未完成缓存。";
            place(head,note(why+(report.size()>0?"其余 "+report.size()+" 项请逐项核对。":"")),8);
        }
        if(n>0&&report.size()>n)place(head,note("其余 "+(report.size()-n)+" 项不会随本次清理移动。"),9);
        if(report.protectedFiles>0||n>0){
            LinearLayout guard=row();add(guard,icon("shield",JADE),17,17);gap(guard,6);
            flex(guard,txt("一键清理跳过照片、聊天附件和文档",13,JADE,false));place(head,guard,10);
        }
        if(report.skipped>0||report.quickLimited)place(head,note("部分项目未能核实，已跳过。"),6);
    }
    void showQuick(){
        if(report==null||report.quick.isEmpty()||mutating)return;
        selected.clear();selected.addAll(report.quick);go(QUICK);
    }
    void quickList(){
        title("本次清理清单",true,null,null,null);
        if(quickBusy){batchProgress();return;}
        if(report==null){empty("scan","请重新扫描","之前的结果已失效。","返回清理页",()->tab(CLEAN));return;}
        hint("可以取消勾选或添加保护。未勾选的项目不会移动，原安装包始终保留。");
        List<Review.Item> list=report.quick;
        for(int i=0;i<Math.min(limit,list.size());i++)fileCard(list.get(i));
        if(limit<list.size())place(body,link("再看 24 项",()->{limit+=24;render(true);}),10);
        fileFoot();
    }
    void batchProgress(){
        LinearLayout head=card(0,18);
        add(head,txt("正在逐项核对",19,INK,true),MATCH,WRAP);
        progressLabel=note(fileStatus);place(head,progressLabel,10);
        place(head,note("原件有变化就跳过。已移入的文件可在回收站恢复。"),8);
        place(head,btn("处理完当前文件后停止",LIGHT,JADE,()->{
            stopBatch.set(true);if(progressLabel!=null)progressLabel.setText("正在停止…");
        }),14);
    }
    void openGroup(int which){
        if(scanning){tab(CLEAN);return;}
        if(report==null){if(page!=CLEAN)tab(CLEAN);requestScan(which);return;}
        group=which;selected.clear();go(GROUP);
    }
    void requestScan(int target){
        if(scanning||mutating)return;
        pendingGroup=target;
        if(!Monitor.files(this)){askFiles(true);return;}
        startScan();
    }
    void startScan(){
        if(scanning||mutating)return;
        hasFiles=Monitor.files(this);
        if(!hasFiles){toast("尚未允许访问共享文件");return;}
        selected.clear();report=null;scanning=true;outcome="";fileStatus="正在读取公共目录…";
        int target=pendingGroup;pendingGroup=-1;
        AtomicBoolean stop=new AtomicBoolean();cancel=stop;
        render(false);
        Monitor.FILES.execute(()->{
            try{
                Review.Progress progress=new Review.Progress(){
                    long next=0;
                    public void show(int files,int checks){
                        long t=SystemClock.uptimeMillis();if(t<next)return;next=t+300;
                        main(()->{
                            fileStatus="已检查 "+files+" 个文件"+(checks>0?"，正在比对第 "+checks+" 份内容":"");
                            if(progressLabel!=null)progressLabel.setText(fileStatus);
                        });
                    }
                    public boolean stopped(){return stop.get();}
                };
                Set<String> protectedMedia=new HashSet<>();
                boolean incomplete=false;
                try{protectedMedia.addAll(MediaSafety.marked(this,base()));}catch(IOException e){incomplete=true;}
                try{
                    protectedMedia.addAll(AppSources.owned(this,base(),AppSources.WECHAT,progress));
                }catch(InterruptedIOException stopped){throw stopped;}
                catch(IOException unavailable){incomplete=true;}
                Review scan=new Review(Monitor.root(),Monitor.protectedNames(this),History.get(this).removed(),System.currentTimeMillis(),progress).protect(Monitor.exclusions(this)).marked(protectedMedia);
                if(incomplete)scan.marked(null); // Keep all known exclusions, suspend automatic selection.
                Review.Report result=scan.scan();
                LivePolicy policy=new LivePolicy(this);
                for(Iterator<Review.Item> i=result.quick.iterator();i.hasNext();){
                    if(stop.get())throw new InterruptedIOException();
                    if(!policy.ready(i.next())){i.remove();result.skipped++;}
                }
                List<File> missing=new Vault(base(),getFilesDir()).missingRecords(result.recycleFolders);
                List<PackJournal.Pending> unfinished=PackJournal.list(base().getCanonicalFile(),getFilesDir());
                if(stop.get())throw new InterruptedIOException();
                main(()->{
                    scanning=false;if(!hasFiles){render(true);return;}
                    report=result;unindexed=missing;interrupted=unfinished;prefs.edit().remove("hint").apply();free=Monitor.avail();
                    if(target==Review.COUNT && page==CLEAN)go(PACK);
                    else if(target>=0 && page==CLEAN)openGroup(target);
                    else{render(false);if(page!=CLEAN)toast("扫描完成，可在清理页查看");}
                });
            }catch(Exception e){
                main(()->{scanning=false;outcome=stop.get()?"扫描已停止，没有改动文件。":"未完成扫描，请检查文件权限和存储状态。";render(true);});
            }
        });
    }
    File base(){return Monitor.root();}
    String path(File f){
        return Fmt.clean(f.getAbsolutePath().startsWith(base().getAbsolutePath()+File.separator)?Review.rel(base(),f):f.getAbsolutePath());
    }
    void filesPage(){
        title(Review.TITLES[group],true,null,null,null);
        if(report==null){empty("info","请重新扫描","扫描结果只在本次使用期间保留。","返回清理页",()->tab(CLEAN));return;}
        List<Review.Item> items=report.groups.get(group);
        if(items.isEmpty()){
            empty("check","没有待核对的文件",Review.HELP[group],"查看其他分类",()->tab(CLEAN));
            if(!trash.isEmpty())recycleShortcut();return;
        }
        LinearLayout c=card(0,16);
        add(c,txt(items.size()+" 个文件  ·  "+Fmt.size(report.sum(group)),17,INK,true),MATCH,WRAP);
        place(c,note(Review.HELP[group]),7);
        if(!report.quick.isEmpty()&&(group==Review.COPY||group==Review.LEFT))
            place(c,link("查看一键清理清单",this::showQuick),6);
        for(int i=0;i<Math.min(items.size(),limit);i++)fileCard(items.get(i));
        if(items.size()>limit)place(body,link("再看 24 项",()->{limit+=24;render(true);}),12);
        fileFoot();
    }
    void fileCard(Review.Item item){
        LinearLayout c=card(10,15),r=row();
        CheckBox box=new CheckBox(this);box.setChecked(selected.contains(item));box.setClickable(false);box.setFocusable(false);
        box.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout t=col();TextView name=txt(Fmt.clean(item.file.getName()),16,INK,true);name.setMaxLines(2);name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        add(t,name,MATCH,WRAP);place(t,note(Fmt.size(item.bytes)+"   ·   "+Fmt.date(item.modified,"yyyy/MM/dd")),4);
        flex(r,t);add(r,box,40,44);add(c,r,MATCH,WRAP);
        place(c,note("待移入   "+path(item.file)),8);
        if(item.keep!=null)place(c,txt("将保留   "+path(item.keep),13,JADE,false),7);
        String note=page==QUICK?(item.kind==Review.COPY?"同目录安装包 · 内容相同":"卸载记录与未完成缓存日志一致"):item.why();
        LinearLayout why=row();flex(why,txt(note,13,item.kind==Review.LEFT&&!item.known?COPPER:JADE,true));
        add(why,link("保护",()->protectItem(item)),WRAP,WRAP);place(c,why,3);
        c.setContentDescription((box.isChecked()?"已选择 ":"未选择 ")+path(item.file)+" "+Fmt.size(item.bytes)+" "+item.why()+(item.keep==null?"":" 保留 "+path(item.keep)));
        touch(c,WHITE,19,()->{
            if(mutating)return;
            if(!selected.remove(item))selected.add(item);
            box.setChecked(selected.contains(item));fileFoot();
            c.setContentDescription((box.isChecked()?"已选择 ":"未选择 ")+path(item.file)+" "+Fmt.size(item.bytes)+" "+item.why()+(item.keep==null?"":" 保留 "+path(item.keep)));
        });
    }
    long selectedBytes(){long n=0;for(Review.Item x:selected)n+=x.bytes;return n;}
    void fileFoot(){
        foot.removeAllViews();pad(foot,16,12);foot.setBackgroundColor(WHITE);
        String s=mutating?"正在核对文件…":selected.isEmpty()?"请先选择文件":"移入回收站  ·  "+selected.size()+" 项  "+Fmt.size(selectedBytes());
        TextView b=primary(s,()->{
            if(page==QUICK)stage(new ArrayList<>(selected),true);
            else confirm("移入回收站？","已选 "+selected.size()+" 项，合计 "+Fmt.size(selectedBytes())+"。文件将在原目录旁隐藏，可从回收站恢复。彻底删除后才会释放空间。","移入回收站",()->stage(new ArrayList<>(selected),false));
        });
        b.setEnabled(!selected.isEmpty()&&!mutating);b.setAlpha(b.isEnabled()?1f:.5f);add(foot,b,MATCH,WRAP);
    }
    void loadBin(){
        if(binLoading||mutating||!hasFiles)return;
        binLoading=true;
        Monitor.FILES.execute(()->{
            try{
                List<Vault.Entry> entries=new Vault(base(),getFilesDir()).list();
                main(()->{binLoading=false;if(hasFiles&&!mutating){boolean update=trash.size()!=entries.size()||page==BIN||page==RECEIPT;trash=entries;if(update)render(true);}});
            }catch(Exception e){main(()->{binLoading=false;if(page==BIN){outcome="回收站暂不可用，请确认文件权限。";render(true);}});}
        });
    }
    long trashSize(){long n=0;for(Vault.Entry e:trash)n+=e.bytes;return n;}
    void recoverOld(File held){
        if(mutating || !hasFiles)return;
        confirm("找回旧文件？","将移回 "+path(Vault.recoveryTarget(held))+"。缺少旧记录，无法验证最初来源。遇到同名文件将跳过。","找回",()->{
            mutating=true;render(true);
            Monitor.FILES.execute(()->{
                try{
                    File target=new Vault(base(),getFilesDir()).recover(held,Monitor.protectedNames(this));
                    rescanMedia(Collections.singletonList(new Review.Item(Review.BIG,target)));
                    main(()->{mutating=false;report=null;unindexed.remove(held);outcome="已找回 "+Fmt.clean(target.getName());render(false);});
                }catch(Exception e){
                    main(()->{mutating=false;outcome="无法找回。请确认文件未改变、应用未重装且原目录无同名文件。";render(false);});
                }
            });
        });
    }
    void recycleShortcut(){
        LinearLayout c=card(12,0);option(c,"bin","回收站",trash.size()+" 个文件 · 仍占 "+Fmt.size(trashSize()),()->go(BIN));
    }
    void stage(List<Review.Item> batch,boolean quick){
        boolean external=page==APP_MATCHES&&!quick;
        if(mutating||batch.isEmpty()||(!external&&report==null)||!Monitor.files(this))return;
        if(quick&&!report.quick.containsAll(batch))return;
        Map<Review.Item,AppReview.Pair> pairs=external?panel.pairs():Collections.emptyMap();
        if(external&&!pairs.keySet().containsAll(batch))return;
        final String sourceApp=external?panel.pkg:null;
        boolean tracked=quick||external;
        String id=tracked?UUID.randomUUID().toString():"";
        if(quick&&page==QUICK)report.quick.retainAll(batch);
        mutating=true;quickBusy=tracked;stopBatch.set(false);fileStatus="共 "+batch.size()+" 项";outcome="";
        if(tracked)render(false);else fileFoot();
        Monitor.FILES.execute(()->{
            List<Review.Item> ok=new ArrayList<>();List<Vault.Entry> moved=new ArrayList<>();
            try{
                Vault v=new Vault(base(),getFilesDir(),new LivePolicy(this,sourceApp));Set<String> installed=Monitor.protectedNames(this);
                Map<String,Long> gone=History.get(this).removed();
                int index=0;long next=0;
                for(Review.Item item:batch){
                    if(stopBatch.get()||!Monitor.files(this)||isDestroyed())break;
                    index++;
                    if(tracked&&SystemClock.uptimeMillis()>=next){
                        next=SystemClock.uptimeMillis()+200;
                        String label="第 "+index+" / "+batch.size()+" 项";
                        main(()->{if(!stopBatch.get()&&quickBusy){fileStatus=label;if(progressLabel!=null)progressLabel.setText(label);}});
                    }
                    try{
                        if(item.owner!=null && isInstalled(item.owner))continue;
                        moved.add(external?v.moveReviewed(pairs.get(item),installed,id):quick?v.moveQuick(item,installed,id,gone):v.move(item,installed));ok.add(item);
                        if(tracked&&moved.size()==1)prefs.edit().putString("lastBatch",id).commit();
                    }catch(IOException|RuntimeException skipped){}
                }
                rescanMedia(ok);
            }catch(Exception ignored){}
            main(()->{
                mutating=false;quickBusy=false;selected.clear();
                if(external){panel.close();report=null;}
                if(report!=null){
                    for(Review.Item i:ok){
                        report.groups.get(i.kind).remove(i);
                        report.packing.removeIf(p->p.plain.equals(i.file)||p.zip.equals(i.file));
                    }
                    report.quick.removeAll(batch);
                }
                trash.addAll(0,moved);
                outcome=ok.size()+" 项已移入回收站，彻底删除后才会释放空间。"+skipped(batch.size()-ok.size());
                if(!ok.isEmpty()){
                    if(tracked){batchId=id;outcome=(stopBatch.get()?"已停止。":"")+skipped(batch.size()-ok.size());}
                    stack.clear();stack.push(CLEAN);page=tracked?RECEIPT:BIN;limit=24;render(false);
                }else{
                    outcome="未移动文件。"+(stopBatch.get()?"已停止。":"文件或权限可能已变更，请重新扫描。");
                    tab(CLEAN);toast(outcome);
                }
            });
        });
    }
    boolean isInstalled(String pkg){
        try{getPackageManager().getApplicationInfo(pkg,PackageManager.MATCH_UNINSTALLED_PACKAGES);return true;}
        catch(PackageManager.NameNotFoundException gone){return false;}
    }
    void rescanMedia(List<Review.Item> changed){
        if(changed.isEmpty())return;
        String[] paths=new String[changed.size()];for(int i=0;i<paths.length;i++)paths[i]=changed.get(i).file.getAbsolutePath();
        try{MediaScannerConnection.scanFile(getApplicationContext(),paths,null,null);}catch(RuntimeException ignored){}
    }
    String skipped(int n){return n==0?"":" 已跳过 "+n+" 项，请检查收藏、保护名单、文件或权限变化。";}
    List<Vault.Entry> recent(){return Vault.batch(trash,batchId);}
    void receipt(){
        title("本次清理",true,"bin","查看回收站",()->go(BIN));
        List<Vault.Entry> batch=recent();
        if(batch.isEmpty()){
            empty("check","本次已处理",outcome.isEmpty()?"可在清理页重新扫描。":outcome,"返回清理页",()->{outcome="";tab(CLEAN);});return;
        }
        long size=0;for(Vault.Entry item:batch)size+=item.bytes;
        LinearLayout head=card(0,17);
        add(head,txt(batch.size()+" 项在回收站",18,INK,true),MATCH,WRAP);
        place(head,txt(Fmt.size(size),29,JADE,true),7);
        place(head,note("暂存仍占空间。只处理下方这批文件，不影响之前的回收内容。"),7);
        if(!outcome.isEmpty())place(head,note(outcome),5);
        if(!mutating){
            place(head,primary("释放本次空间",()->askPurge(batch)),15);
            place(head,btn("撤销本次清理",LIGHT,JADE,()->manageBin(batch,true)),9);
        }else place(head,note("正在核对文件…"),10);
        for(int i=0;i<Math.min(limit,batch.size());i++){
            Vault.Entry e=batch.get(i);LinearLayout c=card(10,15);
            add(c,txt(path(e.original),15,INK,true),MATCH,WRAP);
            place(c,note(Fmt.size(e.bytes)+(e.keep==null?"":"   ·   保留 "+path(e.keep))),6);
            if(!mutating)place(c,link("单独恢复",()->manageBin(Collections.singletonList(e),true)),4);
        }
        if(limit<batch.size())place(body,link("再看 24 项",()->{limit+=24;render(true);}),12);
    }
    void recycle(){
        title("回收站",true,null,null,null);
        if(!hasFiles){empty("bin","需要文件访问权限","回收站内的文件保留在原目录旁，授权后可以恢复。","查看权限",()->askFiles(false));return;}
        if(!outcome.isEmpty())hint(outcome);
        if(!recent().isEmpty())option(card(10,0),"bin","单独处理上次清理",recent().size()+" 项 · 撤销或释放本次空间",()->{outcome="";go(RECEIPT);});
        if(!unindexed.isEmpty()){
            section("可能的旧回收文件",null,null);
            LinearLayout lost=card(0,0);
            for(int i=0;i<Math.min(limit,unindexed.size());i++){
                File held=unindexed.get(i);
                option(lost,"file",path(Vault.recoveryTarget(held)),"无原始记录 · 点按找回",()->recoverOld(held));
            }
            if(limit<unindexed.size())place(body,link("查看更多旧文件",()->{limit+=24;render(true);}),12);
            if(trash.isEmpty())return;
        }
        if(trash.isEmpty()){
            empty("bin",binLoading?"正在检查回收站":"回收站为空","文件不会自动删除。只有彻底删除后，空间才会释放。","返回清理页",()->tab(CLEAN));return;
        }
        LinearLayout head=card(10,16);
        add(head,txt("仍占 "+Fmt.size(trashSize()),22,INK,true),MATCH,WRAP);
        place(head,note("不会自动清空。卸载或清除本应用数据前，请先恢复想保留的文件。"),8);
        if(mutating){place(head,note("正在核对文件，请稍候…"),10);}
        else{
            LinearLayout actions=row();
            flex(actions,btn("全部恢复",LIGHT,JADE,()->manageBin(new ArrayList<>(trash),true)));
            gap(actions,10);flex(actions,btn("清空回收站",0xffffefeb,RED,()->askPurge(new ArrayList<>(trash))));place(head,actions,13);
        }
        for(int i=0;i<Math.min(trash.size(),limit);i++){
            Vault.Entry e=trash.get(i);LinearLayout c=card(10,15);
            add(c,txt(Fmt.clean(e.original.getName()),15,INK,true),MATCH,WRAP);
            place(c,note(Fmt.size(e.bytes)+"  ·  "+Fmt.when(e.time)+" 移入"),5);place(c,note(path(e.original)),5);
            if(!mutating){
                LinearLayout actions=row();
                flex(actions,link("恢复",()->manageBin(Collections.singletonList(e),true)));gap(actions,12);
                TextView del=link("彻底删除",()->askPurge(Collections.singletonList(e)));del.setTextColor(RED);flex(actions,del);place(c,actions,6);
            }
        }
        if(limit<trash.size())place(body,link("查看更多",()->{limit+=24;render(true);}),12);
    }
    void askPurge(List<Vault.Entry> list){
        long n=0;for(Vault.Entry e:list)n+=e.bytes;
        String scope=page==RECEIPT?"仅删除本次暂存的 ":"彻底删除 ";
        confirm(scope+list.size()+" 个文件？","合计 "+Fmt.size(n)+"。此操作无法撤销。重复文件的保留副本若已变化，将跳过删除。","彻底删除",()->manageBin(list,false));
    }
    void manageBin(List<Vault.Entry> list,boolean restore){
        if(mutating||!Monitor.files(this))return;
        mutating=true;outcome="";render(true);
        Monitor.FILES.execute(()->{
            List<Vault.Entry> ok=new ArrayList<>();List<Review.Item> updates=new ArrayList<>();
            long bytes=0;
            try{
                Vault v=new Vault(base(),getFilesDir(),new LivePolicy(this));
                Set<String> names=Monitor.protectedNames(this);
                for(Vault.Entry e:list){
                    if(!Monitor.files(this))break;
                    try{
                        if(e.owner!=null && isInstalled(e.owner))continue;
                        if(restore){v.restore(e,names);updates.add(new Review.Item(Review.BIG,e.original));}
                        else bytes+=v.purge(e,names);
                        ok.add(e);
                    }catch(IOException|RuntimeException ignored){}
                }
                rescanMedia(updates);
            }catch(Exception ignored){}
            long done=bytes;
            main(()->{
                Set<File> doneIds=new HashSet<>();for(Vault.Entry e:ok)doneIds.add(e.record);
                trash.removeIf(e->doneIds.contains(e.record));free=Monitor.avail();mutating=false;
                outcome=(restore?"已恢复 "+ok.size()+" 项。":"已彻底删除 "+ok.size()+" 项，文件合计 "+Fmt.size(done)+"。")+skipped(list.size()-ok.size());
                if(restore&&!ok.isEmpty()){report=null;selected.clear();}
                render(false);
            });
        });
    }
    void settings(){
        title("设置",true,null,null,null);
        section("监控与提醒",null,null);
        LinearLayout c=card(0,0);
        long last=prefs.getLong("lastBackground",0);
        String status=interval()==0?"":!hasUsage?" · 待授权":last<=0?" · 等待首次定时记录":" · 上次定时记录 "+Fmt.when(last);
        option(c,"clock","记录频率",intervalName(interval())+status,this::intervalDialog);
        boolean enabled=prefs.getBoolean("alert",false)&&getSystemService(NotificationManager.class).areNotificationsEnabled();
        option(c,"bell","空间提醒",enabled?"已开启 · 空间偏低、快速增长和卸载残留":"已关闭",()->toggleAlerts(enabled));
        option(c,"trend","单个应用增长提醒","近期增长达到 "+Fmt.size(prefs.getInt("threshold",500)*Review.MB),this::thresholdDialog);
        boolean oppo="oppo".equalsIgnoreCase(Build.MANUFACTURER)||"oppo".equalsIgnoreCase(Build.BRAND);
        hint("定时记录可能受系统省电策略影响。"+(oppo?"如果长时间没有更新，在 ColorOS 设置中搜索「应用耗电管理」，检查是否允许本应用在后台运行。":"打开应用或手动刷新可更新记录。"));
        if(oppo){
            LinearLayout m=card(10,0);option(m,"settings","ColorOS 后台运行","打开本应用信息，查看耗电管理",()->openApp(getPackageName()));
        }
        section("权限与隐私",null,null);
        LinearLayout d=card(0,0);
        option(d,"apps","使用情况访问",hasUsage?"已允许 · 查看应用占用":"未允许 · 统计应用空间和缓存",this::usageSettings);
        option(d,"file","共享文件访问",hasFiles?"已允许 · 扫描和恢复文件":"未允许 · 按需开启",()->{if(hasFiles)filesSettings();else askFiles(false);});
        option(d,"shield","保护名单",Monitor.exclusions(this).size()+" 个文件或目录不参与扫描",()->go(PROTECT));
        option(d,"shield","本地数据说明","无联网权限，文件内容不上传",this::privacy);
        option(d,"info","开源许可","文件类型识别 · MIT",this::licenses);
        option(d,"bin","清除监控记录","清除占用和卸载历史，保留回收站",this::clearHistory);
        hint("存储优化  1.2.0  ·  免 Root");
    }
    void intervalDialog(){
        int[] options={15,60,360,1440,0};String[] labels=new String[options.length];int selectedIndex=1;
        for(int i=0;i<options.length;i++){labels[i]=intervalName(options[i]);if(interval()==options[i])selectedIndex=i;}
        new AlertDialog.Builder(this).setTitle("记录频率").setSingleChoiceItems(labels,selectedIndex,(d,i)->{
            prefs.edit().putInt("minutes",options[i]).apply();
            if(options[i]==0)getSystemService(android.app.job.JobScheduler.class).cancel(Monitor.AFTER_REMOVE);
            Monitor.schedule(this);d.dismiss();render(true);
            if(options[i]==0)toast("已停止定时记录和卸载跟踪");
            if(options[i]>0 && !hasUsage)askUsage();
        }).setNegativeButton("取消",null).show();
    }
    void thresholdDialog(){
        int[] sizes={100,500,1000,2000};String[] choices={"100 MB","500 MB","1 GB","2 GB"};int index=1;
        for(int i=0;i<sizes.length;i++)if(sizes[i]==prefs.getInt("threshold",500))index=i;
        new AlertDialog.Builder(this).setTitle("增长达到多少时提醒？").setSingleChoiceItems(choices,index,(d,i)->{
            prefs.edit().putInt("threshold",sizes[i]).apply();d.dismiss();render(true);
        }).setNegativeButton("取消",null).show();
    }
    void toggleAlerts(boolean old){
        if(old){prefs.edit().putBoolean("alert",false).apply();getSystemService(NotificationManager.class).cancelAll();render(true);return;}
        if(interval()==0){intervalDialog();return;}
        if(!hasUsage){askUsage();return;}
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
            if(prefs.getBoolean("askedNotify",false)&&!shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)){
                prefs.edit().putBoolean("alert",true).apply();
                open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()),null);
            }else{
                prefs.edit().putBoolean("askedNotify",true).apply();
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},71);
            }
            return;
        }
        prefs.edit().putBoolean("alert",true).apply();
        if(!getSystemService(NotificationManager.class).areNotificationsEnabled())open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()),null);
        render(true);
    }
    void privacy(){
        new AlertDialog.Builder(this).setTitle("只在手机上分析").setMessage(
            "应用列表和占用记录仅用于估算增长，保留 30 天。开启权限后会记录新发生的卸载事件，保留 90 天，方便核实残留。选择「仅手动」可停用跟踪。\n\n文件扫描仅在你操作时进行。卸载触发的检查只查看对应包名的共享目录。不会读取其他应用的私有目录，不会在后台删除文件。\n\n回收站索引存放在本应用内。卸载前请先恢复或清空回收站。").setPositiveButton("知道了",null).show();
    }
    void licenses(){
        try(InputStream s=getResources().openRawResource(R.raw.third_party);
            Scanner reader=new Scanner(s,"UTF-8").useDelimiter("\\A")){
            new AlertDialog.Builder(this).setTitle("开源许可").setMessage(reader.next()).setPositiveButton("关闭",null).show();
        }catch(Exception e){toast("许可信息暂不可用");}
    }
    void clearHistory(){
        confirm("清除监控记录？","删除本机的应用占用记录和卸载记录，同时切换为仅手动。不会改动手机文件。","清除记录",()->{
            prefs.edit().putInt("minutes",0).putLong("generation",prefs.getLong("generation",0)+1).putBoolean("alert",false).apply();
            Monitor.schedule(this);
            getSystemService(android.app.job.JobScheduler.class).cancel(Monitor.AFTER_REMOVE);
            getSystemService(NotificationManager.class).cancelAll();
            Monitor.IO.execute(()->{
                History.get(this).clear();
                prefs.edit().remove("lastBackground").remove("hint").remove("inspected").remove("removalChecked")
                    .remove("notice.growth").remove("notice.low").remove("notice.residual").apply();
                main(()->{snap=new History.Snapshot();dbLoaded=true;points.clear();report=null;toast("已清除监控记录");render(true);});
            });
        });
    }
    void askUsage(){
        confirm("开启应用监控","请在系统中允许「存储优化」查看使用情况。将读取已安装应用的占用和缓存大小，仅在本机保存。默认每小时尝试记录一次，可在设置里改为手动。","前往授权",this::usageSettings);
    }
    void askFiles(boolean scan){
        askFiles(scan,()->{});
    }
    void askFiles(boolean scan,Runnable onRequest){
        confirm("允许管理共享文件","查找重复文件和卸载残留需要访问共享存储。授权后可读取并管理公共目录中的文件。扫描不会自动删除内容，你也可只使用应用监控。","前往授权",()->{scanOnGrant=scan;onRequest.run();filesSettings();});
    }
    Uri packageUri(){return Uri.parse("package:"+getPackageName());}
    void open(Intent preferred,Intent fallback){
        try{startActivity(preferred);}catch(RuntimeException e){
            if(fallback!=null)open(fallback,null);
            else toast("无法直接打开，请在系统设置中搜索对应权限");
        }
    }
    void usageSettings(){
        open(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS,packageUri()),new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
    }
    void filesSettings(){
        if(Build.VERSION.SDK_INT>=30){
            open(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,packageUri()),new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
        }else if(hasFiles)openApp(getPackageName());
        else requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE,Manifest.permission.WRITE_EXTERNAL_STORAGE},72);
    }
    void openApp(String name){
        fresh=true;open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+name)),new Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS));
    }
    void systemCache(){
        if(Build.VERSION.SDK_INT<30||!Monitor.files(this)||mutating)return;
        cacheResult="";
        try{
            beforeCache=Monitor.avail();fresh=true;
            startActivityForResult(new Intent(StorageManager.ACTION_CLEAR_APP_CACHE),75);
        }catch(RuntimeException e){
            beforeCache=-1;fresh=false;
            cacheResult="系统没有提供批量清理入口，请在应用缓存排行里逐个处理。";
            render(true);toast(cacheResult);
        }
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=75)return;
        free=Monitor.avail();
        if(result==RESULT_OK){
            String delta=beforeCache<0?"":"手机可用空间变化 "+Fmt.change(free-beforeCache)+"，也会受其他应用影响。";
            cacheResult="系统已完成外部缓存清理。"+delta;
        }else cacheResult=result==RESULT_CANCELED?"系统已取消或未确认清理。":"系统未能完成清理，请按应用分别处理。";
        beforeCache=-1;fresh=true;toast(cacheResult);
    }
    @Override public void onRequestPermissionsResult(int code,String[] names,int[] grants){
        super.onRequestPermissionsResult(code,names,grants);
        if(code==71){
            boolean ok=grants.length>0&&grants[0]==PackageManager.PERMISSION_GRANTED;
            prefs.edit().putBoolean("alert",ok).apply();render(true);
        }else if(code==72){
            hasFiles=Monitor.files(this);
            if(hasFiles && scanOnGrant&&!scanning)startScan();
            scanOnGrant=false;
        }
    }
}


