package cn.storage.keeper;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/**
 * Single-file, reversible ZIP. Works only in Downloads and Documents, never in a running
 * app's directories. Estimate is a three-window trial, not a promise of actual savings.
 */
final class Packing {
    static final long RESERVE=512*Review.MB,MAX=4_000_000_000L;
    static final String SUFFIX=".sk.zip",MARK="StorageKeeper-1:";
    static final Set<String> TYPES=new HashSet<>(Arrays.asList(
        "txt","log","csv","tsv","json","ndjson","xml","sql","yaml","yml","dat","bin","pak","obb","cache","raw","bmp","svg","pdf","dxf","obj","stl","fbx","step","stp","bak","ply","psd","md","eps","rtf","db","html"));
    static class Plan {
        final File plain,zip;
        final long bytes,modified,estimated;
        final boolean packed;
        Plan(File f,boolean isZip,long size,long estimate){
            packed=isZip;bytes=size;modified=f.lastModified();estimated=estimate;
            plain=isZip?new File(f.getParentFile(),f.getName().substring(0,f.getName().length()-SUFFIX.length())):f;
            zip=isZip?f:new File(f.getParentFile(),f.getName()+SUFFIX);
        }
    }
    static boolean allowed(File root,File file)throws IOException{
        if(!Review.inside(root,file))return false;
        String[] split=Review.rel(root,file).replace(File.separatorChar,'/').split("/");
        if(split.length<2||!Review.isDownload(Review.lower(split[0]))&&!"documents".equals(Review.lower(split[0])))return false;
        for(String s:split)if(s.startsWith(".")||s.isEmpty())return false;
        String name=file.getName();
        return name.indexOf('\\')<0 && name.indexOf(':')<0 && name.getBytes(StandardCharsets.UTF_8).length<237
                && name.lastIndexOf('.')>0 && TYPES.contains(Review.lower(name.substring(name.lastIndexOf('.')+1)));
    }
    static Plan inspect(File root,File f,long now)throws IOException{
        if(!f.isFile() || !Review.inside(root,f))return null;
        if(f.getName().endsWith(SUFFIX) && f.getName().length()>SUFFIX.length()){
            try(ZipFile z=new ZipFile(f)){
                if(z.size()!=1 || z.getComment()==null || !z.getComment().startsWith(MARK))return null;
                ZipEntry e=z.entries().nextElement();
                Plan plan=new Plan(f,true,e.getSize(),f.length());
                if(!allowed(root,plan.plain) || !valid(e,plan,z))return null;
                return plan;
            }catch(IOException|RuntimeException bad){return null;}
        }
        long size=f.length();
        if(size<Review.MB || size>MAX || !Review.stale(f.lastModified(),now) || !allowed(root,f) || QuickClean.sensitive(Review.rel(root,f)))return null;
        if(new File(f.getParentFile(),f.getName()+SUFFIX).exists())return null;
        byte[] sample=new byte[49152],output=new byte[66000];
        long sum=0;
        try(RandomAccessFile input=new RandomAccessFile(f,"r")){
            for(int i=0;i<3;i++){
                input.seek((size-sample.length)*i/2);input.readFully(sample);
                Deflater d=new Deflater(5);
                try{
                    d.setInput(sample);d.finish();
                    int n=d.deflate(output);if(!d.finished())return null;sum+=n;
                }finally{d.end();}
            }
        }
        long estimate=Math.max(1_024,Math.round(size*(double)sum/(3*sample.length))+512);
        if(estimate>size*.82||f.length()!=size)return null;
        return new Plan(f,false,size,estimate);
    }
    private static boolean valid(ZipEntry e,Plan plan,ZipFile z){
        return !e.isDirectory() && e.getName().equals(plan.plain.getName()) && e.getSize()==plan.bytes
                && plan.bytes>=Review.MB && plan.bytes<=MAX && z.size()==1 && (MARK+plan.bytes).equals(z.getComment());
    }
    private static void check(boolean condition,String msg)throws IOException{if(!condition)throw new IOException(msg);}
    private static void running()throws IOException{check(!Thread.currentThread().isInterrupted(),"已取消，原件保留");}
    private static void space(File folder,long need)throws IOException{
        check(folder.getUsableSpace()>=RESERVE+need,"可用空间不足，需额外留出 512 MB 安全余量");
    }
    private static void verify(Plan plan,File plain,File archive)throws IOException{
        check(plain.length()==plan.bytes,"原件大小有变化");
        try(ZipFile z=new ZipFile(archive);DataInputStream input=new DataInputStream(new BufferedInputStream(new FileInputStream(plain)))){
            ZipEntry e=z.getEntry(plan.plain.getName());
            check(e!=null && valid(e,plan,z),"压缩包结构有变化");
            CRC32 crc=new CRC32();
            try(DataInputStream expanded=new DataInputStream(z.getInputStream(e))){
                byte[] a=new byte[131072],b=new byte[131072];
                for(long left=plan.bytes;left>0;left-=a.length){
                    running();int n=(int)Math.min(left,a.length);expanded.readFully(a,0,n);input.readFully(b,0,n);
                    check(Arrays.equals(a,b),"内容未通过校验");crc.update(a,0,n);
                }
                check(input.read()==-1 && expanded.read()==-1 && crc.getValue()==e.getCrc(),"压缩包校验失败");
            }
        }
    }
    // The user explicitly chooses to replace a file. Output is synced and checked before removing input.
    static long replace(File root,File internal,Plan p)throws IOException{
        File src=p.packed?p.zip:p.plain,dst=p.packed?p.plain:p.zip,dir=src.getParentFile();
        check(allowed(root,p.plain) && Review.inside(root,p.zip) && p.zip.getName().equals(p.plain.getName()+SUFFIX),"此目录不支持压缩");
        check(p.packed || !QuickClean.sensitive(Review.rel(root,p.plain)),"已跳过受保护的文件");
        check(src.isFile() && src.lastModified()==p.modified && src.length()==(p.packed?p.estimated:p.bytes),"文件有变化，请重新扫描");
        Review.Stamp source=new Review.Stamp(root,src);
        check(Files.notExists(dst.toPath(),LinkOption.NOFOLLOW_LINKS),"已有同名文件，未覆盖");
        space(dir,p.packed?p.bytes:p.estimated);
        File temp=File.createTempFile(".sk-work-",".part",dir);
        File record=null;
        boolean moved=false;
        try{
            record=PackJournal.begin(root,internal,src,temp);
            if(p.packed)unpack(p,temp);
            else pack(p,temp);
            running();
            check(p.packed || temp.length()<p.bytes*.90,"压缩收益不足 10%，已保留原件");
            source.verify();
            check(Files.notExists(dst.toPath(),LinkOption.NOFOLLOW_LINKS),"文件状态有变化，未替换原件");
            Files.move(temp.toPath(),dst.toPath());
            moved=true;
            // A failure here deliberately leaves both copies for recovery.
            Review.Stamp output=new Review.Stamp(root,dst);
            verify(p,p.plain,p.zip);
            running();
            long saving=p.plain.length()-p.zip.length();
            source.removeAfterCheck(output);
            return saving;
        }finally{
            if(moved && record!=null)record.delete();
            // Before publishing a result the source stays in place. Remove only our own
            // working copy when its recorded identity and the original can still be verified.
            if(!moved && record!=null){
                for(PackJournal.Pending item:PackJournal.list(root,internal)){
                    if(item.temp.equals(temp))try{item.discard();}catch(IOException ignored){}
                }
            }
        }
    }
    private static void pack(Plan p,File tmp)throws IOException{
        try(FileInputStream in=new FileInputStream(p.plain);FileOutputStream raw=new FileOutputStream(tmp);
            ZipOutputStream out=new ZipOutputStream(new BufferedOutputStream(raw))){
            out.setLevel(5);out.setComment(MARK+p.bytes);
            ZipEntry e=new ZipEntry(p.plain.getName());e.setTime(p.modified);out.putNextEntry(e);
            byte[] block=new byte[131072];long written=0;
            int n;
            while((n=in.read(block))!=-1){
                running();if(written%(2*1024*1024)<block.length)space(tmp.getParentFile(),3*Review.MB);
                written+=n;check(written<=p.bytes,"源文件已变大");
                out.write(block,0,n);
                if(tmp.length()>p.bytes*.9)throw new IOException("压缩收益不足 10%，已保留原件");
            }
            check(written==p.bytes,"文件状态有变化");out.closeEntry();out.finish();out.flush();raw.getFD().sync();
        }
    }
    private static void unpack(Plan p,File tmp)throws IOException{
        try(ZipFile z=new ZipFile(p.zip);FileOutputStream raw=new FileOutputStream(tmp)){
            ZipEntry e=z.getEntry(p.plain.getName());
            check(e!=null && valid(e,p,z),"压缩包结构有变化");
            CRC32 crc=new CRC32();
            try(InputStream in=z.getInputStream(e)){
                long written=0;int n;byte[] block=new byte[131072];
                while((n=in.read(block))!=-1){
                    running();if(written%(2*1024*1024)<block.length)space(tmp.getParentFile(),3*Review.MB);
                    written+=n;check(written<=p.bytes,"解压长度异常");
                    crc.update(block,0,n);raw.write(block,0,n);
                }
                check(written==p.bytes && crc.getValue()==e.getCrc(),"压缩包校验失败");
            }
            raw.getFD().sync();
            if(e.getTime()>0)tmp.setLastModified(e.getTime());
        }
    }
}
