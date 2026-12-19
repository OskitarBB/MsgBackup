package com.msgbackup.app;

import android.app.*;
import android.content.*;
import android.os.*;
import android.net.Uri;
import android.graphics.Bitmap;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import android.content.pm.ProviderInfo;
import android.service.notification.*;
import java.security.MessageDigest;
import java.util.*;

/** Serializes callbacks, recording only events from explicitly selected applications. */
public final class CaptureService extends NotificationListenerService implements SharedPreferences.OnSharedPreferenceChangeListener {
    static volatile boolean connected;
    private static final String CHANNEL="capture_status";
    private static final int INDICATOR=43;
    private HandlerThread worker;
    private Handler handler;
    private final java.util.concurrent.ThreadPoolExecutor attachments=new java.util.concurrent.ThreadPoolExecutor(1,1,0L,
        java.util.concurrent.TimeUnit.SECONDS,new java.util.concurrent.ArrayBlockingQueue<>(32),new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
    private volatile int generation;
    private long lastPruneElapsed=-60000L;
    private final LinkedHashMap<String,Stream> streams=new LinkedHashMap<String,Stream>(32,.75f,true) {
        protected boolean removeEldestEntry(Map.Entry<String,Stream> e){return size()>256;}
    };
    private static final class Stream {
        final String id=History.uuid();
        String topic="", previous="";
        final Set<String> seen=new HashSet<>();
        final Map<String,String> ids=new HashMap<>();
        String lastId;
        boolean written;
    }
    @Override public void onCreate() {
        super.onCreate();
        worker=new HandlerThread("MsgBackup-observaciones");
        worker.start(); handler=new Handler(worker.getLooper());
        History.prefs(this).registerOnSharedPreferenceChangeListener(this);
        createChannel(this);
    }
    static void createChannel(Context c) {
        c.getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"Estado de captura",NotificationManager.IMPORTANCE_LOW));
    }
    static boolean visible(Context c) {
        NotificationManager mgr=c.getSystemService(NotificationManager.class);
        NotificationChannel channel=mgr.getNotificationChannel(CHANNEL);
        return mgr.areNotificationsEnabled() && channel!=null && channel.getImportance()!=NotificationManager.IMPORTANCE_NONE;
    }
    @Override public void onListenerConnected() {
        super.onListenerConnected(); connected=true; CaptureDiagnostics.add(this,"connected");
        handler.post(()->{streams.clear(); try{History.prune(this);}catch(RuntimeException unavailable){ /* fail closed */ }});
        syncIndicator(); AutoMedia.start(this); LocalEvents.changed();
    }
    @Override public void onListenerDisconnected() {
        connected=false; generation++; AutoMedia.stop(); CaptureDiagnostics.add(this,"disconnected");
        handler.post(streams::clear); syncIndicator();
        super.onListenerDisconnected(); LocalEvents.changed();
        reconnect(this);
    }
    @Override public void onDestroy() {
        connected=false; generation++; AutoMedia.stop();
        History.prefs(this).unregisterOnSharedPreferenceChangeListener(this);
        handler.removeCallbacksAndMessages(null); worker.quitSafely();attachments.shutdownNow();
        getSystemService(NotificationManager.class).cancel(INDICATOR);
        super.onDestroy();
    }
    @Override public void onSharedPreferenceChanged(SharedPreferences p,String key) {
        generation++; AutoMedia.invalidate(this,key); handler.post(()->{streams.clear(); try{History.prune(this);}catch(RuntimeException unavailable){ /* fail closed */ }}); syncIndicator(); LocalEvents.changed();
    }
    static void reconnect(Context c){
        if(connected || !History.granted(c) || !History.prefs(c).getBoolean("active",false))return;
        try{requestRebind(new ComponentName(c,CaptureService.class));}catch(RuntimeException ignored){}
    }
    private void syncIndicator() {
        NotificationManager mgr=getSystemService(NotificationManager.class);
        if(!connected || !History.prefs(this).getBoolean("active",false) || History.allowed(this).isEmpty() || !visible(this)) {
            mgr.cancel(INDICATOR); return;
        }
        Intent launch=getPackageManager().getLaunchIntentForPackage(getPackageName());
        if(launch==null) return;
        Notification n=new Notification.Builder(this,CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_save).setContentTitle(History.storageUnavailable?"MsgBackup · Almacenamiento no disponible":"MsgBackup · Captura activa")
                .setContentText(History.storageUnavailable?"No se pudo guardar el último aviso.":"Solo se guardan avisos de las aplicaciones seleccionadas.")
                .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
                .setContentIntent(PendingIntent.getActivity(this,0,launch,PendingIntent.FLAG_IMMUTABLE)).build();
        mgr.notify(INDICATOR,n);
    }
    static String field(CharSequence text,int max) {
        if(text==null) return "";
        if(text.length()>max) throw new IllegalArgumentException("Campo demasiado largo");
        return text.toString();
    }
    static String digest(String... fields) {
        try {
            MessageDigest d=MessageDigest.getInstance("SHA-256");
            for(String x:fields) {
                d.update(Integer.toString(x.length()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                d.update((byte)':'); d.update(x.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            return android.util.Base64.encodeToString(d.digest(),android.util.Base64.NO_WRAP);
        } catch(java.security.NoSuchAlgorithmException e) {throw new AssertionError(e);}
    }
    @Override public void onNotificationPosted(StatusBarNotification sbn) {enqueue(sbn,false);}
    @Override public void onNotificationRemoved(StatusBarNotification sbn) {enqueue(sbn,true);}
    private void enqueue(StatusBarNotification sbn,boolean remove) {
        if(sbn==null || !History.allowed(this).contains(sbn.getPackageName()) || sbn.getPackageName().equals(getPackageName()))return;
        if(!History.captureAllowed(this,sbn.getPackageName()))return;
        if(!remove)CaptureDiagnostics.add(this,"received");
        if(!connected || !visible(this)){CaptureDiagnostics.add(this,"guards");return;}
        final int epoch=generation;
        if(handler.post(()->{
            try{
                if(!connected || epoch!=generation || !History.captureAllowed(this,sbn.getPackageName()) || !visible(this)){
                    CaptureDiagnostics.add(this,"guards");return;
                }
                if(!remove)CaptureDiagnostics.add(this,"processed");
                record(sbn,remove);
                if(!remove)AutoMedia.kick(this);
            }catch(RuntimeException failure){
                CaptureDiagnostics.add(this,History.storageUnavailable?"storage":"error");
                if(History.storageUnavailable)syncIndicator();
            }
        })&&!remove)CaptureDiagnostics.add(this,"queued");
    }
    private void captureAttachment(String pkg,String topic,String sender,String id,Uri uri,String mime){
        if(uri==null)return;
        final int epoch=generation;
        try{attachments.execute(()->{
            if(connected&&epoch==generation)copyAttachment(pkg,topic,sender,id,uri,mime,epoch);
        });}catch(java.util.concurrent.RejectedExecutionException e){CaptureDiagnostics.add(this,"mediaError");}
    }
    private void copyAttachment(String pkg,String topic,String sender,String id,Uri uri,String mime,int epoch){
        // Only a URI explicitly published as message data, owned by the selected source,
        // and already readable under normal Android access checks. Never scan storage.
        if(uri==null||!History.contains(this,id)||!History.captureAllowed(this,pkg)||!visible(this)||History.excluded(this,topic,sender))return;
        CaptureDiagnostics.add(this,"mediaUri");
        if(!History.prefs(this).getBoolean("capture_media",false)){CaptureDiagnostics.add(this,"mediaOff");return;}
        if(mime==null||!"content".equals(uri.getScheme())){CaptureDiagnostics.add(this,"mediaDenied");return;}
        try{
            if(uri.getAuthority()==null||uri.getAuthority().equals(getPackageName()+".files")){CaptureDiagnostics.add(this,"mediaDenied");return;}
            ProviderInfo owner=getPackageManager().resolveContentProvider(uri.getAuthority(),0);
            if(owner==null||!pkg.equals(owner.packageName)){CaptureDiagnostics.add(this,"mediaDenied");return;}
            if(checkUriPermission(uri,android.os.Process.myPid(),android.os.Process.myUid(),Intent.FLAG_GRANT_READ_URI_PERMISSION)
                 !=android.content.pm.PackageManager.PERMISSION_GRANTED){CaptureDiagnostics.add(this,"mediaDenied");return;}
            if(!mime.matches("(?i)[a-z0-9.+_-]+/[a-z0-9.+_-]+")){CaptureDiagnostics.add(this,"mediaDenied");return;}
            String name="Adjunto";
            try(java.io.InputStream in=getContentResolver().openInputStream(uri)){
                String hash=new Media(this).importStream(in,name,mime,false,System.currentTimeMillis(),false,
                    ()->connected&&epoch==generation&&History.captureAllowed(this,pkg)&&visible(this)&&!History.excluded(this,topic,sender)
                        &&History.contains(this,id)&&History.prefs(this).getBoolean("capture_media",false));
                if(History.captureAllowed(this,pkg)&&History.prefs(this).getBoolean("capture_media",false)&&History.contains(this,id))
                    {ChatLinks.add(this,id,hash,false);CaptureDiagnostics.add(this,"mediaSaved");}
            }
        }catch(Exception ignored){CaptureDiagnostics.add(this,"mediaError");}
    }
    // BigPictureStyle can publish a visible bitmap even without a readable file URI.
    // This is explicitly a preview, never a claim that the original file was recovered.
    static Bitmap previewBitmap(Context context,Bundle extras){
        Object value=extras.getParcelable(Notification.EXTRA_PICTURE);
        if(value instanceof Bitmap)return (Bitmap)value;
        if(Build.VERSION.SDK_INT>=31){
            Object pictureIcon=extras.getParcelable(Notification.EXTRA_PICTURE_ICON);
            if(pictureIcon instanceof android.graphics.drawable.Icon){
                android.graphics.drawable.Icon icon=(android.graphics.drawable.Icon)pictureIcon;
                if(icon.getType()==android.graphics.drawable.Icon.TYPE_BITMAP){
                    android.graphics.drawable.Drawable drawable=icon.loadDrawable(context);
                    if(drawable instanceof android.graphics.drawable.BitmapDrawable)return ((android.graphics.drawable.BitmapDrawable)drawable).getBitmap();
                }
            }
        }
        return null;
    }
    private void capturePreview(Bundle extras,String pkg,String topic,String sender,String id){
        if(id==null||!History.captureAllowed(this,pkg)||!visible(this)||History.excluded(this,topic,sender))return;
        try{
            Bitmap picture=previewBitmap(this,extras);
            if(picture==null||!History.contains(this,id))return;
            CaptureDiagnostics.add(this,"mediaPreview");
            if(!History.prefs(this).getBoolean("capture_media",false)){CaptureDiagnostics.add(this,"mediaOff");return;}
            if(picture.getWidth()<1||picture.getHeight()<1)return;
            float factor=Math.min(1f,1024f/Math.max(picture.getWidth(),picture.getHeight()));
            Bitmap scaled=factor<1f?Bitmap.createScaledBitmap(picture,Math.max(1,Math.round(picture.getWidth()*factor)),
                Math.max(1,Math.round(picture.getHeight()*factor)),true):picture;
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            if(!scaled.compress(Bitmap.CompressFormat.PNG,100,bytes)||bytes.size()>8*1024*1024)return;
            if(!History.captureAllowed(this,pkg)||!History.prefs(this).getBoolean("capture_media",false)||!History.contains(this,id))return;
            String hash=new Media(this).importStream(new ByteArrayInputStream(bytes.toByteArray()),
                "Vista previa del aviso.png","image/png",false,System.currentTimeMillis(),false);
            if(History.captureAllowed(this,pkg)&&History.prefs(this).getBoolean("capture_media",false)&&History.contains(this,id))
                {ChatLinks.add(this,id,hash,false);CaptureDiagnostics.add(this,"mediaSaved");}
        }catch(Exception ignored){CaptureDiagnostics.add(this,"mediaError");}
    }
    private void record(StatusBarNotification sbn,boolean remove) {
        String key=sbn.getKey(), pkg=sbn.getPackageName(), source=Integer.toString(sbn.getId());
        Stream s=streams.get(key);
        if(remove) {
            streams.remove(key);
            if(s!=null && s.written) History.observe(this,s.id,pkg,source,s.topic,"","",History.REMOVE,0,true);
            return;
        }
        Notification n=sbn.getNotification();
        if(n==null || n.visibility==Notification.VISIBILITY_SECRET || n.extras==null || (n.flags&Notification.FLAG_FOREGROUND_SERVICE)!=0) {
            CaptureDiagnostics.add(this,"unsupported");streams.remove(key); return;
        }
        Bundle b=n.extras;
        String title=field(b.getCharSequence(Notification.EXTRA_TITLE),512);
        String conversation=field(b.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE),512);
        String topic=conversation.isEmpty()?title:conversation;
        String body=field(b.getCharSequence(Notification.EXTRA_BIG_TEXT),4096);
        String shortText=field(b.getCharSequence(Notification.EXTRA_TEXT),4096);
        if(body.isEmpty()) body=shortText;
        if(History.sensitive(title,conversation,body,shortText)){
            CaptureDiagnostics.add(this,"private");streams.remove(key);return;
        }
        if(History.excluded(this,title,conversation)){
            CaptureDiagnostics.add(this,"excluded");streams.remove(key);return;
        }
        if(s==null || !s.topic.equals(topic)) {
            s=new Stream(); s.topic=topic; streams.put(key,s);
        }
        long elapsed=SystemClock.elapsedRealtime();
        if(elapsed-lastPruneElapsed>=60000L){History.prune(this);lastPruneElapsed=elapsed;}
        boolean summary=(n.flags&Notification.FLAG_GROUP_SUMMARY)!=0;
        CaptureDiagnostics.add(this,summary?"summaryReceived":"individual");
        Parcelable[] items=b.getParcelableArray(Notification.EXTRA_MESSAGES);
        if(!summary && items!=null && items.length>0) {
            CaptureDiagnostics.add(this,"messageArray");
            if(items.length>100){CaptureDiagnostics.add(this,"unsupported");return;}
            Set<String> current=new HashSet<>();
            for(Parcelable item:items) {
                if(!(item instanceof Bundle)){CaptureDiagnostics.add(this,"unsupported");continue;}
                Bundle msg=(Bundle)item;
                String sender=field(msg.getCharSequence("sender"),512);
                if(Build.VERSION.SDK_INT>=28 && msg.getParcelable("sender_person") instanceof Person)
                    sender=field(((Person)msg.getParcelable("sender_person")).getName(),512);
                String text=field(msg.getCharSequence("text"),4096);
                long time=msg.getLong("time",0);
                Uri attachment=msg.getParcelable("uri");
                String mime=msg.getString("type");
                if(text.isEmpty()&&attachment==null){CaptureDiagnostics.add(this,"empty");continue;}
                if(History.sensitive(sender,text)){CaptureDiagnostics.add(this,"private");continue;}
                if(History.excluded(this,sender)){CaptureDiagnostics.add(this,"excluded");continue;}
                if(text.isEmpty())text="Adjunto anunciado";
                String signature=digest(sender,Long.toString(time),text);
                boolean fresh=current.add(signature) && !s.seen.contains(signature);
                if(!fresh)CaptureDiagnostics.add(this,"duplicate");
                if(fresh) {
                    String id=History.observe(this,s.id,pkg,source,topic,sender,text,History.MESSAGE,time,false);
                    if(id!=null){s.written=true;s.ids.put(signature,id);captureAttachment(pkg,topic,sender,id,attachment,mime);
                        if(items.length==1&&attachment==null)capturePreview(b,pkg,topic,sender,id);
                    }
                }else if(History.prefs(this).getBoolean("capture_media",false)){
                    String id=s.ids.get(signature);
                    if(id!=null&&ChatLinks.get(this,id).isEmpty()){
                        if(attachment!=null)captureAttachment(pkg,topic,sender,id,attachment,mime);
                        else if(items.length==1)capturePreview(b,pkg,topic,sender,id);
                    }
                }
            }
            s.seen.clear(); s.seen.addAll(current);s.ids.keySet().retainAll(current);
            return;
        }
        // Preserve technical observations without presenting them as a conversation.
        if(!summary&&!ConversationNotice.visible(pkg,topic,body,History.POST))summary=true;
        String signature=digest(topic,body,String.valueOf(summary));
        if(signature.equals(s.previous)){
            CaptureDiagnostics.add(this,"duplicate");
            if(!summary&&s.lastId!=null&&History.prefs(this).getBoolean("capture_media",false)&&ChatLinks.get(this,s.lastId).isEmpty())capturePreview(b,pkg,topic,"",s.lastId);
            return;
        }
        String kind=summary?History.GROUP:(s.written?History.UPDATE:History.POST);
        String id=History.observe(this,s.id,pkg,source,topic,"",body,kind,0,s.written);
        if(id!=null&&!summary)capturePreview(b,pkg,topic,"",id);
        s.previous=signature; s.lastId=id; s.written=id!=null||s.written;
    }
}
