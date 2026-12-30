package cn.storage.keeper;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** A private journal plus a hidden sibling folder. No data copy is needed on a nearly full volume. */
final class Vault {
    static final String PREFIX=".storage-keeper-";
    interface Policy {
        void verify(File original,File keep,String owner,boolean quick,boolean purging)throws IOException;
    }
    private final Policy policy;
    static final class Entry {
        final File original,held,record;
        final byte[] digest;
        final long bytes,time;
        final String owner;
        String batch="";
        final File keep;
        Entry(File original,File record,byte[] digest,long bytes,long time,String owner,File keep){
            this.original=original;this.record=record;this.digest=digest;this.bytes=bytes;this.time=time;
            this.owner=owner;this.keep=keep;
            File dir=new File(original.getParentFile(),PREFIX+record.getName().substring(0,36));
            held=new File(dir,original.getName());
        }
    }
    final File root,ledger;
    Vault(File root,File internal)throws IOException{
        this(root,internal,(f,k,o,q,p)->{});
    }
    Vault(File root,File internal,Policy policy)throws IOException{
        this.policy=policy;
        this.root=root.getCanonicalFile();this.ledger=new File(internal,"recycle");
        if(!ledger.isDirectory()&&!ledger.mkdirs())throw new IOException("回收站暂不可用");
    }
    static void check(boolean ok)throws IOException{
        if(!ok)throw new IOException("文件、来源或访问权限已变化，请重新检查");
    }
    private void safe(File f)throws IOException{
        check(Review.inside(root,f));
        String rel=Review.rel(root,f);
        for(String p:rel.replace(File.separatorChar,'/').split("/"))check(!p.startsWith("."));
        check(Review.PUBLIC.contains(Review.lower(rel.split(java.util.regex.Pattern.quote(File.separator),2)[0])) || Review.ownerOf(rel)!=null);
    }
    private void journal(Entry e)throws IOException{
        try(FileOutputStream out=new FileOutputStream(e.record);DataOutputStream data=new DataOutputStream(out)){
            data.writeUTF(e.original.getAbsolutePath());
            data.writeLong(e.bytes);data.writeLong(e.time);data.write(e.digest);
            data.writeUTF(e.owner==null?"":e.owner);
            data.writeUTF(e.keep==null?"":e.keep.getAbsolutePath());
            data.writeUTF(e.batch);
            data.flush();out.getFD().sync();
        }
    }
    List<Entry> list(){
        List<Entry> items=new ArrayList<>();
        File[] records=ledger.listFiles();
        if(records==null)return items;
        for(File record:records){
            if(!record.getName().matches("[a-f0-9-]{36}\\.bin"))continue;
            try(DataInputStream data=new DataInputStream(new FileInputStream(record))){
                File f=new File(data.readUTF());long bytes=data.readLong(),time=data.readLong();
                byte[] digest=new byte[32];data.readFully(digest);
                String owner=data.readUTF(),keep=data.readUTF();
                Entry e=new Entry(f,record,digest,bytes,time,owner.isEmpty()?null:owner,keep.isEmpty()?null:new File(keep));
                // 1.0.x records end immediately after the retained path.
                if(data.available()>0)e.batch=data.readUTF();
                if(!e.batch.isEmpty() && !e.batch.matches("[a-f0-9-]{36}"))continue;
                if(e.held.isFile() && Review.inside(root,e.held))items.add(e);
            }catch(IOException|SecurityException ignored){ /* Leave both file and index alone. */ }
        }
        items.sort((a,b)->Long.compare(b.time,a.time));return items;
    }
    static List<Entry> batch(List<Entry> entries,String id){
        List<Entry> result=new ArrayList<>();
        if(id!=null && !id.isEmpty())for(Entry e:entries)if(id.equals(e.batch))result.add(e);
        return result;
    }
    // An uninstall clears the private journal. Unindexed files can only be restored, never purged.
    List<File> missingRecords(List<File> folders){
        Set<File> indexed=new HashSet<>();
        for(Entry entry:list())indexed.add(entry.held);
        List<File> missing=new ArrayList<>();
        for(File folder:folders)try{
            File held=recoveryFile(folder);
            if(!indexed.contains(held))missing.add(held);
        }catch(IOException|RuntimeException ignore){}
        return missing;
    }
    private File recoveryFile(File folder)throws IOException{
        check(folder.getName().matches("\\.storage-keeper-[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}"));
        check(Review.inside(root,folder) && folder.isDirectory());
        File[] files=folder.listFiles();
        check(files!=null && files.length==1 && files[0].isFile() && !files[0].isHidden() && Review.inside(root,files[0]));
        safe(recoveryTarget(files[0]));
        return files[0];
    }
    static File recoveryTarget(File held){return new File(held.getParentFile().getParentFile(),held.getName());}
    File recover(File held,Set<String> installed)throws IOException{
        check(recoveryFile(held.getParentFile()).equals(held));
        File original=recoveryTarget(held);
        String owner=Review.ownerOf(Review.rel(root,original));
        check(owner==null || !installed.contains(owner));
        check(Files.notExists(original.toPath(),LinkOption.NOFOLLOW_LINKS));
        Files.move(held.toPath(),original.toPath());
        held.getParentFile().delete();
        return original;
    }
    Entry move(Review.Item item,Set<String> installed)throws IOException{
        return stage(item,installed,"",Collections.emptyMap(),null);
    }
    Entry moveQuick(Review.Item item,Set<String> installed,String batch,Map<String,Long> gone)throws IOException{
        check(batch!=null && batch.matches("[a-f0-9-]{36}"));
        QuickClean.recheck(root,item,gone);
        return stage(item,installed,batch,gone,null);
    }
    Entry moveReviewed(AppReview.Pair pair,Set<String> installed,String batch)throws IOException{
        check(batch!=null && batch.matches("[a-f0-9-]{36}") && pair!=null && pair.manual!=null);
        Review.Item verified=pair.candidate(root,System.currentTimeMillis());
        check(verified!=null && verified.file.equals(pair.manual.file) && verified.keep.equals(pair.manual.keep));
        return stage(verified,installed,batch,Collections.emptyMap(),pair);
    }
    private Entry stage(Review.Item item,Set<String> installed,String batch,Map<String,Long> gone,AppReview.Pair reviewed)throws IOException{
        File f=item.file;
        safe(f);check(item.unchanged());
        Review.Stamp source=new Review.Stamp(root,f),retained=null;
        String rel=Review.rel(root,f);
        check(!QuickClean.sensitive(rel)&&!AppReview.wechatPath(rel));
        if(item.kind==Review.LEFT)check(item.owner!=null && item.owner.equals(Review.ownerOf(rel))
                && !installed.contains(item.owner) && Review.tempFile(rel) && Review.stale(item.modified,System.currentTimeMillis())
                && !FileGuard.protect(f));
        else check(Review.ownerOf(rel)==null && QuickClean.downloads(root,f));
        if(item.kind==Review.APK)check(FileGuard.apk(f));
        if(item.kind==Review.COPY){
            check(item.keep!=null && item.hash!=null);
            safe(item.keep);
            retained=new Review.Stamp(root,item.keep);
            check(Review.equalFiles(f,item.keep));
        }
        byte[] hash=Review.digest(f,Long.MAX_VALUE,null);
        check(item.hash==null || Arrays.equals(item.hash,hash));
        File index=new File(ledger,UUID.randomUUID().toString()+".bin");
        Entry entry=new Entry(f,index,hash,item.bytes,System.currentTimeMillis(),item.owner,item.keep);
        entry.batch=batch;
        check(entry.held.getParentFile().mkdir());
        try{
            check(Review.inside(root,entry.held) && Files.notExists(entry.held.toPath(),LinkOption.NOFOLLOW_LINKS));
            journal(entry);
            if(reviewed!=null){reviewed.target.verify();reviewed.anchor.verify();}
            else if(!batch.isEmpty())QuickClean.recheck(root,item,gone);
            policy.verify(f,item.keep,item.owner,!batch.isEmpty(),false);
            source.verify();
            if(retained!=null)retained.verify();
            // Sibling rename only. No copy/delete fallback; no REPLACE_EXISTING.
            Files.move(f.toPath(),entry.held.toPath());
            return entry;
        }catch(IOException|RuntimeException failure){
            if(!entry.held.exists()){index.delete();entry.held.getParentFile().delete();}
            throw failure;
        }
    }
    void restore(Entry e,Set<String> installed)throws IOException{
        safe(e.original);
        check(e.owner==null || !installed.contains(e.owner));
        Review.Stamp held=new Review.Stamp(root,e.held);
        check(e.bytes==e.held.length() && Arrays.equals(e.digest,Review.digest(e.held,Long.MAX_VALUE,null)));
        held.verify();
        check(Files.notExists(e.original.toPath(),LinkOption.NOFOLLOW_LINKS));
        Files.move(e.held.toPath(),e.original.toPath());
        e.held.getParentFile().delete();e.record.delete();
    }
    long purge(Entry e,Set<String> installed)throws IOException{
        check(e.record.isFile() && Review.inside(root,e.held) && e.held.isFile() && e.held.length()==e.bytes);
        if(e.owner!=null)check(!installed.contains(e.owner));
        Review.Stamp held=new Review.Stamp(root,e.held),retained=null;
        check(Arrays.equals(e.digest,Review.digest(e.held,Long.MAX_VALUE,null)));
        if(e.keep!=null){
            safe(e.keep);retained=new Review.Stamp(root,e.keep);
            check(Review.equalFiles(e.held,e.keep));
        }
        safe(e.original);
        policy.verify(e.original,e.keep,e.owner,!e.batch.isEmpty(),true);
        held.removeAfterCheck(retained);
        e.held.getParentFile().delete();e.record.delete();
        return e.bytes;
    }
}
