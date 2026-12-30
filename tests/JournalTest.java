package cn.storage.keeper;

import java.io.*;
import java.nio.file.*;
import static cn.storage.keeper.RulesTest.*;

final class JournalTest {
    static void run(File root,File internal)throws Exception{
        File src=write("Documents/未完成.csv",new byte[]{1,2,3}),dir=src.getParentFile();
        File work=File.createTempFile(".sk-work-",".part",dir);
        check(PackJournal.list(root,internal).isEmpty(),"ignore unregistered work files");
        rejected(()->PackJournal.begin(root,internal,new File(dir,"../Documents/"+src.getName()),work),"block traversal in work journal");
        File outside=write("DCIM/other.csv",new byte[]{1});
        File other=File.createTempFile(".sk-work-",".part",outside.getParentFile());
        rejected(()->PackJournal.begin(root,internal,outside,other),"reject job outside packing scope");
        rejected(()->PackJournal.begin(root,internal,src,other),"refuse other work directories");
        File record=PackJournal.begin(root,internal,src,work);
        Files.write(work.toPath(),new byte[2048]);
        PackJournal.Pending first=PackJournal.list(root,internal).get(0);
        check(first.src.equals(src)&&first.temp.equals(work)&&first.bytes==2048,"identify interrupted compression after restart");
        Files.write(work.toPath(),new byte[]{4});
        rejected(first::discard,"reject work changed after review");
        PackJournal.Pending second=PackJournal.list(root,internal).get(0);
        Files.write(src.toPath(),new byte[]{9,8});
        rejected(second::discard,"reject changed source");
        check(PackJournal.list(root,internal).isEmpty()&&work.exists(),"keep work when source metadata has changed");
        Files.delete(record.toPath());

        File zip=write("Download/test.csv.sk.zip",new byte[]{4,5});
        File part=File.createTempFile(".sk-work-",".part",zip.getParentFile());
        File job=PackJournal.begin(root,internal,zip,part);
        Files.write(part.toPath(),new byte[]{5});
        PackJournal.Pending restoring=PackJournal.list(root,internal).get(0);
        byte[] data=Files.readAllBytes(job.toPath());
        Files.write(job.toPath(),new byte[]{8},StandardOpenOption.APPEND);
        rejected(restoring::discard,"reject tampered private record");
        Files.write(job.toPath(),data);
        PackJournal.list(root,internal).get(0).discard();
        check(zip.isFile()&&src.isFile()&&!job.exists()&&!part.exists()&&work.exists()&&other.exists(),
                "confirmed removal only touches the registered copy and its journal");

        File retry=File.createTempFile(".sk-work-",".part",dir);
        PackJournal.begin(root,internal,src,retry);
        PackJournal.Pending selected=PackJournal.list(root,internal).get(0);
        File replacement=File.createTempFile("another-",".part",dir);
        Files.move(replacement.toPath(),retry.toPath(),StandardCopyOption.REPLACE_EXISTING);
        // NTFS may tunnel the replaced name's birth time. Exercise a distinct fallback identity.
        if(Files.readAttributes(retry.toPath(),java.nio.file.attribute.BasicFileAttributes.class).fileKey()==null)
            Files.setAttribute(retry.toPath(),"basic:creationTime",java.nio.file.attribute.FileTime.fromMillis(old));
        rejected(selected::discard,"reject replaced work file");
        check(PackJournal.list(root,internal).isEmpty()&&retry.isFile(),"never offer a same-name substitute");
    }
}
