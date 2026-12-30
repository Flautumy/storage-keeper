package cn.storage.keeper;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;
import java.util.regex.Pattern;

/** Conservative, read-only classifier. A match is evidence for review, not permission to delete. */
final class Review {
    static final long DAY=86_400_000L, MB=1_000_000L;
    static final int LEFT=0, COPY=1, APK=2, BIG=3, COUNT=4;
    static final String[] TITLES={"卸载残留","重复文件","旧安装包","大文件"};
    static final String[] HELP={
        "只列出包名目录中超过 7 天的缓存类临时文件。没有卸载记录的条目单独标为疑似，请核对来源。",
        "比对 1 MB 以上的公共文件和下载的 APK。相册、文档、录音等仅供比对，只列出下载目录中的副本。移入前再次逐字节核对。",
        "下载目录内超过 7 天的 APK 安装文件。它们可能仍有用，移除不会卸载应用。",
        "下载目录内超过 100 MB 的文件。大文件可能很重要，请确认另有备份或不再需要。"
    };
    static final Set<String> PUBLIC=new HashSet<>(Arrays.asList("download","downloads","pictures","movies","music","dcim","documents","podcasts","recordings"));
    private static final Pattern PACKAGE=Pattern.compile("[a-zA-Z][a-zA-Z0-9_]*(?:\\.[a-zA-Z][a-zA-Z0-9_]*){2,}");
    static final class Item {
        final int kind;
        final File file;
        final long bytes, modified;
        File keep;
        Stamp quickSource,quickKeep;
        byte[] hash;
        String owner;
        boolean known;
        Item(int type,File file) { this.kind=type; this.file=file; bytes=file.length(); modified=file.lastModified(); }
        boolean unchanged() {return file.isFile() && file.length()==bytes && file.lastModified()==modified;}
        String why(){
            if(kind==COPY)return "内容一致 · 保留另一份";
            if(kind==LEFT)return known?"已记录卸载 · 过期临时文件":"疑似残留 · 无卸载记录";
            if(kind==APK)return "下载已超过 7 天";
            return "大文件 · 请确认用途";
        }
    }
    static class Report {
        final List<List<Item>> groups=new ArrayList<>();
        final List<Item> quick=new ArrayList<>();
        boolean mediaUnknown,quickLimited;
        final List<Packing.Plan> packing=new ArrayList<>();
        final List<File> recycleFolders=new ArrayList<>();
        final Map<String,Long> folders=new HashMap<>();
        final PriorityQueue<Item> largest=new PriorityQueue<>((a,b)->Long.compare(a.bytes,b.bytes));
        long publicBytes;
        int files, skipped, checks, protectedDirs, protectedFiles;
        long time;
        boolean limited;
        Report(){for(int i=0;i<COUNT;i++)groups.add(new ArrayList<>());}
        long sum(int type){long total=0; for(Item i:groups.get(type))total+=i.bytes;return total;}
        int size(){int n=0;for(List<Item> l:groups)n+=l.size();return n;}
    }
    interface Progress { void show(int seen,int checked); boolean stopped(); }
    private final File root;
    private final Set<String> installed;
    private final Map<String,Long> removed;
    private final long now;
    private final Progress progress;
    private final Report report=new Report();
    private final Map<Long,List<File>> sizes=new HashMap<>();
    private int visits,trialCount;
    private Set<String> excluded=Collections.emptySet();
    private Set<String> marked=Collections.emptySet();
    Review marked(Set<String> files){
        if(files==null)report.mediaUnknown=true;
        else {marked=new HashSet<>();for(String p:files)marked.add(lower(p.replace('/',File.separatorChar)));}
        return this;
    }
    Review protect(Set<String> paths){
        excluded=new HashSet<>();for(String p:paths)excluded.add(lower(p.replace('/',File.separatorChar)));return this;
    }
    Review(File root,Set<String> installed,Map<String,Long> removed,long now,Progress progress)throws IOException{
        this.root=root.getCanonicalFile();this.installed=installed;this.removed=removed;this.now=now;this.progress=progress;
    }
    static String lower(String s){return s.toLowerCase(Locale.ROOT);}
    static boolean isDownload(String name){return name.equals("download") || name.equals("downloads");}
    static boolean validOwner(String s) {
        return s!=null && s.length()<200 && PACKAGE.matcher(s).matches() && !s.startsWith("com.android.") && !s.startsWith("android.");
    }
    static boolean inside(File root,File f)throws IOException {
        return f.getAbsolutePath().startsWith(root.getAbsolutePath()+File.separator)
            && f.getCanonicalFile().equals(f.getAbsoluteFile()) && !Files.isSymbolicLink(f.toPath());
    }
    // A successful read of an open descriptor does not mean its path still names that file.
    static final class Stamp {
        final File root,file;
        final BasicFileAttributes before;
        Stamp(File root,File file)throws IOException{
            this.root=root;this.file=file;before=read();
        }
        private BasicFileAttributes read()throws IOException{
            if(!inside(root,file))throw new IOException("文件路径有变化，已停止");
            BasicFileAttributes a=Files.readAttributes(file.toPath(),BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            if(!a.isRegularFile())throw new IOException("文件类型有变化，已停止");
            return a;
        }
        void verify()throws IOException{
            BasicFileAttributes after=read();
            if(before.size()!=after.size() || !before.lastModifiedTime().equals(after.lastModifiedTime())
                || !Objects.equals(before.fileKey(),after.fileKey())
                || (before.fileKey()==null && !before.creationTime().equals(after.creationTime())))
                throw new IOException("核对期间文件已变动，已停止");
        }
        void removeAfterCheck(Stamp survivor)throws IOException{
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            verify();
            if(survivor!=null){
                if(file.equals(survivor.file))throw new IOException("请保留一份原件");
                survivor.verify();
            }
            Files.delete(file.toPath());
        }
    }
    static boolean tempFile(String path) {
        String p=lower("/"+path.replace(File.separatorChar,'/'));
        return (p.contains("/cache/")||p.contains("/tmp/")||p.contains("/temp/")||p.contains("/caches/"))
            && (p.endsWith(".tmp")||p.endsWith(".cache")||p.endsWith(".temp"));
    }
    static boolean stale(long date,long now){return date>0 && date<now-7*DAY;}
    static String rel(File root,File f) {return f.getAbsolutePath().substring(root.getAbsolutePath().length()+1);}
    static String ownerOf(String rel) {
        String[] p=rel.replace(File.separatorChar,'/').split("/");
        if(p.length>=3 && validOwner(p[0]))return p[0];
        if(p.length>=5 && "Android".equals(p[0]) && "media".equals(p[1]) && validOwner(p[2]))return p[2];
        return null;
    }
    private void tick()throws InterruptedIOException{
        if(Thread.currentThread().isInterrupted() || progress!=null && progress.stopped())throw new InterruptedIOException("cancelled");
        if(progress!=null)progress.show(report.files,report.checks);
    }
    Report scan()throws IOException{
        File[] dirs=root.listFiles();
        if(dirs==null)throw new IOException("共享存储暂不可用");
        for(File dir:dirs){
            if(!dir.isDirectory() || dir.isHidden() || !inside(root,dir))continue;
            String name=dir.getName();
            if(PUBLIC.contains(lower(name)))walk(dir,null,isDownload(lower(name)),0);
            else if(name.equals("Android")){
                File media=new File(dir,"media");
                if(!inside(root,media))continue;
                File[] children=media.listFiles();
                if(children!=null)for(File folder:children) inspectFolder(folder);
                else if(media.exists())report.skipped++;
            } else inspectFolder(dir);
        }
        tick();
        ArrayList<Long> order=new ArrayList<>(sizes.keySet());
        order.sort(Collections.reverseOrder());
        for(long key:order) {
            tick();
            List<File> bucket=sizes.get(key);
            if(bucket.size()>1)compareGroup(bucket);
            else single(bucket.get(0));
        }
        for(List<Item> group:report.groups)group.sort((a,b)->Long.compare(b.bytes,a.bytes));
        QuickClean.prepare(root,report,removed,now,progress,excluded,marked);
        report.time=System.currentTimeMillis();
        return report;
    }
    Report checkRemoved(String name)throws IOException{
        if(validOwner(name) && removed.containsKey(name) && !installed.contains(name)){
            inspectFolder(new File(root,name));
            inspectFolder(new File(root,"Android/media/"+name));
        }
        report.time=System.currentTimeMillis();
        return report;
    }
    private void inspectFolder(File dir)throws IOException{
        if(!validOwner(dir.getName()) || !dir.isDirectory() || !inside(root,dir))return;
        if(installed.contains(dir.getName())) {report.protectedDirs++;return;}
        walk(dir,dir.getName(),false,0);
    }
    private void walk(File dir,String owner,boolean download,int depth)throws IOException{
        tick();
        if(excluded.contains(lower(rel(root,dir))))return;
        if(depth>16 || visits>=150000){report.limited=true;return;}
        File[] entries=dir.listFiles();
        if(entries==null){report.skipped++;return;}
        for(File f:entries){
            if(++visits>150000){report.limited=true;return;}
            if((visits&63)==0)tick();
            if(f.getName().startsWith(".")){
                if(f.getName().startsWith(Vault.PREFIX) && report.recycleFolders.size()<2500 && f.isDirectory() && inside(root,f))
                    report.recycleFolders.add(f);
                continue;
            }
            if(Files.isSymbolicLink(f.toPath()) || (!excluded.isEmpty() && excluded.contains(lower(rel(root,f)))))continue;
            if(f.isDirectory()){walk(f,owner,download,depth+1);continue;}
            if(!f.isFile())continue;
            if(!marked.isEmpty()&&marked.contains(lower(rel(root,f)))){report.protectedFiles++;continue;}
            long bytes=f.length(); report.files++;
            if(bytes<=0)continue;
            if(owner==null){
                String part=rel(root,f);
                String folder=part.substring(0,part.indexOf(File.separatorChar));
                report.publicBytes+=bytes;
                report.folders.put(folder,report.folders.getOrDefault(folder,0L)+bytes);
                if(bytes>=MB && (report.largest.size()<15||report.largest.peek().bytes<bytes)){
                    report.largest.add(new Item(BIG,f));if(report.largest.size()>15)report.largest.poll();
                }
            }
            if(owner==null && f.getName().endsWith(Packing.SUFFIX)){
                trial(f);
                continue;
            }
            if(owner!=null){
                if(!stale(f.lastModified(),now) || !tempFile(rel(root,f)))continue;
                Long when=removed.get(owner);
                if(when!=null && when < f.lastModified())continue;
                if(QuickClean.sensitive(rel(root,f)) || FileGuard.protect(f)){report.protectedFiles++;continue;}
                Item i=new Item(LEFT,f); i.known=when!=null; i.owner=owner; add(i);
            }else if(QuickClean.sensitive(rel(root,f)) || AppReview.wechatPath(rel(root,f))){
                report.protectedFiles++;
            }else if(bytes>=MB || download && lower(f.getName()).endsWith(".apk")){
                sizes.computeIfAbsent(bytes,n->new ArrayList<>()).add(f);
            }else if(download)single(f);
        }
    }
    private void add(Item i){
        List<Item> items=report.groups.get(i.kind);
        if(items.size()<2500)items.add(i);else report.limited=true;
    }
    private void single(File f){
        if(f.length()>=MB)trial(f);
        if(!QuickClean.downloads(root,f))return;
        if(lower(f.getName()).endsWith(".apk") && stale(f.lastModified(),now) && FileGuard.apk(f))add(new Item(APK,f));
        else if(f.length()>=100*MB)add(new Item(BIG,f));
    }
    private void trial(File f){
        try{
            boolean ready=f.getName().endsWith(Packing.SUFFIX);
            if(!ready && (!stale(f.lastModified(),now)||!Packing.allowed(root,f)))return;
            if(!ready && ++trialCount>240){report.limited=true;return;}
            if(report.packing.size()>=800){report.limited=true;return;}
            Packing.Plan p=Packing.inspect(root,f,now);
            if(p!=null)report.packing.add(p);
        }catch(IOException|RuntimeException e){report.skipped++;}
    }
    // Reading a pair of small windows is only an exclusion test. A matching result
    // is followed by a complete hash, then a byte comparison at each action.
    static byte[] fingerprint(File f)throws IOException{
        try(RandomAccessFile in=new RandomAccessFile(f,"r")){
            long len=in.length();
            int head=(int)Math.min(len,4096),tail=(int)Math.min(len-head,4096);
            byte[] sample=new byte[head+tail];
            in.readFully(sample,0,head);
            if(tail>0){in.seek(len-tail);in.readFully(sample,head,tail);}
            if(in.length()!=len)throw new IOException("扫描期间文件发生变化");
            return MessageDigest.getInstance("SHA-256").digest(sample);
        }catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    // Never offer the retained member of a duplicate set in another category.
    private void compareGroup(List<File> files)throws IOException{
        boolean movable=false;
        for(File f:files)if(QuickClean.downloads(root,f)){movable=true;break;}
        if(!movable){for(File f:files){tick();single(f);}return;}
        files.sort((a,b)->{
            int d=Boolean.compare(QuickClean.downloads(root,a),QuickClean.downloads(root,b));
            if(d==0)d=Boolean.compare(QuickClean.numbered(a),QuickClean.numbered(b));
            if(d==0)d=Long.compare(a.lastModified(),b.lastModified());
            return d==0?a.compareTo(b):d;
        });
        Map<String,List<File>> prefixes=new LinkedHashMap<>();
        for(File f:files){
            tick();
            try{
                String key=Arrays.toString(fingerprint(f));
                prefixes.computeIfAbsent(key,s->new ArrayList<>()).add(f);
            }catch(InterruptedIOException e){throw e;}catch(IOException | SecurityException e){report.skipped++;}
        }
        for(List<File> part:prefixes.values()){
            if(part.size()==1){single(part.get(0));continue;}
            Map<String,List<Item>> matches=new LinkedHashMap<>();
            for(File f:part){
                report.checks++; tick();
                try{
                    Item i=new Item(COPY,f);
                    i.hash=digest(f,Long.MAX_VALUE,progress);
                    if(!i.unchanged()){report.skipped++;continue;}
                    matches.computeIfAbsent(Arrays.toString(i.hash),s->new ArrayList<>()).add(i);
                }catch(InterruptedIOException e){throw e;}catch(IOException | SecurityException e){report.skipped++;}
            }
            for(List<Item> group:matches.values()){
                if(group.size()==1){single(group.get(0).file);continue;}
                // A separate third copy must never displace the exact unnumbered anchor.
                Map<File,File> members=new HashMap<>();Set<File> anchors=new HashSet<>();
                for(Item it:group)members.put(it.file,it.file);
                for(Item it:group){
                    File original=members.get(QuickClean.anchor(it.file));
                    if(original!=null){it.keep=original;anchors.add(original);}
                }
                File first=group.get(0).file;
                for(Item item:group){
                    if(item.file.equals(first)||anchors.contains(item.file))continue;
                    if(!QuickClean.downloads(root,item.file)){report.protectedFiles++;continue;}
                    if(item.keep==null)item.keep=first;
                    try{
                        if(Files.isSameFile(item.file.toPath(),item.keep.toPath()))continue;
                    }catch(IOException|SecurityException unreadable){report.skipped++;continue;}
                    add(item);
                }
            }
        }
    }
    static byte[] digest(File f,long limit,Progress progress)throws IOException{
        try(InputStream in=new FileInputStream(f)){
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            byte[] buf=new byte[128*1024];
            while(limit>0){
                if(Thread.currentThread().isInterrupted() || progress!=null&&progress.stopped())throw new InterruptedIOException();
                int n=in.read(buf,0,(int)Math.min(limit,buf.length));
                if(n<0)break;
                digest.update(buf,0,n);limit-=n;
            }
            return digest.digest();
        }catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    static boolean equalFiles(File a,File b)throws IOException{
        if(!a.isFile() || !b.isFile() || a.length()!=b.length() || Files.isSameFile(a.toPath(),b.toPath()))return false;
        try(DataInputStream x=new DataInputStream(new FileInputStream(a));DataInputStream y=new DataInputStream(new FileInputStream(b))){
            byte[] p=new byte[65536],q=new byte[65536];
            for(long left=a.length();left>0;left-=p.length){
                int n=(int)Math.min(p.length,left);
                x.readFully(p,0,n);y.readFully(q,0,n);
                if(!Arrays.equals(p,q))return false;
            }
            return x.read()==-1 && y.read()==-1;
        }
    }
}
