package com.msgbackup.app;

import java.io.*;
import java.security.*;
import java.util.Arrays;
import javax.crypto.*;
import javax.crypto.spec.*;

/** MBK1 envelope. All lengths are big endian. Each frame authenticates its position
 * via its nonce. An authenticated empty final frame makes truncation detectable. */
final class BackupCipher {
    static final int MAGIC = 0x4d424b31;
    static final int FRAME = 65536;
    static final long MAX = 512L << 20;

    private static SecretKeySpec key(char[] password, byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, 310000, 256);
        try {
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            try { return new SecretKeySpec(key, "AES"); }
            finally { Arrays.fill(key, (byte) 0); }
        } finally { spec.clearPassword(); }
    }
    private static byte[] frame(Cipher cipher, int mode, SecretKeySpec key, int seq, byte[] data, int len)
            throws GeneralSecurityException {
        byte[] nonce = new byte[12];
        for (int i = 0; i < 4; i++) nonce[11-i] = (byte) (seq >>> (8*i));
        cipher.init(mode, key, new GCMParameterSpec(128, nonce));
        return cipher.doFinal(data, 0, len);
    }
    static void encrypt(InputStream in, OutputStream out, char[] password) throws Exception {
        DataOutputStream target = new DataOutputStream(out);
        byte[] salt = new byte[32];
        new SecureRandom().nextBytes(salt);
        SecretKeySpec key = key(password, salt);
        target.writeInt(MAGIC);
        target.write(salt);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        byte[] buf = new byte[FRAME];
        int seq = 0;
        long total = 0;
        while (true) {
            int len = 0;
            while (len < buf.length) {
                int n = in.read(buf, len, buf.length - len);
                if (n < 0) break;
                if (n == 0) throw new IOException("Lectura interrumpida");
                len += n;
            }
            if ((total += len) > MAX) throw new IOException("Copia demasiado grande");
            target.writeInt(len);
            target.write(frame(cipher, Cipher.ENCRYPT_MODE, key, seq++, buf, len));
            if (len == 0) break;
        }
        target.flush();
    }
    static void decrypt(InputStream in, OutputStream out, char[] password) throws Exception {
        DataInputStream src = new DataInputStream(in);
        if (src.readInt() != MAGIC) throw new IOException("Formato desconocido");
        byte[] salt = new byte[32];
        src.readFully(salt);
        SecretKeySpec key = key(password, salt);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        int seq = 0;
        long total = 0;
        byte[] buf = new byte[FRAME + 16];
        while (true) {
            int len = src.readInt();
            if (len < 0 || len > FRAME || (total += len) > MAX || seq > MAX / FRAME + 1)
                throw new IOException("Longitud inválida");
            src.readFully(buf, 0, len + 16);
            byte[] plain = frame(cipher, Cipher.DECRYPT_MODE, key, seq++, buf, len + 16);
            if (len == 0) {
                if (src.read() != -1) throw new IOException("Datos adicionales");
                return;
            }
            out.write(plain);
        }
    }
    private BackupCipher() { }
}
