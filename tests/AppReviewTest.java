package cn.storage.keeper;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.stream.Stream;
import static cn.storage.keeper.RulesTest.check;
import static cn.storage.keeper.RulesTest.rejected;

/** Isolated, synthetic shared-storage fixtures. No device or real chat data needed. */
final class AppReviewTest {
    private static final String WX="com.tencent.mm",OTHER="cn.fixture.notepad";
    private static final Set<String> NONE=Collections.emptySet();
    private static final int MIN=64*1024;

    private static File put(File root,String path,byte[] bytes)throws IOException{
        File file=new File(root,path);
        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(),bytes);
        return file;
    }
    private static Set<String> paths(String... paths){
        return new HashSet<>(Arrays.asList(paths));
    }
    private static AppReview.Result scan(File volume,Set<String> owned,Set<String> marked,Set<String> excluded)throws IOException{
        return AppReview.scan(volume,WX,owned,marked,excluded,null);
    }
    // Compare the entire tree, not just the files reported by the scanner.
    private static Map<Path,List<Object>> snapshot(File root)throws IOException{
        Map<Path,List<Object>> tree=new HashMap<>();
        try(Stream<Path> stream=Files.walk(root.toPath())){
            for(Iterator<Path> it=stream.iterator();it.hasNext();){
                Path p=it.next();
                BasicFileAttributes a=Files.readAttributes(p,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
                tree.put(p,Arrays.asList(a.fileKey(),a.isDirectory(),a.lastModifiedTime(),
                        a.isRegularFile()?ByteBuffer.wrap(Files.readAllBytes(p)):null));
            }
        }
        return tree;
    }
    static void run(File shared,File internal)throws Exception{
        File suite=Files.createTempDirectory(shared.toPath(),".app-review-").toFile().getCanonicalFile();
        File aliases=new File(suite,"aliases");
        File alias=put(aliases,"Download/copy.jpg",RulesTest.bytes(MIN,91));
        File exported=new File(aliases,"Pictures/WeiXin/source.jpg");
        Files.createDirectories(exported.getParentFile().toPath());
        try{
            Files.createLink(exported.toPath(),alias.toPath());
        }catch(IOException|UnsupportedOperationException unavailable){System.out.println("SKIP hard link test: unavailable");}
        if(exported.exists()){
            AppReview.Result dedup=scan(aliases,NONE,NONE,NONE);
            check(dedup.files==1 && dedup.duplicates==0 && dedup.large.get(0).file.equals(exported),
                    "App review: hard links retain the source name, never count as extra space");
        }
        File volume=new File(suite,"locations"),copies=new File(suite,"copies"),group=new File(suite,"group");
        String[] paths={"Download/WeiXin/invoice.pdf","Pictures/WeChat/saved.jpg","Download/微信/audio.mp3",
                "tencent/MicroMsg/WeiXin/movie.mp4","tencent/MicroMsg/Download/archive.zip",
                "Android/media/com.tencent.mm/transfer.apk"};
        long visible=0;
        for(int i=0;i<paths.length;i++)visible+=put(volume,paths[i],RulesTest.bytes(MIN+100+i,17+i)).length();
        String extra="Documents/owned.pdf",note="Documents/notepad.pdf";
        File ownedFile=put(volume,extra,RulesTest.bytes(MIN+200,24));
        File otherFile=put(volume,note,RulesTest.bytes(MIN+201,25));
        String account="0123456789abcdef0123456789abcdef";
        String[] blocked={"Download/WeiXin/.hidden.pdf","Download/WeiXin/.private/a.jpg",
                "Download/WeiXin/unknown.xyz","Download/魏信/elsewhere.jpg","Download/WeiXin/no_suffix",
                "Download/WeiXin/EnMicroMsg.db","Download/WeiXin/index.sqlite","Pictures/WeChat/cache/a.jpg",
                "tencent/MicroMsg/"+account+"/image2/chat.jpg","Android/media/com.tencent.mm/MicroMsg/"+account+"/voice2/chat.mp3",
                "Android/media/com.tencent.mm/cache/snapshot.jpg","Android/data/com.tencent.mm/MicroMsg/Download/private.pdf",
                "Android/obb/com.tencent.mm/package.zip","com.tencent.mm/export.pdf","Android/media/"+OTHER+"/other.pdf",
                "Download/WeiXinFake/prefix.pdf","Download/QQ/other.pdf"};
        for(int i=0;i<blocked.length;i++)put(volume,blocked[i],RulesTest.bytes(MIN+300+i,30+i));
        Set<String> attributed=paths(extra,paths[0],blocked[11],blocked[12],blocked[13],blocked[14]);
        byte[] pdf=RulesTest.bytes(MIN,60),photo=RulesTest.bytes(1024*1024,61),tiny=RulesTest.bytes(MIN-1,62);
        File src=put(copies,"Download/WeiXin/report.pdf",pdf);
        File pic=put(copies,"Pictures/WeChat/original.jpg",photo);
        put(copies,"Download/微信/small.pdf",tiny);
        File copy1=put(copies,"Download/different.pdf",pdf),copy2=put(copies,"Documents/副本.pdf",pdf);
        File copy3=put(copies,"DCIM/Camera/image.jpg",photo),copy4=put(copies,"Pictures/elsewhere.jpg",photo);
        put(copies,"Download/small_copy.pdf",tiny);
        put(copies,"Documents/report.pdf",RulesTest.bytes(MIN,63));
        byte[] changed=photo.clone();changed[changed.length/2]^=1;
        put(copies,"Pictures/original.jpg",changed);
        put(copies,"Android/data/com.tencent.mm/export.pdf",pdf);
        put(copies,"Android/media/"+OTHER+"/image.jpg",photo);
        put(copies,"Download/.hidden/a.pdf",pdf);
        byte[] unrelated=RulesTest.bytes(MIN+900,64);
        put(copies,"Documents/unrelated.pdf",unrelated);put(copies,"Download/unrelated.pdf",unrelated);
        File first=put(group,"Download/微信/first.jpg",photo),second=put(group,"Pictures/WeChat/second.jpg",photo);
        File third=put(group,"DCIM/third.jpg",photo),fourth=put(group,"Pictures/fourth.jpg",photo);
        Map<Path,List<Object>> before=snapshot(suite);

        AppReview.Result r=scan(volume,NONE,NONE,NONE);
        check(!r.limited && r.files==paths.length && r.bytes==visible,
                "App review: current and legacy WeChat exports only, no private, hidden, cache, database or account paths");
        check(r.duplicates==0 && r.duplicateBytes==0 && r.pairs.isEmpty(),"App review: no matches from unrelated files");
        r=scan(volume,attributed,NONE,NONE);
        check(r.files==paths.length+1 && r.bytes==visible+ownedFile.length(),
                "App review: explicit ownership is additive, bounded to public storage and counted once");
        r=AppReview.scan(volume,OTHER,paths(note),NONE,NONE,null);
        check(r.files==2 && r.bytes==otherFile.length()+new File(volume,blocked[14]).length(),
                "App review: another package sees its own media and owned exports, not WeChat folders");
        r=scan(volume,attributed,paths(extra,paths[0]),paths("Pictures/WeChat",paths[3]));
        check(r.files==paths.length-3 && r.bytes==visible-new File(volume,paths[0]).length()
                        -new File(volume,paths[1]).length()-new File(volume,paths[3]).length(),
                "App review: marked paths and file or directory exclusions override attribution");

        r=scan(copies,NONE,NONE,NONE);
        check(!r.limited && r.files==3 && r.bytes==(long)pdf.length+photo.length+tiny.length,
                "App review: small exports counted, public comparison files excluded from target size");
        check(r.duplicates==4 && r.duplicateBytes==2L*pdf.length+2L*photo.length && r.pairs.size()==4,
                "App review: 64 KiB inclusive, skip smaller pairs, unrelated groups and same-name impostors");
        Map<File,File> expected=new HashMap<>();
        expected.put(copy1,src);expected.put(copy2,src);expected.put(copy3,pic);expected.put(copy4,pic);
        boolean exact=true;
        for(AppReview.Pair p:r.pairs)exact&=p.source.equals(expected.remove(p.copy));
        check(exact && expected.isEmpty(),"App review: renamed public copies use app sources, matching ends alone are insufficient");
        r=scan(copies,NONE,paths("Download/different.pdf"),paths("DCIM","Pictures/elsewhere.jpg"));
        check(r.duplicates==1 && r.duplicateBytes==pdf.length && r.pairs.size()==1 &&
                        src.equals(r.pairs.get(0).source) && copy2.equals(r.pairs.get(0).copy),
                "App review: protected and marked comparison files never enter a pair");
        r=scan(copies,NONE,paths("Pictures/WeChat/original.jpg"),paths("Download/WeiXin"));
        check(r.files==1 && r.bytes==tiny.length && r.duplicates==0 && r.pairs.isEmpty(),
                "App review: excluded anchors cannot turn two public files into an app match");
        r=scan(group,NONE,NONE,NONE);
        check(r.files==2 && r.bytes==2L*photo.length && r.duplicates==3 && r.duplicateBytes==3L*photo.length && r.pairs.size()==3,
                "App review: two app locations plus two public copies produce three extra files");
        Set<File> extras=new HashSet<>();
        boolean valid=true;
        for(AppReview.Pair p:r.pairs){
            valid&=(first.equals(p.source)||second.equals(p.source)) && !p.source.equals(p.copy) && extras.add(p.copy);
        }
        check(valid && extras.contains(third) && extras.contains(fourth) && (extras.contains(first)^extras.contains(second)),
                "App review: each extra path appears once and at least one app file is retained");
        Review.Progress cancel=new Review.Progress(){
            public void show(int files,int checked){}
            public boolean stopped(){return true;}
        };
        boolean stopped=false;
        try{AppReview.scan(copies,WX,NONE,NONE,NONE,cancel);}catch(InterruptedIOException expectedStop){stopped=true;}
        check(stopped,"App review: cancellation aborts the scan");
        check(before.equals(snapshot(suite)),"App review: normal and cancelled scans preserve names, identities, times and content");
        reviewedCopies(new File(suite,"manual"),Files.createTempDirectory(internal.toPath(),"app-review-").toFile());
    }
    private static File dated(File volume,String path,byte[] data,long modified)throws IOException{
        File f=put(volume,path,data);
        Files.setLastModifiedTime(f.toPath(),FileTime.fromMillis(modified));
        return f;
    }
    private static AppReview.Pair pair(AppReview.Result result,File copy){
        for(AppReview.Pair p:result.pairs)if(copy.equals(p.copy))return p;
        throw new AssertionError("Expected comparison for "+copy.getName());
    }
    private static AppReview.Pair choose(File volume,File copy)throws IOException{
        AppReview.Pair p=pair(scan(volume,NONE,NONE,NONE),copy);
        p.manual=p.candidate(volume,System.currentTimeMillis());
        if(p.manual==null)throw new AssertionError("Missing optional action for "+copy);
        return p;
    }
    private static void reviewedCopies(File volume,File storage)throws Exception{
        long now=System.currentTimeMillis(),initial=now-18*Review.DAY,old=now-10*Review.DAY;
        byte[] data=RulesTest.bytes(MIN+32,80),other=data.clone();
        other[other.length/2]^=1;
        String originalPath="Download/WeiXin/guide.pdf",copyPath="Download/guide (1).pdf";
        File src=dated(volume,originalPath,data,initial),copy=dated(volume,copyPath,data,old);
        File second=dated(volume,"Download/guide（2）.pdf",data,old);
        String[] readOnly={"Download/guide.pdf","Download/guide (0).pdf","Download/renamed (1).pdf",
                "Download/guide (3).jpg","Download/folder/guide (4).pdf","Documents/guide (5).pdf",
                "Download/微信/guide (6).pdf","Pictures/guide (7).pdf"};
        for(String path:readOnly)dated(volume,path,data,old);
        File recent=dated(volume,"Download/guide (8).pdf",data,now-Review.DAY);
        File earlier=dated(volume,"Download/guide (9).pdf",data,initial-Review.DAY);
        byte[] sensitive=RulesTest.bytes(MIN+64,81),media=RulesTest.bytes(MIN+96,82);
        dated(volume,"Download/WeiXin/合同.pdf",sensitive,initial);
        File secret=dated(volume,"Download/合同 (1).pdf",sensitive,old);
        dated(volume,"Android/media/"+WX+"/tune.mp3",media,initial);
        File fromMedia=dated(volume,"Download/tune (1).mp3",media,old);
        AppReview.Result result=scan(volume,NONE,NONE,NONE);
        AppReview.Pair p=pair(result,copy),p2=pair(result,second);
        Review.Item item=p.candidate(volume,now);
        check(item!=null && item.kind==Review.COPY && item.file.equals(copy) && src.equals(item.keep) &&
                Arrays.equals(item.hash,Review.digest(copy,Long.MAX_VALUE,null)) && p.manual==null,
                "App review: eligible numbered download stays read-only until the caller attaches its evidence");
        check(p2.candidate(volume,now)!=null,"App review: numbered download with full-width parentheses");
        boolean locked=true;
        for(String path:readOnly)locked&=pair(result,new File(volume,path)).candidate(volume,now)==null;
        check(locked,"App review: no unnumbered, renamed, nested, app-owned or non-download action");
        check(pair(result,recent).candidate(volume,now)==null && pair(result,earlier).candidate(volume,now)==null,
                "App review: recent copy and older-than-source copy are comparison only");
        check(pair(result,secret).candidate(volume,now)==null && pair(result,fromMedia).candidate(volume,now)==null,
                "App review: sensitive names and app-specific media anchors cannot authorize movement");
        AppReview.Pair owned=pair(scan(volume,paths(originalPath,copyPath),NONE,NONE),copy);
        check(owned.alsoSource && owned.candidate(volume,now)==null,
                "App review: an explicitly owned numbered download is not an extra to move");

        Set<String> installed=paths(WX),protectedNow=new HashSet<>();
        String id=UUID.randomUUID().toString();
        Vault vault=new Vault(volume,storage,(f,k,owner,tracked,purging)->{
            Vault.check(!QuickClean.excluded(volume,f,protectedNow)&&!QuickClean.excluded(volume,k,protectedNow));
        });
        rejected(()->vault.moveReviewed(p,installed,id),"App review: missing manual-action evidence blocks staging");
        p.manual=item;
        rejected(()->vault.moveReviewed(p,installed,""),"App review: reviewed moves require a batch id");
        p.manual=p2.candidate(volume,now);
        rejected(()->vault.moveReviewed(p,installed,id),"App review: another pair's evidence cannot be reused");
        p.manual=item;
        protectedNow.add("Download/WeiXin");
        rejected(()->vault.moveReviewed(p,installed,id),"App review: newly protected source blocks reviewed move");
        protectedNow.clear();protectedNow.add(copyPath);
        rejected(()->vault.moveReviewed(p,installed,id),"App review: newly protected download blocks reviewed move");
        protectedNow.clear();
        check(vault.list().isEmpty()&&src.isFile()&&copy.isFile(),"App review: denied actions preserve both files");
        Files.setLastModifiedTime(copy.toPath(),FileTime.fromMillis(now));
        rejected(()->p.candidate(volume,now),"App review: changed target stamp invalidates candidate");
        rejected(()->vault.moveReviewed(p,installed,id),"App review: stale selection cannot move a new download");
        Files.setLastModifiedTime(copy.toPath(),FileTime.fromMillis(old));
        AppReview.Pair changed=choose(volume,copy);
        dated(volume,copyPath,other,old);
        rejected(()->vault.moveReviewed(changed,installed,id),"App review: same-size, same-time copy changed after selection");
        dated(volume,originalPath,other,initial);
        rejected(()->vault.moveReviewed(changed,installed,id),"App review: even matching replacements must match the reviewed digest");
        dated(volume,copyPath,data,old);dated(volume,originalPath,data,initial);
        AppReview.Pair missing=choose(volume,copy);
        Files.delete(src.toPath());
        rejected(()->vault.moveReviewed(missing,installed,id),"App review: loss of the retained file protects the download");
        dated(volume,originalPath,data,initial);
        AppReview.Pair late=choose(volume,copy);
        Vault racing=new Vault(volume,storage,(f,k,owner,tracked,purging)->
                Files.setLastModifiedTime(k.toPath(),FileTime.fromMillis(now)));
        rejected(()->racing.moveReviewed(late,installed,id),"App review: late source change during final policy check blocks rename");
        check(src.isFile()&&copy.isFile()&&vault.list().isEmpty(),"App review: failed checks leave no active recycle entries");
        Files.setLastModifiedTime(src.toPath(),FileTime.fromMillis(initial));

        Vault.Entry entry=vault.moveReviewed(choose(volume,copy),installed,id);
        check(!copy.exists() && entry.held.isFile() && src.equals(entry.keep) && second.isFile() &&
                        Arrays.equals(data,Files.readAllBytes(src.toPath())),
                "App review: only the selected public copy moves, original and sibling stay intact");
        Vault reopened=new Vault(volume,storage);
        List<Vault.Entry> batch=Vault.batch(reopened.list(),id);
        check(batch.size()==1&&copy.equals(batch.get(0).original)&&src.equals(batch.get(0).keep),
                "App review: restart preserves reviewed batch and both paths");
        Vault.Entry held=batch.get(0);
        protectedNow.add(copyPath);
        rejected(()->vault.purge(held,installed),"App review: later protection vetoes permanent deletion");
        protectedNow.clear();
        dated(volume,originalPath,other,initial);
        rejected(()->vault.purge(held,installed),"App review: changed retained bytes block purge of the last matching copy");
        put(volume,copyPath,new byte[]{99});
        rejected(()->reopened.restore(held,installed),"App review: undo never overwrites a conflicting new download");
        check(held.record.isFile()&&held.held.isFile()&&copy.length()==1,
                "App review: blocked purge and undo keep the recovery record and both versions");
        Files.delete(copy.toPath());
        reopened.restore(held,installed);
        check(Arrays.equals(data,Files.readAllBytes(copy.toPath()))&&Arrays.equals(other,Files.readAllBytes(src.toPath()))
                        && !held.held.exists() && !held.record.exists() && reopened.list().isEmpty(),
                "App review: undo restores exact reviewed bytes without modifying the changed source");
        dated(volume,originalPath,data,initial);
        Vault.Entry confirmed=vault.moveReviewed(choose(volume,second),installed,UUID.randomUUID().toString());
        check(vault.purge(confirmed,installed)==data.length && !second.exists() && !confirmed.held.exists()
                        && src.isFile() && copy.isFile() && vault.list().isEmpty(),
                "App review: confirmed purge affects only one reviewed download with a verified survivor");
    }
}
