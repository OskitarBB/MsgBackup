package com.msgbackup.app;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import org.json.*;
import java.io.*;
import java.security.*;
import java.util.*;

public final class Media {
    private static final long MAX = 256L * 1024 * 1024;
    private static final Object LOCK = new Object();
    private static final String TABLE = "items";
    private static final String[] COLS = {"sha256","name","mime","size","date","status","favorite"};
    private static Helper helper;
    private final Context ctx;
    public Media(Context context) { ctx = context.getApplicationContext(); }
    private SQLiteDatabase db() {
        synchronized (LOCK) {
            if (helper == null) helper = new Helper(ctx);
            return helper.getWritableDatabase();
        }
    }
    private static class Helper extends SQLiteOpenHelper {
        Helper(Context c) { super(c,"media.db",null,1); }
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE items(sha256 TEXT PRIMARY KEY,name TEXT NOT NULL,mime TEXT NOT NULL,size INTEGER NOT NULL,date INTEGER NOT NULL,status INTEGER NOT NULL,favorite INTEGER NOT NULL)");
            db.execSQL("CREATE INDEX item_date ON items(date DESC)");
        }
        public void onUpgrade(SQLiteDatabase db,int old,int next) { throw new IllegalStateException("Versión de catálogo incompatible"); }
    }
    public static final class Item {
        public final String hash,name,mime;
        public final long size,date;
        public final boolean status,favorite;
        Item(Cursor c) {
            hash=c.getString(0); name=c.getString(1); mime=c.getString(2); size=c.getLong(3);
            date=c.getLong(4); status=c.getInt(5)!=0; favorite=c.getInt(6)!=0;
        }
        JSONObject json() throws JSONException {
            return new JSONObject().put("sha256",hash).put("name",name).put("mime",mime).put("size",size)
                .put("date",date).put("status",status).put("favorite",favorite);
        }
    }
    public List<Item> list(boolean statuses,String search) {
        List<Item> items=new ArrayList<>();
        String where = (statuses ? "status=1 AND " : "") + "instr(lower(name),lower(?))>0";
        try(Cursor c=db().query(TABLE,COLS,where,new String[]{search==null?"":search},null,null,"date DESC,name,sha256")) {
            while(c.moveToNext()) items.add(new Item(c));
        }
        return items;
    }
    public Item get(String hash) {
        try(Cursor c=db().query(TABLE,COLS,"sha256=?",new String[]{hash},null,null,null)) {
            return c.moveToFirst()? new Item(c):null;
        }
    }
    public int count() {
        try(Cursor c=db().rawQuery("SELECT count(*) FROM items",null)) {c.moveToFirst();return c.getInt(0);}
    }
    private File dir() {
        File dir=new File(ctx.getFilesDir(),"media");
        if(!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IllegalStateException("Almacenamiento no disponible");
        return dir;
    }
    public File file(String hash) {
        if(hash==null || !hash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Identificador inválido");
        return new File(dir(),hash);
    }
    public static String kind(String mime) {
        if(mime.startsWith("image/")) return "Imágenes";
        if(mime.startsWith("video/")) return "Videos";
        if(mime.startsWith("audio/")) return "Audios";
        if(mime.matches(".*(zip|compressed|rar|tar|gzip|7z).*")) return "Comprimidos";
        return "Documentos";
    }
    private static String cleanName(String name) {
        String safe=name==null?"":name.replaceAll("[\\p{Cntrl}\\p{Cf}/\\\\]","_").trim();
        if(safe.isEmpty() || safe.equals(".") || safe.equals("..")) return "Archivo";
        return safe.substring(0,Math.min(180,safe.length()));
    }
    private static String cleanMime(String mime,String name) {
        String normalized=mime==null?"":mime.toLowerCase(Locale.ROOT);
        if(normalized.equals("application/octet-stream") || !validMime(normalized)){
            int dot=name.lastIndexOf('.');
            normalized=dot<0 ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot+1).toLowerCase(Locale.ROOT));
        }
        return validMime(normalized)?normalized:"application/octet-stream";
    }
    private static boolean validMime(String mime) {
        return mime!=null && mime.length()<=127 && mime.matches("[a-z0-9][a-z0-9.+_-]*/[a-z0-9][a-z0-9.+_-]*");
    }
    public String importUri(Uri uri,boolean status) throws Exception {
        if(uri==null || !"content".equals(uri.getScheme()) || (ctx.getPackageName()+".files").equals(uri.getAuthority())) throw new IOException("Origen inválido");
        ContentResolver r=ctx.getContentResolver();
        String name="Archivo";
        try(Cursor c=r.query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
            if(c!=null && c.moveToFirst()) name=c.getString(0);
        }
        try(InputStream in=r.openInputStream(uri)) {
            return importStream(in,name,r.getType(uri),status,System.currentTimeMillis(),false);
        }
    }
    private static String copyDigest(InputStream in,File out) throws Exception {
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        long n=0;
        if(in==null) throw new IOException("Documento inaccesible");
        try(FileOutputStream sink=new FileOutputStream(out)) {
            byte[] buffer=new byte[65536]; int read;
            while((read=in.read(buffer))!=-1) {
                n+=read; if(n>MAX) throw new IOException("Máximo de 256 MiB por archivo");
                digest.update(buffer,0,read); sink.write(buffer,0,read);
            }
            sink.getFD().sync();
        }
        StringBuilder hex=new StringBuilder(64);
        for(byte b:digest.digest()) hex.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
        return hex.toString();
    }
    public String importStream(InputStream in,String name,String mime,boolean status,long date,boolean favorite) throws Exception {
        name=cleanName(name); mime=cleanMime(mime,name);
        if(status && !(mime.startsWith("image/")||mime.startsWith("video/"))) throw new IOException("Selecciona una imagen o un video");
        synchronized(LOCK) {
            File tmp=File.createTempFile("copy_",".part",ctx.getCacheDir());
            try {
                String hash=copyDigest(in,tmp);
                ContentValues row=values(hash,name,mime,tmp.length(),date,status,favorite);
                List<File> created=new ArrayList<>();
                try { install(row,tmp,created); } catch(Exception e) { for(File f:created) f.delete(); throw e; }
                return hash;
            } finally {tmp.delete();}
        }
    }
    private static ContentValues values(String hash,String name,String mime,long size,long date,boolean status,boolean favorite) {
        ContentValues v=new ContentValues();
        v.put("sha256",hash); v.put("name",name); v.put("mime",mime); v.put("size",size); v.put("date",date);
        v.put("status",status); v.put("favorite",favorite); return v;
    }
    private void install(ContentValues v,File tmp,List<File> created) throws IOException {
        String hash=v.getAsString("sha256"); File dst=file(hash);
        if(!dst.isFile()) {
            if(!tmp.renameTo(dst)) throw new IOException("No se pudo guardar la copia");
            created.add(dst);
        }
        Item prior=get(hash);
        if(prior==null) db().insertOrThrow(TABLE,null,v);
        else {
            ContentValues flags=new ContentValues();
            if(v.getAsBoolean("status")) flags.put("status",true);
            if(v.getAsBoolean("favorite")) flags.put("favorite",true);
            if(flags.size()>0) db().update(TABLE,flags,"sha256=?",new String[]{hash});
        }
    }
    public void favorite(String hash,boolean value) {
        synchronized(LOCK) { ContentValues v=new ContentValues();v.put("favorite",value);db().update(TABLE,v,"sha256=?",new String[]{hash}); }
    }
    public void delete(String hash) throws IOException {
        synchronized(LOCK) {
            ctx.revokeUriPermission(MediaProvider.uri(ctx,hash),Intent.FLAG_GRANT_READ_URI_PERMISSION);
            File f=file(hash);
            if(f.exists() && !f.delete()) throw new IOException("No se pudo eliminar la copia");
            db().delete(TABLE,"sha256=?",new String[]{hash});
        }
    }
    public static JSONArray exportRows(Context ctx) throws JSONException {
        JSONArray rows=new JSONArray(); for(Item i:new Media(ctx).list(false,"")) rows.put(i.json());return rows;
    }
    public static String backupLabel(JSONObject row) { return cleanName(row.optString("name","Archivo")); }
    public static File backupFile(Context c,String sha256) { return new Media(c).file(sha256); }
    public static int restoreRows(Context c,JSONArray rows,File stagedDir) throws Exception {
        if(rows.length()>10000) throw new IOException("Demasiados archivos");
        Media media=new Media(c); Set<String> hashes=new HashSet<>();
        synchronized(LOCK) {
            SQLiteDatabase db=media.db(); List<File> created=new ArrayList<>(); int added=0;
            db.beginTransaction();
            try {
                for(int i=0;i<rows.length();i++) {
                    JSONObject j=rows.getJSONObject(i); String hash=j.getString("sha256");
                    String name=j.getString("name"), mime=j.getString("mime");
                    long size=j.getLong("size"),date=j.getLong("date");
                    boolean status=j.getBoolean("status");
                    if(!hash.matches("[0-9a-f]{64}")||!hashes.add(hash)||!name.equals(cleanName(name))||!validMime(mime)
                        ||size<0||size>MAX||date<0||status && !(mime.startsWith("image/")||mime.startsWith("video/"))) throw new IOException("Metadatos incompatibles");
                    File src=new File(stagedDir,hash); if(!src.isFile()||src.length()!=size) throw new IOException("Archivo incompleto");
                    File tmp=File.createTempFile("restore_",".part",c.getCacheDir());
                    try(InputStream in=new FileInputStream(src)) {
                        if(!hash.equals(copyDigest(in,tmp))) throw new IOException("Integridad incorrecta");
                        if(media.get(hash)==null) added++;
                        media.install(values(hash,name,mime,size,date,status,j.getBoolean("favorite")),tmp,created);
                    } finally {tmp.delete();}
                }
                db.setTransactionSuccessful();
            } catch(Exception e) {for(File f:created) f.delete();throw e;}
            finally {db.endTransaction();}
            return added;
        }
    }
}