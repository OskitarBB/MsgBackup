package com.msgbackup.app;

import android.content.Context;
import java.io.*;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Each file has an independent random data key wrapped by Android Keystore.
 * Every frame authenticates its position and length; the empty final frame is mandatory. */
final class MediaVault {
    static final int MAGIC=0x4d564b31, FRAME=65536, WRAPPED=60;
    static final long MAX=StoragePolicy.FORMAT_MAX;
    private MediaVault(){}
    static final class Result {
        final String hash; final long size;
        Result(String h,long s){hash=h;size=s;}
    }
    private static String hex(byte[] bytes){
        StringBuilder out=new StringBuilder(bytes.length*2);
        for(byte b:bytes)out.append(Character.forDigit((b>>>4)&15,16)).append(Character.forDigit(b&15,16));
        return out.toString();
    }
    private static byte[] frame(Cipher cipher,int mode,SecretKeySpec key,int seq,int len,byte[] bytes,int count)throws Exception {
        byte[] nonce=ByteBuffer.allocate(12).putInt(0).putLong(seq).array();
        cipher.init(mode,key,new GCMParameterSpec(128,nonce));
        cipher.updateAAD(ByteBuffer.allocate(12).putInt(MAGIC).putInt(seq).putInt(len).array());
        return cipher.doFinal(bytes,0,count);
    }
    interface Limit {void check(long total)throws IOException;}
    static Result write(Context c,InputStream in,File target)throws Exception{
        return write(c,in,target,total->{});
    }
    static Result write(Context c,InputStream in,File target,Limit limit)throws Exception{
        StoragePolicy policy=new StoragePolicy(c);
        policy.requireSpace(target.getParentFile(),64);
        if(in==null)throw new IOException("Documento inaccesible");
        byte[] raw=new byte[32];new SecureRandom().nextBytes(raw);
        SecretKeySpec secret=new SecretKeySpec(raw,"AES");
        try(RandomAccessFile out=new RandomAccessFile(target,"rw")){
            out.setLength(0);out.writeInt(MAGIC);out.write(new byte[WRAPPED]);
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            byte[] buf=new byte[FRAME];long total=0;int seq=0;
            while(true){
                int len=0;
                while(len<FRAME){int n=in.read(buf,len,FRAME-len);if(n<0)break;if(n==0)throw new IOException("Lectura interrumpida");len+=n;}
                total+=len;if(total>MAX)throw new StoragePolicy.Limited("Archivo supera el formato local");
                limit.check(total);policy.requireSpace(target.getParentFile(),len+20L);
                digest.update(buf,0,len);out.writeInt(len);out.write(frame(cipher,Cipher.ENCRYPT_MODE,secret,seq++,len,buf,len));
                if(len==0)break;
            }
            String hash=hex(digest.digest());
            byte[] wrapped=Vault.seal(c,raw,"media-key:"+hash);
            if(wrapped.length!=WRAPPED)throw new IOException("Clave incompatible");
            limit.check(total);out.seek(4);out.write(wrapped);out.getFD().sync();
            return new Result(hash,total);
        }finally{Arrays.fill(raw,(byte)0);}
    }
    static InputStream open(Context c,File file,String hash,long size)throws IOException{
        DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(file)));
        try{
            if(in.readInt()!=MAGIC)throw new IOException("Archivo local incompatible");
            byte[] wrapped=new byte[WRAPPED];in.readFully(wrapped);
            byte[] raw=Vault.open(c,wrapped,"media-key:"+hash);
            try{
                if(raw.length!=32 || size<0 || size>MAX)throw new IOException("Metadatos incompatibles");
                return new Reader(in,new SecretKeySpec(raw,"AES"),hash,size);
            }finally{Arrays.fill(raw,(byte)0);}
        }catch(Exception e){try{in.close();}catch(IOException ignored){}throw new IOException("No se pudo abrir la copia protegida",e);}
    }
    private static final class Reader extends InputStream {
        final DataInputStream in;final SecretKeySpec key;final String hash;final long size;
        final Cipher cipher;final MessageDigest digest;
        byte[] plain=new byte[0];int pos=0,seq=0;long total=0;boolean last,closed,shortFrame;
        Reader(DataInputStream in,SecretKeySpec key,String hash,long size)throws Exception{
            this.in=in;this.key=key;this.hash=hash;this.size=size;
            cipher=Cipher.getInstance("AES/GCM/NoPadding");digest=MessageDigest.getInstance("SHA-256");
        }
        private boolean next()throws IOException{
            if(closed)throw new IOException("Copia cerrada");if(last)return false;
            try{
                int len=in.readInt();
                if(len<0||len>FRAME||total+len>size||(shortFrame&&len!=0)||seq>MAX/FRAME+1)throw new IOException("Trama inválida");
                byte[] data=new byte[len+16];in.readFully(data);
                Arrays.fill(plain,(byte)0);
                plain=frame(cipher,Cipher.DECRYPT_MODE,key,seq++,len,data,data.length);pos=0;
                if(len==0){
                    if(total!=size||in.read()!=-1||!hex(digest.digest()).equals(hash))throw new IOException("Integridad local incorrecta");
                    last=true;return false;
                }
                total+=len;digest.update(plain);shortFrame=len<FRAME;return true;
            }catch(Exception e){throw new IOException("Copia local dañada o inaccesible",e);}
        }
        @Override public int read(byte[] b,int off,int len)throws IOException{
            if(b==null)throw new NullPointerException();if(off<0||len<0||off>b.length-len)throw new IndexOutOfBoundsException();
            if(len==0)return 0;if(pos==plain.length&&!next())return -1;
            int n=Math.min(len,plain.length-pos);System.arraycopy(plain,pos,b,off,n);pos+=n;return n;
        }
        @Override public int read()throws IOException{byte[] one=new byte[1];int n=read(one,0,1);return n<0?-1:one[0]&255;}
        @Override public void close()throws IOException{closed=true;Arrays.fill(plain,(byte)0);in.close();}
    }
}
