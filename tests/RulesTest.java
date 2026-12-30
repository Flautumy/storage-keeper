package cn.storage.keeper;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

public final class RulesTest {
    static int checks;
    static File root,internal;
    static long now=System.currentTimeMillis(),old=now-14*Review.DAY;
    static final String known="cn.keeper.fixture",active="cn.active.example";
    static Set<String> installed=new HashSet<>(Arrays.asList(active,"cn.archived.example"));
    static Map<String,Long> gone=Collections.singletonMap(known,now-1000);
    interface Action{void run()throws Exception;}
    static void check(boolean ok,String desc){
        if(!ok)throw new AssertionError(desc);checks++;System.out.println("PASS "+checks+"  "+desc);
    }
    static void rejected(Action action,String desc)throws Exception{
        try{action.run();}catch(IOException expected){check(true,desc);return;}throw new AssertionError(desc);
    }
    static File write(String name,byte[] b)throws Exception{
        File f=new File(root,name);f.getParentFile().mkdirs();Files.write(f.toPath(),b);f.setLastModified(old);return f;
    }
    static byte[] bytes(int n,int seed){byte[] b=new byte[n];new Random(seed).nextBytes(b);return b;}
    static Review.Report report()throws Exception{return new Review(root,installed,gone,now,null).scan();}
    static void run()throws Exception{
        byte[] random=bytes(8192,4);
        File tmp=write(known+"/cache/old.tmp",random);
        File maybe=write("Android/media/cn.other.old/cache/old.temp",random);
        File personal=write(known+"/cache/image.tmp",random.clone());
        try(RandomAccessFile out=new RandomAccessFile(personal,"rw")){out.write(new byte[]{(byte)0xff,(byte)0xd8,(byte)0xff});}
        personal.setLastModified(old);
        File recent=write(known+"/tmp/still-in-progress.tmp",random);recent.setLastModified(now-Review.DAY);
        write("Android/data/cn.removed.other/cache/never.tmp",random);
        write("Android/obb/cn.removed.other/cache/never.tmp",random);
        write("cn.active.example/cache/keep.tmp",random);
        write("cn.archived.example/cache/keep.tmp",random);
        write("com.android.systemui/cache/skip.tmp",random);
        write(known+"/Documents/keep.tmp",random);
        write(known+"/temp/important.cache","personal notes with a misleading extension".getBytes("UTF-8"));
        write(known+"/temp/file.txt",random);
        write(known+"/.cache/keep.cache",random);
        write("Download/fake.apk",random);
        Review.Report r=report();
        check(r.groups.get(0).size()==2,"only inactive old cache patterns inside public package folders");
        check(r.protectedDirs==2,"active and archived packages protected");
        check(r.protectedFiles==2,"renamed JPEG and text protected");
        check(r.groups.get(Review.APK).isEmpty(),"fake APK not classified by extension alone");
        Review.Item yes=null,no=null;
        for(Review.Item item:r.groups.get(0))if(item.known)yes=item;else no=item;
        check(yes!=null && yes.file.equals(tmp),"recorded removal matched exactly");
        check(no!=null && no.file.equals(maybe),"missing evidence marked uncertain");
        check(new Review(root,installed,gone,now,null).checkRemoved(known).size()==1,"event-driven scan limited to exact package");
        check(new Review(root,installed,gone,now,null).protect(Collections.singleton(Review.rel(root,tmp))).checkRemoved(known).size()==0,"user file exclusion applies to event");
        check(new Review(root,installed,gone,now,null).protect(Collections.singleton(Review.rel(root,tmp.getParentFile()))).scan().size()==1,"user directory exclusion applies to scan");
        check(!Review.stale(now-7*Review.DAY,now)&&!Review.stale(0,now),"recent and unknown timestamps protected");
        Review.Progress stop=new Review.Progress(){public void show(int a,int b){}public boolean stopped(){return true;}};
        rejected(()->new Review(root,installed,gone,now,stop).scan(),"cancel before modifying files");
        Vault v=new Vault(root,internal);
        final Review.Item trash=yes;
        rejected(()->v.move(trash,Collections.singleton(known)),"reinstall blocks move");
        Vault.Entry staged=v.move(trash,installed);
        check(!tmp.exists()&&staged.held.exists(),"staging moves without deleting");
        check(new Vault(root,internal).list().size()==1,"journal survives restart");
        check(v.missingRecords(report().recycleFolders).isEmpty(),"indexed trash not reported as orphan");
        check(report().groups.get(0).size()==1,"recycle folders excluded");
        rejected(()->v.purge(staged,Collections.singleton(known)),"reinstall blocks purge");
        rejected(()->v.restore(staged,Collections.singleton(known)),"reinstall blocks restoration into an active app");
        check(staged.held.exists() && !tmp.exists() && staged.record.exists(),"blocked restore preserves journal and trash");
        Files.write(tmp.toPath(),new byte[]{9});
        rejected(()->v.restore(staged,installed),"no overwrite during restore");
        check(tmp.length()==1,"restore conflict preserves both");
        Files.delete(tmp.toPath());
        v.restore(staged,installed);check(Arrays.equals(Files.readAllBytes(tmp.toPath()),random),"restore identical");
        Vault.Entry purged=v.move(trash,installed);long freed=v.purge(purged,installed);
        check(freed==random.length&&!purged.held.exists()&&v.list().isEmpty(),"confirmed purge cleans journal");
        byte[] source=bytes(1080000,9),different=source.clone();different[different.length-1]^=3;
        File original=write("DCIM/orig.jpg",source),duplicate=write("Download/copy.jpg",source);
        File other=write("Download/same-prefix.jpg",different);File small=write("Download/small",random);
        r=report();check(r.groups.get(Review.COPY).size()==1,"same size and prefix but different tail excluded");
        check(r.publicBytes==source.length*3+random.length*2 && r.largest.size()==3,"read-only folder totals exclude application directories");
        check(new Review(root,installed,gone,now,null).protect(Collections.singleton("DCIM")).scan().groups.get(Review.COPY).isEmpty(),"protected original never used to suggest duplicate deletion");
        Review.Item dup=r.groups.get(Review.COPY).get(0);
        check(dup.keep.equals(original)&&dup.file.equals(duplicate),"keep protected camera copy");
        Files.write(duplicate.toPath(),different);duplicate.setLastModified(dup.modified);
        rejected(()->v.move(dup,installed),"same timestamp and size substitution rejected");
        Files.write(duplicate.toPath(),source);duplicate.setLastModified(dup.modified);
        Vault.Entry hold=v.move(dup,installed);
        Files.write(original.toPath(),different);
        rejected(()->v.purge(hold,installed),"changed retained original blocks purge");
        Files.delete(original.toPath());
        rejected(()->v.purge(hold,installed),"lost retained original blocks purge");
        v.restore(hold,installed);check(duplicate.isFile() && other.isFile() && small.isFile(),"unrelated and last copies safe");
        byte[] block=new byte[1200000];
        for(int i=0;i<block.length;i++)block[i]=(byte)(i%137);
        File text=write("Documents/模型测试.csv",block);
        Packing.Plan plan=Packing.inspect(root,text,now);
        check(plan!=null&&plan.estimated<block.length*.2,"estimate recognizes compressible data");
        check(Packing.inspect(root,write("Download/random.dat",source),now)==null,"no proposal for incompressible data");
        check(Packing.inspect(root,write("Download/compressed.mp4",block),now)==null,"skip compressed media");
        check(Packing.inspect(root,write("Android/media/cn.foo.bar/cache/game.dat",block),now)==null,"no game app directory compression");
        check(Packing.inspect(root,write("Documents/2026/WeChat/record.txt",block),now)==null,"never compress a nested chat folder");
        check(Packing.inspect(root,write("Download/below.csv",random),now)==null,"minimum size");
        File conflict=write("Documents/模型测试.csv.sk.zip",random);
        rejected(()->Packing.replace(root,internal,plan),"refuse to overwrite existing archive");
        Files.delete(conflict.toPath());
        long savings=Packing.replace(root,internal,plan);
        check(savings>0&&!text.exists()&&plan.zip.exists(),"verified compression releases bytes");
        Packing.Plan packed=Packing.inspect(root,plan.zip,now);
        check(packed!=null&&packed.packed && packed.plain.equals(text),"recognize our archive on next scan");
        Files.write(text.toPath(),new byte[]{1,2});
        rejected(()->Packing.replace(root,internal,packed),"ZIP restoration collision blocked");
        Files.delete(text.toPath());
        Packing.replace(root,internal,packed);
        check(Arrays.equals(Files.readAllBytes(text.toPath()),block)&&!plan.zip.exists(),"ZIP round trip lossless");
        Packing.Plan plain=Packing.inspect(root,text,now);
        Packing.replace(root,internal,plain);
        try(RandomAccessFile inj=new RandomAccessFile(plain.zip,"rw")){inj.seek(110);inj.write(new byte[100]);}
        Packing.Plan damaged=Packing.inspect(root,plain.zip,now);
        if(damaged!=null)rejected(()->Packing.replace(root,internal,damaged),"corrupt ZIP blocked");
        check(plain.zip.exists()&&!text.exists(),"damaged archive kept for recovery");
        File apk=write("Download/app.apk",new byte[0]);
        try(ZipOutputStream z=new ZipOutputStream(new FileOutputStream(apk))){
            z.putNextEntry(new ZipEntry("AndroidManifest.xml"));z.write(random);z.closeEntry();
        }
        apk.setLastModified(old);
        Review.Item found=report().groups.get(Review.APK).get(0);
        Vault.Entry before=v.move(found,installed);
        Vault reinstalled=new Vault(root,new File(internal,"fresh"));
        check(reinstalled.list().isEmpty(),"reinstall has no private journal");
        List<File> lost=reinstalled.missingRecords(report().recycleFolders);
        check(lost.size()==1 && lost.get(0).equals(before.held),"lost file recovered from folder pattern");
        Files.write(apk.toPath(),random);
        rejected(()->reinstalled.recover(lost.get(0),installed),"recovery cannot overwrite newer file");
        Files.delete(apk.toPath());
        check(reinstalled.recover(lost.get(0),installed).equals(apk) && FileGuard.apk(apk),"recovery only restores in parent directory");
        File fake=write("Download/.storage-keeper-untrusted/fake.pdf",random);
        rejected(()->reinstalled.recover(fake,installed),"ignore arbitrary hidden folders");
        File evil=write("Documents/a.csv.sk.zip",new byte[0]);
        try(ZipOutputStream z=new ZipOutputStream(new FileOutputStream(evil))){
            z.setComment(Packing.MARK+block.length);z.putNextEntry(new ZipEntry("../a.csv"));z.write(block);z.closeEntry();
        }
        check(Packing.inspect(root,evil,now)==null,"reject path traversal ZIP");
        check(!Review.inside(root,new File(root.getParentFile(),"Documents/test.csv")),"boundary outside root");
        check(!Review.inside(root,new File(root,"Documents/../Download/copy.jpg")),"noncanonical paths refused");
        check(FileGuard.recognizable("%PDF-1.7\nfile text".getBytes("UTF-8")),"personal document guard");
        check(Fmt.size(1000000).equals("1.00 MB"),"decimal units");
        File input=write("Documents/input.csv",random),output=write("Documents/output.zip",block);
        Review.Stamp in=new Review.Stamp(root,input),out=new Review.Stamp(root,output);
        Files.move(output.toPath(),new File(root,"Documents/moved.zip").toPath());
        rejected(()->in.removeAfterCheck(out),"survivor moved after verification blocks deletion");
        check(input.exists(),"source remains after losing verified ZIP");
        Files.write(output.toPath(),block);
        Review.Stamp out2=new Review.Stamp(root,output);
        Files.write(output.toPath(),new byte[]{1},StandardOpenOption.APPEND);
        rejected(()->in.removeAfterCheck(out2),"retained copy size changed during final check");
        Review.Stamp out3=new Review.Stamp(root,output);
        input.setLastModified(now);
        rejected(()->in.removeAfterCheck(out3),"modified input cannot be removed after validation");
        check(input.exists()&&output.exists(),"keep both files on late changes");
        rejected(()->out3.removeAfterCheck(out3),"never delete a file as its own duplicate");
        JournalTest.run(root,internal);
        GlideTest.run(root,internal);
        QuickTest.run(root,internal);
        AppReviewTest.run(root,internal);
    }
    public static void main(String[] args)throws Exception{
        Path base=Files.createTempDirectory(Paths.get(args[0]),"fixtures-");
        root=Files.createDirectory(base.resolve("shared")).toFile().getCanonicalFile();
        internal=Files.createDirectory(base.resolve("internal")).toFile().getCanonicalFile();
        try{run();System.out.println("ALL PASS: "+checks);}
        finally{
            try(java.util.stream.Stream<Path> all=Files.walk(base)){
                all.sorted(Comparator.reverseOrder()).forEach(p->{try{Files.delete(p);}catch(IOException ignored){}});
            }
        }
    }
}
