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
    private final Handler main=new Handler(Looper.getMainLooper());
    private LinearLayout list;
    private ScrollView scroll;
    private String pkg="",topic="",term="",filter="Todos",pendingId;
    private int limit=60,revision;
    private boolean detail=false,closed=false;
    private final Runnable delayed=this::refresh;
    private final String[] types={"Todos","Texto","Ediciones y cambios","Eliminados y retirados","Imágenes","Videos","Audios","Documentos","GIFs","Stickers (WebP)","Otros archivos"};
    ConversationScreen(MainActivity h,MediaScreen v){host=h;mediaView=v;media=new Media(h);d=new Design(h);}
    boolean isDetail(){return detail;}
    void home(){detail=false;pkg="";topic="";term="";filter="Todos";limit=60;host.showChats();}
    void changed(){main.removeCallbacks(delayed);main.postDelayed(delayed,180);}
    void suspend(){main.removeCallbacks(delayed);list=null;revision++;}
    void close(){closed=true;suspend();io.shutdownNow();}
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
        refresh();return root;
    }
    private ImageView iconAction(int resource,String desc,View.OnClickListener click){
        ImageView icon=d.icon(resource,d.accent);d.pad(icon,12);icon.setBackground(d.ripple(d.bg,24));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);icon.setContentDescription(desc);icon.setFocusable(true);
        if(click!=null)icon.setOnClickListener(click);return icon;
    }
    private void select(JSONObject r){detail=true;pkg=r.optString("pkg");topic=r.optString("topic");term="";filter="Todos";limit=60;host.showChats();}
    private static final class Entry {
        JSONObject r,old;boolean removed,confirmedEdit,confirmedDelete;Map<Media.Item,Boolean> files=new LinkedHashMap<>();
        Entry(JSONObject r){this.r=r;}
    }
    private void refresh(){
        if(closed||list==null)return;
        int token=++revision;boolean chat=detail;String p=pkg,t=topic,q=term.toLowerCase(Locale.ROOT),f=filter;int max=limit;
        io.execute(()->{
            try{
                if(!chat){
                    JSONArray rows=History.chatList(host);List<JSONObject> data=new ArrayList<>();
                    for(int i=0;i<rows.length();i++){JSONObject r=rows.getJSONObject(i);if((title(r)+" "+source(r.optString("pkg"))+" "+r.optString("body")).toLowerCase(Locale.ROOT).contains(q))data.add(r);}
                    host.runOnUiThread(()->{if(valid(token))drawHome(data);});
                    return;
                }
                JSONArray rows=History.chatRows(host,p,t,max+1);boolean more=rows.length()>max;
                List<Entry> entries=new ArrayList<>();Map<String,List<Entry>> streams=new HashMap<>();
                for(int i=Math.min(rows.length(),max)-1;i>=0;i--){
                    JSONObject r=rows.getJSONObject(i);String kind=r.optString("kind"),stream=r.optString("stream");
                    if(History.GROUP.equals(kind))continue;
                    List<Entry> same=streams.computeIfAbsent(stream,k->new ArrayList<>());
                    if(History.REMOVE.equals(kind)){
                        if(same.size()==1)same.get(0).removed=true;
                        else if(!same.isEmpty())entries.add(new Entry(r));
                        continue;
                    }
                    Entry e=new Entry(r);
                    // A same-stream, same-sender, same nonzero timestamp change is only a candidate.
                    if(!same.isEmpty()){
                        Entry prior=same.get(same.size()-1);
                        long sent=r.optLong("sent");
                        if(sent>0&&sent==prior.r.optLong("sent")&&r.optString("sender").equals(prior.r.optString("sender"))
                           &&!r.optString("body").equals(prior.r.optString("body"))&&History.MESSAGE.equals(kind)){
                            e.old=prior.old==null?prior.r:prior.old;
                            e.files.putAll(prior.files);
                            entries.remove(prior);same.remove(same.size()-1);
                        }
                    }
                    for(Map.Entry<String,Boolean> link:ChatLinks.get(host,r.optString("id")).entrySet()){
                        Media.Item item=media.get(link.getKey());if(item!=null)e.files.put(item,link.getValue());
                    }
                    e.confirmedEdit=ChatLabels.has(host,r.optString("id"),"edited");e.confirmedDelete=ChatLabels.has(host,r.optString("id"),"deleted");
                    same.add(e);entries.add(e);
                }
                entries.removeIf(e->!matches(e,f,q));
                host.runOnUiThread(()->{if(valid(token))drawChat(entries,more);});
            }catch(Exception e){host.runOnUiThread(()->{if(valid(token)){list.removeAllViews();d.empty(list,"No se pudo consultar","Revisa el almacenamiento local.");}});}
        });
    }
    private boolean valid(int t){return !closed&&list!=null&&t==revision&&!host.isDestroyed();}
    private boolean matches(Entry e,String f,String q){
        StringBuilder text=new StringBuilder(e.r.optString("body")).append(' ').append(e.r.optString("sender"));
        if(e.old!=null)text.append(' ').append(e.old.optString("body"));
        for(Media.Item m:e.files.keySet())text.append(' ').append(m.name);
        if(!text.toString().toLowerCase(Locale.ROOT).contains(q))return false;
        if(f.equals("Todos"))return true;
        if(f.equals("Ediciones y cambios"))return e.confirmedEdit||e.old!=null||History.UPDATE.equals(e.r.optString("kind"));
        if(f.equals("Eliminados y retirados"))return e.confirmedDelete||e.removed||History.REMOVE.equals(e.r.optString("kind"));
        if(f.equals("Texto"))return !e.r.optString("body").isEmpty()&&e.files.isEmpty();
        for(Media.Item m:e.files.keySet()){
            if(f.equals("GIFs")&&m.mime.equals("image/gif")||f.equals("Stickers (WebP)")&&m.mime.equals("image/webp")
                ||f.equals("Imágenes")&&m.mime.startsWith("image/")||f.equals("Videos")&&m.mime.startsWith("video/")
                ||f.equals("Audios")&&m.mime.startsWith("audio/")||f.equals("Documentos")&&Media.kind(m.mime).equals("Documentos")
                ||f.equals("Otros archivos")&&Media.kind(m.mime).equals("Comprimidos"))return true;
        }return false;
    }
    private void drawHome(List<JSONObject> rows){
        int y=scroll.getScrollY();list.removeAllViews();
        if(rows.isEmpty())d.empty(list,"Aún no hay conversaciones","Los mensajes visibles de tus fuentes autorizadas aparecerán aquí.");
        for(JSONObject r:rows){
            LinearLayout row=d.row();d.pad(row,12);row.setBackground(d.ripple(d.surface,14));
            row.addView(initial(title(r)),d.dp(48),d.dp(48));
            LinearLayout text=d.col();text.setPadding(d.dp(12),0,d.dp(8),0);
            TextView name=d.text(title(r),17,d.ink,true);name.setMaxLines(1);name.setEllipsize(TextUtils.TruncateAt.END);text.addView(name);
            TextView preview=d.text(r.optString("body"),14,d.muted,false);preview.setMaxLines(1);preview.setEllipsize(TextUtils.TruncateAt.END);text.addView(preview);
            text.addView(d.text(source(r.optString("pkg")),11,d.muted,false));row.addView(text,new LinearLayout.LayoutParams(0,-2,1));
            row.addView(d.text(previewTime(r.optLong("at")),12,d.muted,false));row.setOnClickListener(v->select(r));row.setFocusable(true);d.add(list,row,6);
        }scroll.post(()->{if(!closed&&scroll!=null)scroll.scrollTo(0,y);});
    }
    private void drawChat(List<Entry> entries,boolean more){
        int oldY=scroll.getScrollY(), oldH=list.getHeight();boolean bottom=oldH==0||oldY+scroll.getHeight()>=oldH-d.dp(100);
        list.removeAllViews();
        if(more)d.add(list,d.button("Cargar mensajes anteriores",false,false,v->{limit=Math.min(limit+60,600);changed();}),8);
        if(entries.isEmpty())d.empty(list,"Sin coincidencias","Prueba otro filtro o busca un texto diferente.");
        String last="";
        for(Entry e:entries){
            JSONObject r=e.r;String day=date(r.optLong("at"));
            if(!day.equals(last)){TextView stamp=d.text(day,12,d.muted,true);stamp.setGravity(Gravity.CENTER);d.add(list,stamp,10);last=day;}
            if(History.REMOVE.equals(r.optString("kind"))){TextView note=d.text("Aviso retirado",12,d.muted,false);note.setGravity(Gravity.CENTER);d.add(list,note,8);continue;}
            LinearLayout bubble=d.col();d.pad(bubble,13);bubble.setBackground(d.shape(e.confirmedDelete||e.removed?d.dangerSoft:e.confirmedEdit||e.old!=null?d.blueSoft:d.surface,18));
            String sender=r.optString("sender");if(!sender.isEmpty()&&!sender.equals(topic))d.add(bubble,d.text(sender,13,d.accent,true),4);
            if(e.old!=null){eventTitle(bubble,R.drawable.mb_edit,d.blue,e.confirmedEdit?"Mensaje Editado":"Posible mensaje editado");if(e.confirmedEdit)d.add(bubble,d.text("Confirmado por ti",11,d.muted,false),4);TextView before=d.text(e.old.optString("body"),15,d.muted,false);before.setPaintFlags(before.getPaintFlags()|Paint.STRIKE_THRU_TEXT_FLAG);d.add(bubble,before,5);}
            else if(e.confirmedEdit){eventTitle(bubble,R.drawable.mb_edit,d.blue,"Mensaje Editado");d.add(bubble,d.text("Confirmado por ti",11,d.muted,false),4);}
            else if(History.UPDATE.equals(r.optString("kind")))eventTitle(bubble,R.drawable.mb_edit,d.blue,"Aviso actualizado");
            if(e.confirmedDelete){eventTitle(bubble,R.drawable.mb_trash,d.danger,"Mensaje Eliminado");d.add(bubble,d.text("Confirmado por ti · copia conservada",11,d.muted,false),4);}
            else if(e.removed){eventTitle(bubble,R.drawable.mb_trash,d.danger,"Contenido conservado");d.add(bubble,d.text("Aviso retirado · eliminación no confirmada",11,d.muted,false),4);}
            if(!r.optString("body").isEmpty())d.add(bubble,d.text(r.optString("body"),16,d.ink,false),5);
            for(Map.Entry<Media.Item,Boolean> link:e.files.entrySet())addFile(bubble,link.getKey(),link.getValue());
            TextView timestamp=d.text(time(r.optLong("at")),11,d.muted,false);timestamp.setGravity(Gravity.END);bubble.addView(timestamp);
            bubble.setOnLongClickListener(v->{new AlertDialog.Builder(host).setItems(new String[]{
                "Asociar copia de un archivo",e.confirmedDelete?"Quitar marca de eliminado":"Confirmar que fue eliminado",
                e.confirmedEdit?"Quitar marca de editado":"Confirmar que fue editado","Eliminar este registro local"},(dialog,n)->{
                if(n==0)pick(r.optString("id"));
                else if(n==1||n==2){String key=n==1?"deleted":"edited";boolean enabled=n==1?!e.confirmedDelete:!e.confirmedEdit;
                    if(!enabled)mark(r.optString("id"),key,false);
                    else new AlertDialog.Builder(host).setTitle(n==1?"¿Confirmas la eliminación?":"¿Confirmas la edición?")
                        .setMessage("Marca solo si has comprobado el cambio en la conversación original. No modifica el mensaje de origen.")
                        .setNegativeButton("Cancelar",null).setPositiveButton("Confirmar",(a,b)->mark(r.optString("id"),key,true)).show();
                }else new AlertDialog.Builder(host).setMessage("¿Eliminar este registro local? Los archivos de tu biblioteca se conservan.").setNegativeButton("Cancelar",null).setPositiveButton("Eliminar",(a,b)->io.execute(()->History.delete(host,r.optString("id")))).show();
            }).show();return true;});
            if(e.files.isEmpty()&&r.optString("body").matches("(?is).*(foto|imagen|video|audio|sticker|documento|archivo|gif|adjunto).*")){
                d.add(bubble,d.text("No hay copia asociada",12,d.muted,false),4);
                d.add(bubble,d.button("Asociar archivo",false,false,v->pick(r.optString("id"))),2);
            }
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,0,d.dp(24),d.dp(10));list.addView(bubble,lp);
        }
        scroll.post(()->{if(!closed&&scroll!=null){if(bottom)scroll.fullScroll(View.FOCUS_DOWN);else scroll.scrollTo(0,oldY);}});
    }
    private void mark(String id,String key,boolean on){io.execute(()->{
        try{ChatLabels.set(host,id,key,on);}catch(Exception e){host.runOnUiThread(()->toast("No se pudo guardar la marca"));}
    });}
    private void eventTitle(LinearLayout bubble,int resource,int color,String title){
        LinearLayout row=d.row();row.addView(d.icon(resource,color),d.dp(20),d.dp(20));
        TextView label=d.text(title,15,color,true);label.setPadding(d.dp(7),0,0,0);row.addView(label,new LinearLayout.LayoutParams(0,-2,1));d.add(bubble,row,6);
    }
    private void addFile(LinearLayout bubble,Media.Item item,boolean manual){
        LinearLayout file=d.col();d.pad(file,8);file.setBackground(d.shape(d.soft,12));
        if(item.mime.startsWith("image/")||item.mime.startsWith("video/")){
            ImageView picture=new ImageView(host);picture.setScaleType(ImageView.ScaleType.CENTER_INSIDE);picture.setAdjustViewBounds(true);picture.setMaxHeight(d.dp(260));picture.setBackground(d.shape(d.surface,12));picture.setClipToOutline(true);picture.setContentDescription(item.name);
            file.addView(picture,-1,-2);picture.setMinimumHeight(d.dp(96));
            io.execute(()->{Bitmap b=mediaView.thumbnail(item,640);host.runOnUiThread(()->{if(!closed&&b!=null)picture.setImageBitmap(b);});});
        }else{
            int icon=item.mime.startsWith("video/")?R.drawable.mb_video:item.mime.startsWith("audio/")?R.drawable.mb_audio:R.drawable.mb_file;
            file.addView(d.badge(icon,d.accent,d.surface),d.dp(42),d.dp(42));
        }
        file.addView(d.text(item.name,14,d.ink,true));file.addView(d.text(manual?"Copia asociada por ti":"Adjunto del aviso guardado",12,d.muted,false));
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
