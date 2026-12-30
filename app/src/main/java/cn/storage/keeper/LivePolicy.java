package cn.storage.keeper;

import android.content.Context;
import android.content.pm.PackageManager;
import java.io.*;
import java.util.*;

/** Recheck the environment at the time of the action, independently of the UI snapshot. */
final class LivePolicy implements Vault.Policy {
    private final Context app;
    private final File root;
    private final String sourceApp;
    LivePolicy(Context context)throws IOException{
        this(context,null);
    }
    LivePolicy(Context context,String sourceApp)throws IOException{
        this.sourceApp=sourceApp;
        this.app=context.getApplicationContext();root=Monitor.root().getCanonicalFile();
    }
    @Override public void verify(File original,File keep,String owner,boolean quick,boolean purging)throws IOException{
        Set<String> locked=Monitor.exclusions(app);
        Vault.check(Monitor.files(app) && !QuickClean.excluded(root,original,locked) && !QuickClean.excluded(root,keep,locked));
        if(owner!=null){
            try{
                app.getPackageManager().getApplicationInfo(owner,PackageManager.MATCH_UNINSTALLED_PACKAGES);
                throw new IOException("应用已重新安装");
            }catch(PackageManager.NameNotFoundException expected){}
            if(quick&&!purging){
                Vault.check(History.get(app).removed().containsKey(owner));
                File journal=new File(original.getParentFile(),"journal");
                Vault.check(!QuickClean.excluded(root,journal,locked) && MediaSafety.canTouch(app,journal,false));
            }
        }
        if(!purging){
            Vault.check(!AppReview.wechatPath(Review.rel(root,original)));
            Vault.check(!AppSources.protectedAtAction(app,original,sourceApp!=null || quick&&keep!=null&&android.os.Build.VERSION.SDK_INT>=29,sourceApp));
            Vault.check(MediaSafety.canTouch(app,original,quick && keep!=null));
        }
        if(keep!=null)Vault.check(MediaSafety.canTouch(app,keep,quick));
    }
    boolean ready(Review.Item item){
        try{
            verify(item.file,item.keep,item.owner,true,false);
            // An APK candidate must also parse as an Android package on this phone.
            if(item.kind==Review.COPY){
                if(app.getPackageManager().getPackageArchiveInfo(item.file.getPath(),0)==null)return false;
            }
            return true;
        }catch(IOException|RuntimeException problem){return false;}
    }
}
