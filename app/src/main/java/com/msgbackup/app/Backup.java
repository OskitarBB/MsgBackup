package com.msgbackup.app;

import android.content.Context;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.UUID;

final class Backup {
    static final int MANIFEST_MAX = 8 << 20;
    static final long FILE_MAX = BackupCipher.MAX;
    static final int RECORD_MAX = 5000;
    static final int FILE_COUNT_MAX = 1000;

    static File scratch(Context c) throws IOException {
        File base = new File(c.getCacheDir(), "backup-v1");
        if (!base.isDirectory() && !base.mkdirs()) throw new IOException("Espacio temporal");
        File[] abandoned = base.listFiles();
        if (abandoned != null) for (File f : abandoned) {
            if (System.currentTimeMillis() - f.lastModified() > 86400000L) clean(f);
        }
        File dir = new File(base, UUID.randomUUID().toString());
        if (!dir.mkdir()) throw new IOException("Espacio temporal");
        return dir;
    }
    static void clean(File f) {
        File[] children = f.listFiles();
        if (children != null) for (File child : children) clean(child);
        f.delete();
    }
    static String digest(InputStream in, OutputStream out, long bytes) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[65536];
        while (bytes > 0) {
            int n = in.read(buf, 0, (int)Math.min(bytes, buf.length));
            if (n <= 0) throw new EOFException();
            md.update(buf, 0, n);
            out.write(buf, 0, n);
            bytes -= n;
        }
        char[] digits = "0123456789abcdef".toCharArray();
        StringBuilder hash = new StringBuilder(64);
        for (byte b : md.digest()) hash.append(digits[(b & 255) >> 4]).append(digits[b & 15]);
        return hash.toString();
    }
    private static long validate(JSONArray rows, JSONArray files) throws Exception {
        if (rows.length() > RECORD_MAX || files.length() > FILE_COUNT_MAX) throw new IOException("Demasiados elementos");
        History.validateRows(rows);
        HashSet<String> seen = new HashSet<>();
        long bytes = 0;
        for (int i = 0; i < files.length(); i++) {
            JSONObject meta = files.getJSONObject(i);
            String hash = meta.getString("sha256");
            long size = meta.getLong("size");
            if (!hash.matches("[0-9a-f]{64}") || !seen.add(hash) || size < 0 || size > FILE_MAX)
                throw new IOException("Metadatos de archivo inválidos");
            bytes += size;
        }
        if (bytes > BackupCipher.MAX) throw new IOException("La selección supera 512 MiB");
        return bytes;
    }
    static File pack(Context c, File dir, JSONArray rows, JSONArray files) throws Exception {
        long total = validate(rows, files);
        JSONObject header = new JSONObject().put("version", 1).put("history", rows).put("media", files);
        byte[] manifest = header.toString().getBytes(StandardCharsets.UTF_8);
        if (manifest.length > MANIFEST_MAX || total + manifest.length + 4 > BackupCipher.MAX)
            throw new IOException("Selección demasiado grande");
        File payload = new File(dir, "payload");
        StoragePolicy policy=new StoragePolicy(c);policy.requireSpace(dir,total+manifest.length+4L);
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(policy.guarded(new FileOutputStream(payload),dir)))) {
            out.writeInt(manifest.length);
            out.write(manifest);
            for (int i = 0; i < files.length(); i++) {
                JSONObject meta = files.getJSONObject(i);
                String hash = meta.getString("sha256");
                try (InputStream in = Media.backupRead(c,hash)) {
                    if (!digest(in, out, meta.getLong("size")).equals(hash) || in.read() != -1)
                        throw new IOException("El archivo ha cambiado");
                }
            }
        }
        return payload;
    }
    private static final class Bounded extends InputStream {
        private final InputStream in;private long remaining;
        Bounded(InputStream in,long size){this.in=in;remaining=size;}
        @Override public int read()throws IOException{
            if(remaining==0)return -1;int b=in.read();if(b<0)throw new EOFException();remaining--;return b;
        }
        @Override public int read(byte[] b,int off,int len)throws IOException{
            if(len==0)return 0;if(remaining==0)return -1;
            int n=in.read(b,off,(int)Math.min(len,remaining));if(n<=0)throw new EOFException();remaining-=n;return n;
        }
    }
    static int[] unpack(Context c, File payload, File dir) throws Exception {
        JSONArray rows, files;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(payload)))) {
            int len = in.readInt();
            if (len < 1 || len > MANIFEST_MAX || len > payload.length() - 4) throw new IOException("Índice inválido");
            byte[] manifest = new byte[len];
            in.readFully(manifest);
            org.json.JSONTokener tokener = new org.json.JSONTokener(new String(manifest, StandardCharsets.UTF_8));
            Object value = tokener.nextValue();
            if (!(value instanceof JSONObject) || tokener.nextClean() != 0) throw new IOException("Índice inválido");
            JSONObject header = (JSONObject) value;
            if (header.getInt("version") != 1) throw new IOException("Versión incompatible");
            rows = header.getJSONArray("history");
            files = header.getJSONArray("media");
            long bytes = validate(rows, files);
            if (payload.length() != len + 4L + bytes) throw new IOException("Tamaño inválido");
            for (int i = 0; i < files.length(); i++) {
                JSONObject meta = files.getJSONObject(i);
                String hash = meta.getString("sha256");
                long length=meta.getLong("size");
                StoragePolicy policy=new StoragePolicy(c);policy.requireSpace(dir,StoragePolicy.encryptedBytes(length));
                MediaVault.Result result=MediaVault.write(c,new Bounded(in,length),new File(dir,hash));
                if(result.size!=length||!result.hash.equals(hash))throw new IOException("Huella inválida");
            }
        }
        int media = Media.restoreRows(c, files, dir);
        return new int[]{History.restoreRows(c, rows), media};
    }
    private Backup() { }
}
