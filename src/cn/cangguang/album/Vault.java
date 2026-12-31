package cn.cangguang.album;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

final class Vault {
    private static final int BLOCK = 256 * 1024, HEADER = 1024, TAG = 16;
    private static byte[] random(int n) {
        byte[] b = new byte[n];
        new SecureRandom().nextBytes(b);
        return b;
    }
    static byte[] master() { return random(32); }

    private static byte[] derive(char[] password, byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, 600000, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } finally { spec.clearPassword(); }
    }

    private static byte[] crypt(int mode, byte[] key, byte[] nonce, byte[] input, int n)
            throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        return c.doFinal(input, 0, n);
    }

    static byte[] wrap(char[] password, byte[] master) throws GeneralSecurityException {
        byte[] salt = random(16), nonce = random(12), kek = derive(password, salt);
        try {
            return ByteBuffer.allocate(76).put(salt).put(nonce)
                    .put(crypt(Cipher.ENCRYPT_MODE,kek,nonce,master,32)).array();
        } finally { Arrays.fill(kek, (byte)0); }
    }

    static byte[] unwrap(char[] password, byte[] data) throws GeneralSecurityException {
        if (data.length != 76) throw new GeneralSecurityException();
        byte[] salt = new byte[16], nonce = new byte[12], body = new byte[48];
        ByteBuffer.wrap(data).get(salt).get(nonce).get(body);
        byte[] kek = derive(password, salt);
        try { return crypt(Cipher.DECRYPT_MODE,kek,nonce,body,48); }
        finally { Arrays.fill(kek, (byte)0); }
    }

    // One independent, randomly derived AES key per file. Index zero is the header.
    private static byte[] fileKey(byte[] master, byte[] salt) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(master,"HmacSHA256"));
        return mac.doFinal(salt);
    }
    private static byte[] nonce(long index) { return ByteBuffer.allocate(12).putInt(1).putLong(index).array(); }

    interface Progress { void update(long bytes) throws IOException; }

    static void store(File dest, byte[] master, InputStream src, long length, String mime, String name,
                      Progress progress) throws Exception {
        if (length <= 0 || dest.exists()) throw new IOException();
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        DataOutputStream meta = new DataOutputStream(head);
        meta.writeLong(length);
        meta.writeUTF(mime);
        meta.writeUTF(name);
        if (head.size() > HEADER) throw new IOException();
        byte[] salt = random(32), key = fileKey(master, salt);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        File temp = new File(dest.getPath()+".part");
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(salt);
                out.write(crypt(Cipher.ENCRYPT_MODE,key,nonce(0),Arrays.copyOf(head.toByteArray(),HEADER),HEADER));
                DataInputStream in = new DataInputStream(src);
                byte[] block = new byte[BLOCK];
                long pos = 0;
                while (pos < length) {
                    int count = (int)Math.min(BLOCK,length-pos);
                    in.readFully(block,0,count);
                    digest.update(block,0,count);
                    out.write(crypt(Cipher.ENCRYPT_MODE,key,nonce(1+pos/BLOCK),block,count));
                    pos += count;
                    progress.update(pos);
                }
                if (in.read()!=-1) throw new IOException();
                out.getFD().sync();
            }
            byte[] original = digest.digest();
            try (Reader r = new Reader(temp, master)) {
                if (length!=r.length || !name.equals(r.name) || !mime.equals(r.mime)) throw new IOException();
                byte[] buf = new byte[BLOCK];
                for (long pos=0; pos<length;) {
                    int n = r.read(pos,buf,0,BLOCK);
                    digest.update(buf,0,n);
                    pos += n;
                    progress.update(length+pos);
                }
                if (!MessageDigest.isEqual(original,digest.digest())) throw new IOException();
            }
            Files.move(temp.toPath(),dest.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Arrays.fill(key,(byte)0);
            temp.delete();
        }
    }

    static final class Reader implements Closeable {
        private final RandomAccessFile file;
        private final byte[] key;
        private long cached = -1;
        private byte[] plain;
        final String name, mime;
        final long length;
        Reader(File path, byte[] master) throws IOException {
            file = new RandomAccessFile(path,"r");
            try {
                byte[] salt = new byte[32];
                file.readFully(salt);
                key = fileKey(master,salt);
                DataInputStream meta = new DataInputStream(new ByteArrayInputStream(decrypt(0,HEADER)));
                length = meta.readLong();
                mime = meta.readUTF();
                name = meta.readUTF();
                if (length<=0 || file.length()!=32+HEADER+TAG+length+TAG*((length-1)/BLOCK+1))
                    throw new IOException();
            } catch (Exception e) {
                file.close();
                throw new IOException(e);
            }
        }
        private byte[] decrypt(long index,int count) throws IOException {
            byte[] enc = new byte[count+TAG];
            file.readFully(enc);
            try { return crypt(Cipher.DECRYPT_MODE,key,nonce(index),enc,enc.length); }
            catch (GeneralSecurityException e) { throw new IOException(e); }
        }
        synchronized int read(long pos,byte[] out,int off,int size) throws IOException {
            if (pos<0 || size<0 || !file.getFD().valid()) throw new IOException();
            if (size==0) return 0;
            if (pos>=length) return -1;
            int total = (int)Math.min(size,length-pos);
            for (int i=0; i<total;) {
                long b = pos/BLOCK;
                if (cached!=b) {
                    file.seek(32+HEADER+TAG+b*(BLOCK+TAG));
                    plain = decrypt(b+1,(int)Math.min(BLOCK,length-b*BLOCK));
                    cached = b;
                }
                int offset = (int)(pos%BLOCK), n = Math.min(total-i,plain.length-offset);
                System.arraycopy(plain,offset,out,off+i,n);
                i+=n;
                pos+=n;
            }
            return total;
        }
        InputStream stream() {
            return new InputStream() {
                long pos;
                public int read(byte[] b,int off,int count) throws IOException {
                    int n = Reader.this.read(pos,b,off,count);
                    if (n>0) pos+=n;
                    return n;
                }
                public int read() throws IOException {
                    byte[] one = new byte[1];
                    return read(one,0,1)<0 ? -1 : one[0]&255;
                }
                public long skip(long n) {
                    long count = Math.max(0,Math.min(n,length-pos));
                    pos+=count;
                    return count;
                }
            };
        }
        public synchronized void close() throws IOException {
            file.close();
            Arrays.fill(key,(byte)0);
            if (plain!=null) Arrays.fill(plain,(byte)0);
        }
    }
}
