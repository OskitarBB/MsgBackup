package com.msgbackup.app;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.os.SystemClock;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** Opt-in, read-only backup of new files in a user-granted shared WhatsApp media directory. */
final class AutoMedia {
    static final int PICK=5130;
    private static final String WA="com.whatsapp", BUSINESS="com.whatsapp.w4b";
    private static final String ROOT="primary:Android/media/com.whatsapp/WhatsApp/Media";
    private static final String BUSINESS_ROOT="primary:Android/media/com.whatsapp.w4b/WhatsApp Business/Media";
    private static final Set<String> FOLDERS=new HashSet<>(Arrays.asList("Images","Video","Audio","Voice Notes","Documents","Animated Gifs","Stickers"));
    private static final long MAX=256L*1024*1024, FREE=128L*1024*1024;
    private static final ScheduledThreadPoolExecutor WORK=new ScheduledThreadPoolExecutor(1,r->{
        Thread t=new Thread(()->{android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);r.run();},"MsgBackup-media-sync");t.setDaemon(true);return t;});
    private static ScheduledFuture<?> pending,periodic;
    private static volatile long generation;
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("auto_shared_media",0);}
    private static String pkgFor(String id){
        for(String root:new String[]{ROOT,BUSINESS_ROOT}){
            if(id.equals(root))return root.equals(ROOT)?WA:BUSINESS;
            String prefix=root+"/"+(root.equals(ROOT)?"WhatsApp ":"WhatsApp Business ");
            if(id.startsWith(prefix)&&FOLDERS.contains(id.substring(prefix.length())))return root.equals(ROOT)?WA:BUSINESS;
        }
        return null;
    }
    static String source(Uri uri){
        if(uri==null||!"content".equals(uri.getScheme())||!"com.android.externalstorage.documents".equals(uri.getAuthority())||!DocumentsContract.isTreeUri(uri))return null;
        try{return pkgFor(DocumentsContract.getTreeDocumentId(uri));}catch(RuntimeException e){return null;}
    }
    static boolean supported(String name){
        if(name==null||name.length()>180||name.startsWith(".")||name.contains("/")||name.contains("\\")||name.isEmpty())return false;
        return name.toLowerCase(Locale.ROOT).matches(".+\\.(jpg|jpeg|png|webp|gif|heic|heif|avif|mp4|webm|3gp|mov|m4a|aac|ogg|opus|mp3|wav|flac|pdf|doc|docx|xls|xlsx|ppt|pptx|txt|csv|zip|rar|7z|vcf|odt|ods|odp)");
    }
    static boolean filenameMention(String body,String name){
        if(!supported(name)||body==null)return false;
        String text=body.toLowerCase(Locale.ROOT),target=name.toLowerCase(Locale.ROOT);
        int p=text.indexOf(target);
        while(p>=0){
            int end=p+target.length();
            if((p==0||!filenameChar(text.charAt(p-1)))&&(end==text.length()||!filenameChar(text.charAt(end))))return true;
            p=text.indexOf(target,p+1);
        }
        return false;
    }
    private static boolean filenameChar(char ch){return Character.isLetterOrDigit(ch)||ch=='_'||ch=='-'||ch=='.';}
    static String uniqueCandidate(JSONArray rows,String pkg,String name,long modified){
        String found=null;
        for(int i=0;i<rows.length();i++){
            JSONObject r=rows.optJSONObject(i);if(r==null||!pkg.equals(r.optString("pkg")))continue;
            if(!History.MESSAGE.equals(r.optString("kind"))&&!History.POST.equals(r.optString("kind"))&&!History.UPDATE.equals(r.optString("kind")))continue;
            long at=r.optLong("at");
            if(at<modified-120000L||at>modified+120000L||!filenameMention(r.optString("body"),name))continue;
            String id=r.optString("id");if(id.isEmpty())continue;
            if(found!=null&&!found.equals(id))return null;
            found=id;
        }
        return found;
    }
    static Uri selected(Context c){
        String raw=prefs(c).getString("tree","");
        if(raw.isEmpty())return null;
        try{return Uri.parse(raw);}catch(RuntimeException e){return null;}
    }
    private static boolean granted(Context c,Uri tree){
        if(tree==null)return false;
        for(UriPermission p:c.getContentResolver().getPersistedUriPermissions())if(p.isReadPermission()&&tree.equals(p.getUri()))return true;
        return false;
    }
    static synchronized boolean configure(Context c,Uri tree){
        if(source(tree)==null)return false;
        ContentResolver resolver=c.getContentResolver();
        try{
            resolver.takePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if(!granted(c,tree))return false;
            Uri old=selected(c);
            generation++;
            if(!prefs(c).edit().clear().putString("tree",tree.toString()).putLong("since",System.currentTimeMillis()).commit())return false;
            if(old!=null&&!old.equals(tree))try{resolver.releasePersistableUriPermission(old,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(RuntimeException ignored){}
            if(CaptureService.connected)start(c);return true;
        }catch(RuntimeException e){return false;}
    }
    static synchronized void disable(Context c){
        stop();
        Uri tree=selected(c);prefs(c).edit().clear().commit();
        if(tree!=null)try{c.getContentResolver().releasePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(RuntimeException ignored){}
    }
    static String status(Context c){
        Uri tree=selected(c);
        if(tree==null)return "Sin carpeta autorizada";
        if(!granted(c,tree))return "Acceso revocado: selecciona la carpeta otra vez";
        if(!History.prefs(c).getString("excluded","").trim().isEmpty())return "Pausado: existen exclusiones de conversaciones";
        if(!History.prefs(c).getBoolean("capture_media",false))return "Pausado: activa guardar adjuntos";
        if(!enabled(c,tree))return "Pausado: necesita captura activa y fuente autorizada";
        if(prefs(c).getStringSet("seen",Collections.emptySet()).size()>=10000)return "Límite de catálogo automático alcanzado";
        return "Carpeta autorizada · "+prefs(c).getLong("saved",0)+" archivos procesados";
    }
    private static boolean enabled(Context c,Uri tree){
        String pkg=source(tree);
        return pkg!=null&&tree.equals(selected(c))&&granted(c,tree)&&CaptureService.connected&&CaptureService.visible(c)
            &&History.captureAllowed(c,pkg)&&History.prefs(c).getBoolean("capture_media",false)
            &&History.prefs(c).getString("excluded","").trim().isEmpty();
    }
    static synchronized void start(Context c){
        Context app=c.getApplicationContext();
        if(selected(app)==null)return;
        if(periodic==null||periodic.isDone())periodic=WORK.scheduleWithFixedDelay(()->scan(app),20,60,TimeUnit.SECONDS);
        kick(app);
    }
    static synchronized void stop(){
        generation++;
        if(periodic!=null){periodic.cancel(false);periodic=null;}
        if(pending!=null){pending.cancel(false);pending=null;}
    }
    static synchronized void invalidate(Context c,String key){
        generation++;
        if(selected(c)!=null&&Arrays.asList("active","apps","capture_media","excluded").contains(key))
            prefs(c).edit().putLong("since",System.currentTimeMillis()).commit();
        kick(c);
    }
    static synchronized void kick(Context c){
        Context app=c.getApplicationContext();
        if(selected(app)==null||!CaptureService.connected)return;
        if(pending==null||pending.isDone())pending=WORK.schedule(()->scan(app),10,TimeUnit.SECONDS);
    }
    private static final class FileInfo{
        String id,name,mime;long size,modified;
        FileInfo(Cursor cur){id=cur.getString(0);name=cur.getString(1);mime=cur.getString(2);size=cur.getLong(3);modified=cur.getLong(4);}
        String key(){return CaptureService.digest(id,Long.toString(size),Long.toString(modified));}
    }
    private static void list(Context c,Uri tree,String parent,long since,long now,List<FileInfo> files,Set<String> seen,boolean root,long epoch){
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,parent);
        try(Cursor cur=c.getContentResolver().query(children,new String[]{Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE,Document.COLUMN_LAST_MODIFIED},null,null,null)){
            if(cur==null)throw new IllegalStateException("Proveedor no disponible");
            int count=0;
            while(cur.moveToNext()&&++count<=20000){
                if(epoch!=generation||(count%64==1&&!enabled(c,tree)))return;
                FileInfo f=new FileInfo(cur);
                if(f.id==null||f.name==null||!f.id.equals(parent+"/"+f.name))continue;
                if(Document.MIME_TYPE_DIR.equals(f.mime)){
                    if(root&&pkgFor(f.id)!=null)list(c,tree,f.id,since,now,files,seen,false,epoch);
                    // Voice notes may be stored in dated subfolders, deliberately limited to one level.
                    else if(parent.endsWith(" Voice Notes")&&f.name.matches("[0-9]{6,8}"))list(c,tree,f.id,since,now,files,seen,false,epoch);
                }else if(supported(f.name)&&f.size>0&&f.size<=MAX&&f.modified>=since&&f.modified<=now-8000L){
                    if(!seen.contains(f.key())&&files.size()<3000)files.add(f);
                }
            }
            if(count>20000||files.size()>=3000)CaptureDiagnostics.add(c,"autoLimit");
        }
    }
    private static boolean live(Context c,Uri tree,long epoch){return epoch==generation&&enabled(c,tree);}
    private static void scan(Context c){
        Uri tree=selected(c);long epoch=generation;
        try{
            if(!live(c,tree,epoch))return;
            long since=prefs(c).getLong("since",0);if(since<=0)return;
            long now=System.currentTimeMillis();
            Set<String> seen=new HashSet<>(prefs(c).getStringSet("seen",Collections.emptySet()));
            if(seen.size()>=10000){CaptureDiagnostics.add(c,"autoLimit");return;}
            List<FileInfo> files=new ArrayList<>();String parent=DocumentsContract.getTreeDocumentId(tree),pkg=source(tree);
            list(c,tree,parent,since,now,files,seen,parent.equals(ROOT)||parent.equals(BUSINESS_ROOT),epoch);
            files.sort(Comparator.comparingLong((FileInfo f)->f.modified).thenComparing(f->f.id));
            Map<String,Integer> names=new HashMap<>();
            for(FileInfo f:files)names.merge(f.name.toLowerCase(Locale.ROOT),1,Integer::sum);
            JSONArray rows=null;Media media=new Media(c);int processed=0;long bytes=0;
            for(FileInfo f:files){
                if(!live(c,tree,epoch)||processed>=12||bytes>=MAX||seen.size()>=10000)break;
                String key=f.key();if(seen.contains(key))continue;
                if(c.getFilesDir().getUsableSpace()<FREE+f.size){CaptureDiagnostics.add(c,"autoLimit");break;}
                processed++;bytes+=f.size;
                try{
                    Uri doc=DocumentsContract.buildDocumentUriUsingTree(tree,f.id);
                    if(!live(c,tree,epoch))return;
                    String hash;
                    try(InputStream raw=c.getContentResolver().openInputStream(doc)){
                        if(raw==null)throw new IOException("Archivo no disponible");
                        InputStream guarded=new FilterInputStream(raw){
                            private long nextCheck;
                            private void check()throws IOException{
                                long now=SystemClock.elapsedRealtime();
                                if(epoch!=generation||now>=nextCheck&&!live(c,tree,epoch))throw new IOException("Captura pausada");
                                if(now>=nextCheck)nextCheck=now+250;
                            }
                            @Override public int read()throws IOException{check();return in.read();}
                            @Override public int read(byte[] b,int off,int len)throws IOException{check();return in.read(b,off,len);}
                        };
                        hash=media.importStream(guarded,f.name,f.mime,false,f.modified,false,()->live(c,tree,epoch),f.size);
                    }
                    if(!live(c,tree,epoch))return;
                    synchronized(AutoMedia.class){
                        if(!live(c,tree,epoch))return;
                        seen.add(key);
                        if(!prefs(c).edit().putStringSet("seen",new HashSet<>(seen)).putLong("saved",prefs(c).getLong("saved",0)+1).commit())throw new IOException("No se pudo registrar el archivo");
                    }
                    CaptureDiagnostics.add(c,"autoSaved");
                    if(names.get(f.name.toLowerCase(Locale.ROOT))==1){
                        if(rows==null)rows=History.query(c,"pkg=? AND at>=? AND kind<>? AND kind<>?",new String[]{pkg,Long.toString(Math.max(since,now-600000L)),History.REMOVE,History.GROUP},"300");
                        String id=rows.length()>=300?null:uniqueCandidate(rows,pkg,f.name,f.modified);
                        if(id!=null&&live(c,tree,epoch)&&History.contains(c,id)){ChatLinks.addFolder(c,id,hash);CaptureDiagnostics.add(c,"autoLinked");}
                        else CaptureDiagnostics.add(c,"autoPending");
                    }else CaptureDiagnostics.add(c,"autoPending");
                    LocalEvents.changed();
                }catch(Exception e){if(live(c,tree,epoch))CaptureDiagnostics.add(c,"autoError");}
            }
            CaptureDiagnostics.add(c,"autoScan");
        }catch(Exception e){CaptureDiagnostics.add(c,"autoError");}
    }
}
