package cn.storage.keeper;

import android.app.*;
import android.app.usage.*;
import android.content.*;
import android.content.pm.*;
import android.os.Build;
import android.os.storage.StorageManager;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static cn.storage.keeper.Art.*;
import static cn.storage.keeper.Ui.*;
import static cn.storage.keeper.MainActivity.*;

/** Only holds the active screen's results. No attachment names or media hashes go into history. */
final class AppPanel {
    private final MainActivity a;
    String pkg=AppSources.WECHAT,label="微信";
    private int statsToken,scanToken,category=-1;
    private boolean scanning,requestFiles,loading,launching;
    private AtomicBoolean stopped=new AtomicBoolean();
    private String scanMessage="",statMessage="",scanProgress="";
    private Stat stat,before;
    private AppReview.Result result;
    private final Map<Review.Item,AppReview.Pair> review=new LinkedHashMap<>();
    private TextView progress;
    AppPanel(MainActivity owner){a=owner;}
    boolean wechat(){return AppSources.WECHAT.equals(pkg);}
    void open(String name,String title){
        if(a.mutating)return;
        close();pkg=name;label=Fmt.clean(title);category=-1;
        a.go(APP_SPACE);update(false);
    }
    void close(){
        stopped.set(true);scanToken++;statsToken++;scanning=loading=launching=requestFiles=false;
        stat=before=null;scanMessage=statMessage="";progress=null;
        invalidate();category=-1;
    }
    void invalidate(){result=null;review.clear();a.selected.clear();}
    void resume(){
        if(a.page!=APP_SPACE&&a.page!=APP_MATCHES&&a.page!=APP_FILES)return;
        if(!a.hasFiles){
            stopped.set(true);invalidate();
            if(a.page!=APP_SPACE){a.page=APP_SPACE;if(!a.stack.isEmpty()&&a.stack.peek()==APP_SPACE)a.stack.pop();}
        }
        if(!a.hasUsage){stat=before=null;statsToken++;loading=launching=false;}
        if(a.page==APP_SPACE){
            update(false);
            if(requestFiles&&a.hasFiles)scan();
        }
        requestFiles=false;
    }
    private static final class Stat {
        long installed,time,app,user,cache,external=-1,available;
        int uid;
        long total(){return app+user+cache;}
        boolean same(Stat other){return other!=null&&uid==other.uid&&installed==other.installed;}
    }
    private Stat read(String name)throws Exception{
        if(!Monitor.usage(a))throw new IOException();
        PackageManager pm=a.getPackageManager();
        PackageInfo pi=pm.getPackageInfo(name,0);
        ApplicationInfo info=pi.applicationInfo;
        if(info==null||(info.flags&ApplicationInfo.FLAG_INSTALLED)==0)throw new IOException();
        String[] group=pm.getPackagesForUid(info.uid);
        if(group==null||group.length!=1)throw new IOException("该应用与其他组件共用存储统计，无法单独核对。");
        StorageStats usage=a.getSystemService(StorageStatsManager.class).queryStatsForPackage(
            info.storageUuid==null?StorageManager.UUID_DEFAULT:info.storageUuid,name,android.os.Process.myUserHandle());
        Stat s=new Stat();
        s.uid=info.uid;s.installed=pi.firstInstallTime;s.time=System.currentTimeMillis();s.available=Monitor.avail();
        s.app=Math.max(0,usage.getAppBytes());s.cache=Math.max(0,Math.min(usage.getDataBytes(),usage.getCacheBytes()));
        s.user=Math.max(0,usage.getDataBytes()-s.cache);
        if(Build.VERSION.SDK_INT>=31)try{
            long n=usage.getExternalCacheBytes();
            if(n>=0&&n<=s.cache)s.external=n;
        }catch(RuntimeException ignored){}
        if(!Monitor.usage(a))throw new IOException();
        return s;
    }
    void update(boolean manual){
        if(launching)return;
        if(!Monitor.usage(a)){stat=before=null;loading=false;return;}
        final int token=++statsToken;final String target=pkg;
        loading=true;
        if(manual)a.render(true);
        Monitor.IO.execute(()->{
            Stat found=null;String failure="";
            try{found=read(target);}
            catch(PackageManager.NameNotFoundException e){failure="本用户下没有检测到该应用，仍可检查已导出的文件。";}
            catch(Exception e){failure="无法单独读取占用，请检查使用情况访问权限和应用状态。";}
            Stat s=found;String message=failure;
            a.main(()->{
                if(token!=statsToken)return;
                loading=false;statMessage=message;
                stat=a.hasUsage?s:null;
                if(stat!=null&&before!=null&&!stat.same(before))before=null;
                if(a.page==APP_SPACE)a.render(true);
            });
        });
    }
    private void begin(boolean settings){
        if(launching||a.mutating||scanning)return;
        String what=wechat()?"微信的「缓存」里可能包含原图和原视频。请只选明确的临时文件，保留原画质，不要全选或清理聊天记录。":"请核对项目，只清理不再使用的临时缓存，保留账号和本地资料。";
        String message=settings?"在应用信息中进入「存储占用」，只选择「清除缓存」。不要点「清除数据」或「清除存储空间」。":what;
        a.confirm(settings?"前往系统应用信息？":"前往"+label+"核对？",message+"\n\n返回后会重新统计占用，稍后可点刷新复查。","继续",()->{
            if(launching||a.page!=APP_SPACE)return;
            launching=true;final int token=++statsToken;final String name=pkg;
            a.render(true);
            Monitor.IO.execute(()->{
                Stat s=null;try{s=read(name);}catch(Exception ignored){}
                final Stat fresh=s;
                a.main(()->{
                    if(token!=statsToken)return;
                    launching=false;loading=false;
                    if(a.page!=APP_SPACE)return;
                    before=fresh;invalidate();
                    if(settings)a.openApp(name);else launch(name);
                    a.render(true);
                });
            });
        });
    }
    private void launch(String name){
        a.fresh=true;
        if(Build.VERSION.SDK_INT>=31 && Monitor.files(a))try{
            PendingIntent open=a.getSystemService(StorageManager.class).getManageSpaceActivityIntent(name,31);
            if(open!=null){open.send();return;}
        }catch(PendingIntent.CanceledException|RuntimeException unsupported){}
        try{
            Intent open=a.getPackageManager().getLaunchIntentForPackage(name);
            if(open!=null){a.startActivity(open);return;}
        }catch(RuntimeException ignored){}
        a.toast("没有检测到应用内管理入口，请在应用中手动打开存储设置。");
        if(installed())a.openApp(name);
    }
    private void value(LinearLayout card,String text,String number,int color){
        LinearLayout row=a.row();a.flex(row,a.txt(text,14,MID,false));a.add(row,a.txt(number,15,color,true),WRAP,WRAP);a.place(card,row,9);
    }
    void render(){
        progress=null;
        a.title(wechat()?"微信空间":"应用空间",true,"refresh","更新占用",()->update(true));
        if(!a.hasUsage){
            LinearLayout c=a.card(0,0);
            a.option(c,"apps","查看"+label+"的占用","授权后可对比清理前后的缓存和用户数据",a::askUsage);
        }else if(stat!=null){
            LinearLayout card=a.card(0,16);
            LinearLayout row=a.row();
            a.add(row,a.logo(pkg),41,41);a.gap(row,11);
            a.flex(row,a.one(label,18,INK,true));a.add(row,a.txt(Fmt.size(stat.total()),23,JADE,true),WRAP,WRAP);a.add(card,row,MATCH,WRAP);
            value(card,"用户数据（不含缓存）",Fmt.size(stat.user),INK);
            value(card,"应用本体",Fmt.size(stat.app),INK);
            value(card,"系统统计的缓存",Fmt.size(stat.cache),JADE);
            if(stat.external>=0)value(card,"其中 · 外部缓存",Fmt.size(stat.external),MID);
            a.place(card,a.note((loading?"正在更新…":Fmt.when(stat.time))+"  ·  缓存统计和应用内分类可能不同。"),10);
            if(before!=null&&stat.same(before)){
                LinearLayout effect=a.card(11,16);
                a.add(effect,a.txt("清理前后对比",16,INK,true),MATCH,WRAP);
                value(effect,"应用总占用",Fmt.change(stat.total()-before.total()),JADE);
                value(effect,"缓存",Fmt.change(stat.cache-before.cache),INK);
                value(effect,"用户数据",Fmt.change(stat.user-before.user),INK);
                value(effect,"手机可用空间",Fmt.change(stat.available-before.available),INK);
                a.place(effect,a.note("对比起点 "+Fmt.date(before.time,"MM/dd HH:mm:ss")+"。后台处理可能延迟，其他应用也会改变可用空间。"),9);
                a.place(effect,a.link("重新统计",()->update(true)),6);
            }
        }else a.hint(loading||statMessage.isEmpty()?"正在核对应用占用…":statMessage);
        if(installed()){
            LinearLayout help=a.card(12,16);
            a.add(help,a.txt(wechat()?"保留聊天记录和原画质":"在应用里管理缓存",16,INK,true),MATCH,WRAP);
            if(wechat()){
                a.place(help,a.note("在微信搜索「存储空间」，进入「缓存」。也可从「我 → 设置 → 通用」进入。"),7);
                a.place(help,a.txt("不要全选。原图和原视频清理后可能只剩普通画质。",14,COPPER,true),8);
            }else a.place(help,a.note("请在应用内核对下载和离线内容。避免清除数据。"),7);
            if(!scanning){
                a.place(help,a.primary(launching?"正在记录当前占用…":wechat()?"去微信管理缓存":"打开应用管理空间",()->begin(false)),13);
                a.place(help,a.link("前往系统应用信息",()->begin(true)),3);
            }
        }
        a.section("共享文件分析",null,null);
        LinearLayout c=a.card(0,16);
        if(scanning){
            a.add(c,a.txt("正在核对公开文件",16,INK,true),MATCH,WRAP);
            progress=a.note(scanProgress);a.place(c,progress,9);
            ProgressBar bar=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);bar.setIndeterminate(true);
            a.place(c,bar,10);a.place(c,a.btn("停止检查",LIGHT,JADE,()->stopped.set(true)),12);
        }else if(result==null){
            a.add(c,a.note(wechat()?"只读检查公开保存的图片、视频和文件，并比对相册、下载和文档里的副本。不进入聊天数据库或微信私有目录。":"检查系统标注来源的公开文件及应用共享媒体目录。不会访问应用私有目录。"),MATCH,WRAP);
            if(!scanMessage.isEmpty())a.place(c,a.note(scanMessage),8);
            a.place(c,a.btn(a.hasFiles?"查找重复文件":"授权并检查共享文件",LIGHT,JADE,this::scan),13);
        }else summary(c);
        a.hint("公开文件可能已计入其他统计。不要与应用总量相加，重复字节数也不等于可释放空间。");
    }

    private void summary(LinearLayout c){
        String total=result.files==0?"未找到可归属的公开文件":Fmt.size(result.bytes)+" · "+result.files+" 份可见文件";
        a.add(c,a.txt(total,17,INK,true),MATCH,WRAP);
        String source="系统标注 "+result.byOwner+" 份，目录推测 "+(result.files-result.byOwner)+" 份。";
        if(result.ownerUnavailable)source="系统来源不可用，仅检查能访问的公共目录。";
        a.place(c,a.note(source+"未涵盖应用私有文件。"),8);
        if(result.limited||result.skipped>0)a.place(c,a.note("部分结果。有项目未能读取或已达到检查上限。"),6);
        if(result.protectedCount>0)a.place(c,a.note("已跳过 "+result.protectedCount+" 个受保护的文件或目录。"),5);
        if(result.duplicates>0){
            a.place(c,a.primary("核对 "+result.duplicates+" 份相同内容 · "+Fmt.size(result.duplicateBytes),this::matches),12);
        }else a.place(c,a.note("在本次可核对的范围内，未找到内容相同的副本。"),10);
        for(int i=0;i<result.sizes.length;i++)if(result.counts[i]>0)
            value(c,AppReview.LABEL[i]+" · "+result.counts[i]+" 份",Fmt.size(result.sizes[i]),INK);
        if(!result.large.isEmpty())a.place(c,a.link("查看较大的文件",()->a.go(APP_FILES)),8);
        a.place(c,a.link("重新检查",this::scan),1);
        a.place(c,a.note("只比对不小于 64 KB 的文件。微信等应用内部的重复消息不能据此统计。"),3);
    }
    void matches(){a.selected.clear();a.go(APP_MATCHES);}
    void scan(){
        if(scanning||a.mutating||launching)return;
        if(a.scanning){a.toast("请等共享文件扫描结束");return;}
        if(!Monitor.files(a)){a.askFiles(false,()->requestFiles=true);return;}
        invalidate();category=-1;
        final AtomicBoolean cancel=new AtomicBoolean();stopped=cancel;scanning=true;
        final String target=pkg;final int token=++scanToken;
        scanMessage="";scanProgress="正在核对系统来源…";a.render(true);
        Monitor.FILES.execute(()->{
            try{
                File root=a.base().getCanonicalFile();
                Review.Progress ticker=new Review.Progress(){
                    long next;
                    public void show(int count,int checks){
                        if(android.os.SystemClock.uptimeMillis()<next)return;
                        next=android.os.SystemClock.uptimeMillis()+300;
                        String message="已检查 "+count+" 项"+(checks>0?" · 已比对 "+checks+" 份内容":"");
                        a.main(()->{if(scanning&&token==scanToken){scanProgress=message;if(progress!=null)progress.setText(message);}});
                    }
                    public boolean stopped(){return cancel.get();}
                };
                Set<String> flagged=MediaSafety.marked(a,root);
                Set<String> owned;boolean unavailable=Build.VERSION.SDK_INT<29;
                try{owned=AppSources.owned(a,root,target,ticker);}
                catch(InterruptedIOException e){throw e;}
                catch(IOException missing){unavailable=true;owned=Collections.emptySet();}
                AppReview.Result data=AppReview.scan(root,target,owned,flagged,Monitor.exclusions(a),ticker);
                data.ownerUnavailable=unavailable;
                if(!unavailable&&!data.limited){
                    LivePolicy policy=new LivePolicy(a,target);
                    long now=System.currentTimeMillis();
                    for(AppReview.Pair p:data.pairs){
                        if(cancel.get())throw new InterruptedIOException();
                        try{
                            Review.Item item=p.candidate(root,now);
                            if(item==null)continue;
                            policy.verify(item.file,item.keep,null,true,false);
                            p.manual=item;
                        }catch(IOException|RuntimeException changed){/* read-only */}
                    }
                }
                if(cancel.get()||!Monitor.files(a))throw new InterruptedIOException();
                a.main(()->{
                    if(token!=scanToken)return;
                    scanning=false;
                    if(!a.hasFiles||cancel.get()){scanMessage="检查已停止，未改动文件。";a.render(true);return;}
                    result=data;
                    for(AppReview.Pair pair:data.pairs)if(pair.manual!=null)review.put(pair.manual,pair);
                    if(a.page==APP_SPACE){
                        a.render(false);
                        a.scroll.post(()->{if(a.page==APP_SPACE&&result==data)a.scroll.smoothScrollTo(0,Math.max(0,a.body.getHeight()-a.scroll.getHeight()));});
                    }
                });
            }catch(Exception failure){
                a.main(()->{
                    if(token!=scanToken)return;scanning=false;
                    scanMessage=cancel.get()?"检查已停止，未改动文件。":"无法完整核对文件或收藏状态，请检查共享文件权限。";
                    if(a.page==APP_SPACE)a.render(true);
                });
            }
        });
    }
    Map<Review.Item,AppReview.Pair> pairs(){return new LinkedHashMap<>(review);}
    void files(){
        a.title("较大的公开文件",true,null,null,null);
        if(result==null){a.hint("请重新检查共享文件。");return;}
        a.hint("只读显示本次检查中较大的 20 份文件，不能据此判断聊天内容是否可删。");
        for(AppReview.Record r:result.large){
            LinearLayout c=a.card(10,15);
            a.add(c,a.txt(Fmt.clean(r.file.getName()),15,INK,true),MATCH,WRAP);
            a.place(c,a.note(a.path(r.file)),6);
            value(c,(r.owned?"系统标注":"目录推测")+" · "+date(r.modified),Fmt.size(r.size),JADE);
        }
    }
    String date(long t){return t<=0?"日期未知":Fmt.date(t,"yyyy/MM/dd");}
    void copies(){
        a.title("重复文件核对",true,null,null,null);
        if(a.quickBusy){a.batchProgress();return;}
        if(result==null){a.hint("文件已变化，请返回重新检查。");return;}
        LinearLayout head=a.card(0,16);
        a.add(head,a.txt(result.duplicates+" 份内容相同 · "+Fmt.size(result.duplicateBytes),17,INK,true),MATCH,WRAP);
        a.place(head,a.note("按完整内容比对。应用来源文件和相册只读。重复内容可能被其他应用引用，不代表可删。"),7);
        if(review.isEmpty())a.place(head,a.note("没有符合条件的外部下载副本。来源不明、收藏、近期文件及普通附件保持只读。"),7);
        else{
            a.place(head,a.note("仅允许手选下载目录中来源明确、超过 7 天的额外编号副本。默认不选。"),6);
            a.gap(head,10);
            a.choices(head,new String[]{"全部对照","可手选 "+review.size()+" 份"},category==1?1:0,i->{category=i;a.limit=24;a.render(false);});
        }
        List<AppReview.Pair> pairs=new ArrayList<>();
        for(AppReview.Pair p:result.pairs)if(category!=1||review.isEmpty()||p.manual!=null)pairs.add(p);
        if(result.duplicates>result.pairs.size())a.hint("仅展示前 "+result.pairs.size()+" 份对照。");
        for(int i=0;i<Math.min(pairs.size(),a.limit);i++){
            AppReview.Pair p=pairs.get(i);LinearLayout c=a.card(11,15);
            LinearLayout row=a.row();a.flex(row,a.txt(Fmt.size(p.size)+"  ·  内容相同",15,INK,true));
            a.add(row,a.txt(p.manual!=null?"可手选":"仅查看",13,p.manual!=null?JADE:MID,true),WRAP,WRAP);a.add(c,row,MATCH,WRAP);
            a.place(c,a.txt("保留  ·  "+(p.sourceOwned?"系统标注":"目录推测")+"  ·  "+date(p.sourceDate),13,JADE,true),12);a.place(c,a.note(a.path(p.source)),3);
            a.place(c,a.txt((p.manual!=null?"额外下载":p.alsoSource?"同一应用来源":"对照文件")+"  ·  "+date(p.copyDate),13,MID,true),10);
            a.place(c,a.note(a.path(p.copy)),3);
            if(p.manual!=null){
                CheckBox box=new CheckBox(a);box.setText("仅移动这份额外下载");box.setTextColor(INK);box.setMinHeight(a.dp(48));
                box.setChecked(a.selected.contains(p.manual));
                box.setOnCheckedChangeListener((v,on)->{if(on)a.selected.add(p.manual);else a.selected.remove(p.manual);footer();});
                a.place(c,box,8);
            }
        }
        if(a.limit<pairs.size())a.place(a.body,a.link("再看 24 项",()->{a.limit+=24;a.render(true);}),10);
        if(!review.isEmpty())footer();
    }
    private boolean installed(){
        try{return (a.getPackageManager().getApplicationInfo(pkg,0).flags&ApplicationInfo.FLAG_INSTALLED)!=0;}
        catch(PackageManager.NameNotFoundException|RuntimeException missing){return false;}
    }
    private void footer(){
        a.foot.removeAllViews();a.pad(a.foot,16,11);a.foot.setBackgroundColor(WHITE);
        TextView button=a.primary(a.selected.isEmpty()?"请先核对并勾选下载副本":"移入回收站 · "+a.selected.size()+" 份 "+Fmt.size(a.selectedBytes()),()->{
            List<Review.Item> chosen=new ArrayList<>(a.selected);
            a.confirm("仅移动所选下载副本？","只暂存选中的 "+chosen.size()+" 份额外下载，应用目录和保留件不变。移动可能影响引用原路径的软件。核对后再单独释放空间。","移入回收站",()->a.stage(chosen,false));
        });
        button.setEnabled(!a.selected.isEmpty());button.setAlpha(button.isEnabled()?1f:.5f);a.add(a.foot,button,MATCH,WRAP);
    }
}
