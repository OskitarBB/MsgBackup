package com.msgbackup.app;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.List;

public final class MediaProvider extends ContentProvider {
    private Media media;
    public static Uri uri(Context c,String hash) {
        return new Uri.Builder().scheme("content").authority(c.getPackageName()+".files").appendPath("copy").appendPath(hash).build();
    }
    @Override public boolean onCreate() {media=new Media(getContext()); return true;}
    private Media.Item item(Uri uri) {
        List<String> parts=uri.getPathSegments();
        if(parts.size()!=2 || !"copy".equals(parts.get(0)) || !parts.get(1).matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Referencia inválida");
        Media.Item item=media.get(parts.get(1));
        if(item==null) throw new IllegalArgumentException("Archivo no disponible");
        return item;
    }
    @Override public String getType(Uri uri) { return item(uri).mime; }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode) throws FileNotFoundException {
        if(!"r".equals(mode)) throw new FileNotFoundException("Solo lectura");
        // A seekable descriptor for media players, with the temporary path unlinked
        // before any plaintext is written. Android retains the file only while open.
        File temp=null;ParcelFileDescriptor descriptor=null;
        try{
            Media.Item selected=item(uri);
            Context context=getContext();if(context==null)throw new IOException("Sin contexto");
            StoragePolicy policy=new StoragePolicy(context);
            policy.requireSpace(context.getCacheDir(),selected.size);
            temp=File.createTempFile("view-",".tmp",context.getCacheDir());
            descriptor=ParcelFileDescriptor.open(temp,ParcelFileDescriptor.MODE_READ_ONLY);
            try(InputStream in=media.openRead(selected.hash);OutputStream out=new FileOutputStream(temp)){
                if(!temp.delete())throw new IOException("No se pudo desvincular el archivo temporal");
                byte[] buffer=new byte[65536];int n;long total=0;
                while((n=in.read(buffer))!=-1){policy.requireSpace(context.getCacheDir(),n);out.write(buffer,0,n);total+=n;}
                if(total!=selected.size)throw new IOException("Tamaño incorrecto");
            }
            ParcelFileDescriptor result=descriptor;descriptor=null;return result;
        }catch(Exception e){
            FileNotFoundException error=new FileNotFoundException("No se pudo abrir la copia protegida");
            error.initCause(e);throw error;
        }finally{
            if(descriptor!=null)try{descriptor.close();}catch(IOException ignored){}
            if(temp!=null&&temp.exists())temp.delete();
        }
    }
    @Override public Cursor query(Uri uri,String[] cols,String selection,String[] args,String order) {
        Media.Item item=item(uri);
        if(cols==null) cols=new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
        MatrixCursor out=new MatrixCursor(cols);
        MatrixCursor.RowBuilder row=out.newRow();
        for(String col:cols) {
            if(OpenableColumns.DISPLAY_NAME.equals(col)) row.add(item.name);
            else if(OpenableColumns.SIZE.equals(col)) row.add(item.size);
            else row.add(null);
        }
        return out;
    }
    @Override public Uri insert(Uri uri, ContentValues v) {throw new UnsupportedOperationException();}
    @Override public int update(Uri uri,ContentValues v,String s,String[] args) {throw new UnsupportedOperationException();}
    @Override public int delete(Uri uri,String s,String[] args) {throw new UnsupportedOperationException();}
}