package cn.storage.keeper;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static cn.storage.keeper.RulesTest.*;

final class QuickTest {
    static File volume,privateDir;
    static final long aged=now-20*Review.DAY;
    static byte[] apk(int version)throws IOException{
        ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        try(ZipOutputStream stream=new ZipOutputStream(buffer)){
            for(String name:new String[]{"AndroidManifest.xml","classes.dex"}){
                ZipEntry ze=new ZipEntry(name);ze.setTime(0);stream.putNextEntry(ze);
                byte[] data=bytes(500,version);
                byte[] h=name.startsWith("classes")?new byte[]{100,101,120,10}:new byte[]{3,0,8,0};
                System.arraycopy(h,0,data,0,4);stream.write(data);stream.closeEntry();
            }
        }
        return buffer.toByteArray();
    }
    static File save(String name,byte[] b)throws IOException{
        File f=new File(volume,name);f.getParentFile().mkdirs();Files.write(f.toPath(),b);f.setLastModified(aged);return f;
    }
    static Review scan(Set<String> locked)throws IOException{
        return new Review(volume,installed,gone,now,null).protect(locked);
    }
    static void run(File shared,File internal)throws Exception{
        volume=new File(shared,"trial");volume.mkdirs();privateDir=new File(internal,"trial");
        byte[] data=apk(45),personal=bytes(1100000,53);
        File original=save("Download/Reader.apk",data);
        File a=save("Download/Reader (1).apk",data),b=save("Download/Reader（2）.apk",data);
        Review.Report r=scan(Collections.emptySet()).scan();
        check(r.quick.size()==2,"numbered identical APK downloads only, including APKs below 1 MB");
        for(Review.Item q:r.quick)check(q.keep.equals(original),"unnumbered APK must remain the anchor");
        check(scan(Collections.singleton("download")).scan().quick.isEmpty(),"case-insensitive folder exclusion");
        check(scan(Collections.singleton("Download/Reader.apk")).scan().quick.isEmpty(),"protected original prevents automatic cleanup");
        check(scan(Collections.emptySet()).marked(null).scan().quick.isEmpty(),"no quick files if media metadata query failed");
        check(scan(Collections.emptySet()).marked(Collections.singleton("Download/Reader.apk")).scan().quick.isEmpty(),"marked original unavailable for comparison");
        check(scan(Collections.emptySet()).marked(Collections.singleton("Download/Reader (1).apk")).scan().quick.size()==1,"marked candidate excluded");
        b.setLastModified(now);
        check(scan(Collections.emptySet()).scan().quick.size()==1,"recent download excluded even if bytes match");
        b.setLastModified(aged);
        File doc=save("Documents/工作文件.pdf",personal),image=save("DCIM/Camera/IMG001.jpg",personal);
        File pic=save("Pictures/IMG001.jpg",personal);
        save("Download/Spec (1).pdf",personal);
        save("Download/微信/重要/Spec (2).pdf",personal);
        save("Download/MyProject/export (2).pdf",personal);
        save("Download/WeChat/transfer (3).jpg",personal);
        save("Download/合同备份 (4).pdf",personal);
        save("Download/chat/Doc (3).apk",apk(31));
        save("Download/chat/Doc.apk",apk(31));
        byte[] fake=bytes(1500,47);
        save("Download/not-real.apk",fake);save("Download/not-real (1).apk",fake);
        save("Download/unmatched (3).apk",apk(29));save("Download/unmatched.apk",apk(30));
        save("Download/Archive.apk",apk(88));save("Download/Archive (1).apk",apk(88));
        save("Download/Only.apk",apk(80));
        save("Download/modified-copy.apk",data);
        save("cn.unknown.example/cache/app.tmp",fake);
        save(known+"/cache/app.tmp",fake);
        r=scan(Collections.emptySet()).scan();
        check(r.quick.size()==2,"manual files, arbitrary temp data, folders, backups and mismatched APKs cannot enter one tap");
        boolean seen=false;
        for(Review.Item item:r.groups.get(Review.COPY)){
            check(!item.file.equals(doc)&&!item.file.equals(image)&&!item.file.equals(pic),"personal directories are never removal targets");
            check(!QuickClean.sensitive(Review.rel(volume,item.file)),"sensitive paths excluded");
            if(item.file.getName().equals("Spec (1).pdf"))seen=true;
        }
        check(seen,"ordinary public document copy stays available for manual review");
        Set<String> protectedNow=new HashSet<>();
        Vault v=new Vault(volume,privateDir,(f,k,o,q,p)->Vault.check(!QuickClean.excluded(volume,f,protectedNow)&&!QuickClean.excluded(volume,k,protectedNow)));
        final Review.Item first=r.quick.get(0),second=r.quick.get(1);
        String oldBatch=UUID.randomUUID().toString(),current=UUID.randomUUID().toString();
        protectedNow.add("DOWNLOAD");
        rejected(()->v.moveQuick(first,installed,current,gone),"protection added after scan blocks staging");
        protectedNow.clear();
        Vault.Entry oldEntry=v.moveQuick(first,installed,oldBatch,gone);
        Vault.Entry entry=v.moveQuick(second,installed,current,gone);
        List<Vault.Entry> stored=new Vault(volume,privateDir).list();
        check(stored.size()==2&&Vault.batch(stored,current).size()==1&&Vault.batch(stored,current).get(0).original.equals(second.file),"reopen journal and isolate newest batch");
        check(Vault.batch(stored,"").isEmpty()&&Vault.batch(stored,null).isEmpty(),"no batch id never includes ordinary trash");
        protectedNow.add("Download/Reader.apk");
        rejected(()->v.purge(entry,installed),"new protection on retained path blocks permanent removal");
        protectedNow.clear();protectedNow.add("download");
        rejected(()->v.purge(entry,installed),"new parent protection blocks permanent removal");
        v.restore(entry,installed);
        check(second.file.exists()&&original.exists()&&oldEntry.held.exists(),"undo affects this batch only, even with new protection");
        protectedNow.clear();
        Vault.Entry again=v.moveQuick(second,installed,current,gone);
        check(v.purge(again,installed)==data.length&&oldEntry.held.exists()&&original.exists(),"confirmed release does not empty old trash");
        v.restore(oldEntry,installed);
        final Review.Item stale=scan(Collections.emptySet()).scan().quick.get(0);
        Files.write(original.toPath(),bytes(data.length,65));original.setLastModified(aged);
        rejected(()->v.moveQuick(stale,installed,current,gone),"retained original replaced with same-size content");
        check(stale.file.exists()&&v.list().isEmpty(),"no files moved when comparison fails");
        String owner="cn.example.glide",base=owner+"/cache/image_manager_disk_cache/";
        String key=String.join("",Collections.nCopies(64,"c"));
        File log=save(base+"journal",("libcore.io.DiskLruCache\n1\n1\n1\n\nDIRTY "+key+"\n").getBytes("US-ASCII"));
        File temp=save(base+key+".0.tmp",bytes(8192,54));
        Map<String,Long> removed=Collections.singletonMap(owner,now-2*Review.DAY);
        Review.Report candidate=new Review(volume,installed,removed,now,null).scan();
        check(candidate.quick.size()==1&&candidate.quick.get(0).file.equals(temp),"positive verified orphan write reaches the one-tap list");
        check(new Review(volume,installed,removed,now,null).protect(Collections.singleton(base+"journal")).scan().quick.isEmpty(),"a protected journal is never evidence");
        Review.Item orphan=candidate.quick.get(0);
        rejected(()->v.moveQuick(orphan,Collections.singleton(owner),current,removed),"reinstallation blocks verified cache");
        rejected(()->v.moveQuick(orphan,installed,current,Collections.emptyMap()),"cleared uninstall history blocks verified cache");
        Files.write(log.toPath(),("REMOVE "+key+"\n").getBytes("US-ASCII"),StandardOpenOption.APPEND);log.setLastModified(aged);
        rejected(()->v.moveQuick(orphan,installed,current,removed),"cache journal resolved between scan and action");
        check(temp.exists()&&v.list().isEmpty(),"changed evidence leaves source and old journal untouched");
        File speed=Files.createTempDirectory(shared.toPath(),".speed-").toFile().getCanonicalFile();
        volume=speed;
        byte[] large=bytes(2000000,28);
        File baseFile=save("Download/first.sample",large);
        large[large.length-1]^=1;
        File other=save("Download/second.sample",large);
        check(!Arrays.equals(Review.fingerprint(baseFile),Review.fingerprint(other))&&scan(Collections.emptySet()).scan().checks==0,"different tails need no full-file hash");
        large[large.length-1]^=1;
        large[1000000]^=1;
        save("Download/second.sample",large);
        Review.Report middle=scan(Collections.emptySet()).scan();
        check(Arrays.equals(Review.fingerprint(baseFile),Review.fingerprint(other))&&middle.checks==2&&middle.groups.get(Review.COPY).isEmpty(),"identical windows but different middle requires full validation");
        save("DCIM/a.jpg",personal);save("Pictures/b.jpg",personal);
        check(scan(Collections.emptySet()).scan().checks==2,"read-only media pairs do not require hashing");
    }
}
