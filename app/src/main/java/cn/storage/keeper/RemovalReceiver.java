package cn.storage.keeper;

import android.content.*;
import java.util.concurrent.*;

public final class RemovalReceiver extends BroadcastReceiver {
    private static final ExecutorService receiver=Executors.newSingleThreadExecutor();
    @Override public void onReceive(Context c,Intent intent){
        if(!Intent.ACTION_PACKAGE_FULLY_REMOVED.equals(intent.getAction()) || intent.getData()==null ||
           intent.getBooleanExtra(Intent.EXTRA_REPLACING,false) || Monitor.interval(c)==0 ||
           !(Monitor.usage(c)||Monitor.files(c)))return;
        String name=intent.getData().getSchemeSpecificPart();
        if(!Review.validOwner(name))return;
        Context app=c.getApplicationContext();PendingResult pending=goAsync();
        long generation=Monitor.prefs(app).getLong("generation",0);
        long time=System.currentTimeMillis();
        receiver.execute(()->{
            try{
                History db=History.get(app);
                synchronized(db){
                    if(Monitor.interval(app)>0 && generation==Monitor.prefs(app).getLong("generation",0)){
                        db.remember(name,time);
                        Monitor.afterRemoval(app);
                    }
                }
            }catch(RuntimeException ignored){}finally{pending.finish();}
        });
    }
}
