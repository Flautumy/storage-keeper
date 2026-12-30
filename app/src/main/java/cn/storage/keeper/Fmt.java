package cn.storage.keeper;

import java.text.*;
import java.util.*;

final class Fmt {
    static String size(long n){
        if(n<0)return "−"+size(-n);
        double x=n;int i=0;
        while(x>=1000 && i<4){x/=1000;i++;}
        return String.format(Locale.ROOT,i==0||x>=100?"%.0f %s":x>=10?"%.1f %s":"%.2f %s",x,new String[]{"B","KB","MB","GB","TB"}[i]);
    }
    static String change(long n){return n>0?"+"+size(n):n==0?"无变化":size(n);}
    static String date(long time,String pattern){return new SimpleDateFormat(pattern,Locale.CHINA).format(new Date(time));}
    static String when(long time){
        if(time<=0)return "尚未记录";
        if(date(time,"yyyyMMdd").equals(date(System.currentTimeMillis(),"yyyyMMdd")))return "今天 "+date(time,"HH:mm");
        return date(time,"MM/dd HH:mm");
    }
    static String clean(String label){
        return label.replaceAll("[\\p{Cc}\\p{Cf}]"," ");
    }
}
