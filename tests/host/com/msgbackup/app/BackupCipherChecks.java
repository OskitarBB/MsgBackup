package com.msgbackup.app;
import java.util.*;
import java.io.*;
import javax.crypto.AEADBadTagException;

public final class BackupCipherChecks {
    private static final char[] PASSWORD = "un ejemplo sintético de prueba".toCharArray();
    private static byte[] encrypt(byte[] plain) throws Exception {
        ByteArrayOutputStream archive = new ByteArrayOutputStream();
        BackupCipher.encrypt(new ByteArrayInputStream(plain),archive,PASSWORD);
        return archive.toByteArray();
    }
    private static byte[] open(byte[] archive, char[] password) throws Exception {
        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        BackupCipher.decrypt(new ByteArrayInputStream(archive),plain,password);
        return plain.toByteArray();
    }
    private static void reject(byte[] archive, char[] pass) throws Exception {
        try { open(archive,pass); throw new AssertionError("Archive accepted"); }
        catch (AEADBadTagException | IOException expected) { }
    }
    public static void main(String[] args) throws Exception {
        byte[] plain = new byte[150000];
        new Random(42).nextBytes(plain);
        byte[] sealed = encrypt(plain);
        if (!Arrays.equals(plain,open(sealed,PASSWORD))) throw new AssertionError("Round trip");
        if (Arrays.equals(sealed,encrypt(plain))) throw new AssertionError("Salt reuse");
        if (open(encrypt(new byte[0]),PASSWORD).length != 0) throw new AssertionError("Empty");
        reject(sealed,"otra contraseña".toCharArray());
        byte[] tampered = sealed.clone(); tampered[50] ^= 16; reject(tampered,PASSWORD);
        byte[] swapped = sealed.clone();
        int span = 4 + BackupCipher.FRAME + 16;
        System.arraycopy(sealed,36+span,swapped,36,span);
        System.arraycopy(sealed,36,swapped,36+span,span);
        reject(swapped,PASSWORD);
        reject(Arrays.copyOf(sealed,sealed.length - 20),PASSWORD);
        reject(Arrays.copyOf(sealed,sealed.length+1),PASSWORD);
        byte[] invalidLength = sealed.clone(); invalidLength[36] = 120; reject(invalidLength,PASSWORD);
        System.out.println("9 backup envelope checks passed");
    }
}
