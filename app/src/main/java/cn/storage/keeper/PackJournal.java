package cn.storage.keeper;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/** Only work files registered in private storage may be offered for removal. */
final class PackJournal {
    private static void require(boolean ok)throws IOException{
        if(!ok)throw new IOException("临时文件或原件已变化，请重新检查");
    }
    private static BasicFileAttributes stat(File f)throws IOException{
        BasicFileAttributes a=Files.readAttributes(f.toPath(),BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        require(a.isRegularFile());
        return a;
    }
    private static String id(BasicFileAttributes a)throws IOException{
        // A FUSE provider can report mtime for creationTime. Prefer device/inode.
        if(a.fileKey()!=null)return "key:"+a.fileKey();
        require(a.creationTime().toMillis()>0);
        return "birth:"+a.creationTime();
    }
    private static String stamp(BasicFileAttributes a)throws IOException{
        return id(a)+"/"+a.size()+"/"+a.lastModifiedTime();
    }
    private static void paths(File root,File src,File temp)throws IOException{
        require(Review.inside(root,src) && Review.inside(root,temp)
                && src.getParentFile().equals(temp.getParentFile())
                && temp.getName().matches("\\.sk-work-[a-zA-Z0-9_-]+\\.part"));
        String name=src.getName();
        if(name.endsWith(Packing.SUFFIX))name=name.substring(0,name.length()-Packing.SUFFIX.length());
        require(Packing.allowed(root,new File(src.getParentFile(),name)));
    }
    private static File folder(File internal)throws IOException{
        File base=internal.getCanonicalFile(),dir=new File(base,"pack-work");
        require(Review.inside(base,dir));
        return dir;
    }
    static File begin(File root,File internal,File src,File temp)throws IOException{
        paths(root,src,temp);
        BasicFileAttributes source=stat(src),work=stat(temp);
        require(work.size()==0 && !Files.isSameFile(src.toPath(),temp.toPath()));
        File dir=folder(internal);
        require(dir.isDirectory() || dir.mkdirs());
        File record=new File(dir,UUID.randomUUID()+".job");
        require(record.createNewFile());
        try(FileOutputStream raw=new FileOutputStream(record);DataOutputStream out=new DataOutputStream(raw)){
            out.writeUTF(record.getName());
            out.writeUTF(src.getAbsolutePath());
            out.writeUTF(temp.getName());
            out.writeUTF(stamp(source));
            out.writeUTF(id(work));
            out.flush();raw.getFD().sync();
        }catch(IOException problem){record.delete();throw problem;}
        return record;
    }
    static List<Pending> list(File root,File internal){
        List<Pending> items=new ArrayList<>();
        try{
            File[] records=folder(internal).listFiles();
            if(records!=null)for(File f:records){
                if(!f.getName().matches("[a-f0-9-]{36}\\.job"))continue;
                try{items.add(new Pending(root,internal,f));}
                catch(IOException|RuntimeException ignored){ /* Uncertain ownership. Leave untouched. */ }
            }
        }catch(IOException|SecurityException ignored){}
        return items;
    }
    static final class Pending {
        final File src,temp;
        final long bytes;
        private final File root,internal,record;
        private final String recordStamp,sourceStamp,workStamp;

        private Pending(File root,File internal,File record)throws IOException{
            this.root=root;this.internal=internal;this.record=record;
            require(Review.inside(folder(internal),record));
            recordStamp=stamp(stat(record));
            String workId;
            try(DataInputStream in=new DataInputStream(new FileInputStream(record))){
                require(record.getName().equals(in.readUTF()));
                src=new File(in.readUTF());
                temp=new File(src.getParentFile(),in.readUTF());
                sourceStamp=in.readUTF();workId=in.readUTF();
                require(in.read()==-1);
            }
            paths(root,src,temp);
            require(recordStamp.equals(stamp(stat(record))) && sourceStamp.equals(stamp(stat(src))));
            BasicFileAttributes work=stat(temp);
            require(workId.equals(id(work)) && !Files.isSameFile(src.toPath(),temp.toPath()));
            bytes=work.size();workStamp=stamp(work);
        }
        void discard()throws IOException{
            Pending current=new Pending(root,internal,record);
            require(recordStamp.equals(current.recordStamp) && src.equals(current.src) && temp.equals(current.temp)
                    && sourceStamp.equals(current.sourceStamp) && workStamp.equals(current.workStamp));
            Files.delete(temp.toPath());
            Files.delete(record.toPath());
        }
    }
}
