package com.msgbackup.app;

import android.app.*;
import android.content.*;
import android.os.*;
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
    private volatile int generation;
    private final LinkedHashMap<String,Stream> streams=new LinkedHashMap<String,Stream>(32,.75f,true) {
        protected boolean removeEldestEntry(Map.Entry<String,Stream> e){return size()>256;}
    };
    private static final class Stream {
        final String id=History.uuid();
        String topic="", previous="";
        final Set<String> seen=new HashSet<>();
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
        super.onListenerConnected(); connected=true;
        handler.post(()->{streams.clear(); try{History.prune(this);}catch(RuntimeException unavailable){ /* fail closed */ }});
        syncIndicator();
    }
    @Override public void onListenerDisconnected() {
        connected=false; generation++;
        handler.post(streams::clear); syncIndicator();
        super.onListenerDisconnected();
    }
    @Override public void onDestroy() {
        connected=false; generation++;
        History.prefs(this).unregisterOnSharedPreferenceChangeListener(this);
        handler.removeCallbacksAndMessages(null); worker.quitSafely();
        getSystemService(NotificationManager.class).cancel(INDICATOR);
        super.onDestroy();
    }
    @Override public void onSharedPreferenceChanged(SharedPreferences p,String key) {
        generation++; handler.post(()->{streams.clear(); try{History.prune(this);}catch(RuntimeException unavailable){ /* fail closed */ }}); syncIndicator();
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
        if(sbn==null || !connected || !History.captureAllowed(this,sbn.getPackageName()) || !visible(this)) return;
        final int epoch=generation;
        handler.post(()->{
            if(!connected || epoch!=generation || !History.captureAllowed(this,sbn.getPackageName()) || !visible(this)) return;
            try { record(sbn,remove); }
            catch(RuntimeException malformedOrUnavailable) { /* Never log notification contents. */ if(History.storageUnavailable)syncIndicator(); }
        });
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
            streams.remove(key); return;
        }
        Bundle b=n.extras;
        String title=field(b.getCharSequence(Notification.EXTRA_TITLE),512);
        String conversation=field(b.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE),512);
        String topic=conversation.isEmpty()?title:conversation;
        String body=field(b.getCharSequence(Notification.EXTRA_BIG_TEXT),4096);
        String shortText=field(b.getCharSequence(Notification.EXTRA_TEXT),4096);
        if(body.isEmpty()) body=shortText;
        if(History.sensitive(title,conversation,body,shortText) || History.excluded(this,title,conversation)) {
            streams.remove(key); return;
        }
        if(s==null || !s.topic.equals(topic)) {
            s=new Stream(); s.topic=topic; streams.put(key,s);
        }
        History.prune(this);
        boolean summary=(n.flags&Notification.FLAG_GROUP_SUMMARY)!=0;
        Parcelable[] items=b.getParcelableArray(Notification.EXTRA_MESSAGES);
        if(!summary && items!=null && items.length>0) {
            if(items.length>100) return;
            Set<String> current=new HashSet<>();
            for(Parcelable item:items) {
                if(!(item instanceof Bundle)) continue;
                Bundle msg=(Bundle)item;
                String sender=field(msg.getCharSequence("sender"),512);
                if(Build.VERSION.SDK_INT>=28 && msg.getParcelable("sender_person") instanceof Person)
                    sender=field(((Person)msg.getParcelable("sender_person")).getName(),512);
                String text=field(msg.getCharSequence("text"),4096);
                long time=msg.getLong("time",0);
                if(text.isEmpty() || History.sensitive(sender,text) || History.excluded(this,sender)) continue;
                String signature=digest(sender,Long.toString(time),text);
                boolean fresh=current.add(signature) && !s.seen.contains(signature);
                if(fresh) {
                    History.observe(this,s.id,pkg,source,topic,sender,text,History.MESSAGE,time,false);
                    s.written=true;
                }
            }
            s.seen.clear(); s.seen.addAll(current);
            return;
        }
        String signature=digest(topic,body,String.valueOf(summary));
        if(signature.equals(s.previous)) return;
        String kind=summary?History.GROUP:(s.written?History.UPDATE:History.POST);
        History.observe(this,s.id,pkg,source,topic,"",body,kind,0,s.written);
        s.previous=signature; s.written=true;
    }
}
