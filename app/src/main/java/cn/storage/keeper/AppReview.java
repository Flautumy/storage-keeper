package cn.storage.keeper;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** Read-only inventory of exported files. No traversal of internal app stores or account trees. */
final class AppReview {
    static final String WECHAT="com.tencent.mm";
    static final long MIN=64*1024;
    static final int IMAGE=0, VIDEO=1, AUDIO=2, DOCUMENT=3, ARCHIVE=4;
    static final String[] LABEL={"图片","视频","音频","文档","压缩包与安装包"};
    private static final Set<String> WX=new HashSet<>(Arrays.asList("weixin","wechat","微信","微信文件","微信图片","微信视频"));
    private static final Set<String> SKIP=new HashSet<>(Arrays.asList("cache","caches","temp","tmp","thumbnail","thumbnails","thumb","thumbs","backup","backups","micromsg","database","databases","shared_prefs","avatar","image2","voice2","videocache","appbrand","wxanewfiles","record","backupfiles","emojicon","emoji","wxfile","wallet","draft","drafts","chatroom","msg","msgattach","filecache","备份","聊天记录","草稿"));
    private static final Pattern ACCOUNT=Pattern.compile("(?i)([a-f0-9]{32,64}|wxid_.+|uin_[0-9]+)");
    private static final Pattern NUMBERED=Pattern.compile("^(.+?) ?(?:\\([1-9][0-9]{0,3}\\)|（[1-9][0-9]{0,3}）)(\\.[^.]+)$");
    private static final Map<String,Integer> TYPES=new HashMap<>();
    static{
        register(IMAGE,"jpg jpeg png webp gif heic heif avif bmp tiff tif");
        register(VIDEO,"mp4 mov mkv m4v avi webm mpg mpeg 3gp");
        register(AUDIO,"mp3 m4a aac flac wav opus ogg wma");
        register(DOCUMENT,"txt pdf csv doc docx xls xlsx ppt pptx odt ods md rtf wps dxf dwg psd ai eps max skp obj fbx stl step");
        register(ARCHIVE,"zip 7z rar tar gz tgz apk apks xapk");
    }
    private static void register(int type,String list){for(String ext:list.split(" "))TYPES.put(ext,type);}
    static final class Result {
        int files,skipped,duplicates,byOwner,checks,visited,protectedCount;
        long bytes,duplicateBytes,time;
        boolean limited,ownerUnavailable;
        final long[] sizes=new long[LABEL.length];
        final int[] counts=new int[LABEL.length];
        final List<Pair> pairs=new ArrayList<>();
        final List<Record> large=new ArrayList<>();
    }
    static final class Record {
        final File file;
        final long size,modified;
        final boolean source,owned;
        final int type;
        final Review.Stamp stamp;
        Record(File f,boolean belongs,boolean owner,int t,Review.Stamp stamp){
            file=f;this.stamp=stamp;source=belongs;owned=owner;type=t;
            size=stamp.before.size();modified=stamp.before.lastModifiedTime().toMillis();
        }
    }
    static final class Pair {
        final File source,copy;
        final long size,sourceDate,copyDate;
        final boolean alsoSource,sourceOwned;
        final Review.Stamp anchor,target;
        final byte[] hash;
        Review.Item manual;
        Pair(Record first,Record extra,byte[] hash){
            source=first.file;copy=extra.file;alsoSource=extra.source;sourceOwned=first.owned;
            anchor=first.stamp;target=extra.stamp;this.hash=hash;
            size=first.size;sourceDate=first.modified;copyDate=extra.modified;
        }
        // Optional manual action only on an extra numbered public download. Never auto-selected.
        Review.Item candidate(File root,long now)throws IOException{
            if(alsoSource || !root.equals(copy.getParentFile().getParentFile()) ||
               !QuickClean.downloads(root,copy) || !Review.stale(copyDate,now) || sourceDate<=0 || sourceDate>copyDate ||
               QuickClean.sensitive(source.getName()) || !Review.PUBLIC.contains(path(Review.rel(root,source)).split("/",2)[0]))return null;
            java.util.regex.Matcher m=NUMBERED.matcher(copy.getName());
            if(!m.matches() || !source.getName().equals(m.group(1)+m.group(2)))return null;
            anchor.verify();target.verify();
            Review.Item item=new Review.Item(Review.COPY,copy);
            item.keep=source;item.hash=hash;item.quickSource=target;item.quickKeep=anchor;
            return item;
        }
    }
    private final File root;
    private final String pkg;
    private final Set<String> owners,locked=new HashSet<>(),flagged=new HashSet<>();
    private final Review.Progress progress;
    private final Result out=new Result();
    private final Map<Long,List<Record>> groups=new HashMap<>();
    private final Map<Object,Record> identities=new LinkedHashMap<>();
    private final PriorityQueue<Record> top=new PriorityQueue<>((a,b)->Long.compare(a.size,b.size));
    private long budget=32_000_000_000L;
    private int retained;
    private AppReview(File base,String name,Set<String> owned,Set<String> marked,Set<String> excluded,Review.Progress progress)throws IOException{
        if(name==null||!name.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")||marked==null)throw new IOException("无法核对应用或媒体状态");
        root=base.getCanonicalFile();pkg=name;this.progress=progress;
        owners=new HashSet<>();
        for(String f:owned)owners.add(f.replace(File.separatorChar,'/'));
        for(String f:excluded)locked.add(path(f));
        for(String f:marked)flagged.add(path(f));
    }
    private static String path(String p){return Review.lower(p.replace(File.separatorChar,'/'));}
    static boolean wechatPath(String relative){
        String[] parts=path(relative).split("/",4);
        if(parts.length<2)return false;
        if(parts[0].equals("android"))return parts.length>=3&&parts[1].equals("media")&&parts[2].equals(WECHAT);
        if(parts[0].equals("tencent"))return parts.length>=3&&parts[1].equals("micromsg")&&(parts[2].equals("weixin")||parts[2].equals("download"));
        return Review.PUBLIC.contains(parts[0]) && WX.contains(parts[1]);
    }
    static Result scan(File root,String pkg,Set<String> owned,Set<String> marked,Set<String> excluded,Review.Progress progress)throws IOException{
        return new AppReview(root,pkg,owned,marked,excluded,progress).run();
    }
    private void tick()throws InterruptedIOException{
        if(Thread.currentThread().isInterrupted()||progress!=null&&progress.stopped())throw new InterruptedIOException();
        if(progress!=null)progress.show(out.visited,out.checks);
    }
    private Result run()throws IOException{
        tick();File[] dirs=root.listFiles();if(dirs==null)throw new IOException("无法读取共享存储");
        // App-specific media and legacy public exports are read-only, never action targets.
        walk(new File(root,"Android/media/"+pkg),true,0);
        if(WECHAT.equals(pkg)){
            walk(new File(root,"tencent/MicroMsg/WeiXin"),true,0);
            walk(new File(root,"tencent/MicroMsg/Download"),true,0);
        }
        Arrays.sort(dirs,(a,b)->Integer.compare(priority(a),priority(b)));
        for(File dir:dirs){
            if(!Review.PUBLIC.contains(Review.lower(dir.getName())))continue;
            walk(dir,false,0);
        }
        // Choose a single name for each underlying file before counting or matching it.
        // A download alias may have been encountered before the actual exported name.
        for(Record file:identities.values()){
            if(file.source){
                out.files++;out.bytes+=file.size;if(file.owned)out.byOwner++;
                out.sizes[file.type]+=file.size;out.counts[file.type]++;
                if(top.size()<20||top.peek().size<file.size){top.add(file);if(top.size()>20)top.poll();}
            }
            if(file.size>=MIN)groups.computeIfAbsent(file.size,k->new ArrayList<>()).add(file);
        }
        identities.clear();
        out.large.addAll(top);out.large.sort((a,b)->Long.compare(b.size,a.size));
        List<Long> order=new ArrayList<>(groups.keySet());order.sort(Collections.reverseOrder());
        for(Long size:order){
            tick();List<Record> part=groups.get(size);
            if(part.size()<2 || !hasSource(part))continue;
            compare(part);
            if(budget<=0){out.limited=true;break;}
        }
        tick();out.time=System.currentTimeMillis();return out;
    }
    private static int priority(File dir){String s=Review.lower(dir.getName());return Review.isDownload(s)?0:s.equals("pictures")?1:s.equals("dcim")?2:3;}
    private boolean blocked(String rel){
        for(String p=rel;;){
            if(locked.contains(p)||flagged.contains(p))return true;
            int end=p.lastIndexOf('/');if(end<0)return false;p=p.substring(0,end);
        }
    }
    private void walk(File dir,boolean known,int depth)throws IOException{
        tick();
        if(depth>14||out.visited>=120000||retained>=60000){out.limited=true;return;}
        if(!dir.isDirectory()||!Review.inside(root,dir))return;
        String folder=path(Review.rel(root,dir));
        if(blocked(folder)){out.protectedCount++;return;}
        File[] entries=dir.listFiles();if(entries==null){out.skipped++;return;}
        for(File f:entries){
            if(++out.visited>120000||retained>=60000){out.limited=true;return;}
            if((out.visited&63)==0)tick();
            String name=Review.lower(f.getName());
            if(name.startsWith(".")||SKIP.contains(name)||ACCOUNT.matcher(name).matches()||Files.isSymbolicLink(f.toPath()))continue;
            String rel=Review.rel(root,f).replace(File.separatorChar,'/');
            if(blocked(path(rel))){out.protectedCount++;continue;}
            boolean attributed=known || WECHAT.equals(pkg)&&wechatPath(rel);
            if(f.isDirectory()){walk(f,attributed,depth+1);continue;}
            int dot=name.lastIndexOf('.');if(dot<=0)continue;
            Integer type=TYPES.get(name.substring(dot+1));if(type==null)continue;
            boolean owned=owners.contains(rel),source=attributed||owned;
            if(!source && f.length()<MIN)continue;
            try{
                Review.Stamp stamp=new Review.Stamp(root,f);
                Record file=new Record(f,source,owned,type,stamp);
                if(file.size<=0)continue;
                Object id=stamp.before.fileKey();
                if(id==null)id=f.getAbsolutePath();
                Record old=identities.get(id);
                if(old==null || source&&!old.source || owned&&!old.owned)identities.put(id,file);
                retained=identities.size();
            }catch(IOException|SecurityException e){out.skipped++;}
        }
    }
    private static boolean hasSource(List<Record> list){for(Record r:list)if(r.source)return true;return false;}
    private void compare(List<Record> list)throws IOException{
        Map<String,List<Record>> samples=new HashMap<>();
        for(Record r:list){
            tick();
            try{
                r.stamp.verify();
                String key=Arrays.toString(Review.fingerprint(r.file));
                samples.computeIfAbsent(key,k->new ArrayList<>()).add(r);
            }catch(IOException|SecurityException e){out.skipped++;}
        }
        for(List<Record> subset:samples.values()){
            if(subset.size()<2||!hasSource(subset))continue;
            subset.sort((a,b)->{
                int d=Boolean.compare(b.source,a.source);
                if(d==0)d=Boolean.compare(b.owned,a.owned);
                if(d==0)d=Long.compare(a.modified,b.modified);
                return d!=0?d:a.file.compareTo(b.file);
            });
            Map<String,Record> bases=new HashMap<>();
            for(Record r:subset){
                tick();
                try{
                    if(r.size>budget){out.limited=true;continue;}
                    budget-=r.size;out.checks++;
                    byte[] hash=Review.digest(r.file,Long.MAX_VALUE,progress);
                    r.stamp.verify();
                    String key=Arrays.toString(hash);
                    Record first=bases.get(key);
                    if(first==null){if(r.source)bases.put(key,r);continue;}
                    if(Files.isSameFile(first.file.toPath(),r.file.toPath()))continue;
                    first.stamp.verify();
                    out.duplicates++;out.duplicateBytes+=r.size;
                    if(out.pairs.size()<600)out.pairs.add(new Pair(first,r,hash));
                    else out.limited=true;
                }catch(InterruptedIOException e){throw e;}catch(IOException|SecurityException e){out.skipped++;}
            }
        }
    }
}
