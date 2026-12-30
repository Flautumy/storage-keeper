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
import java.util.Set;

/** Read-only checks for the primary shared volume. No paths are persisted. */
final class MediaSafety {
    private MediaSafety(){}
    private static final String DATA=MediaColumns.DATA, PENDING=MediaColumns.IS_PENDING,
            TRASHED=MediaColumns.IS_TRASHED, FAVORITE=MediaColumns.IS_FAVORITE;
    private static final String UNAVAILABLE="系统未提供完整的媒体状态，已暂停相关操作";

    @SuppressWarnings("deprecation") // Android 10 only supports setIncludePending.
    private static Cursor query(Context c,String[] projection,String selection,String path){
        Uri uri=MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        Bundle args=new Bundle();
        if(Build.VERSION.SDK_INT>=30){
            args.putInt(MediaStore.QUERY_ARG_MATCH_PENDING,MediaStore.MATCH_INCLUDE);
            args.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED,MediaStore.MATCH_INCLUDE);
            args.putInt(MediaStore.QUERY_ARG_MATCH_FAVORITE,MediaStore.MATCH_INCLUDE);
        }else uri=MediaStore.setIncludePending(uri);
        args.putString(ContentResolver.QUERY_ARG_SQL_SELECTION,selection);
        if(path!=null)args.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,new String[]{path});
        return c.getContentResolver().query(uri,projection,args,null);
    }

    private static boolean complete(Cursor cursor,String[] columns){
        if(cursor==null)return false;
        Bundle extras=cursor.getExtras();
        if(extras!=null && extras.getBoolean(DocumentsContract.EXTRA_LOADING,false))return false;
        for(String column:columns)if(cursor.getColumnIndex(column)<0)return false;
        return true;
    }

    static Set<String> marked(Context c,File root)throws IOException{
        if(Build.VERSION.SDK_INT<29)return Collections.emptySet();
        String filter=PENDING+" != 0";
        if(Build.VERSION.SDK_INT>=30)filter+=" OR "+TRASHED+" != 0 OR "+FAVORITE+" != 0";
        String[] projection={DATA};
        Set<String> result=new HashSet<>();
        try(Cursor cursor=query(c,projection,filter,null)){
            if(!complete(cursor,projection))throw new IOException(UNAVAILABLE);
            String prefix=root.getCanonicalPath()+File.separator;
            int index=cursor.getColumnIndexOrThrow(DATA);
            int count=cursor.getCount();
            for(int i=0;i<count;i++){
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                if(!cursor.moveToNext())throw new IOException(UNAVAILABLE);
                String path=cursor.getString(index);
                if(path==null || !path.startsWith(prefix) || path.length()==prefix.length())
                    throw new IOException(UNAVAILABLE);
                result.add(path.substring(prefix.length()));
            }
        }catch(InterruptedIOException e){throw e;}
        catch(IOException|RuntimeException e){throw new IOException(UNAVAILABLE);}
        return result;
    }

    // A valid empty result is different from a failed query or a missing flag.
    static boolean canTouch(Context c,File f,boolean strict){
        if(Build.VERSION.SDK_INT<29)return true;
        boolean modern=Build.VERSION.SDK_INT>=30;
        String[] columns=modern?new String[]{DATA,PENDING,TRASHED,FAVORITE}:new String[]{DATA,PENDING};
        String path=f.getAbsolutePath();
        try(Cursor cursor=query(c,columns,DATA+" = ?",path)){
            if(!complete(cursor,columns))return false;
            int count=cursor.getCount();
            if(count==0)return !strict || !modern;
            if(count!=1 || !cursor.moveToFirst() || !path.equals(cursor.getString(cursor.getColumnIndexOrThrow(DATA))))
                return false;
            for(int i=1;i<columns.length;i++){
                int index=cursor.getColumnIndexOrThrow(columns[i]);
                if(cursor.getType(index)!=Cursor.FIELD_TYPE_INTEGER || cursor.getLong(index)!=0)return false;
            }
            return true;
        }catch(RuntimeException unavailable){return false;}
    }
}
