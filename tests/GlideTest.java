package cn.storage.keeper;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import static cn.storage.keeper.RulesTest.check;

final class GlideTest {
    private static final String OWNER="cn.fixture.glidecache";
    private static final String KEY="abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789";
    private static final String OTHER="f"+KEY.substring(1);
    private static final String FILE=KEY+".0.tmp",DIR="cache/image_manager_disk_cache/";
    private static final String HEAD="libcore.io.DiskLruCache\n1\n1\n1\n\n",WRITE="DIRTY "+KEY+"\n";
    private static final long DAY=Review.DAY,NOW=System.currentTimeMillis()/1000*1000;
    private static final long OLD=NOW-20*DAY,GONE=NOW-3*DAY;

    private static File put(File f,byte[] bytes,long date)throws IOException{
        Files.createDirectories(f.getParentFile().toPath());
        Files.write(f.toPath(),bytes);
        Files.setLastModifiedTime(f.toPath(),FileTime.fromMillis(date));
        return f;
    }
    private static File log(File dir,String content)throws IOException{
        return put(new File(dir,"journal"),content.getBytes(StandardCharsets.UTF_8),OLD);
    }
    private static File candidate(File root,String subdir,String name)throws IOException{
        File dir=new File(root,subdir);
        log(dir,HEAD+WRITE);
        byte[] bytes=new byte[2048];
        Arrays.fill(bytes,(byte)0x83);
        return put(new File(dir,name),bytes,OLD);
    }
    private static boolean match(File root,File f){
        return GlideEvidence.matches(root,f,OWNER,GONE,NOW);
    }
    static void run(File root,File internal)throws Exception{
        // Hidden, independent device root inside the suite's automatically discarded fixture tree.
        File volume=Files.createTempDirectory(root.toPath(),".glide-").toFile().getCanonicalFile();
        String folder=OWNER+"/"+DIR;
        File f=candidate(volume,folder,FILE),dir=f.getParentFile();
        check(match(volume,f),"Glide: exact expired interrupted write");
        check(match(volume,candidate(volume,"Android/media/"+folder,FILE)),"Glide: public Android/media layout");
        check(!match(volume,candidate(volume,"Android/data/"+folder,FILE)) &&
                !match(volume,candidate(volume,OWNER+"/Downloads/"+DIR,FILE)) &&
                !match(volume,candidate(volume,folder+"nested/",FILE)),"Glide: reject private and nested paths");
        check(!match(volume,new File(dir,"../image_manager_disk_cache/"+FILE)) &&
                !GlideEvidence.matches(volume,f,"other.owner.here",GONE,NOW) &&
                !GlideEvidence.matches(volume,f,"../"+OWNER,GONE,NOW),"Glide: reject traversal and owner mismatch");
        for(String pkg:new String[]{"com.tencent.mm","com.tencent.mobileqq","com.oplus.systemservice",
                "com.android.systemui","com.google.android.apps.messaging","com.alibaba.android.rimet","org.telegram.messenger"}){
            check(!GlideEvidence.matches(volume,candidate(volume,pkg+"/"+DIR,FILE),pkg,GONE,NOW),
                    "Glide: protect "+pkg);
        }
        check(!match(volume,new File(dir,FILE.toUpperCase(java.util.Locale.ROOT))) &&
                !match(volume,candidate(volume,folder,KEY+".1.tmp")) &&
                !match(volume,candidate(volume,folder,KEY.substring(1)+".0.tmp")) &&
                !match(volume,candidate(volume,folder,OTHER+".0.tmp")),"Glide: exact lowercase key, index and extension");
        check(!GlideEvidence.matches(null,f,OWNER,GONE,NOW) && !match(volume,null) &&
                !GlideEvidence.matches(volume,f,null,GONE,NOW),"Glide: missing arguments fail closed");
        check(!GlideEvidence.matches(volume,f,OWNER,0,NOW) &&
                !GlideEvidence.matches(volume,f,OWNER,NOW-DAY+1,NOW) &&
                !GlideEvidence.matches(volume,f,OWNER,OLD,NOW) &&
                !GlideEvidence.matches(volume,f,OWNER,NOW+DAY,NOW),"Glide: missing, recent, stale or future removal event");
        check(GlideEvidence.matches(volume,f,OWNER,NOW-DAY,NOW),"Glide: one full day after uninstall");
        Files.setLastModifiedTime(f.toPath(),FileTime.fromMillis(NOW-14*DAY+1000));
        check(!match(volume,f),"Glide: protect write younger than 14 days");
        Files.setLastModifiedTime(f.toPath(),FileTime.fromMillis(NOW-14*DAY));
        check(match(volume,f),"Glide: exact 14 day boundary");
        File j=new File(dir,"journal");
        Files.setLastModifiedTime(j.toPath(),FileTime.fromMillis(NOW-5*DAY));
        check(!match(volume,f),"Glide: active journal vetoes old artifact");
        Files.setLastModifiedTime(f.toPath(),FileTime.fromMillis(NOW-100*DAY));
        Files.setLastModifiedTime(j.toPath(),FileTime.fromMillis(NOW-90*DAY));
        check(!GlideEvidence.matches(volume,f,OWNER,NOW-90*DAY,NOW),"Glide: journal must predate uninstall");
        Files.setLastModifiedTime(j.toPath(),FileTime.fromMillis(NOW-99*DAY));
        check(GlideEvidence.matches(volume,f,OWNER,NOW-90*DAY,NOW) &&
                !GlideEvidence.matches(volume,f,OWNER,NOW-90*DAY-1,NOW),"Glide: no attribution beyond 90 days");
        Files.delete(j.toPath());
        check(!match(volume,f),"Glide: journal required");
        log(dir,HEAD+"CLEAN "+OTHER+" 4096\nREAD "+OTHER+"\n"+WRITE+"REMOVE "+OTHER+"\n");
        check(match(volume,f),"Glide: evaluate final state per key in a compacted journal");
        String[] invalid={HEAD,HEAD.replace("1\n","2\n")+WRITE,HEAD.replace("\n","\r\n")+WRITE,
                HEAD+WRITE.trim(),HEAD+WRITE+"CLEAN "+KEY+" 55\n",HEAD+WRITE+"REMOVE "+KEY+"\n",
                HEAD+WRITE+WRITE,HEAD+WRITE+"READ "+KEY+"\n",HEAD+WRITE+"READ "+OTHER+"\n",
                HEAD+WRITE+"CLEAN "+OTHER+" -1\n",HEAD+WRITE+"CLEAN "+OTHER+" 1 2\n",
                HEAD+WRITE+"DIRTY  "+OTHER+"\n",HEAD+WRITE+"DIRTY "+OTHER+" 12\n",
                HEAD+WRITE+"DIRTY "+OTHER+"é\n",HEAD+WRITE+"CORRUPT\n",HEAD+WRITE+"\n"};
        for(int i=0;i<invalid.length;i++){
            log(dir,invalid[i]);check(!match(volume,f),"Glide: reject incomplete, resolved or malformed log "+i);
        }
        put(j,new byte[300*1024],OLD);
        check(!match(volume,f),"Glide: oversized journal ignored");
        log(dir,HEAD+WRITE);
        for(String conflict:new String[]{"journal.tmp","journal.bkp","journal.bak",KEY+".0"}){
            File sibling=put(new File(dir,conflict),new byte[]{1},OLD);
            check(!match(volume,f),"Glide: conflict "+conflict);
            Files.delete(sibling.toPath());
        }
        put(f,"user document saved under a temporary name".getBytes(StandardCharsets.UTF_8),OLD);
        check(!match(volume,f),"Glide: protect text even in a verified directory");
        byte[] png=new byte[1024];png[0]=(byte)0x89;png[1]=80;png[2]=78;png[3]=71;
        put(f,png,OLD);
        check(!match(volume,f),"Glide: protect image signatures despite journal evidence");
        candidate(volume,folder,FILE);
        try(RandomAccessFile out=new RandomAccessFile(f,"rw")){out.setLength(64L*1024*1024+1);}
        Files.setLastModifiedTime(f.toPath(),FileTime.fromMillis(OLD));
        check(!match(volume,f),"Glide: skip oversized payload");
        candidate(volume,folder,FILE);
        check(match(volume,f),"Glide: positive control before link tests");
        Path link=dir.toPath().resolve("journal");
        Path target=Files.move(link,dir.toPath().resolve("elsewhere"));
        try{
            Files.createSymbolicLink(link,target);
        }catch(UnsupportedOperationException|SecurityException|FileSystemException unavailable){
            System.out.println("SKIP Glide symlink test: link creation unavailable");return;
        }
        check(!match(volume,f),"Glide: reject linked journal");
        Files.delete(link);Files.move(target,link);
        Path original=Files.move(f.toPath(),dir.toPath().resolve("payload"));
        Files.createSymbolicLink(f.toPath(),original);
        check(!match(volume,f),"Glide: reject linked payload");
    }
}
