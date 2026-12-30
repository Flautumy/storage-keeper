package cn.storage.keeper;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import java.util.*;

final class History extends SQLiteOpenHelper {
    private static History singleton;
    static synchronized History get(Context c){
        if(singleton==null)singleton=new History(c.getApplicationContext());
        return singleton;
    }
    private History(Context c){super(c,"history.db",null,1);setWriteAheadLoggingEnabled(true);}
    @Override public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE sample (t INTEGER NOT NULL,k TEXT NOT NULL,p TEXT,label TEXT,code INTEGER,data INTEGER,cache INTEGER,sys INTEGER,n INTEGER,PRIMARY KEY(t,k))");
        db.execSQL("CREATE INDEX by_app ON sample(k,t)");
        db.execSQL("CREATE TABLE round (t INTEGER PRIMARY KEY,missing INTEGER,avail INTEGER)");
        db.execSQL("CREATE TABLE removed (p TEXT PRIMARY KEY,t INTEGER)");
    }
    @Override public void onUpgrade(SQLiteDatabase db,int oldV,int newV){throw new IllegalStateException("Unsupported schema");}
    static class App {
        String key,pkg,label;
        int group;
        long time,code,data,cache,base,baseTime,baseCache,baseCode;
        boolean system;
        long total(){return code+data;}
        long change(){return baseTime==0?0:total()-base;}
        long user(){return Math.max(0,data-cache);}
        String source(){
            if(baseTime==0||change()<=0)return "";
            long body=code-baseCode,temp=cache-baseCache,files=change()-body-temp;
            if(temp>=body && temp>=files)return "缓存";
            return body>=files?"应用本体":"用户数据";
        }
    }
    static class Snapshot {
        long time,available;
        int missed;
        final List<App> apps=new ArrayList<>();
        long cache(){long n=0;for(App a:apps)n+=a.cache;return n;}
        App find(String key){for(App a:apps)if(a.key.equals(key))return a;return null;}
    }
    static class Point {
        final long t,total,cache;
        Point(long t,long total,long cache){this.t=t;this.total=total;this.cache=cache;}
    }
    synchronized void remember(String pkg,long time){
        SQLiteDatabase db=getWritableDatabase();
        db.execSQL("INSERT OR REPLACE INTO removed(p,t) VALUES(?,?)",new Object[]{pkg,time});
        db.execSQL("DELETE FROM removed WHERE t<?",new Object[]{time-90*Review.DAY});
    }
    Map<String,Long> removed(){
        Map<String,Long> names=new HashMap<>();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT p,t FROM removed WHERE t>=?",new String[]{""+(System.currentTimeMillis()-90*Review.DAY)})){
            while(c.moveToNext())names.put(c.getString(0),c.getLong(1));
        }return names;
    }
    synchronized void store(Snapshot s){
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try(SQLiteStatement insert=db.compileStatement("INSERT OR REPLACE INTO sample VALUES(?,?,?,?,?,?,?,?,?)")){
            // A new installation cannot inherit attribution from a prior uninstall.
            Map<String,Long> gone=removed();
            for(App a:s.apps){
                insert.bindLong(1,s.time);insert.bindString(2,a.key);insert.bindString(3,a.pkg);insert.bindString(4,a.label);
                insert.bindLong(5,a.code);insert.bindLong(6,a.data);insert.bindLong(7,a.cache);
                insert.bindLong(8,a.system?1:0);insert.bindLong(9,a.group);
                insert.executeInsert();
                if(gone.containsKey(a.pkg))db.delete("removed","p=? AND t<?",new String[]{a.pkg,""+s.time});
            }
            db.execSQL("INSERT OR REPLACE INTO round VALUES(?,?,?)",new Object[]{s.time,s.missed,s.available});
            // The first sighting of a new installation can be later than the first
            // observation of the device. Preserve it by installation key, not global round.
            long old=s.time-2*Review.DAY,cut=s.time-30*Review.DAY;
            long start=s.time/900000L*900000L;
            db.execSQL("DELETE FROM round WHERE t<? OR t>?",new Object[]{cut,s.time});
            db.execSQL("DELETE FROM sample WHERE t>=? AND t<? AND rowid NOT IN (SELECT MIN(rowid) FROM sample WHERE t>=? AND t<=? GROUP BY k)",new Object[]{start,s.time,start,s.time});
            db.execSQL("DELETE FROM round WHERE t>=? AND t<? AND NOT EXISTS (SELECT 1 FROM sample WHERE sample.t=round.t)",new Object[]{start,s.time});
            db.execSQL("DELETE FROM round WHERE t<? AND t NOT IN (SELECT MAX(t) FROM round WHERE t<? GROUP BY t/21600000)",new Object[]{old,old});
            db.execSQL("DELETE FROM sample WHERE t NOT IN (SELECT t FROM round)");
            db.execSQL("DELETE FROM removed WHERE t<?",new Object[]{s.time-90*Review.DAY});
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    Snapshot latest(){
        Snapshot s=new Snapshot();SQLiteDatabase db=getReadableDatabase();
        try(Cursor cur=db.rawQuery("SELECT t,missing,avail FROM round ORDER BY t DESC LIMIT 1",null)){
            if(!cur.moveToFirst())return s;
            s.time=cur.getLong(0);s.missed=cur.getInt(1);s.available=cur.getLong(2);
        }
        // Prefer the earliest observation in 24 h. A delayed daily job can still compare
        // with the nearest preceding point, but never reach further back than 36 h.
        String sql="SELECT a.k,a.p,a.label,a.code,a.data,a.cache,a.sys,a.n,b.t,b.code+b.data,b.cache,b.code FROM sample a LEFT JOIN sample b ON b.k=a.k AND b.t=COALESCE((SELECT MIN(h.t) FROM sample h WHERE h.k=a.k AND h.t>=? AND h.t<a.t),(SELECT MAX(h.t) FROM sample h WHERE h.k=a.k AND h.t>=? AND h.t<a.t)) WHERE a.t=? ORDER BY a.code+a.data DESC";
        try(Cursor c=db.rawQuery(sql,new String[]{String.valueOf(s.time-Review.DAY),String.valueOf(s.time-36*3600000L),String.valueOf(s.time)})){
            while(c.moveToNext()){
                App a=new App();a.time=s.time;
                a.key=c.getString(0);a.pkg=c.getString(1);a.label=c.getString(2);a.code=c.getLong(3);
                a.data=c.getLong(4);a.cache=c.getLong(5);a.system=c.getInt(6)!=0;a.group=c.getInt(7);
                if(!c.isNull(8)){a.baseTime=c.getLong(8);a.base=c.getLong(9);a.baseCache=c.getLong(10);a.baseCode=c.getLong(11);}
                s.apps.add(a);
            }
        }return s;
    }
    List<Point> series(String key,int days){
        List<Point> list=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT t,code+data,cache FROM sample WHERE k=? AND t>=? ORDER BY t",new String[]{key,""+(System.currentTimeMillis()-days*Review.DAY)})){
            while(c.moveToNext())list.add(new Point(c.getLong(0),c.getLong(1),c.getLong(2)));
        }return list;
    }
    synchronized void clear(){
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{for(String table:new String[]{"sample","round","removed"})db.delete(table,null,null);db.setTransactionSuccessful();}
        finally{db.endTransaction();}
    }
}
