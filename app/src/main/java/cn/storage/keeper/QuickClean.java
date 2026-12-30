package cn.storage.keeper;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;

/** A positive list separate from the much broader manual review results. */
final class QuickClean {
    private static final Pattern NUMBERED=Pattern.compile("^(.+?) ?(?:\\([1-9][0-9]{0,3}\\)|（[1-9][0-9]{0,3}）)(\\.apk)$",Pattern.CASE_INSENSITIVE);
    private static final Pattern PRIVATE=Pattern.compile("(?iu)(wechat|weixin|micromsg|com\\.tencent\\.|file_?recv|tencent|wecom|dingtalk|whatsapp|telegram|back[ _-]?up|archive|restore|private|passport|personal|invoice|contract|important|favorite|project|vault|savegame|wallet|design|export|draft|钉钉|微信|聊天|备份|收藏|存档|项目|工程|源文件|重要|工作|合同|发票|图纸|方案|设计|客户|相册|录音|证件|加密|私密|文档|保留|勿删|别删|不要删|密码|订单|账单|病历|(^|[/\\\\_ ])qq([/\\\\_. ]|$))");
    static boolean sensitive(String path){
        return PRIVATE.matcher(path).find() || path.matches("(?s).*[\\p{Cc}\\p{Cf}].*");
    }
    static boolean numbered(File f){return NUMBERED.matcher(f.getName()).matches();}
    static File anchor(File f){
        Matcher match=NUMBERED.matcher(f.getName());
        if(!match.matches())return null;
        File keep=new File(f.getParentFile(),match.group(1)+match.group(2));
        return numbered(keep)?null:keep;
    }
    static boolean excluded(File root,File f,Set<String> excluded){
        if(f==null)return false;
        if(!f.getAbsolutePath().startsWith(root.getAbsolutePath()+File.separator))return true;
        String path=Review.lower(Review.rel(root,f));
        for(String p:excluded){
            String guard=Review.lower(p.replace('/',File.separatorChar));
            if(path.equals(guard)||path.startsWith(guard+File.separator))return true;
        }
        return false;
    }
    static boolean downloads(File root,File f){
        String path=Review.rel(root,f);
        int end=path.indexOf(File.separatorChar);
        return end>0 && Review.isDownload(Review.lower(path.substring(0,end))) && !sensitive(path);
    }
    // A .zip renamed to .apk or a user document with a misleading suffix is not sufficient.
    private static boolean installer(File f)throws IOException{
        try(ZipFile z=new ZipFile(f)){
            ZipEntry manifest=z.getEntry("AndroidManifest.xml"),dex=z.getEntry("classes.dex");
            if(manifest==null || dex==null || dex.getSize()<112 || manifest.getSize()<16)return false;
            try(DataInputStream xml=new DataInputStream(z.getInputStream(manifest));DataInputStream code=new DataInputStream(z.getInputStream(dex))){
                return xml.readInt()==0x03000800 && code.readInt()==0x6465780a;
            }
        }
    }
    static boolean pair(File root,Review.Item item,long now)throws IOException{
        File f=item.file,keep=item.keep;
        if(item.kind!=Review.COPY || item.hash==null || keep==null || item.owner!=null || !item.unchanged()
            || !Review.inside(root,f)||!Review.inside(root,keep)||!downloads(root,f)
            || !f.getParentFile().equals(keep.getParentFile()) || !root.equals(f.getParentFile().getParentFile()))return false;
        Matcher m=NUMBERED.matcher(f.getName());
        if(!m.matches() || !keep.getName().equals(m.group(1)+m.group(2)) || numbered(keep)
            || !Review.stale(item.modified,now) || !Review.stale(keep.lastModified(),now)
            || keep.lastModified()>item.modified || !keep.isFile() || keep.length()!=item.bytes
            || Files.isSameFile(f.toPath(),keep.toPath()))return false;
        return installer(f);
    }
    static boolean qualifies(File root,Review.Item item,Map<String,Long> gone,long now)throws IOException{
        if(item.kind==Review.COPY)return pair(root,item,now);
        if(item.kind!=Review.LEFT || !item.known || item.owner==null || item.keep!=null ||
            !item.unchanged() || sensitive(Review.rel(root,item.file)))return false;
        Long removed=gone.get(item.owner);
        return removed!=null && GlideEvidence.matches(root,item.file,item.owner,removed,now);
    }
    static void prepare(File root,Review.Report report,Map<String,Long> gone,long now,Review.Progress progress,Set<String> protectedPaths,Set<String> marked)throws IOException{
        if(report.limited || report.mediaUnknown)return;
        int work=0;
        for(int type:new int[]{Review.COPY,Review.LEFT})for(Review.Item item:report.groups.get(type)){
            if(progress!=null&&progress.stopped())throw new InterruptedIOException();
            if(type==Review.COPY&&!numbered(item.file) || type==Review.LEFT&&!item.known)continue;
            if(type==Review.LEFT){
                File log=new File(item.file.getParentFile(),"journal");
                if(excluded(root,log,protectedPaths)||marked.contains(Review.lower(Review.rel(root,log))))continue;
            }
            if(++work>500){report.quickLimited=true;return;}
            try{
                if(!qualifies(root,item,gone,now))continue;
                Review.Stamp src=new Review.Stamp(root,item.file);
                if(item.kind==Review.LEFT)item.hash=Review.digest(item.file,Long.MAX_VALUE,progress);
                src.verify();
                if(!item.unchanged())continue;
                item.quickSource=src;
                if(item.keep!=null)item.quickKeep=new Review.Stamp(root,item.keep);
                report.quick.add(item);
            }catch(InterruptedIOException cancelled){throw cancelled;}
            catch(IOException|RuntimeException e){report.skipped++;}
        }
    }
    static void recheck(File root,Review.Item item,Map<String,Long> removed)throws IOException{
        Vault.check(item.quickSource!=null && item.hash!=null && item.quickSource.file.equals(item.file));
        item.quickSource.verify();
        if(item.keep!=null){
            Vault.check(item.quickKeep!=null && item.quickKeep.file.equals(item.keep));
            item.quickKeep.verify();
        }
        Vault.check(qualifies(root,item,removed,System.currentTimeMillis()));
    }
}
