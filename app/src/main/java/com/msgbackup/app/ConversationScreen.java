package com.msgbackup.app;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;
import java.text.DateFormat;

final class ConversationScreen {
    static final int PICK=5112;
    private final MainActivity host;
    private final MediaScreen mediaView;
    private final Media media;
    private final Design d;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final ExecutorService queries=Executors.newSingleThreadExecutor();
    private Future<?> pendingQuery,warmup;
    private final ReadMemo memo=new ReadMemo();
    private final ThreadPoolExecutor images=new ThreadPoolExecutor(1,1,0L,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(32),new ThreadPoolExecutor.DiscardOldestPolicy());
    private final android.util.LruCache<String,Bitmap> thumbs=new android.util.LruCache<String,Bitmap>(4096){
        @Override protected int sizeOf(String key,Bitmap b){return Math.max(1,b.getByteCount()/1024);}
    };
    private final Handler main=new Handler(Looper.getMainLooper());
    private LinearLayout list;
    private ScrollView scroll;
    private String pkg="",topic="",term="",filter="Todos",pendingId;
    private static final int FIRST_CHAT=12,FIRST_HOME=16;
    private int limit=FIRST_CHAT,homeLimit=FIRST_HOME,revision;
    private long visibleSince,cacheSession;
    private final Set<String> deleting=new HashSet<>();
    private Page<JSONObject> cachedHome;
    private final android.util.LruCache<String,Page<Entry>> cachedChats=new android.util.LruCache<>(3);
    private boolean cacheAllowed;
    static final class Page<T> {
        final List<T> rows;final boolean more;final long version,oldest,expires;
        final int limit;
        Page(List<T> rows,boolean more,long version,long oldest,int limit){
            this.rows=rows;this.more=more;this.version=version;this.oldest=oldest;this.limit=limit;
            expires=SystemClock.elapsedRealtime()+120000;
        }
        boolean fresh(long cutoff){return version==LocalEvents.version()&&oldest>=cutoff&&SystemClock.elapsedRealtime()<expires;}
    }
    private boolean fresh(Page<?> page,int max){return cacheAllowed&&page!=null&&page.limit==max&&page.fresh(History.cutoff(host));}
    private String selectedKey(){return pkg+"\n"+topic;}
    private void cancelWarmup(){if(warmup!=null)warmup.cancel(true);}
    private void clearPages(){cachedHome=null;cachedChats.evictAll();}
    private long oldest(JSONArray rows)throws JSONException{
        long min=Long.MAX_VALUE;for(int i=0;i<rows.length();i++)min=Math.min(min,rows.getJSONObject(i).optLong("at"));return min;
    }
    private String chatKey(JSONObject r){return r.optString("pkg")+"\n"+r.optString("topic");}
    private boolean detail=false,closed=false;
    private final Runnable delayed=this::runDelayed;
    private void runDelayed(){
        if(closed||list==null)return;
        if(pendingQuery!=null&&!pendingQuery.isDone()){main.postDelayed(delayed,150);return;}
        refresh();
    }
    private final String[] types={"Todos","Texto","Ediciones y cambios","Eliminados y retirados","Imágenes","Videos","Audios","Documentos","GIFs","Stickers (WebP)","Otros archivos"};
    ConversationScreen(MainActivity h,MediaScreen v){host=h;mediaView=v;media=new Media(h);d=new Design(h);}
    boolean isDetail(){return detail;}
    void home(){detail=false;pkg="";topic="";term="";filter="Todos";limit=FIRST_CHAT;host.showChats();}
    void changed(){revision++;if(pendingQuery!=null)pendingQuery.cancel(true);cancelWarmup();main.removeCallbacks(delayed);main.postDelayed(delayed,120);}
    void dataChanged(boolean visible){clearPages();memo.reset();cancelWarmup();thumbs.evictAll();if(visible)changed();}
    void pauseCache(){cacheSession++;cacheAllowed=false;clearPages();memo.stop();cancelWarmup();revision++;
        main.removeCallbacks(delayed);if(pendingQuery!=null)pendingQuery.cancel(true);
        images.getQueue().clear();thumbs.evictAll();
    }
    void resumeCache(){cacheSession++;cacheAllowed=true;memo.start();}
    void suspend(){main.removeCallbacks(delayed);cancelWarmup();list=null;revision++;
        if(pendingQuery!=null)pendingQuery.cancel(true);
        images.getQueue().clear();
    }
    void close(){closed=true;pauseCache();suspend();queries.shutdownNow();images.shutdownNow();io.shutdownNow();}
    private void toast(String text){if(!closed)Toast.makeText(host,text,Toast.LENGTH_SHORT).show();}
    private String title(JSONObject r){String x=r.optString("topic");return x.isEmpty()?r.optString("pkg"):x;}
    private String source(String p){if(p.equals("com.whatsapp"))return "WhatsApp";if(p.equals("com.whatsapp.w4b"))return "WhatsApp Business";if(p.equals("com.msgbackup.fixture"))return "Laboratorio";
        try{return host.getPackageManager().getApplicationLabel(host.getPackageManager().getApplicationInfo(p,0)).toString();}
        catch(Exception e){return p;}}
    private String previewTime(long t){return date(t).equals(date(System.currentTimeMillis()))?time(t):date(t);}
    private String time(long t){return DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(t));}
    private String date(long t){return DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(t));}
    private TextView initial(String name){
        String ch=name.isEmpty()?"?":name.substring(0,name.offsetByCodePoints(0,1)).toUpperCase(Locale.ROOT);
        TextView a=d.text(ch,20,d.accent,true);a.setGravity(Gravity.CENTER);a.setBackground(d.shape(d.soft,50));return a;
    }
    private void watch(EditText x){x.addTextChangedListener(new TextWatcher(){
        public void beforeTextChanged(CharSequence s,int start,int count,int after){}
        public void onTextChanged(CharSequence s,int start,int before,int count){term=s.toString();changed();}
        public void afterTextChanged(Editable e){}
    });}
    View view(){
        visibleSince=SystemClock.elapsedRealtime();
        LinearLayout root=d.col();root.setPadding(d.dp(16),d.dp(4),d.dp(16),0);
        if(!detail){
            LinearLayout state=d.row();d.pad(state,12);state.setBackground(d.shape(d.surface,16));
            LinearLayout status=d.col();status.addView(d.text("Captura de mensajes",16,d.ink,true));
            TextView current=d.text(History.status(host),13,d.muted,false);status.addView(current);
            state.addView(status,new LinearLayout.LayoutParams(0,-2,1));
            Switch sw=new Switch(host);sw.setContentDescription("Activar o pausar captura");sw.setChecked(History.prefs(host).getBoolean("active",false));
            state.addView(sw);
            sw.setOnCheckedChangeListener((b,on)->{
                if(on&&(!History.granted(host)||History.allowed(host).isEmpty()||!CaptureService.visible(host))){
                    b.setOnCheckedChangeListener(null);b.setChecked(false);host.showSettings();return;
                }
                History.prefs(host).edit().putBoolean("active",on).apply();
                if(on)CaptureService.reconnect(host);
                current.setText(History.status(host));
            });
            current.setOnClickListener(v->host.showSettings());
            d.add(root,state,12);
            host.setCaptureStatus(current);
            EditText search=d.field("Buscar conversación",term,true);d.add(root,search,10);watch(search);
            d.section(root,"Chats");
        }else{
            LinearLayout bar=d.row();bar.setPadding(0,d.dp(8),0,d.dp(8));
            ImageView back=iconAction(R.drawable.mb_chevron,"Volver a chats",v->home());back.setRotation(180);
            bar.addView(back,d.dp(48),d.dp(48));
            bar.addView(initial(topic),d.dp(42),d.dp(42));
            LinearLayout name=d.col();name.setPadding(d.dp(10),0,d.dp(6),0);
            TextView header=d.text(topic.isEmpty()?source(pkg):topic,19,d.ink,true);header.setMaxLines(2);header.setEllipsize(TextUtils.TruncateAt.END);
            name.addView(header);name.addView(d.text(source(pkg)+" · Archivo local",12,d.muted,false));
            bar.addView(name,new LinearLayout.LayoutParams(0,-2,1));
            ImageView searchIcon=iconAction(R.drawable.mb_search,"Buscar dentro del chat",null);bar.addView(searchIcon,d.dp(48),d.dp(48));
            ImageView filterIcon=iconAction(R.drawable.mb_filter,"Filtrar conversación",null);bar.addView(filterIcon,d.dp(48),d.dp(48));
            d.add(root,bar,4);
            EditText search=d.field("Buscar dentro del chat",term,true);d.add(root,search,8);watch(search);
            search.setVisibility(term.isEmpty()?View.GONE:View.VISIBLE);
            searchIcon.setOnClickListener(v->{
                if(search.getVisibility()==View.VISIBLE){search.setText("");search.setVisibility(View.GONE);}
                else{search.setVisibility(View.VISIBLE);search.requestFocus();((android.view.inputmethod.InputMethodManager)host.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(search,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);}
            });
            TextView activeFilter=d.text("",13,d.accent,true);d.pad(activeFilter,8);activeFilter.setBackground(d.shape(d.soft,12));
            d.add(root,activeFilter,8);activeFilter.setVisibility(filter.equals("Todos")?View.GONE:View.VISIBLE);
            activeFilter.setText(filter+" · Quitar filtro");
            activeFilter.setOnClickListener(v->{filter="Todos";activeFilter.setVisibility(View.GONE);changed();});
            filterIcon.setOnClickListener(v->new AlertDialog.Builder(host).setTitle("Filtrar este chat")
                .setSingleChoiceItems(types,Math.max(0,Arrays.asList(types).indexOf(filter)),(dialog,n)->{
                    filter=types[n];activeFilter.setText(filter+" · Quitar filtro");activeFilter.setVisibility(filter.equals("Todos")?View.GONE:View.VISIBLE);dialog.dismiss();changed();
                }).setNegativeButton("Cerrar",null).show());
        }
        scroll=new ScrollView(host);scroll.setFillViewport(false);list=d.col();scroll.addView(list);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if(!detail&&term.isEmpty()&&fresh(cachedHome,homeLimit)){
            CaptureDiagnostics.add(host,"homeHit");drawHome(cachedHome.rows,cachedHome.more);measured(false);prefetch(cachedHome.rows);
        }else if(detail&&term.isEmpty()&&filter.equals("Todos")&&fresh(cachedChats.get(selectedKey()),limit)){
            CaptureDiagnostics.add(host,"chatHit");Page<Entry> page=cachedChats.get(selectedKey());drawChat(page.rows,page.more);measured(true);
        }else{
            LinearLayout target=list;
            main.postDelayed(()->{
                if(!closed&&list==target&&target.getChildCount()==0&&cacheAllowed){
                    ProgressBar progress=new ProgressBar(host);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(d.dp(24),d.dp(24));
                    lp.gravity=Gravity.CENTER_HORIZONTAL;lp.topMargin=d.dp(24);
                    progress.setContentDescription("Consultando archivo local");target.addView(progress,lp);
                }
            },250);
            refresh();
        }
        return root;
    }
    private ImageView iconAction(int resource,String desc,View.OnClickListener click){
        ImageView icon=d.icon(resource,d.accent);d.pad(icon,12);icon.setBackground(d.ripple(d.bg,24));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);icon.setContentDescription(desc);icon.setFocusable(true);
        if(click!=null)icon.setOnClickListener(click);return icon;
    }
    private void select(JSONObject r){if(deleting.contains(chatKey(r)))return;detail=true;pkg=r.optString("pkg");topic=r.optString("topic");term="";filter="Todos";limit=FIRST_CHAT;host.showChats();}
    private static final class Entry {
        JSONObject r;final List<JSONObject> older=new ArrayList<>();
        boolean removed,confirmedEdit,confirmedDelete;
        Map<Media.Item,Boolean> files=new LinkedHashMap<>();
        Entry(JSONObject r){this.r=r;}
    }
    private Page<Entry> readChat(String p,String t,int max,String q,String f,long version,ReadMemo.Session reader)throws Exception{
        JSONArray rows=History.chatRows(host,p,t,max+1,reader);boolean more=rows.length()>max;
                List<Entry> entries=new ArrayList<>();Map<String,List<Entry>> streams=new HashMap<>();
                Map<String,Entry> identities=new HashMap<>();
                Map<String,Media.Item> loadedMedia=new HashMap<>();
                for(int i=Math.min(rows.length(),max)-1;i>=0;i--){
                    if(Thread.currentThread().isInterrupted())throw new CancellationException();
                    JSONObject r=rows.getJSONObject(i);String kind=r.optString("kind"),stream=r.optString("stream");
                    if(History.GROUP.equals(kind))continue;
                    List<Entry> same=streams.computeIfAbsent(stream,k->new ArrayList<>());
                    if(History.REMOVE.equals(kind)){
                        if(same.size()==1)same.get(0).removed=true;
                        else if(!same.isEmpty())entries.add(new Entry(r));
                        continue;
                    }
                    Entry e=new Entry(r);
                    // Correlation is a candidate, not proof of a remote edit.
                    long sent=r.optLong("sent");String identity=stream+"\n"+sent+"\n"+r.optString("sender");
                    Entry prior=sent>0&&History.MESSAGE.equals(kind)?identities.get(identity):null;
                    if(prior!=null&&!prior.removed&&!r.optString("body").equals(prior.r.optString("body"))){
                        e.older.addAll(prior.older);e.older.add(prior.r);
                        e.files.putAll(prior.files);e.confirmedEdit=prior.confirmedEdit;e.confirmedDelete=prior.confirmedDelete;
                        int position=entries.indexOf(prior);
                        if(position>=0)entries.set(position,e);
                        same.remove(prior);
                    }
                    for(Map.Entry<String,Boolean> link:ChatLinks.get(host,r.optString("id")).entrySet()){
                        String hash=link.getKey();
                        if(!loadedMedia.containsKey(hash))loadedMedia.put(hash,media.get(hash));
                        Media.Item item=loadedMedia.get(hash);if(item!=null)e.files.merge(item,link.getValue(),(a,b)->a&&b);
                    }
                    e.confirmedEdit|=ChatLabels.has(host,r.optString("id"),"edited");
                    e.confirmedDelete|=ChatLabels.has(host,r.optString("id"),"deleted");
                    if(sent>0&&History.MESSAGE.equals(kind))identities.put(identity,e);
                    same.add(e);if(!entries.contains(e))entries.add(e);

                }
                entries.removeIf(e->!matches(e,f,q));
        if(Thread.currentThread().isInterrupted())throw new CancellationException();
        return new Page<>(entries,more,version,oldest(rows),max);
    }
    private void measured(boolean chat){
        final LinearLayout target=list;final long start=visibleSince;
        target.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener(){
            public boolean onPreDraw(){
                if(target.getViewTreeObserver().isAlive())target.getViewTreeObserver().removeOnPreDrawListener(this);
                if(target==list&&cacheAllowed&&!closed)CaptureDiagnostics.duration(host,chat?"chat_ui_ms":"home_ui_ms",SystemClock.elapsedRealtime()-start);
                return true;
            }
        });
    }
    private void prefetch(List<JSONObject> rows){
        cancelWarmup();if(!cacheAllowed||closed||detail)return;
        final long version=LocalEvents.version(),session=cacheSession;
        final List<JSONObject> targets=new ArrayList<>();
        for(JSONObject r:rows){
            if(targets.size()>=2)break;
            if(!deleting.contains(chatKey(r))&&!fresh(cachedChats.get(chatKey(r)),FIRST_CHAT))targets.add(r);
        }
        if(targets.isEmpty())return;
        final ReadMemo.Session reader=memo.session();
        warmup=queries.submit(()->{
            for(JSONObject r:targets){
                if(Thread.currentThread().isInterrupted()||LocalEvents.version()!=version)return;
                try{
                    Page<Entry> page=readChat(r.optString("pkg"),r.optString("topic"),FIRST_CHAT,"","Todos",version,reader);
                    host.runOnUiThread(()->{if(!closed&&cacheAllowed&&session==cacheSession&&page.fresh(History.cutoff(host))&&!deleting.contains(chatKey(r)))cachedChats.put(chatKey(r),page);});
                }catch(Exception ignored){return;}
            }
        });
    }
    private void refresh(){
        if(closed||list==null||!cacheAllowed)return;
        cancelWarmup();
        int token=++revision;boolean chat=detail;String p=pkg,t=topic,q=term.toLowerCase(Locale.ROOT),f=filter;int max=limit,homeMax=homeLimit;
        long version=LocalEvents.version();ReadMemo.Session reader=memo.session();
        if(pendingQuery!=null)pendingQuery.cancel(true);
        pendingQuery=queries.submit(()->{
            try{
                long started=SystemClock.elapsedRealtime();
                if(!chat){
                    int cap=q.isEmpty()?homeMax:200;
                    JSONArray rows=History.chatList(host,cap+1,reader);List<JSONObject> data=new ArrayList<>();
                    boolean more=rows.length()>cap&&cap<200;
                    for(int i=0;i<Math.min(rows.length(),cap);i++){JSONObject r=rows.getJSONObject(i);if((title(r)+" "+source(r.optString("pkg"))+" "+r.optString("body")).toLowerCase(Locale.ROOT).contains(q))data.add(r);}
                    if(Thread.currentThread().isInterrupted())return;
                    Page<JSONObject> page=new Page<>(data,more,version,oldest(rows),homeMax);
                    CaptureDiagnostics.duration(host,"home_ms",SystemClock.elapsedRealtime()-started);
                    host.runOnUiThread(()->{if(valid(token)){
                        if(!page.fresh(History.cutoff(host))){changed();return;}
                        if(q.isEmpty()){cachedHome=page;}
                        boolean first=list.getChildCount()==0||list.getChildAt(0) instanceof ProgressBar;
                        drawHome(data,more);if(first)measured(false);
                        if(q.isEmpty())prefetch(data);
                    }});
                }else{
                    Page<Entry> page=readChat(p,t,max,q,f,version,reader);
                    CaptureDiagnostics.duration(host,"chat_ms",SystemClock.elapsedRealtime()-started);
                    host.runOnUiThread(()->{if(valid(token)){
                        if(!page.fresh(History.cutoff(host))){changed();return;}
                        if(q.isEmpty()&&f.equals("Todos")&&max==FIRST_CHAT)cachedChats.put(selectedKey(),page);
                        boolean first=list.getChildCount()==0||list.getChildAt(0) instanceof ProgressBar;
                        drawChat(page.rows,page.more);if(first)measured(true);
                    }});
                }
            }catch(CancellationException ignored){}catch(Exception e){
                if(!Thread.currentThread().isInterrupted())host.runOnUiThread(()->{if(valid(token)){list.removeAllViews();d.empty(list,"No se pudo consultar","Revisa el almacenamiento local.");}});
            }
        });
    }
    private boolean valid(int t){return !closed&&cacheAllowed&&list!=null&&t==revision&&!host.isDestroyed();}
    private boolean matches(Entry e,String f,String q){
        StringBuilder text=new StringBuilder(e.r.optString("body")).append(' ').append(e.r.optString("sender"));
        for(JSONObject previous:e.older)text.append(' ').append(previous.optString("body"));
        for(Media.Item m:e.files.keySet())text.append(' ').append(m.name);
        if(!text.toString().toLowerCase(Locale.ROOT).contains(q))return false;
        if(f.equals("Todos"))return true;
        if(f.equals("Ediciones y cambios"))return e.confirmedEdit||!e.older.isEmpty()||History.UPDATE.equals(e.r.optString("kind"));
        if(f.equals("Eliminados y retirados"))return e.confirmedDelete||e.removed||History.REMOVE.equals(e.r.optString("kind"));
        if(f.equals("Texto"))return !e.r.optString("body").isEmpty()&&e.files.isEmpty();
        for(Media.Item m:e.files.keySet()){
            if(f.equals("GIFs")&&m.mime.equals("image/gif")||f.equals("Stickers (WebP)")&&m.mime.equals("image/webp")
                ||f.equals("Imágenes")&&m.mime.startsWith("image/")||f.equals("Videos")&&m.mime.startsWith("video/")
                ||f.equals("Audios")&&m.mime.startsWith("audio/")||f.equals("Documentos")&&Media.kind(m.mime).equals("Documentos")
                ||f.equals("Otros archivos")&&Media.kind(m.mime).equals("Comprimidos"))return true;
        }return false;
    }
    private void drawHome(List<JSONObject> rows,boolean more){
        int y=scroll.getScrollY();list.removeAllViews();
        if(rows.isEmpty())d.empty(list,"Aún no hay conversaciones","Los mensajes visibles de tus fuentes autorizadas aparecerán aquí.");
        for(JSONObject r:rows){
            if(deleting.contains(chatKey(r)))continue;
            LinearLayout row=d.row();d.pad(row,12);row.setBackground(d.ripple(d.surface,14));
            row.addView(initial(title(r)),d.dp(48),d.dp(48));
            LinearLayout text=d.col();text.setPadding(d.dp(12),0,d.dp(8),0);
            TextView name=d.text(title(r),17,d.ink,true);name.setMaxLines(1);name.setEllipsize(TextUtils.TruncateAt.END);text.addView(name);
            TextView preview=d.text(r.optString("body"),14,d.muted,false);preview.setMaxLines(1);preview.setEllipsize(TextUtils.TruncateAt.END);text.addView(preview);
            text.addView(d.text(source(r.optString("pkg")),11,d.muted,false));row.addView(text,new LinearLayout.LayoutParams(0,-2,1));
            row.addView(d.text(previewTime(r.optLong("at")),12,d.muted,false));row.setOnClickListener(v->select(r));row.setOnLongClickListener(v->{deleteChat(r,row);return true;});row.setFocusable(true);d.add(list,row,6);
        }
        if(more)d.add(list,d.button("Cargar más chats",false,false,v->{homeLimit=Math.min(200,homeLimit+30);changed();}),8);
        ScrollView target=scroll;target.post(()->{if(!closed&&scroll==target)target.scrollTo(0,y);});
    }
    private void deleteChat(JSONObject r,View row){
        new AlertDialog.Builder(host).setTitle("Eliminar chat")
            .setMessage("¿Eliminar la copia local de "+title(r)+"? Los archivos de la biblioteca y los mensajes de origen no se modifican.")
            .setNegativeButton("Cancelar",null).setPositiveButton("Eliminar",(a,b)->{
                String key=chatKey(r);if(!deleting.add(key))return;
                clearPages();memo.reset();cancelWarmup();revision++;
                if(row.getParent() instanceof LinearLayout)((LinearLayout)row.getParent()).removeView(row);
                toast("Eliminando chat…");
                io.execute(()->{
                    long started=SystemClock.elapsedRealtime();
                    try{
                        History.deleteChat(host,r.optString("pkg"),r.optString("topic"));
                        CaptureDiagnostics.duration(host,"delete_ms",SystemClock.elapsedRealtime()-started);
                        host.runOnUiThread(()->{
                            if(closed)return;
                            deleting.remove(key);clearPages();memo.reset();revision++;
                            if(detail&&pkg.equals(r.optString("pkg"))&&topic.equals(r.optString("topic")))home();
                            else changed();
                            toast("Chat eliminado de MsgBackup");
                        });
                    }catch(Exception error){host.runOnUiThread(()->{
                        deleting.remove(key);changed();toast("No se pudo eliminar el chat; vuelve a consultar");
                    });}
                });
            }).show();
    }
    private void drawChat(List<Entry> entries,boolean more){
        int oldY=scroll.getScrollY(), oldH=list.getHeight();boolean bottom=oldH==0||oldY+scroll.getHeight()>=oldH-d.dp(100);
        images.getQueue().clear();list.removeAllViews();
        if(more)d.add(list,d.button("Cargar mensajes anteriores",false,false,v->{limit=Math.min(limit+40,600);changed();}),8);
        if(entries.isEmpty())d.empty(list,"Sin coincidencias","Prueba otro filtro o busca un texto diferente.");
        String last="";
        for(Entry e:entries){
            JSONObject r=e.r;String day=date(r.optLong("at"));
            if(!day.equals(last)){TextView stamp=d.text(day,12,d.muted,true);stamp.setGravity(Gravity.CENTER);d.add(list,stamp,10);last=day;}
            if(History.REMOVE.equals(r.optString("kind"))){TextView note=d.text("Notificación retirada · eliminación no confirmada",12,d.muted,false);note.setGravity(Gravity.CENTER);d.add(list,note,8);continue;}
            LinearLayout bubble=d.col();d.pad(bubble,13);bubble.setBackground(d.shape(e.confirmedDelete||e.removed?d.dangerSoft:e.confirmedEdit||!e.older.isEmpty()?d.blueSoft:d.surface,18));
            String sender=r.optString("sender");if(!sender.isEmpty()&&!sender.equals(topic))d.add(bubble,d.text(sender,13,d.accent,true),4);
            if(!e.older.isEmpty()){
                eventTitle(bubble,R.drawable.mb_edit,d.blue,e.confirmedEdit?"Mensaje Editado":"Posible mensaje editado");
                for(int j=0;j<e.older.size();j++){
                    JSONObject previous=e.older.get(j);
                    d.add(bubble,d.text("Versión "+(j+1)+" · "+time(previous.optLong("at")),11,d.muted,false),2);
                    TextView before=d.text(previous.optString("body"),15,d.muted,false);
                    before.setPaintFlags(before.getPaintFlags()|Paint.STRIKE_THRU_TEXT_FLAG);d.add(bubble,before,5);
                }
                d.add(bubble,d.text("Versión más reciente",11,d.blue,true),3);
            }else if(e.confirmedEdit)eventTitle(bubble,R.drawable.mb_edit,d.blue,"Mensaje Editado");
            else if(History.UPDATE.equals(r.optString("kind")))eventTitle(bubble,R.drawable.mb_edit,d.blue,"Aviso actualizado");
            if(e.confirmedDelete)eventTitle(bubble,R.drawable.mb_trash,d.danger,"Mensaje Eliminado");
            else if(e.removed){eventTitle(bubble,R.drawable.mb_trash,d.danger,"Mensaje conservado");d.add(bubble,d.text("El aviso desapareció; no confirma una eliminación",11,d.muted,false),4);}
            if(!r.optString("body").isEmpty())d.add(bubble,d.text(r.optString("body"),16,d.ink,false),5);
            for(Map.Entry<Media.Item,Boolean> link:e.files.entrySet())addFile(bubble,link.getKey(),link.getValue());
            TextView timestamp=d.text(time(r.optLong("at")),11,d.muted,false);timestamp.setGravity(Gravity.END);bubble.addView(timestamp);
            bubble.setOnLongClickListener(v->{
                new AlertDialog.Builder(host).setItems(new String[]{"Asociar copia de un archivo","Eliminar esta copia local"},(dialog,n)->{
                    if(n==0)pick(r.optString("id"));
                    else new AlertDialog.Builder(host).setMessage("¿Eliminar las versiones locales de este registro? Los archivos de la biblioteca se conservan.")
                        .setNegativeButton("Cancelar",null).setPositiveButton("Eliminar",(a,b)->io.execute(()->{
                            try{for(JSONObject previous:e.older)History.delete(host,previous.optString("id"));History.delete(host,r.optString("id"));}
                            catch(Exception ex){host.runOnUiThread(()->toast("No se pudo eliminar la copia"));}
                        })).show();
                }).show();return true;});
            if(e.files.isEmpty()&&r.optString("body").matches("(?is).*(foto|imagen|video|audio|sticker|documento|archivo|gif|adjunto).*")){
                d.add(bubble,d.text("El aviso no incluye un archivo disponible",12,d.muted,false),4);
                d.add(bubble,d.button("Asociar archivo",false,false,v->pick(r.optString("id"))),2);
            }
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,0,d.dp(24),d.dp(10));list.addView(bubble,lp);
        }
        ScrollView target=scroll;target.post(()->{if(!closed&&scroll==target){if(bottom)target.fullScroll(View.FOCUS_DOWN);else target.scrollTo(0,oldY);}});
    }
    private void eventTitle(LinearLayout bubble,int resource,int color,String title){
        LinearLayout row=d.row();row.addView(d.icon(resource,color),d.dp(20),d.dp(20));
        TextView label=d.text(title,15,color,true);label.setPadding(d.dp(7),0,0,0);row.addView(label,new LinearLayout.LayoutParams(0,-2,1));d.add(bubble,row,6);
    }
    private void addFile(LinearLayout bubble,Media.Item item,boolean manual){
        LinearLayout file=d.col();d.pad(file,8);file.setBackground(d.shape(d.soft,12));
        if(item.mime.startsWith("image/")||item.mime.startsWith("video/")){
            ImageView picture=new ImageView(host);picture.setScaleType(ImageView.ScaleType.CENTER_INSIDE);picture.setAdjustViewBounds(true);picture.setMaxHeight(d.dp(260));picture.setBackground(d.shape(d.surface,12));picture.setClipToOutline(true);picture.setContentDescription(item.name);
            file.addView(picture,-1,-2);picture.setMinimumHeight(d.dp(96));
            Bitmap ready=thumbs.get(item.hash);
            if(ready!=null)picture.setImageBitmap(ready);
            else{
                final int token=revision;
                images.execute(()->{Bitmap b=mediaView.thumbnail(item,480);
                    if(b!=null)host.runOnUiThread(()->{if(valid(token)){thumbs.put(item.hash,b);picture.setImageBitmap(b);}});
                });
            }
        }else{
            int icon=item.mime.startsWith("video/")?R.drawable.mb_video:item.mime.startsWith("audio/")?R.drawable.mb_audio:R.drawable.mb_file;
            file.addView(d.badge(icon,d.accent,d.surface),d.dp(42),d.dp(42));
        }
        file.addView(d.text(item.name,14,d.ink,true));file.addView(d.text(manual?"Copia asociada por ti":item.name.equals("Vista previa del aviso.png")?"Vista previa · no es el archivo original":"Adjunto del aviso guardado",12,d.muted,false));
        file.setOnClickListener(v->mediaView.open(item));file.setFocusable(true);d.add(bubble,file,8);
    }
    private void pick(String id){
        pendingId=id;
        try{host.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true),PICK);}
        catch(ActivityNotFoundException e){pendingId=null;toast("Selector no disponible");}
    }
    void save(Bundle b){b.putString("chatPending",pendingId);b.putBoolean("chatDetail",detail);b.putString("chatPkg",pkg);b.putString("chatTopic",topic);}
    void restore(Bundle b){if(b!=null){pendingId=b.getString("chatPending");detail=b.getBoolean("chatDetail");pkg=b.getString("chatPkg","");topic=b.getString("chatTopic","");}}
    boolean result(int req,int code,Intent data){
        if(req!=PICK)return false;
        String id=pendingId;pendingId=null;
        if(code!=Activity.RESULT_OK||id==null||data==null)return true;
        List<Uri> uris=new ArrayList<>();ClipData clip=data.getClipData();
        if(clip!=null){for(int i=0;i<clip.getItemCount();i++)uris.add(clip.getItemAt(i).getUri());}
        else if(data.getData()!=null)uris.add(data.getData());
        io.execute(()->{int ok=0;for(Uri uri:uris){
            try{if(!History.contains(host,id))break;String hash=media.importUri(uri,false);ChatLinks.add(host,id,hash,true);ok++;}catch(Exception ignored){}
        }final int count=ok;host.runOnUiThread(()->{toast("Copias asociadas: "+count+" de "+uris.size());changed();});});
        return true;
    }
}
