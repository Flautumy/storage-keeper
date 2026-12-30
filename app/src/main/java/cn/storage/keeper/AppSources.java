package cn.storage.keeper;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.MediaStore.MediaColumns;
import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** MediaStore attribution is limited to visible shared files. It cannot enumerate private app data. */
final class AppSources {
    static final String WECHAT="com.tencent.mm";
    private static final String DATA=MediaColumns.DATA, OWNER=MediaColumns.OWNER_PACKAGE_NAME;
    private static final int LIMIT=60_000;
    private static final String UNAVAILABLE="系统未提供完整的共享文件来源";
    private static final String[] MESSENGERS={
        WECHAT,"com.wechat","com.tencent.wechat","com.tencent.wework","com.tencent.weworklocal",
        "com.tencent.weworkgov","com.tencent.weworkenterprise","com.tencent.mobileqq",
        "com.tencent.mobileqqi","com.tencent.mobileqqhd","com.tencent.qqlite","com.tencent.minihd.qq",
        "com.tencent.tim","com.alibaba.android.rimet","com.alibaba.dingtalk","com.ss.android.lark",
        "com.larksuite.suite","com.whatsapp","org.telegram","org.thunderdog.challegram",
        "org.thoughtcrime.securesms","com.facebook.orca","com.facebook.mlite","com.instagram.android",
        "com.snapchat.android","jp.naver.line.android","com.kakao.talk","com.viber.voip",
        "com.discord","com.slack","com.skype.raider","com.microsoft.teams","com.google.android.apps.dynamite",
        "com.google.android.apps.messaging","com.android.messaging","com.android.mms","com.samsung.android.messaging"
    };
    private AppSources(){}

    static boolean isMessenger(String pkg){
        if(pkg==null)return false;
        String name=pkg.toLowerCase(Locale.ROOT);
        for(String base:MESSENGERS)if(name.equals(base)||name.startsWith(base+"."))return true;
        return false;
    }

    @SuppressWarnings("deprecation") // API 29 uses a URI parameter for pending rows.
    private static Cursor query(Context c,boolean byPath,String value){
        Uri uri=MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        Bundle args=new Bundle();
        String where=(byPath?DATA:OWNER)+" = ?";
        if(byPath){
            // Keep an owner check independent of the caller's favorite/trash/pending check.
            if(Build.VERSION.SDK_INT>=30){
                args.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED,MediaStore.MATCH_INCLUDE);
                args.putInt(MediaStore.QUERY_ARG_MATCH_PENDING,MediaStore.MATCH_INCLUDE);
            }else uri=MediaStore.setIncludePending(uri);
        }else{
            where+=" AND "+MediaColumns.IS_PENDING+" = 0";
            if(Build.VERSION.SDK_INT>=30)where+=" AND "+MediaColumns.IS_TRASHED+" = 0";
        }
        args.putString(ContentResolver.QUERY_ARG_SQL_SELECTION,where);
        args.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,new String[]{value});
        return c.getContentResolver().query(uri,new String[]{DATA,OWNER},args,null);
    }
    private static int checkedCount(Cursor rows)throws IOException{
        if(rows==null || rows.getColumnIndex(DATA)<0 || rows.getColumnIndex(OWNER)<0)throw new IOException(UNAVAILABLE);
        Bundle extras=rows.getExtras();
        if(extras!=null && extras.getBoolean(DocumentsContract.EXTRA_LOADING,false))throw new IOException(UNAVAILABLE);
        int count=rows.getCount();
        if(count<0)throw new IOException(UNAVAILABLE);
        return count;
    }
    private static void running(Review.Progress progress)throws InterruptedIOException{
        if(Thread.currentThread().isInterrupted() || progress!=null && progress.stopped())throw new InterruptedIOException();
    }
    static Set<String> owned(Context c,File root,String pkg,Review.Progress progress)throws IOException{
        if(Build.VERSION.SDK_INT<29)return Collections.emptySet();
        if(pkg==null || pkg.trim().isEmpty())throw new IOException(UNAVAILABLE);
        running(progress);
        Set<String> files=new HashSet<>();
        try(Cursor rows=query(c,false,pkg)){
            int count=checkedCount(rows);
            if(count>LIMIT)throw new IOException("共享来源记录超过 60000 条，已停止核对");
            int data=rows.getColumnIndexOrThrow(DATA),owner=rows.getColumnIndexOrThrow(OWNER);
            File base=root.getCanonicalFile();
            String prefix=base.getAbsolutePath()+File.separator;
            for(int i=0;i<count;i++){
                running(progress);
                if(!rows.moveToNext() || !pkg.equals(rows.getString(owner)))throw new IOException(UNAVAILABLE);
                String path=rows.getString(data);
                if(path!=null && path.startsWith(prefix) && path.length()>prefix.length()){
                    // Only used as exact-match tags on real entries found by the guarded walker.
                    // Do not probe tens of thousands of MediaStore paths (including private trees).
                    String rel=path.substring(prefix.length());
                    if(!rel.startsWith("/") && !("/"+rel+"/").contains("/../"))files.add(rel);
                }
                if(progress!=null && ((i+1)%128==0 || i+1==count))progress.show(i+1,0);
            }
            running(progress);
            return files;
        }catch(RuntimeException failure){throw new IOException(UNAVAILABLE);}
    }

    static boolean protectedAtAction(Context c,File f,boolean requireKnownOwner){
        return protectedAtAction(c,f,requireKnownOwner,null);
    }
    static boolean protectedAtAction(Context c,File f,boolean requireKnownOwner,String sourcePackage){
        if(Build.VERSION.SDK_INT<29)return requireKnownOwner;
        try{
            if(!f.getCanonicalFile().equals(f.getAbsoluteFile()))return true;
            String path=f.getAbsolutePath();
            try(Cursor rows=query(c,true,path)){
                int count=checkedCount(rows);
                if(count==0)return requireKnownOwner;
                if(count!=1 || !rows.moveToFirst() || !path.equals(rows.getString(rows.getColumnIndexOrThrow(DATA))))return true;
                String owner=rows.getString(rows.getColumnIndexOrThrow(OWNER));
                return owner==null || owner.trim().isEmpty()?requireKnownOwner:isMessenger(owner.trim()) || owner.equals(sourcePackage);
            }
        }catch(IOException|RuntimeException unavailable){return true;}
    }
}
