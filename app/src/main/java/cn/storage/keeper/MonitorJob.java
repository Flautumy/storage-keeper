package cn.storage.keeper;

import android.app.job.*;
import android.os.*;
import java.util.concurrent.*;

public final class MonitorJob extends JobService {
    private final ConcurrentHashMap<Integer,FutureTask<Void>> jobs=new ConcurrentHashMap<>();
    public boolean onStartJob(JobParameters p){
        int id=p.getJobId();
        FutureTask<Void> task=new FutureTask<Void>(()->{
            try{
                if(id==Monitor.AFTER_REMOVE){
                    if(Monitor.usage(this) && Monitor.interval(this)>0)Monitor.sample(this);
                    Monitor.inspectRemovals(this);
                    Monitor.prefs(this).edit().putLong("removalChecked",System.currentTimeMillis()).apply();
                }
                else if(Monitor.usage(this)&&Monitor.interval(this)>0){
                    History.Snapshot s=Monitor.sample(this);
                    if(!Thread.currentThread().isInterrupted() && Monitor.interval(this)>0){
                        Monitor.prefs(this).edit().putLong("lastBackground",System.currentTimeMillis()).apply();
                        Monitor.checkAlerts(this,s);
                    }
                }else Monitor.schedule(this);
            }catch(Exception ignored){ /* Retry on the next scheduled observation. */ }
            return null;
        }){
            @Override protected void done(){
                new Handler(Looper.getMainLooper()).post(()->{
                    if(jobs.remove(id,this) && !isCancelled())jobFinished(p,false);
                });
            }
        };
        jobs.put(id,task);
        // Keep foreground samples, scheduled observations and clearing history ordered.
        Monitor.IO.execute(task);
        return true;
    }
    public boolean onStopJob(JobParameters p){
        FutureTask<Void> task=jobs.remove(p.getJobId());
        if(task!=null)task.cancel(true);
        return p.getJobId()==Monitor.AFTER_REMOVE;
    }
}
