package cn.cangguang.album;

import java.io.*;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.util.*;

public class VaultTest {
    interface Operation { void run() throws Exception; }
    static void rejected(Operation f) throws Exception {
        try { f.run(); throw new AssertionError("Unexpected success"); }
        catch(IOException | GeneralSecurityException ok) { }
    }
    static void check(boolean b) { if(!b) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        byte[] k=Vault.master();
        char[] p="中文 test 123".toCharArray();
        byte[] wrapped=Vault.wrap(p,k);
        check(Arrays.equals(k,Vault.unwrap(p,wrapped)));
        rejected(()->Vault.unwrap("incorrect".toCharArray(),wrapped));
        byte[] replacement=Vault.wrap("replacement".toCharArray(),k);
        check(Arrays.equals(k,Vault.unwrap("replacement".toCharArray(),replacement)));
        wrapped[35]^=1;
        rejected(()->Vault.unwrap(p,wrapped));
        System.out.println("Password setup, unlock, change, incorrect password, damaged key: OK");
        File dir=Files.createTempDirectory(new File("build").toPath(),"tests").toFile();
        Random rng=new Random(3421);
        File f=new File(dir,"one.vault");
        for(int length:new int[]{1,262143,262144,262145,1048576,33554439}) {
            byte[] data=new byte[length];
            rng.nextBytes(data);
            Vault.store(f,k,new ByteArrayInputStream(data),length,"video/mp4","示例.mp4",n->{});
            check(!new String(Files.readAllBytes(f.toPath()),"ISO-8859-1").contains(".mp4"));
            try(Vault.Reader r=new Vault.Reader(f,k)) {
                check(r.length==length && "示例.mp4".equals(r.name) && "video/mp4".equals(r.mime));
                for(int i=0;i<100;i++) {
                    int start=rng.nextInt(length), count=Math.min(70000,length-start);
                    byte[] out=new byte[count];
                    check(r.read(start,out,0,count)==count);
                    check(Arrays.equals(Arrays.copyOfRange(data,start,start+count),out));
                }
                check(r.read(length,new byte[1],0,1)==-1);
                check(Arrays.equals(data,r.stream().readAllBytes()));
            }
            rejected(()->new Vault.Reader(f,Vault.master()));
            try(RandomAccessFile a=new RandomAccessFile(f,"rw")){
                a.seek(a.length()-1);
                int b=a.read();
                a.seek(a.length()-1);
                a.write(b^2);
                try(Vault.Reader r=new Vault.Reader(f,k)) {
                    rejected(()->r.read(length-1,new byte[1],0,1));
                }
                a.setLength(a.length()-1);
                rejected(()->new Vault.Reader(f,k));
            }
            check(f.delete());
            System.out.println(length+" bytes: import, seek, export, tamper, truncation OK");
        }
        byte[] data=new byte[999999];
        rejected(()->Vault.store(f,k,new ByteArrayInputStream(data),data.length,"image/jpeg","x",n->{throw new InterruptedIOException();}));
        for (int n:new int[]{-1,0,1,1000000})
            rejected(()->Vault.store(f,k,new ByteArrayInputStream(data),n,"image/jpeg","x",v->{}));
        check(dir.list().length==0);
        check(dir.delete());
        System.out.println("Import cancellation, length mismatch, temporary file cleanup: OK");
    }
}
