package cn.storage.keeper;

import android.app.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.text.*;
import android.util.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.*;
import static cn.storage.keeper.Art.*;

abstract class Ui extends Activity {
    static final int MATCH=-1,WRAP=-2;
    LinearLayout outer,top,body,foot,nav;
    ScrollView scroll;
    boolean wide;
    final LruCache<String,Bitmap> logos=new LruCache<>(75);
    int dp(float a){return (int)(a*getResources().getDisplayMetrics().density+.5f);}
    int space(){return wide?24:18;}
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        wide=getResources().getConfiguration().screenWidthDp>=480;
        outer=col();outer.setBackgroundColor(BG);
        if(Build.VERSION.SDK_INT>=30){
            getWindow().setDecorFitsSystemWindows(false);
            outer.setOnApplyWindowInsetsListener((v,in)->{
                Insets bar=in.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
                int pad=wide?Math.max(0,(v.getWidth()-dp(650))/2):0;
                v.setPadding(bar.left+pad,bar.top,bar.right+pad,bar.bottom);return in;
            });
        }
        top=row();body=col();foot=col();nav=row();nav.setBackgroundColor(WHITE);
        scroll=new ScrollView(this);scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroll.addView(body,new FrameLayout.LayoutParams(MATCH,WRAP));
        outer.addView(top,dim(MATCH,WRAP));outer.addView(scroll,new LinearLayout.LayoutParams(MATCH,0,1));
        outer.addView(foot,dim(MATCH,WRAP));outer.addView(nav,dim(MATCH,WRAP));
        setContentView(outer);
    }
    LinearLayout col(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    LinearLayout.LayoutParams dim(int w,int h){return new LinearLayout.LayoutParams(w<0?w:dp(w),h<0?h:dp(h));}
    void add(LinearLayout l,View v,int w,int h){l.addView(v,dim(w,h));}
    void flex(LinearLayout l,View v){l.addView(v,new LinearLayout.LayoutParams(0,WRAP,1));}
    void place(LinearLayout l,View v,int gap){
        LinearLayout.LayoutParams lp=dim(MATCH,WRAP);lp.topMargin=dp(gap);l.addView(v,lp);
    }
    void gap(LinearLayout l,int n){if(l.getOrientation()==LinearLayout.VERTICAL)add(l,new Space(this),MATCH,n);else add(l,new Space(this),n,1);}
    void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    GradientDrawable shape(int color,int radius){
        GradientDrawable bg=new GradientDrawable();bg.setColor(color);bg.setCornerRadius(dp(radius));return bg;
    }
    void touch(View v,int bg,int radius,Runnable action){
        RippleDrawable rd=new RippleDrawable(ColorStateList.valueOf(0x1a127c70),shape(bg,radius),shape(WHITE,radius));
        v.setBackground(rd);v.setFocusable(true);v.setOnClickListener(x->action.run());
    }
    TextView txt(String s,float size,int color,boolean accent){
        TextView t=new TextView(this);
        t.setText(s);t.setTextColor(color);t.setTextSize(TypedValue.COMPLEX_UNIT_SP,size);
        t.setTypeface(Typeface.create(accent?"sans-serif-medium":"sans-serif",Typeface.NORMAL));
        t.setIncludeFontPadding(false);t.setLineSpacing(dp(2),1);
        if(accent && size>=15)t.getPaint().setFakeBoldText(true);
        return t;
    }
    TextView one(String s,float size,int color,boolean accent){
        TextView t=txt(s,size,color,accent);t.setSingleLine();t.setEllipsize(TextUtils.TruncateAt.END);return t;
    }
    LinearLayout card(int gap,int padding){
        LinearLayout c=col();c.setBackground(shape(WHITE,20));pad(c,padding,padding);place(body,c,gap);return c;
    }
    TextView note(String s){
        TextView n=txt(s,13,MID,false);n.setLineSpacing(dp(4),1);return n;
    }
    void hint(String s){TextView n=note(s);pad(n,3,0);place(body,n,12);}
    void line(LinearLayout l){View v=new View(this);v.setBackgroundColor(LINE);l.addView(v,new LinearLayout.LayoutParams(MATCH,Math.max(1,dp(.6f))));}
    Art.Icon icon(String name,int color){return new Art.Icon(this,name,color);}
    FrameLayout badge(String name,int color,int bg,int side,int graphic){
        FrameLayout f=new FrameLayout(this);f.setBackground(shape(bg,Math.min(side/2,15)));
        f.addView(icon(name,color),new FrameLayout.LayoutParams(dp(graphic),dp(graphic),Gravity.CENTER));
        return f;
    }
    FrameLayout iconButton(String name,String desc,Runnable action){
        FrameLayout b=badge(name,INK,0,46,23);
        touch(b,0,24,action);b.setContentDescription(desc);return b;
    }
    TextView btn(String s,int bg,int fg,Runnable action){
        TextView b=txt(s,15,fg,true);pad(b,14,11);b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(49));touch(b,bg,15,action);return b;
    }
    TextView primary(String s,Runnable action){return btn(s,JADE,WHITE,action);}
    TextView link(String s,Runnable action){
        TextView t=txt(s,14,JADE,true);t.setGravity(Gravity.CENTER);pad(t,7,0);t.setMinHeight(dp(44));touch(t,0,14,action);return t;
    }
    void section(String label,String more,Runnable action){
        LinearLayout r=row();r.setMinimumHeight(dp(38));flex(r,txt(label,18,INK,true));
        if(action!=null)add(r,link(more,action),WRAP,WRAP);place(body,r,15);gap(body,7);
    }
    void title(String label,boolean back,String icon,String desc,Runnable action){
        top.setMinimumHeight(dp(66));top.setPadding(dp(back?5:space()),dp(4),dp(8),dp(4));
        if(back)add(top,iconButton("back","返回",this::back),46,46);
        else if(label.equals("存储优化")){
            ImageView im=new ImageView(this);im.setImageResource(R.mipmap.ic_launcher);
            add(top,im,36,36);gap(top,8);
        }
        flex(top,one(label,back?21:24,INK,true));
        if(action!=null)add(top,iconButton(icon,desc,action),48,48);
    }
    LinearLayout words(String title,String subtitle){
        LinearLayout w=col();add(w,txt(title,16,INK,true),MATCH,WRAP);
        if(subtitle!=null && !subtitle.isEmpty())place(w,note(subtitle),4);return w;
    }
    void option(LinearLayout l,String name,String title,String sub,Runnable r){
        if(l.getChildCount()>0)line(l);
        LinearLayout row=row();row.setMinimumHeight(dp(62));pad(row,15,13);
        if(name!=null){add(row,icon(name,JADE),22,22);gap(row,12);}
        flex(row,words(title,sub));
        if(r!=null){gap(row,9);add(row,icon("next",DIM),16,16);touch(row,0,16,r);}
        add(l,row,MATCH,WRAP);
    }
    void empty(String name,String title,String sub,String label,Runnable action){
        LinearLayout c=card(10,22);c.setGravity(Gravity.CENTER_HORIZONTAL);
        add(c,badge(name,JADE,LIGHT,52,26),52,52);gap(c,14);
        TextView t=txt(title,17,INK,true);t.setGravity(Gravity.CENTER);add(c,t,MATCH,WRAP);
        TextView n=note(sub);n.setGravity(Gravity.CENTER);place(c,n,8);
        if(action!=null)place(c,primary(label,action),18);
    }
    void choices(LinearLayout l,String[] labels,int current,java.util.function.IntConsumer change){
        LinearLayout bar=row();bar.setBackground(shape(0xffe7edef,14));pad(bar,4,4);
        for(int i=0;i<labels.length;i++){
            final int idx=i;boolean on=current==i;
            TextView t=txt(labels[i],14,on?JADE:MID,on);t.setGravity(Gravity.CENTER);t.setMinHeight(dp(40));pad(t,2,6);
            touch(t,on?WHITE:0,11,()->change.accept(idx));t.setSelected(on);flex(bar,t);
        }
        add(l,bar,MATCH,WRAP);
    }
    void bottom(int selected){
        String[] labels={"概览","应用","清理"},icons={"home","apps","clean"};
        for(int i=0;i<3;i++){
            boolean active=i==selected;final int pos=i;
            LinearLayout b=col();b.setGravity(Gravity.CENTER);pad(b,0,7);
            int col=active?JADE:DIM;
            add(b,badge(icons[i],col,active?LIGHT:0,34,23),58,33);
            gap(b,2);add(b,txt(labels[i],12,col,active),WRAP,WRAP);
            touch(b,0,16,()->tab(pos));b.setSelected(active);flex(nav,b);
        }
    }
    ImageView logo(String pkg){
        ImageView v=new ImageView(this);
        Bitmap bitmap=logos.get(pkg);
        if(bitmap!=null){v.setImageBitmap(bitmap);return v;}
        v.setImageResource(R.drawable.notify);v.setBackground(shape(0xffe7eeed,12));
        v.post(()->{
            if(!v.isAttachedToWindow())return;
            try{
                Drawable d=getPackageManager().getApplicationIcon(pkg);
                Bitmap b=Bitmap.createBitmap(dp(44),dp(44),Bitmap.Config.ARGB_8888);Canvas canvas=new Canvas(b);
                d.setBounds(0,0,b.getWidth(),b.getHeight());d.draw(canvas);logos.put(pkg,b);
                v.setBackground(null);v.setImageBitmap(b);
            }catch(Exception ignored){}
        });return v;
    }
    void confirm(String title,String message,String yes,Runnable ok){
        if(isDestroyed()||isFinishing())return;
        new AlertDialog.Builder(this).setTitle(title).setMessage(message).setNegativeButton("取消",null)
            .setPositiveButton(yes,(d,i)->ok.run()).show();
    }
    void toast(String message){Toast.makeText(this,message,Toast.LENGTH_SHORT).show();}
    void closeKeyboard(){getSystemService(InputMethodManager.class).hideSoftInputFromWindow(outer.getWindowToken(),0);}
    abstract void tab(int pos);
    abstract void back();
}
