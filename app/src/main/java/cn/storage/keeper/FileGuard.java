package cn.storage.keeper;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipFile;

/**
 * Selected magic-byte tests adapted to Java from h2non/filetype v1.1.3,
 * matchers/{image,audio,video,document,archive}.go (MIT, Tomas Aparicio).
 * See res/raw/third_party.txt. Additional conservative database and text checks.
 * Positive matches protect a file. A negative result never authorizes deletion.
 */
final class FileGuard {
    private FileGuard(){}
    private static boolean starts(byte[] buf,int offset,int... magic){
        if(buf.length<offset+magic.length)return false;
        for(int i=0;i<magic.length;i++)if((buf[offset+i]&255)!=magic[i])return false;
        return true;
    }
    private static boolean tag(byte[] buf,int offset,String tag){
        if(buf.length<offset+tag.length())return false;
        for(int i=0;i<tag.length();i++)if(buf[offset+i]!=tag.charAt(i))return false;
        return true;
    }
    static boolean protect(File file){
        try(DataInputStream stream=new DataInputStream(new BufferedInputStream(new FileInputStream(file)))){
            byte[] header=new byte[(int)Math.min(1024,file.length())];
            stream.readFully(header);
            return recognizable(header);
        }catch(IOException|SecurityException e){return true;}
    }
    static boolean recognizable(byte[] b){
        if(b.length<12)return true;
        if(starts(b,0,0xff,0xd8,0xff)||starts(b,0,0x89,0x50,0x4e,0x47)||tag(b,0,"GIF8")||
           tag(b,0,"BM")||tag(b,0,"8BPS")||tag(b,0,"RIFF")||tag(b,0,"MM*")||
           starts(b,0,0x4d,0x4d,0,42)||starts(b,0,0x49,0x49,42,0)||tag(b,4,"jP  "))return true;
        if(tag(b,4,"ftyp")||tag(b,4,"moov")||tag(b,4,"mdat")||tag(b,0,"FLV")||
           starts(b,0,26,69,223,163)||starts(b,0,0,0,1)||starts(b,0,0,0,0,1)||
           starts(b,0,0x30,0x26,0xb2,0x75)||tag(b,0,"ID3")||starts(b,0,0xff,0xfb)||
           starts(b,0,0xff,0xf1)||starts(b,0,0xff,0xf9)||tag(b,0,"OggS")||tag(b,0,"fLaC")||
           tag(b,0,"#!AMR")||tag(b,0,"MThd")||tag(b,0,"FORM"))return true;
        if(tag(b,0,"PK")||tag(b,0,"%PDF")||tag(b,0,"Rar!")||tag(b,0,"7z")||tag(b,257,"ustar")||
           starts(b,0,0xd0,0xcf,0x11,0xe0)||starts(b,0,0x1f,0x8b)||tag(b,0,"SQLite format")||
           tag(b,0,"SQLCipher")||tag(b,0,"AC10")||tag(b,0,"{\\rtf")||tag(b,0,"BEGIN:VCARD")||
           tag(b,0,"-----BEGIN")||starts(b,0,0xff,0xfe)||starts(b,0,0xfe,0xff))return true;
        // Plain text and UTF-8 documents can also be unsaved work.
        String s=new String(b,StandardCharsets.UTF_8);
        int nonprinting=0;
        for(int i=0;i<s.length();i++){
            char ch=s.charAt(i);
            if(ch==0xfffd || (Character.isISOControl(ch)&&!Character.isWhitespace(ch)))nonprinting++;
        }
        return nonprinting<=Math.max(1,s.length()/30);
    }
    static boolean apk(File f){
        try(ZipFile file=new ZipFile(f)){
            return file.getEntry("AndroidManifest.xml")!=null;
        }catch(IOException|RuntimeException e){return false;}
    }
}
