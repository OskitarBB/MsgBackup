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
    private static final long MAX = MediaVault.MAX;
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
        private final Context ctx;
        Helper(Context c) { super(c,"media.db",null,2);ctx=c.getApplicationContext(); }
        @Override public void onConfigure(SQLiteDatabase db){
            super.onConfigure(db);
            try(Cursor cursor=db.rawQuery("PRAGMA secure_delete=ON",null)){cursor.moveToFirst();}
        }
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE items(sha256 TEXT PRIMARY KEY,name TEXT NOT NULL,mime TEXT NOT NULL,size INTEGER NOT NULL,date INTEGER NOT NULL,status INTEGER NOT NULL,favorite INTEGER NOT NULL)");
            db.execSQL("CREATE INDEX item_date ON items(date DESC)");
        }
        public void onUpgrade(SQLiteDatabase db,int old,int next) {
            if(old!=1||next!=2)throw new IllegalStateException("Versión de catálogo incompatible");
            String after="";
            while(true){
                ArrayList<String[]> batch=new ArrayList<>();
                try(Cursor cursor=db.query(TABLE,new String[]{"sha256","name"},"sha256>?",new String[]{after},null,null,"sha256","128")){
                    while(cursor.moveToNext()){after=cursor.getString(0);batch.add(new String[]{after,cursor.getString(1)});}
                }
                if(batch.isEmpty())break;
                for(String[] item:batch){
                    ContentValues v=new ContentValues();v.put("name",Vault.text(ctx,item[1],"media-name:"+item[0]));
                    db.update(TABLE,v,"sha256=?",new String[]{item[0]});
                }
            }
        }
    }
    public static final class Item {
        public final String hash,name,mime;
        public final long size,date;
        public final boolean status,favorite;
        Item(Context context,Cursor c) {
            hash=c.getString(0); name=Vault.reveal(context,c.getString(1),"media-name:"+hash); mime=c.getString(2); size=c.getLong(3);
            date=c.getLong(4); status=c.getInt(5)!=0; favorite=c.getInt(6)!=0;
        }
        JSONObject json() throws JSONException {
            return new JSONObject().put("sha256",hash).put("name",name).put("mime",mime).put("size",size)
                .put("date",date).put("status",status).put("favorite",favorite);
        }
    }
    public List<Item> list(boolean statuses,String search) {
        List<Item> items=new ArrayList<>();String needle=search==null?"":search.toLowerCase(Locale.ROOT);
        try(Cursor cursor=db().query(TABLE,COLS,statuses?"status=1":null,null,null,null,"date DESC,sha256")) {
            while(cursor.moveToNext()){
                Item item=new Item(ctx,cursor);
                if(item.name.toLowerCase(Locale.ROOT).contains(needle))items.add(item);
            }
        }
        Collections.sort(items,Comparator.comparingLong((Item i)->i.date).reversed().thenComparing(i->i.name).thenComparing(i->i.hash));
        return items;
    }
    static final class Catalog {
        final List<Item> items=new ArrayList<>();
        int unreadable;
    }
    // Only the display may skip a damaged entry. Backup/export still fails closed.
    Catalog catalog(boolean statuses,String search){
        Catalog result=new Catalog();String needle=search==null?"":search.toLowerCase(Locale.ROOT);
        try(Cursor cursor=db().query(TABLE,COLS,statuses?"status=1":null,null,null,null,"date DESC,sha256")){
            while(cursor.moveToNext()){
                try{Item item=new Item(ctx,cursor);if(item.name.toLowerCase(Locale.ROOT).contains(needle))result.items.add(item);}
                catch(RuntimeException e){result.unreadable++;}
            }
        }
        return result;
    }
    List<Item> nearby(long from,long until){
        List<Item> items=new ArrayList<>();
        try(Cursor c=db().query(TABLE,COLS,"status=0 AND date>=? AND date<=?",new String[]{Long.toString(from),Long.toString(until)},null,null,"date DESC,sha256","100")){
            while(c.moveToNext())items.add(new Item(ctx,c));
        }
        return items;
    }
    public Item get(String hash) {
        try(Cursor c=db().query(TABLE,COLS,"sha256=?",new String[]{hash},null,null,null)) {
            return c.moveToFirst()? new Item(ctx,c):null;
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
    private File legacyFile(String hash){
        if(hash==null||!hash.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Identificador inválido");
        return new File(dir(),hash);
    }
    File file(String hash){return new File(legacyFile(hash).getPath()+".enc");}
    private static void drain(InputStream in)throws IOException{
        byte[] buf=new byte[65536];while(in.read(buf)!=-1){}
        Arrays.fill(buf,(byte)0);
    }
    private void ensureEncrypted(Item item)throws Exception{
        File old=legacyFile(item.hash),encrypted=file(item.hash);
        if(encrypted.isFile()){
            if(old.isFile()){
                try(InputStream in=MediaVault.open(ctx,encrypted,item.hash,item.size)){drain(in);}
                if(!old.delete())throw new IOException("No se pudo retirar la copia anterior");
            }
            return;
        }
        if(!old.isFile())throw new FileNotFoundException("Archivo no disponible");
        File temp=File.createTempFile("vault-",".part",dir());
        try{
            MediaVault.Result result;
            try(InputStream in=new BufferedInputStream(new FileInputStream(old))){result=MediaVault.write(ctx,in,temp);}
            if(!result.hash.equals(item.hash)||result.size!=item.size)throw new IOException("La copia anterior no coincide");
            try(InputStream in=MediaVault.open(ctx,temp,item.hash,item.size)){drain(in);}
            if(!temp.renameTo(encrypted))throw new IOException("No se pudo proteger la copia");
            if(!old.delete())throw new IOException("No se pudo retirar la copia anterior");
        }finally{temp.delete();}
    }
    void migrateAll()throws Exception{
        // Keep per-file locking rather than blocking other media operations for the entire migration.
        List<Item> items=list(false,"");
        Exception first=null;
        for(Item item:items){
            synchronized(LOCK){
                try{if(get(item.hash)!=null)ensureEncrypted(item);}
                catch(Exception e){if(first==null)first=e;}
            }
        }
        synchronized(LOCK){
            File[] stale=dir().listFiles();
            if(stale!=null)for(File f:stale)if(f.getName().startsWith("vault-")&&f.getName().endsWith(".part")
                &&System.currentTimeMillis()-f.lastModified()>86400000L)f.delete();
        }
        if(first!=null)throw first;
    }
    InputStream openRead(String hash)throws IOException{
        synchronized(LOCK){
            try{
                Item item=get(hash);if(item==null)throw new FileNotFoundException("Archivo no disponible");
                ensureEncrypted(item);return MediaVault.open(ctx,file(hash),hash,item.size);
            }catch(Exception e){throw new IOException("No se pudo abrir la copia local",e);}
        }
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
        return importUri(uri,status,()->true,n->{});
    }
    String importUri(Uri uri,boolean status,java.util.function.BooleanSupplier permitted,java.util.function.LongConsumer progress) throws Exception {
        if(uri==null || !"content".equals(uri.getScheme()) || (ctx.getPackageName()+".files").equals(uri.getAuthority())) throw new IOException("Origen inválido");
        ContentResolver r=ctx.getContentResolver();
        String name="Archivo";long expected=-1;
        try(Cursor c=r.query(uri,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)) {
            if(c!=null && c.moveToFirst()){name=c.getString(0);if(c.getColumnCount()>1&&!c.isNull(1))expected=c.getLong(1);}
        }
        try(InputStream in=r.openInputStream(uri)) {
            return importStream(in,name,r.getType(uri),status,System.currentTimeMillis(),false,permitted,expected,progress);
        }
    }
    private void copyEncrypted(File in,File out)throws IOException{
        StoragePolicy policy=new StoragePolicy(ctx);policy.requireSpace(out.getParentFile(),in.length());
        try(InputStream source=new FileInputStream(in);FileOutputStream sink=new FileOutputStream(out)){
            byte[] buffer=new byte[65536];int n;
            while((n=source.read(buffer))!=-1){policy.requireSpace(out.getParentFile(),n);sink.write(buffer,0,n);}
            sink.getFD().sync();
        }
    }
    public String importStream(InputStream in,String name,String mime,boolean status,long date,boolean favorite) throws Exception {
        return importStream(in,name,mime,status,date,favorite,()->true);
    }
    String importStream(InputStream in,String name,String mime,boolean status,long date,boolean favorite,java.util.function.BooleanSupplier permitted) throws Exception {
        return importStream(in,name,mime,status,date,favorite,permitted,-1);
    }
    String importStream(InputStream in,String name,String mime,boolean status,long date,boolean favorite,java.util.function.BooleanSupplier permitted,long expectedSize) throws Exception {
        return importStream(in,name,mime,status,date,favorite,permitted,expectedSize,n->{});
    }
    long storedBytes(){
        try(Cursor c=db().rawQuery("SELECT COALESCE(SUM(size),0) FROM items",null)){c.moveToFirst();return c.getLong(0);}
    }
    private String importStream(InputStream in,String name,String mime,boolean status,long date,boolean favorite,java.util.function.BooleanSupplier permitted,long expectedSize,java.util.function.LongConsumer progress)throws Exception{
        StoragePolicy policy=new StoragePolicy(ctx);
        if(!permitted.getAsBoolean())throw new IOException("Importación cancelada");
        if(expectedSize>=0){policy.checkFile(expectedSize);policy.requireSpace(dir(),StoragePolicy.encryptedBytes(expectedSize));}
        name=cleanName(name); mime=cleanMime(mime,name);
        if(status && !(mime.startsWith("image/")||mime.startsWith("video/"))) throw new IOException("Selecciona una imagen o un video");
        File tmp=File.createTempFile("vault-",".part",dir());
        try{
            long[] nextCheck={0};
            MediaVault.Result result=MediaVault.write(ctx,in,tmp,total->{
                long now=android.os.SystemClock.elapsedRealtime();
                if(now>=nextCheck[0]){
                    if(!permitted.getAsBoolean())throw new IOException("Importación cancelada");
                    nextCheck[0]=now+250;
                }
                policy.checkFile(total);progress.accept(total);
            });String hash=result.hash;
            if(expectedSize>=0&&result.size!=expectedSize)throw new IOException("El tamaño del archivo cambió");
            synchronized(LOCK){
                if(!permitted.getAsBoolean())throw new IOException("Importación cancelada");
                policy.checkFile(result.size);
                if(get(hash)==null)policy.checkQuota(storedBytes(),result.size);
                ContentValues row=values(hash,name,mime,result.size,date,status,favorite);
                List<File> created=new ArrayList<>();
                try { install(row,tmp,created); } catch(Exception e) { for(File f:created) f.delete(); throw e; }
            }
            return hash;
        } finally {tmp.delete();}
    }
    private ContentValues values(String hash,String name,String mime,long size,long date,boolean status,boolean favorite) {
        ContentValues v=new ContentValues();
        v.put("sha256",hash); v.put("name",Vault.text(ctx,name,"media-name:"+hash)); v.put("mime",mime); v.put("size",size); v.put("date",date);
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
            File f=file(hash),old=legacyFile(hash);
            if(f.exists()&&!f.delete())throw new IOException("No se pudo eliminar la copia");
            if(old.exists()&&!old.delete())throw new IOException("No se pudo eliminar la copia anterior");
            db().delete(TABLE,"sha256=?",new String[]{hash});
        }
        LocalEvents.changed();
    }
    public static JSONArray exportRows(Context ctx) throws JSONException {
        JSONArray rows=new JSONArray(); for(Item i:new Media(ctx).list(false,"")) rows.put(i.json());return rows;
    }
    public static String backupLabel(JSONObject row) { return cleanName(row.optString("name","Archivo")); }
    static InputStream backupRead(Context c,String sha256)throws IOException{return new Media(c).openRead(sha256);}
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
                    File src=new File(stagedDir,hash);if(!src.isFile())throw new IOException("Archivo incompleto");
                    File tmp=File.createTempFile("vault-",".part",media.dir());
                    try {
                        try(InputStream in=MediaVault.open(c,src,hash,size)){drain(in);}
                        if(media.get(hash)==null){
                            StoragePolicy policy=new StoragePolicy(c);policy.checkFile(size);policy.checkQuota(media.storedBytes(),size);
                            added++;
                        }
                        media.copyEncrypted(src,tmp);
                        media.install(media.values(hash,name,mime,size,date,status,j.getBoolean("favorite")),tmp,created);
                    } finally {tmp.delete();}
                }
                db.setTransactionSuccessful();
            } catch(Exception e) {for(File f:created) f.delete();throw e;}
            finally {db.endTransaction();}
            return added;
        }
    }
}