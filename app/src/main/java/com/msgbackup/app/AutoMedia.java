package com.msgbackup.app;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.os.SystemClock;
import android.os.Build;
import android.os.Environment;
import android.os.FileObserver;
import android.webkit.MimeTypeMap;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** Opt-in, read-only backup of new files in a user-granted shared WhatsApp media directory. */
final class AutoMedia {
    static final int PICK=5130, ACCESS=5131;
    private static final String WA="com.whatsapp", BUSINESS="com.whatsapp.w4b";
    private static final String ROOT="primary:Android/media/com.whatsapp/WhatsApp/Media";
    private static final String BUSINESS_ROOT="primary:Android/media/com.whatsapp.w4b/WhatsApp Business/Media";
    private static final Set<String> FOLDERS=new HashSet<>(Arrays.asList("Images","Video","Audio","Voice Notes","Documents","Animated Gifs","Stickers"));
    private static final long BATCH_BYTES=256L*1024*1024;
    private static final ScheduledThreadPoolExecutor WORK=new ScheduledThreadPoolExecutor(1,r->{
        Thread t=new Thread(()->{android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);r.run();},"MsgBackup-media-sync");t.setDaemon(true);return t;});
    private static ScheduledFuture<?> pending,periodic;
    private static volatile long generation;
    private static final Map<String,FileObserver> watchers=new HashMap<>();
    private static final Map<String,Long> arrivals=new ConcurrentHashMap<>();
    private static volatile boolean needsFull=true;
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
        return name.toLowerCase(Locale.ROOT).matches(".+\\.(jpg|jpeg|png|webp|gif|heic|heif|avif|mp4|webm|3gp|3gpp|mov|mkv|m4v|m4a|aac|ogg|opus|mp3|wav|flac|amr|pdf|doc|docx|xls|xlsx|ppt|pptx|txt|csv|zip|rar|7z|vcf|odt|ods|odp)");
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
            if(!ConversationNotice.visible(pkg,r.optString("topic"),r.optString("body"),r.optString("kind")))continue;
            long at=r.optLong("at");
            if(at<modified-120000L||at>modified+120000L||!(filenameMention(r.optString("body"),name)||MediaMatch.typedPdfName(r.optString("body"),name)))continue;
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
    static boolean expanded(Context c){return prefs(c).getBoolean("expanded",false);}
    static boolean expandedPermission(){return Build.VERSION.SDK_INT>=30&&Environment.isExternalStorageManager();}
    static boolean configured(Context c){return expanded(c)||selected(c)!=null;}
    static synchronized boolean configureExpanded(Context c){
        if(!expandedPermission())return false;
        stop();
        if(!prefs(c).edit().putBoolean("expanded",true).remove("pending_matches").putLong("since",System.currentTimeMillis()).commit())return false;
        if(CaptureService.connected)start(c);
        return true;
    }
    static synchronized void leaveExpanded(Context c){
        stop();
        prefs(c).edit().putBoolean("expanded",false).remove("pending_matches").putLong("since",System.currentTimeMillis()).commit();
        if(CaptureService.connected)start(c);
    }
    static synchronized boolean configure(Context c,Uri tree){
        if(source(tree)==null)return false;
        ContentResolver resolver=c.getContentResolver();
        try{
            resolver.takePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if(!granted(c,tree))return false;
            Uri old=selected(c);
            stop();
            if(!prefs(c).edit().putBoolean("expanded",false).putString("tree",tree.toString()).remove("pending_matches").putLong("since",System.currentTimeMillis()).commit())return false;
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
        Uri tree=selected(c);boolean wide=expanded(c);
        if(!wide&&tree==null)return "Sin carpeta autorizada";
        if(wide&&!expandedPermission())return "Acceso ampliado revocado";
        if(!wide&&!granted(c,tree))return "Acceso revocado: selecciona la carpeta otra vez";
        if(!History.prefs(c).getString("excluded","").trim().isEmpty())return "Pausado: existen exclusiones de conversaciones";
        if(!History.prefs(c).getBoolean("capture_media",false))return "Pausado: activa guardar adjuntos";
        if(wide?(!enabled(c,WA,null)&&!enabled(c,BUSINESS,null)):!enabled(c,source(tree),tree))return "Pausado: necesita captura activa y fuente autorizada";
        if(prefs(c).getStringSet("seen",Collections.emptySet()).size()>=10000)return "Límite de catálogo automático alcanzado";
        return (wide?"Acceso ampliado activo":"Carpeta autorizada")+" · "+prefs(c).getLong("saved",0)+" archivos procesados";
    }
    private static boolean enabled(Context c,String pkg,Uri tree){
        if(pkg==null||!CaptureService.connected||!CaptureService.visible(c)||!History.captureAllowed(c,pkg)
            ||!History.prefs(c).getBoolean("capture_media",false)||!History.prefs(c).getString("excluded","").trim().isEmpty())return false;
        return tree==null?expanded(c)&&expandedPermission():!expanded(c)&&tree.equals(selected(c))&&granted(c,tree)&&pkg.equals(source(tree));
    }
    static synchronized void start(Context c){
        Context app=c.getApplicationContext();
        if(!configured(app))return;
        if(periodic==null||periodic.isDone())periodic=WORK.scheduleWithFixedDelay(()->scan(app,true),20,60,TimeUnit.SECONDS);
        kick(app);
    }
    private static synchronized void clearWatchers(){
        for(FileObserver observer:watchers.values())observer.stopWatching();
        watchers.clear();arrivals.clear();needsFull=true;
    }
    static synchronized void stop(){
        generation++;clearWatchers();
        if(periodic!=null){periodic.cancel(false);periodic=null;}
        if(pending!=null){pending.cancel(false);pending=null;}
    }
    static synchronized void invalidate(Context c,String key){
        generation++;clearWatchers();
        if(configured(c)&&Arrays.asList("active","apps","capture_media","excluded").contains(key))
            prefs(c).edit().remove("pending_matches").putLong("since",System.currentTimeMillis()).commit();
        kick(c);
    }
    static synchronized void kick(Context c){
        schedule(c,expanded(c)?2:10);
    }
    static synchronized void rescan(Context c){
        needsFull=true;
        kick(c);
    }
    private static synchronized void schedule(Context c,int delay){
        Context app=c.getApplicationContext();
        if(!configured(app)||!CaptureService.connected)return;
        if(pending==null||pending.isDone())pending=WORK.schedule(()->{
            synchronized(AutoMedia.class){pending=null;}
            scan(app,false);
        },delay,TimeUnit.SECONDS);
    }
    static String category(String name){
        String n=name.toLowerCase(Locale.ROOT);
        if(n.endsWith(".webp"))return "autoSticker";
        if(n.matches(".+\\.(jpg|jpeg|png|gif|heic|heif|avif)"))return "autoImage";
        if(n.matches(".+\\.(mp4|webm|3gp|3gpp|mov|mkv|m4v)"))return "autoVideo";
        if(n.matches(".+\\.(m4a|aac|ogg|opus|mp3|wav|flac|amr)"))return "autoAudio";
        return "autoDocument";
    }
    private static String mime(String name){
        String ext=name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        if(ext.equals("opus")||ext.equals("ogg"))return "audio/ogg";
        if(ext.equals("amr"))return "audio/amr";
        if(ext.equals("mkv"))return "video/x-matroska";
        if(ext.equals("m4v"))return "video/mp4";
        String value=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return value==null?"application/octet-stream":value;
    }
    // All file paths must stay below the known shared root; never follow links outside it.
    static boolean allowedRelative(String relative){
        if(relative==null||relative.indexOf('\\')>=0)return false;
        String[] names=relative.split("/",-1);
        if(names.length<2||names.length>3)return false;
        String folder=names[0];
        String kind=folder.startsWith("WhatsApp Business ")?folder.substring(18):folder.startsWith("WhatsApp ")?folder.substring(9):"";
        if(!FOLDERS.contains(kind)||!supported(names[names.length-1]))return false;
        return names.length==2||kind.equals("Voice Notes")&&names[1].matches("[0-9]{6,8}");
    }
    private static final class FileInfo{
        String id,name,mime;long size,modified,arrival;File direct;
        FileInfo(Cursor cur){id=cur.getString(0);name=cur.getString(1);mime=cur.getString(2);size=cur.getLong(3);modified=cur.getLong(4);arrival=modified;}
        FileInfo(File root,File f,String rootId,long event)throws IOException{
            direct=f;name=f.getName();mime=mime(name);size=f.length();modified=f.lastModified();
            arrival=Math.max(modified,event);id=rootId+"/"+f.getPath().substring(root.getPath().length()+1);
        }
        String key(){return CaptureService.digest(id,Long.toString(size),Long.toString(modified));}
        boolean unchanged(){try{return direct==null||direct.isFile()&&direct.getCanonicalFile().equals(direct)&&direct.length()==size&&direct.lastModified()==modified;}catch(IOException e){return false;}}
    }
    private static boolean canonical(File f){try{return f.getCanonicalFile().equals(f);}catch(IOException e){return false;}}
    private static void list(Context c,Uri tree,String parent,long since,long now,List<FileInfo> files,Set<String> seen,boolean root,long epoch){
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,parent);
        try(Cursor cur=c.getContentResolver().query(children,new String[]{Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE,Document.COLUMN_LAST_MODIFIED},null,null,null)){
            if(cur==null)throw new IllegalStateException("Proveedor no disponible");
            int count=0;
            while(cur.moveToNext()&&++count<=20000){
                if(epoch!=generation||(count%64==1&&!enabled(c,source(tree),tree)))return;
                FileInfo f=new FileInfo(cur);
                if(f.id==null||f.name==null||!f.id.equals(parent+"/"+f.name))continue;
                if(Document.MIME_TYPE_DIR.equals(f.mime)){
                    if(root&&pkgFor(f.id)!=null)list(c,tree,f.id,since,now,files,seen,false,epoch);
                    else if(parent.endsWith(" Voice Notes")&&f.name.matches("[0-9]{6,8}"))list(c,tree,f.id,since,now,files,seen,false,epoch);
                }else if(supported(f.name)&&f.size>0&&f.size<=StoragePolicy.FORMAT_MAX&&f.modified>=since&&f.modified<=now-8000L){
                    if(!seen.contains(f.key())&&files.size()<3000)files.add(f);
                }
            }
            if(count>20000||files.size()>=3000)CaptureDiagnostics.add(c,"autoLimit");
        }
    }
    private static synchronized void watch(Context c,File directory,long epoch){
        if(epoch!=generation||watchers.size()>=64||watchers.containsKey(directory.getPath())||!canonical(directory))return;
        Context app=c.getApplicationContext();
        FileObserver observer=new FileObserver(directory.getPath(),FileObserver.CLOSE_WRITE|FileObserver.MOVED_TO|FileObserver.CREATE){
            @Override public void onEvent(int event,String path){
                synchronized(AutoMedia.class){
                    if(epoch!=generation||path==null||!expandedPermission()||!expanded(app))return;
                    if((event&(FileObserver.CLOSE_WRITE|FileObserver.MOVED_TO))!=0&&supported(path)&&arrivals.size()<2048){
                        arrivals.put(new File(directory,path).getPath(),System.currentTimeMillis());
                        CaptureDiagnostics.add(app,"autoEvent");
                    }else if(path.matches("[0-9]{6,8}")||path.startsWith("WhatsApp "))needsFull=true;
                    schedule(app,3);
                }
            }
        };
        try{observer.startWatching();watchers.put(directory.getPath(),observer);}catch(RuntimeException ignored){}
    }
    private static void directList(Context c,String pkg,File root,File directory,String rootId,long since,long now,List<FileInfo> files,Set<String> seen,long epoch,boolean voice,boolean monitor)throws IOException{
        if(!live(c,pkg,null,epoch)||!directory.isDirectory()||!canonical(directory))return;
        if(monitor)watch(c,directory,epoch);
        File[] children=directory.listFiles();if(children==null)return;
        int count=0;
        for(File f:children){
            if(++count>20000||files.size()>=3000){CaptureDiagnostics.add(c,"autoLimit");break;}
            if(epoch!=generation||(count%64==1&&!enabled(c,pkg,null)))return;
            if(f.isDirectory()&&voice&&f.getName().matches("[0-9]{6,8}")){
                // Watch only current/recent dated voice-note directories; periodic scans still cover older ones.
                boolean recent=now-f.lastModified()<7*86400000L;
                directList(c,pkg,root,f,rootId,since,now,files,seen,epoch,false,recent);
                continue;
            }
            if(!f.isFile()||!canonical(f))continue;
            String relative=f.getPath().substring(root.getPath().length()+1);
            if(!allowedRelative(relative))continue;
            FileInfo info=new FileInfo(root,f,rootId,arrivals.getOrDefault(f.getPath(),0L));
            if(info.size>0&&info.size<=StoragePolicy.FORMAT_MAX&&info.arrival>=since&&info.arrival<=now&&!seen.contains(info.key())){
                if(info.modified<=now-2000L)files.add(info);
                else schedule(c,3);
            }
        }
    }
    private static void expandedList(Context c,String pkg,long since,long now,List<FileInfo> files,Set<String> seen,long epoch,boolean full)throws IOException{
        String id=pkg.equals(WA)?ROOT:BUSINESS_ROOT;
        File volume=Environment.getExternalStorageDirectory().getCanonicalFile();
        File root=new File(volume,id.substring("primary:".length()));
        if(!root.isDirectory()||!canonical(root)){CaptureDiagnostics.add(c,"autoRootMissing");return;}
        // Process explicit close/write events first, independently of directory size.
        for(Map.Entry<String,Long> event:arrivals.entrySet()){
            if(!live(c,pkg,null,epoch))return;
            String path=event.getKey();
            if(!path.startsWith(root.getPath()+"/")||event.getValue()<since||!allowedRelative(path.substring(root.getPath().length()+1)))continue;
            File f=new File(path);
            if(!f.isFile()||!canonical(f))continue;
            FileInfo info=new FileInfo(root,f,id,event.getValue());
            if(seen.contains(info.key())){arrivals.remove(path,event.getValue());continue;}
            if(info.size>0&&info.size<=StoragePolicy.FORMAT_MAX&&info.arrival<=now){
                if(info.modified<=now-2000L)files.add(info);
                else schedule(c,3);
            }
        }
        if(full){
            String prefix=pkg.equals(WA)?"WhatsApp ":"WhatsApp Business ";
            watch(c,root,epoch);
            for(String type:FOLDERS){
                File folder=new File(root,prefix+type);
                directList(c,pkg,root,folder,id,since,now,files,seen,epoch,type.equals("Voice Notes"),true);
            }
        }
        Map<String,FileInfo> unique=new LinkedHashMap<>();
        for(FileInfo file:files)unique.putIfAbsent(file.key(),file);
        files.clear();files.addAll(unique.values());
    }
    private static boolean live(Context c,String pkg,Uri tree,long epoch){return epoch==generation&&enabled(c,pkg,tree);}
    private static void scan(Context c,boolean full){
        long epoch=generation;
        try{
            long expired=System.currentTimeMillis()-600000L;
            arrivals.entrySet().removeIf(e->e.getValue()<expired);
            if(expanded(c)){
                synchronized(AutoMedia.class){full=full||needsFull;needsFull=false;}
                if(!expandedPermission()){clearWatchers();return;}
                boolean any=false;
                for(String pkg:new String[]{WA,BUSINESS})if(live(c,pkg,null,epoch)){any=true;scanSource(c,pkg,null,epoch,full);}
                if(!any)clearWatchers();
            }else{
                Uri tree=selected(c);String pkg=source(tree);
                if(live(c,pkg,tree,epoch))scanSource(c,pkg,tree,epoch,true);
            }
        }catch(Exception e){CaptureDiagnostics.add(c,"autoError");}
    }
    private static final long MATCH_TTL=600000L, MATCH_SETTLE=25000L;
    private static final class PendingMatch {
        final String hash,pkg;final long arrival,duration,queued;
        PendingMatch(String hash,String pkg,long arrival,long duration,long queued){
            this.hash=hash;this.pkg=pkg;this.arrival=arrival;this.duration=duration;this.queued=queued;
        }
        String encode(){return hash+"|"+pkg+"|"+arrival+"|"+duration+"|"+queued;}
        static PendingMatch decode(String value){
            try{
                String[] a=value.split("\\|",-1);
                if(a.length!=5||!a[0].matches("[0-9a-f]{64}")||!ConversationNotice.whatsapp(a[1]))return null;
                return new PendingMatch(a[0],a[1],Long.parseLong(a[2]),Long.parseLong(a[3]),Long.parseLong(a[4]));
            }catch(RuntimeException e){return null;}
        }
    }
    private static List<PendingMatch> pendingMatches(Context c,long now){
        List<PendingMatch> list=new ArrayList<>();
        for(String value:prefs(c).getStringSet("pending_matches",Collections.emptySet())){
            PendingMatch m=PendingMatch.decode(value);
            if(m!=null&&m.queued<=now&&now-m.queued<=MATCH_TTL)list.add(m);
        }
        list.sort(Comparator.comparingLong(m->m.queued));
        return list;
    }
    private static void saveMatches(Context c,List<PendingMatch> matches){
        Set<String> encoded=new HashSet<>();
        for(PendingMatch m:matches)encoded.add(m.encode());
        if(!prefs(c).edit().putStringSet("pending_matches",encoded).commit())throw new IllegalStateException("No se pudo registrar coincidencias");
    }
    // Read duration from the authorized original file, never from hidden or private app storage.
    private static long duration(Context c,Uri tree,FileInfo f){
        if(!f.mime.startsWith("audio/")&&!f.mime.startsWith("video/"))return -1;
        android.media.MediaMetadataRetriever r=new android.media.MediaMetadataRetriever();
        try{
            if(f.direct!=null)r.setDataSource(f.direct.getPath());
            else r.setDataSource(c,DocumentsContract.buildDocumentUriUsingTree(tree,f.id));
            return Long.parseLong(r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION));
        }catch(Exception e){return -1;}finally{try{r.release();}catch(Exception ignored){}}
    }
    static List<String> candidates(JSONArray rows,String pkg,String name,String mime,long arrival,long duration){
        List<String> exact=new ArrayList<>(),timed=new ArrayList<>();
        for(int i=0;i<rows.length();i++){
            JSONObject r=rows.optJSONObject(i);
            if(r==null||!pkg.equals(r.optString("pkg")))continue;
            String kind=r.optString("kind"),body=r.optString("body"),id=r.optString("id");
            if(id.isEmpty()||!History.MESSAGE.equals(kind)&&!History.POST.equals(kind)&&!History.UPDATE.equals(kind)
                ||!ConversationNotice.visible(pkg,r.optString("topic"),body,kind))continue;
            long delta=Math.abs(r.optLong("at")-arrival);
            if(delta<=120000L&&(filenameMention(body,name)||MediaMatch.typedPdfName(body,name))
                &&!exact.contains(id))exact.add(id);
            if(MediaMatch.durationMatches(body,mime,duration,delta)&&!timed.contains(id))timed.add(id);
        }
        return exact.isEmpty()?timed:exact;
    }
    private static void reconcile(Context c,String pkg,Uri tree,long epoch,Media media)throws Exception{
        long now=System.currentTimeMillis(),since=prefs(c).getLong("since",0);
        List<PendingMatch> pending=pendingMatches(c,now);
        if(pending.isEmpty()){synchronized(AutoMedia.class){if(live(c,pkg,tree,epoch))saveMatches(c,pending);}return;}
        List<PendingMatch> source=new ArrayList<>();
        for(PendingMatch m:pending)if(pkg.equals(m.pkg)&&m.arrival>=since)source.add(m);
        if(source.isEmpty())return;
        long earliest=now;for(PendingMatch m:source)earliest=Math.min(earliest,m.arrival);
        JSONArray rows=History.query(c,"pkg=? AND at>=? AND kind<>? AND kind<>?",new String[]{pkg,Long.toString(Math.max(since,earliest-120000L)),History.REMOVE,History.GROUP},"300");
        if(rows.length()>=300)return;
        Set<String> linked=ChatLinks.linkedHashes(c);
        Map<PendingMatch,List<String>> possible=new LinkedHashMap<>();
        Map<String,Integer> reverse=new HashMap<>();
        Map<PendingMatch,Media.Item> items=new HashMap<>();
        for(PendingMatch m:source){
            if(!live(c,pkg,tree,epoch))return;
            Media.Item item=media.get(m.hash);
            if(item==null||item.status||linked.contains(m.hash)){pending.remove(m);continue;}
            List<String> hits=candidates(rows,pkg,item.name,item.mime,m.arrival,m.duration);
            possible.put(m,hits);items.put(m,item);
            for(String id:hits)reverse.merge(id,1,Integer::sum);
        }
        synchronized(AutoMedia.class){
            if(!live(c,pkg,tree,epoch))return;
            for(Map.Entry<PendingMatch,List<String>> e:possible.entrySet()){
                PendingMatch m=e.getKey();List<String> hits=e.getValue();
                if(now-m.queued<MATCH_SETTLE||hits.size()!=1)continue;
                String id=hits.get(0);
                if(reverse.get(id)!=1||!History.contains(c,id)||!ChatLinks.get(c,id).isEmpty()||ChatLinks.linkedHashes(c).contains(m.hash))continue;
                ChatLinks.addFolder(c,id,m.hash);pending.remove(m);
                CaptureDiagnostics.add(c,"autoLinked");
                Media.Item file=items.get(m);
                if(uniqueCandidate(rows,pkg,file.name,m.arrival)==null)CaptureDiagnostics.add(c,"autoDuration");
            }
            saveMatches(c,pending);
        }
        if(!pending.isEmpty())schedule(c,30);
    }
    private static void scanSource(Context c,String pkg,Uri tree,long epoch,boolean full)throws Exception{
        long since=prefs(c).getLong("since",0);if(since<=0)return;
        long now=System.currentTimeMillis();
        Set<String> seen=new HashSet<>(prefs(c).getStringSet("seen",Collections.emptySet()));
        if(seen.size()>=10000){CaptureDiagnostics.add(c,"autoLimit");return;}
        List<FileInfo> files=new ArrayList<>();
        if(tree==null)expandedList(c,pkg,since,now,files,seen,epoch,full);
        else{
            String parent=DocumentsContract.getTreeDocumentId(tree);
            list(c,tree,parent,since,now,files,seen,parent.equals(ROOT)||parent.equals(BUSINESS_ROOT),epoch);
        }
        files.sort(Comparator.comparingLong((FileInfo f)->f.arrival).thenComparing(f->f.id));
        Media media=new Media(c);int processed=0;long bytes=0;
        for(FileInfo f:files){
            if(!live(c,pkg,tree,epoch)||processed>=12||bytes>=BATCH_BYTES||seen.size()>=10000)break;
            String key=f.key();if(seen.contains(key))continue;
            try{
                StoragePolicy policy=new StoragePolicy(c);
                policy.checkFile(f.size);policy.requireSpace(c.getFilesDir(),StoragePolicy.encryptedBytes(f.size));
            }catch(StoragePolicy.Limited e){CaptureDiagnostics.add(c,"autoLimit");continue;}
            processed++;bytes+=f.size;
            try{
                if(!f.unchanged()||!live(c,pkg,tree,epoch))continue;
                String hash;
                try(InputStream raw=f.direct!=null?new FileInputStream(f.direct):c.getContentResolver().openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree,f.id))){
                    if(raw==null)throw new IOException("Archivo no disponible");
                    InputStream guarded=new FilterInputStream(raw){
                        private long nextCheck;
                        private void check()throws IOException{
                            long time=SystemClock.elapsedRealtime();
                            if(epoch!=generation||time>=nextCheck&&!live(c,pkg,tree,epoch))throw new IOException("Captura pausada");
                            if(time>=nextCheck)nextCheck=time+250;
                        }
                        @Override public int read()throws IOException{check();return in.read();}
                        @Override public int read(byte[] b,int off,int len)throws IOException{check();return in.read(b,off,len);}
                    };
                    hash=media.importStream(guarded,f.name,f.mime,false,f.arrival,false,()->live(c,pkg,tree,epoch)&&f.unchanged(),f.size);
                }
                long length=duration(c,tree,f);
                synchronized(AutoMedia.class){
                    if(!live(c,pkg,tree,epoch))return;
                    List<PendingMatch> matches=pendingMatches(c,System.currentTimeMillis());
                    if(matches.size()<96&&f.unchanged()&&!ChatLinks.linkedHashes(c).contains(hash)&&matches.stream().noneMatch(m->m.hash.equals(hash))){
                        matches.add(new PendingMatch(hash,pkg,f.arrival,length,System.currentTimeMillis()));saveMatches(c,matches);
                    }
                    seen.add(key);
                    if(!prefs(c).edit().putStringSet("seen",new HashSet<>(seen)).putLong("saved",prefs(c).getLong("saved",0)+1).commit())throw new IOException("No se pudo registrar el archivo");
                    if(f.direct!=null)arrivals.remove(f.direct.getPath());
                }
                CaptureDiagnostics.add(c,"autoSaved");CaptureDiagnostics.add(c,category(f.name));
                CaptureDiagnostics.add(c,"autoPending");
                LocalEvents.changed();
            }catch(StoragePolicy.Limited e){CaptureDiagnostics.add(c,"autoLimit");}
            catch(Exception e){if(live(c,pkg,tree,epoch))CaptureDiagnostics.add(c,"autoError");}
        }
        reconcile(c,pkg,tree,epoch,media);
        CaptureDiagnostics.add(c,"autoScan");
    }
}
