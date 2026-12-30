package cn.storage.keeper;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/** Read-only evidence for one interrupted Glide write. Never opens the cache for repair. */
final class GlideEvidence {
    private GlideEvidence(){}
    private static final long DAY=Review.DAY;
    private static final int MAX_JOURNAL=256*1024, MAX_FILE=64*1024*1024;
    private static final String HEADER="libcore.io.DiskLruCache\n1\n1\n1\n\n";
    private static final Pattern TEMP=Pattern.compile("([0-9a-f]{64})\\.0\\.tmp");
    private static final Pattern LINE=Pattern.compile("(DIRTY|CLEAN|READ|REMOVE) ([0-9a-f]{64})(?: (0|[1-9][0-9]{0,17}))?");
    private static final String[] EXCLUDED={
        "android.","com.android.","com.google.","com.oppo.","com.oplus.","com.coloros.",
        "com.heytap.","com.realme.","com.oneplus.","com.huawei.","com.hihonor.","com.honor.",
        "com.xiaomi.","com.miui.","com.vivo.","com.samsung.","com.sec.","org.lineageos.",
        "com.tencent.","com.wechat.","com.alibaba.android.rimet","com.alibaba.dingtalk",
        "com.ss.android.","com.larksuite.","com.bytedance.","com.sina.weibo","com.immomo.",
        "com.whatsapp","org.telegram.","com.telegram.","org.thoughtcrime.securesms",
        "com.facebook.","com.instagram.","com.snapchat.","com.viber.","com.discord",
        "com.skype.","com.microsoft.teams","jp.naver.line","com.linecorp.","com.kakao."
    };
    private static boolean eligible(String owner){
        if(!Review.validOwner(owner))return false;
        String name=owner.toLowerCase(Locale.ROOT);
        for(String prefix:EXCLUDED)if(name.startsWith(prefix))return false;
        return true;
    }
    static boolean matches(File root,File file,String owner,long removedAt,long now){
        try{
            if(root==null || file==null || !eligible(owner) || removedAt<=0 || now<=removedAt
                    || now-removedAt<DAY || now-removedAt>90*DAY)return false;
            Matcher name=TEMP.matcher(file.getName());
            if(!name.matches())return false;
            String key=name.group(1);
            File dir=file.getAbsoluteFile().getParentFile();
            String suffix=owner+"/cache/image_manager_disk_cache";
            if(dir==null || !(dir.getPath().equals(new File(root,suffix).getAbsolutePath())
                    || dir.getPath().equals(new File(root,"Android/media/"+suffix).getAbsolutePath())))return false;
            root=root.getAbsoluteFile();
            if(!root.equals(root.getCanonicalFile()))return false;
            for(File p=dir;;p=p.getParentFile()){
                if(p==null || !Files.isDirectory(p.toPath(),LinkOption.NOFOLLOW_LINKS))return false;
                if(p.equals(root))break;
            }
            Review.Stamp source=new Review.Stamp(root,file.getAbsoluteFile());
            File journal=new File(dir,"journal");
            Review.Stamp log=new Review.Stamp(root,journal);
            if(!old(source,removedAt,now,MAX_FILE) || !old(log,removedAt,now,MAX_JOURNAL)
                    || !uncontested(dir,key) || FileGuard.protect(file))return false;
            // The observed size bounds allocation and I/O even if another process appends.
            byte[] bytes=new byte[(int)log.before.size()];
            try(DataInputStream in=new DataInputStream(new FileInputStream(journal))){
                in.readFully(bytes);
                if(in.read()!=-1)return false;
            }
            if(!unfinished(new String(bytes,StandardCharsets.US_ASCII),key))return false;
            log.verify();
            source.verify();
            return uncontested(dir,key);
        }catch(IOException|RuntimeException failure){return false;}
    }
    private static boolean old(Review.Stamp s,long removedAt,long now,int max){
        long t=s.before.lastModifiedTime().toMillis();
        return t>0 && t<removedAt && now-t>=14*DAY && s.before.size()>0 && s.before.size()<=max;
    }
    private static boolean uncontested(File dir,String key){
        for(String other:new String[]{key+".0","journal.tmp","journal.bkp","journal.bak","journal.backup"}){
            if(!Files.notExists(new File(dir,other).toPath(),LinkOption.NOFOLLOW_LINKS))return false;
        }
        return true;
    }
    // A compacted journal may start with CLEAN. Every other READ must refer to a
    // completed entry, and a second DIRTY requires resolution of the previous write.
    private static boolean unfinished(String text,String target){
        if(!text.startsWith(HEADER) || !text.endsWith("\n"))return false;
        Map<String,Boolean> dirty=new HashMap<>();
        Matcher line=LINE.matcher(text);
        for(int start=HEADER.length();start<text.length();){
            int end=text.indexOf('\n',start);
            if(end<0 || !line.region(start,end).matches())return false;
            String verb=line.group(1),key=line.group(2);
            if("CLEAN".equals(verb)!=(line.group(3)!=null))return false;
            Boolean previous=dirty.get(key);
            switch(verb){
                case "DIRTY":
                    if(Boolean.TRUE.equals(previous))return false;
                    dirty.put(key,true);
                    break;
                case "CLEAN":
                    if(Boolean.FALSE.equals(previous))return false;
                    dirty.put(key,false);
                    break;
                case "READ":
                    if(!Boolean.FALSE.equals(previous))return false;
                    break;
                case "REMOVE":
                    if(dirty.remove(key)==null)return false;
                    break;
                default:return false;
            }
            start=end+1;
        }
        return Boolean.TRUE.equals(dirty.get(target));
    }
}
