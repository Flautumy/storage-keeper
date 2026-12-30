package cn.storage.keeper;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import java.util.List;
import java.util.Locale;

final class Art {
    static final int INK=0xff172d30, MID=0xff586c72, DIM=0xff62777c, BG=0xfff4f6f7, WHITE=0xffffffff,
            JADE=0xff087869, LIGHT=0xffdcf5ee, LINE=0xffe8eeef, BLUE=0xff3568c4, COPPER=0xffa55622,
            VIOLET=0xff7351bc, RED=0xffb64234;
    static final int[] HUES={COPPER,BLUE,VIOLET,JADE};
    static final int[] PALES={0xffffeee0,0xffe8efff,0xfff0eafd,LIGHT};
    static final String[] SYMBOLS={"box","copies","apk","file"};
    static class Icon extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final String name;
        final int color;
        Icon(Context c,String name,int color){super(c);this.name=name;this.color=color;}
        void line(Canvas c,float... pts){
            Path path=new Path();path.moveTo(pts[0],pts[1]);
            for(int i=2;i<pts.length;i+=2)path.lineTo(pts[i],pts[i+1]);c.drawPath(path,p);
        }
        void box(Canvas c,float l,float t,float r,float b,float radius){c.drawRoundRect(l,t,r,b,radius,radius,p);}
        void star(Canvas c,float x,float y,float r){
            Path path=new Path();path.moveTo(x,y-r);path.quadTo(x,y,x+r,y);path.quadTo(x,y,x,y+r);
            path.quadTo(x,y,x-r,y);path.quadTo(x,y,x,y-r);c.drawPath(path,p);
        }
        @Override protected void onDraw(Canvas c){
            float unit=Math.min(getWidth(),getHeight())/24f;
            c.translate((getWidth()-24*unit)/2,(getHeight()-24*unit)/2);c.scale(unit,unit);
            p.setColor(color);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.85f);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
            switch(name){
                case "home": c.drawArc(2.5f,4,20.5f,22,0,270,false,p);line(c,11.5f,4,11.5f,13,20.5f,13);c.drawArc(7,2,22,17,-90,90,false,p);line(c,14.5f,2,14.5f,9.5f,22,9.5f);break;
                case "apps":for(int a=0;a<=1;a++)for(int b=0;b<=1;b++)box(c,3+10.5f*a,3+10.5f*b,10.5f+10.5f*a,10.5f+10.5f*b,2);break;
                case "clean":star(c,10,13,8);star(c,18,5,3);line(c,18,17,18,21);line(c,16,19,20,19);break;
                case "settings":c.drawCircle(12,12,3.2f,p);
                    Path gear=new Path();
                    for(int j=0;j<32;j++){
                        double a=j*Math.PI/16f;float r=(j%4==1||j%4==2)?10:8;
                        float x=12+r*(float)Math.cos(a),y=12+r*(float)Math.sin(a);
                        if(j==0)gear.moveTo(x,y);else gear.lineTo(x,y);
                    }gear.close();c.drawPath(gear,p);break;
                case "next":line(c,9,5,16,12,9,19);break;
                case "back":line(c,11,4,3,12,11,20);line(c,3,12,21,12);break;
                case "arrow":line(c,4,12,20,12);line(c,14,6,20,12,14,18);break;
                case "refresh":c.drawArc(3.5f,3.5f,20.5f,20.5f,-46,282,false,p);line(c,20,3,20,8,15,8);break;
                case "box":line(c,3,7,12,2,21,7,21,17,12,22,3,17,3,7,12,12,21,7);line(c,12,12,12,22);line(c,7.5f,4.5f,16.5f,9.5f);break;
                case "copies":box(c,8,8,21,21,3);line(c,5,16,3,16,3,5,5,3,16,3,16,5);break;
                case "file":line(c,14,2.5f,5,2.5f,5,21.5f,19,21.5f,19,8,14,2.5f,14,8,19,8);line(c,9,13,15,13);line(c,9,17,13,17);break;
                case "apk":line(c,12,3,12,15);line(c,7,10,12,15,17,10);line(c,3,15,3,20,21,20,21,15);break;
                case "trend":line(c,3,18,10,11,14,15,21,6);line(c,14,6,21,6,21,13);break;
                case "bin":line(c,3,6,21,6);line(c,9,5,9,3,15,3,15,5);line(c,5,6,6,21,18,21,19,6);line(c,10,10,10,17);line(c,14,10,14,17);break;
                case "clock":c.drawCircle(12,12,9,p);line(c,12,7,12,12,16,14);break;
                case "scan":line(c,3,8,3,4,4,3,8,3);line(c,16,3,20,3,21,4,21,8);line(c,3,16,3,20,4,21,8,21);line(c,21,16,21,20,20,21,16,21);line(c,3,12,21,12);break;
                case "shield":line(c,12,2,20,5,20,13,18,17,12,22,6,17,4,13,4,5,12,2);line(c,8.5f,12,11,14.5f,15.5f,9);break;
                case "check":line(c,5,12,10,17,20,6);break;
                case "search":c.drawCircle(10.5f,10.5f,7,p);line(c,16,16,21,21);break;
                case "close":line(c,6,6,18,18);line(c,18,6,6,18);break;
                case "cache":c.drawOval(3,3,21,10,p);line(c,3,6,3,17);line(c,21,6,21,17);c.drawArc(3,13,21,21,0,180,false,p);c.drawArc(3,8,21,16,0,180,false,p);break;
                case "bell":line(c,3,17,5,14,6,7,9,4,12,3,15,4,18,7,19,14,21,17,3,17);c.drawArc(10,18,14,22,0,180,false,p);break;
                case "pause":line(c,8,5,8,19);line(c,16,5,16,19);break;
                default:c.drawCircle(12,12,9,p);line(c,12,11,12,16);line(c,12,7,12,7.5f);
            }
        }
    }
    static class Meter extends View {
        final double used;
        final boolean low;
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Meter(Context c,long available,long total){
            super(c);used=Math.max(0,Math.min(1,1-available/(double)Math.max(1,total)));low=Monitor.low(available,total);
            setContentDescription("已用 "+String.format(Locale.ROOT,"%.1f%%",used*100));
        }
        @Override protected void onDraw(Canvas c){
            float w=getWidth(),h=getHeight(),d=getResources().getDisplayMetrics().density;
            float cx=w*.765f,cy=h*.50f,r=Math.min(w*.157f,Math.min(71*d,h*.35f));
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0,0,w,h,new int[]{0xff123d42,0xff105550,0xff177467},null,Shader.TileMode.CLAMP));
            c.drawRoundRect(0,0,w,h,25*d,25*d,p);p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            for(int i=0;i<10;i++){
                float z=r+(21+i*8)*d;
                p.setStrokeWidth(.75f*d);p.setColor(0x1473e5c1);
                c.drawArc(cx-z,cy-z,cx+z,cy+z,129,108,false,p);
            }
            p.setStrokeWidth(r*.166f);p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(0x35ffffff);c.drawCircle(cx,cy,r,p);
            float start=134f;
            int[] colors=low?new int[]{0xff77d3b1,0xffabf3c7,0xffffc686}:new int[]{0xff5cc6b5,0xff82f2c6,0xffd5fa9e};
            SweepGradient grad=new SweepGradient(cx,cy,new int[]{colors[0],colors[1],colors[2],colors[0]},new float[]{0f,.55f,.955f,1f});
            Matrix rot=new Matrix();rot.setRotate(start-6f,cx,cy);grad.setLocalMatrix(rot);
            p.setColor(WHITE);p.setShader(grad);if(used>0)c.drawArc(cx-r,cy-r,cx+r,cy+r,start,(float)(used*360),false,p);
            p.setShader(null);p.setStyle(Paint.Style.FILL);p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));p.setTextSize(r*.47f);p.setColor(WHITE);
            c.drawText(String.format(Locale.ROOT,"%.1f%%",used*100),cx,cy,p);
            p.setTextSize(r*.225f);p.setColor(0xffd2eee4);c.drawText("已使用",cx,cy+r*.39f,p);
        }
    }
    static class Chart extends View {
        final List<History.Point> points;
        Chart(Context c,List<History.Point> points){super(c);this.points=points;}
        protected void onDraw(Canvas c){
            int n=points.size();if(n<2)return;
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            float d=getResources().getDisplayMetrics().density,w=getWidth()-12*d,h=getHeight()-20*d;
            long min=Long.MAX_VALUE,max=0,t=points.get(0).t,span=Math.max(1,points.get(n-1).t-t);
            for(History.Point z:points){min=Math.min(min,z.total);max=Math.max(max,z.total);}
            long pad=Math.max(1000000,(max-min)/6);min=Math.max(0,min-pad);max+=pad;
            c.translate(6*d,10*d);
            p.setColor(LINE);p.setStrokeWidth(d);
            for(int j=0;j<=3;j++)c.drawLine(0,h*j/3,w,h*j/3,p);
            Path stroke=new Path();float x=0,y=0;
            for(int i=0;i<n;i++){
                History.Point z=points.get(i);
                x=(z.t-t)*w/span;y=(max-z.total)*h/(max-min);
                if(i==0)stroke.moveTo(x,y);else stroke.lineTo(x,y);
            }
            Path fill=new Path(stroke);fill.lineTo(w,h);fill.lineTo(0,h);fill.close();
            p.setStyle(Paint.Style.FILL);p.setShader(new LinearGradient(0,0,0,h,0x6035c6a2,0x0435c6a2,Shader.TileMode.CLAMP));
            c.drawPath(fill,p);p.setShader(null);p.setStyle(Paint.Style.STROKE);p.setStrokeJoin(Paint.Join.ROUND);p.setStrokeWidth(d*2.5f);
            p.setColor(JADE);c.drawPath(stroke,p);p.setStyle(Paint.Style.FILL);c.drawCircle(x,y,4*d,p);
        }
    }
}
