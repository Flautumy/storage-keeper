package cn.keeper.fixture;

import android.app.Activity;
import android.os.Bundle;
import java.io.*;

// Test-only APK. On the test emulator an explicit flag also exports a synthetic download.
public class Fixture extends Activity {
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);
        int cache=getIntent().getIntExtra("cache",1),user=getIntent().getIntExtra("data",2);
        new Thread(()->{
            try{
                write(new File(getCacheDir(),"sample.cache"),cache);
                write(new File(getFilesDir(),"data.bin"),user);
                if(android.os.Build.VERSION.SDK_INT>=29&&getIntent().getIntExtra("export",0)==1)export();
            }catch(Exception e){throw new RuntimeException(e);}
            runOnUiThread(this::finish);
        }).start();
    }
    void export()throws IOException{
        android.content.ContentResolver resolver=getContentResolver();
        android.content.ContentValues row=new android.content.ContentValues();
        row.put("_display_name","sample (1).pdf");row.put("mime_type","application/pdf");
        row.put("relative_path","Download/");row.put("is_pending",1);
        android.net.Uri uri=resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,row);
        if(uri==null)throw new IOException();
        try(OutputStream out=resolver.openOutputStream(uri)){
            byte[] bytes=new byte[1000000];new java.util.Random(301).nextBytes(bytes);
            System.arraycopy("%PDF-1.7\n".getBytes("US-ASCII"),0,bytes,0,9);out.write(bytes);
        }
        row.clear();row.put("is_pending",0);resolver.update(uri,row,null,null);
    }
    void write(File file,int count)throws IOException{
        if(count<0||count>200)return;
        try(FileOutputStream out=new FileOutputStream(file)){
            byte[] buf=new byte[1000000];
            new java.util.Random(300).nextBytes(buf);
            for(int n=0;n<count;n++)out.write(buf);
            out.getFD().sync();
        }
    }
}
