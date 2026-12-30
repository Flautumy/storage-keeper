package cn.storage.keeper;

import android.Manifest;
import android.app.*;
import android.app.job.*;
import android.app.usage.*;
import android.content.*;
import android.content.pm.*;
import android.os.*;
import android.os.storage.StorageManager;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

final class Monitor {
    static final ExecutorService IO=Executors.newSingleThreadExecutor();
    static final ExecutorService FILES=Executors.newSingleThreadExecutor();
    static final int PERIODIC=6401, AFTER_REMOVE=6402;
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("options",Context.MODE_PRIVATE);}
    static Set<String> exclusions(Context c){return new HashSet<>(prefs(c).getStringSet("exclude",Collections.emptySet()));}
    static boolean usage(Context c){
        AppOpsManager ops=c.getSystemService(AppOpsManager.class);
        try{
            return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,android.os.Process.myUid(),c.getPackageName())==AppOpsManager.MODE_ALLOWED;
        }catch(RuntimeException e){return false;}
    }
    static boolean files(Context c){
        if(Build.VERSION.SDK_INT>=30)return Environment.isExternalStorageManager();
        return c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)==PackageManager.PERMISSION_GRANTED;
    }
    static File root(){return Environment.getExternalStorageDirectory();}
    static long avail(){return new StatFs(Environment.getDataDirectory().getPath()).getAvailableBytes();}
    static long total(Context c){
        try{return c.getSystemService(StorageStatsManager.class).getTotalBytes(StorageManager.UUID_DEFAULT);}
        catch(Exception e){return new StatFs(Environment.getDataDirectory().getPath()).getTotalBytes();}
    }
    static boolean low(long free,long total){return free>0 && total>0 && free<=Math.max(1000*Review.MB,total/20);}
    static List<ApplicationInfo> visible(Context c,boolean archived){
        PackageManager pm=c.getPackageManager();
        if(archived && Build.VERSION.SDK_INT>=35)return pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(PackageManager.MATCH_ARCHIVED_PACKAGES));
        return pm.getInstalledApplications(0);
    }
    static Set<String> protectedNames(Context c)throws IOException{
        Set<String> apps=new HashSet<>();
        try{
            for(ApplicationInfo a:visible(c,true))apps.add(a.packageName);
            for(ApplicationInfo a:c.getPackageManager().getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES))apps.add(a.packageName);
        }catch(RuntimeException e){throw new IOException("无法核对应用状态",e);}
        if(!apps.contains("android") || !apps.contains(c.getPackageName()))throw new IOException("系统未提供完整应用信息");
        return apps;
    }
    static History.Snapshot sample(Context c)throws IOException{
        if(!usage(c))throw new IOException("需要允许查看使用情况");
        History.Snapshot s=new History.Snapshot();
        PackageManager pm=c.getPackageManager();
        StorageStatsManager mgr=c.getSystemService(StorageStatsManager.class);
        Map<String,List<ApplicationInfo>> groups=new TreeMap<>();
        for(ApplicationInfo a:visible(c,false)){
            if((a.flags&ApplicationInfo.FLAG_INSTALLED)==0)continue;
            String id=a.uid+"@"+a.storageUuid;
            groups.computeIfAbsent(id,k->new ArrayList<>()).add(a);
        }
        s.time=System.currentTimeMillis();s.available=avail();
        for(List<ApplicationInfo> group:groups.values()){
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            group.sort((a,b)->a.packageName.compareTo(b.packageName));
            ApplicationInfo info=group.get(0);
            try{
                UUID volume=info.storageUuid==null?StorageManager.UUID_DEFAULT:info.storageUuid;
                StorageStats st=mgr.queryStatsForUid(volume,info.uid);
                History.App a=new History.App();
                a.pkg=info.packageName;
                a.key=a.pkg+"|"+info.uid+"|"+pm.getPackageInfo(a.pkg,0).firstInstallTime;
                a.group=group.size();a.system=(info.flags&ApplicationInfo.FLAG_SYSTEM)!=0;
                a.label=a.pkg;
                try{a.label=info.loadLabel(pm).toString().replaceAll("[\\p{Cc}\\p{Cf}]"," ").trim();}catch(RuntimeException ignored){}
                if(a.label.isEmpty())a.label=a.pkg;
                if(a.label.length()>90)a.label=a.label.substring(0,90);
                if(a.group>1)a.label=info.uid==1000?"安卓系统组件":a.label+" 等 "+a.group+" 个应用";
                a.code=Math.max(0,st.getAppBytes());
                // getDataBytes already includes getCacheBytes.
                a.data=Math.max(0,st.getDataBytes());a.cache=Math.max(0,Math.min(a.data,st.getCacheBytes()));
                a.time=s.time;s.apps.add(a);
            }catch(IOException|RuntimeException|PackageManager.NameNotFoundException problem){s.missed+=group.size();}
        }
        if(s.apps.isEmpty() || !usage(c))throw new IOException("暂时无法读取应用占用，请确认权限");
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
        History db=History.get(c);db.store(s);return db.latest();
    }
    static int interval(Context c){return prefs(c).getInt("minutes",60);}
    static boolean scheduled(Context c){return c.getSystemService(JobScheduler.class).getPendingJob(PERIODIC)!=null;}
    static boolean schedule(Context c){
        int mins=interval(c);
        JobScheduler scheduler=c.getSystemService(JobScheduler.class);
        try{
            if(mins<=0 || !usage(c)){scheduler.cancel(PERIODIC);return false;}
            JobInfo existing=scheduler.getPendingJob(PERIODIC);
            if(existing!=null && existing.getIntervalMillis()==mins*60000L)return true;
            JobInfo job=new JobInfo.Builder(PERIODIC,new ComponentName(c,MonitorJob.class))
                .setPeriodic(mins*60000L).setPersisted(true).build();
            return scheduler.schedule(job)==JobScheduler.RESULT_SUCCESS;
        }catch(RuntimeException e){return false;}
    }
    static void afterRemoval(Context c){
        if(interval(c)==0)return;
        JobScheduler scheduler=c.getSystemService(JobScheduler.class);
        JobInfo job=new JobInfo.Builder(AFTER_REMOVE,new ComponentName(c,MonitorJob.class))
            .setMinimumLatency(2000).setOverrideDeadline(60_000).build();
        scheduler.schedule(job);
    }
    static void inspectRemovals(Context c)throws IOException{
        if(!files(c)||interval(c)==0)return;
        long now=System.currentTimeMillis(),previous=prefs(c).getLong("inspected",0);
        Map<String,Long> gone=History.get(c).removed();
        Set<String> installed=protectedNames(c);
        int count=0;
        for(Map.Entry<String,Long> item:gone.entrySet()){
            if(item.getValue()<=previous)continue;
            Review.Report r=new Review(root(),installed,gone,now,null).protect(exclusions(c)).checkRemoved(item.getKey());
            count+=r.size();
        }
        if(interval(c)==0 || Thread.currentThread().isInterrupted())return;
        SharedPreferences.Editor editor=prefs(c).edit().putLong("inspected",now);
        if(count!=0){
            editor.putBoolean("hint",true);
            alert(c,"residual","有卸载残留待核对","在共享目录发现 "+count+" 个旧临时文件，点按查看。");
        }
        editor.apply();
    }
    static void checkAlerts(Context c,History.Snapshot s){
        long threshold=prefs(c).getInt("threshold",500)*Review.MB;
        History.App top=null;
        for(History.App a:s.apps)if(a.change()>=threshold && (top==null||a.change()>top.change()))top=a;
        if(top!=null)alert(c,"growth","应用占用增长较快",top.label+" 自 "+Fmt.when(top.baseTime)+" 增加了 "+Fmt.size(top.change())+"。");
        else if(low(s.available,total(c)))alert(c,"low","手机空间偏低","当前可用 "+Fmt.size(s.available)+"，查看占用较大的应用和文件。");
    }
    static void alert(Context c,String key,String title,String message){
        if(!prefs(c).getBoolean("alert",false))return;
        long t=System.currentTimeMillis();
        if(t-prefs(c).getLong("notice."+key,0)<Review.DAY)return;
        try{
            NotificationManager nm=c.getSystemService(NotificationManager.class);
            if(!nm.areNotificationsEnabled())return;
            nm.createNotificationChannel(new NotificationChannel("space","存储提醒",NotificationManager.IMPORTANCE_DEFAULT));
            Intent open=new Intent(c,MainActivity.class).putExtra("show",key).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi=PendingIntent.getActivity(c,key.hashCode(),open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n=new Notification.Builder(c,"space").setContentTitle(title).setContentText(message)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setSmallIcon(R.drawable.notify).setAutoCancel(true).setContentIntent(pi).build();
            nm.notify(key.hashCode(),n);prefs(c).edit().putLong("notice."+key,t).apply();
        }catch(RuntimeException ignored){}
    }
}
