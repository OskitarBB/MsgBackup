package com.msgbackup.app;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.text.*;
import android.text.format.Formatter;
import android.util.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.DateFormat;
import java.util.*;
import java.util.concurrent.*;

public final class MediaScreen {
    private static final int PICK_FILES=4101, PICK_STATUS=4102;
    private static final String[] FILTERS={"Todos","Favoritos","Imágenes","Videos","Audios","Documentos","Comprimidos","Sin asociar"};
    private final Activity activity;
    private final Media media;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final ThreadPoolExecutor images=new ThreadPoolExecutor(1,1,0L,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(64),new ThreadPoolExecutor.DiscardOldestPolicy());
    private final LruCache<String,Bitmap> thumbs=new LruCache<String,Bitmap>(4096){
        protected int sizeOf(String k,Bitmap b){return Math.max(1,b.getByteCount()/1024);}
    };
    private boolean statuses;private volatile boolean closed;
    private String search="",filter="Todos";
    private TextView empty;
    private GridView list;
    private boolean grid=true;
    private int generation;
    public MediaScreen(Activity activity){this.activity=activity;media=new Media(activity);}
    private int dp(int n){return (int)(activity.getResources().getDisplayMetrics().density*n+0.5f);}
    private LinearLayout column(){LinearLayout l=new LinearLayout(activity);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private TextView label(String text,int size){TextView t=new TextView(activity);t.setTextSize(size);t.setText(text);return t;}
    private void toast(String text){if(!closed) Toast.makeText(activity,text,Toast.LENGTH_LONG).show();}
    public View show(boolean statuses) {
        if(list==null || this.statuses!=statuses){search="";filter="Todos";}
        this.statuses=statuses;
        Design d=new Design(activity);
        LinearLayout root=d.col();root.setPadding(dp(16),dp(4),dp(16),dp(8));
        if(!statuses)d.note(root,"Copias locales de tus archivos.");
        d.add(root,d.button(statuses?"+ Importar estado":"+ Importar archivos",true,false,v->pick(statuses)),12);
        EditText input=d.field("Buscar por nombre",search,true);d.add(root,input,8);
        String[] choices=statuses?Arrays.copyOf(FILTERS,4):FILTERS;
        Spinner types=d.spinner(choices,Math.max(0,Arrays.asList(choices).indexOf(filter)));
        types.setContentDescription("Filtrar archivos");
        LinearLayout controls=d.row();
        controls.addView(types,new LinearLayout.LayoutParams(0,dp(48),1));
        Button toggle=d.button(grid?"Lista":"Cuadrícula",false,false,v->{
            grid=!grid;list.setNumColumns(grid?2:1);
            ((Button)v).setText(grid?R.string.media_list:R.string.media_grid);
            refresh();
        });
        controls.addView(toggle,new LinearLayout.LayoutParams(-2,-2));d.add(root,controls,12);
        empty=d.text("",15,d.muted,false);empty.setGravity(Gravity.CENTER);d.pad(empty,20);
        empty.setBackground(d.outline(d.surface,18));d.add(root,empty,8);
        list=new GridView(activity);list.setNumColumns(grid?2:1);list.setHorizontalSpacing(dp(10));list.setVerticalSpacing(dp(10));
        list.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);list.setClipToPadding(false);
        root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        list.setOnItemClickListener((p,v,pos,id)->details((Media.Item)p.getItemAtPosition(pos)));
        types.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(AdapterView<?> p){}
            public void onItemSelected(AdapterView<?> p,View v,int pos,long id){filter=choices[pos];refresh();}
        });
        input.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int st,int n,int after){}
            public void onTextChanged(CharSequence s,int st,int before,int n){search=s.toString();refresh();}
            public void afterTextChanged(Editable e){}
        });
        refresh();return root;
    }
    void refresh(){
        if(closed || list==null)return;
        final int request=++generation; final String term=search,type=filter; final boolean states=statuses;
        io.execute(()->{
            try {
                List<Media.Item> items=media.list(states,term);
                if(type.equals("Sin asociar")){Set<String> linked=ChatLinks.linkedHashes(activity);items.removeIf(i->linked.contains(i.hash));}
                else if(!type.equals("Todos")) items.removeIf(i->type.equals("Favoritos")?!i.favorite:!Media.kind(i.mime).equals(type));
                activity.runOnUiThread(()->{
                    if(closed||request!=generation)return;
                    list.setAdapter(new Rows(items));
                    empty.setVisibility(items.isEmpty()?View.VISIBLE:View.GONE);
                    empty.setText(!term.isEmpty()||!type.equals("Todos")?"Sin coincidencias.":states?
                        "Aún no hay estados guardados. Importa imágenes o videos que tengas permiso para conservar.":"Elige un archivo para guardar una copia local.");
                });
            }catch(RuntimeException e){activity.runOnUiThread(()->toast("No se pudo leer el catálogo."));}
        });
    }
    private final class Rows extends BaseAdapter {
        final List<Media.Item> items;
        Rows(List<Media.Item> items){this.items=items;}
        public int getCount(){return items.size();}
        public Object getItem(int p){return items.get(p);}
        public long getItemId(int p){return p;}
        public View getView(int p,View reuse,ViewGroup parent){
            Media.Item i=items.get(p);Design d=new Design(activity);
            LinearLayout row=grid?d.col():d.row();d.pad(row,12);
            row.setBackground(d.ripple(d.surface,16));row.setMinimumHeight(dp(grid?140:76));
            int res=i.mime.startsWith("image/")?R.drawable.mb_image:i.mime.startsWith("video/")?R.drawable.mb_video:
                i.mime.startsWith("audio/")?R.drawable.mb_audio:R.drawable.mb_file;
            ImageView icon=d.badge(res,d.accent,d.soft);
            if(grid){row.addView(icon,-1,dp(88));}
            else row.addView(icon,dp(52),dp(52));
            if(i.mime.startsWith("image/")||i.mime.startsWith("video/")){
                icon.setPadding(0,0,0,0);icon.setScaleType(ImageView.ScaleType.CENTER_CROP);icon.setClipToOutline(true);
                Bitmap cached=thumbs.get(i.hash);
                if(cached!=null){icon.clearColorFilter();icon.setImageBitmap(cached);}
                else images.execute(()->{Bitmap bm=thumbnail(i,320);if(bm!=null){
                    thumbs.put(i.hash,bm);activity.runOnUiThread(()->{if(!closed){icon.clearColorFilter();icon.setImageBitmap(bm);}});}});
            }
            LinearLayout titles=d.col();titles.setPadding(grid?0:dp(12),grid?dp(9):0,0,0);
            TextView title=d.text(i.name,15,d.ink,true);
            title.setMaxLines(2);title.setEllipsize(TextUtils.TruncateAt.END);titles.addView(title);
            titles.addView(d.text(summary(i),12,d.muted,false));
            if(grid)row.addView(titles,-1,-2);else row.addView(titles,new LinearLayout.LayoutParams(0,-2,1));
            return row;
        }
    }
    private String summary(Media.Item i){
        return (i.favorite?"★  ":"")+Media.kind(i.mime)+" · "+Formatter.formatFileSize(activity,i.size)+" · "+
            DateFormat.getDateInstance(DateFormat.SHORT).format(new Date(i.date));
    }
    Bitmap thumbnail(Media.Item i,int max){
        if(!i.mime.startsWith("video/"))return decode(i.hash,max);
        // A large video must not create a full decrypted temporary copy just to draw a thumbnail.
        if(i.size>64*StoragePolicy.MIB)return null;
        android.media.MediaMetadataRetriever r=new android.media.MediaMetadataRetriever();
        try{
            r.setDataSource(activity,MediaProvider.uri(activity,i.hash));
            if(android.os.Build.VERSION.SDK_INT>=27)return r.getScaledFrameAtTime(0,android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,max,max);
            Bitmap b=r.getFrameAtTime(0);if(b==null)return null;
            float scale=Math.min(1f,(float)max/Math.max(b.getWidth(),b.getHeight()));
            return Bitmap.createScaledBitmap(b,Math.max(1,Math.round(b.getWidth()*scale)),Math.max(1,Math.round(b.getHeight()*scale)),true);
        }catch(Exception e){return null;}finally{try{r.release();}catch(Exception ignored){}}
    }
    Bitmap decode(String hash,int max){
        BitmapFactory.Options opt=new BitmapFactory.Options();opt.inJustDecodeBounds=true;
        try {
            try(InputStream in=media.openRead(hash)){BitmapFactory.decodeStream(in,null,opt);}
            if(opt.outWidth<1||opt.outHeight<1)return null;
            opt.inJustDecodeBounds=false;opt.inSampleSize=1;
            while(Math.max(opt.outWidth,opt.outHeight)/opt.inSampleSize>max)opt.inSampleSize*=2;
            try(InputStream in=media.openRead(hash)){return BitmapFactory.decodeStream(in,null,opt);}
        }catch(Exception e){return null;}
    }
    private void pick(boolean state){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        if(state)i.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"image/*","video/*"});
        try{activity.startActivityForResult(i,state?PICK_STATUS:PICK_FILES);}
        catch(ActivityNotFoundException e){toast("El selector de documentos no está disponible.");}
    }
    public void onResult(int request,int result,Intent data){
        if((request!=PICK_FILES && request!=PICK_STATUS)||result!=Activity.RESULT_OK||data==null||closed)return;
        List<Uri> uris=new ArrayList<>(); ClipData clip=data.getClipData();
        if(clip!=null){for(int j=0;j<clip.getItemCount();j++)uris.add(clip.getItemAt(j).getUri());}
        else if(data.getData()!=null)uris.add(data.getData());
        if(uris.isEmpty())return;
        java.util.concurrent.atomic.AtomicBoolean canceled=new java.util.concurrent.atomic.AtomicBoolean();
        ProgressDialog progress=new ProgressDialog(activity);
        progress.setTitle("Guardando copias");progress.setMessage("Preparando…");progress.setIndeterminate(true);
        progress.setCancelable(false);
        progress.setButton(DialogInterface.BUTTON_NEGATIVE,"Cancelar",(d,w)->canceled.set(true));
        progress.show();
        io.execute(()->{
            int failed=0,done=0;String reason="";
            for(Uri uri:uris){
                if(canceled.get()||closed)break;
                final int index=done+failed+1;long[] next={0};
                try{
                    media.importUri(uri,request==PICK_STATUS,()->!canceled.get()&&!closed,bytes->{
                        long now=android.os.SystemClock.elapsedRealtime();
                        if(now>=next[0]){next[0]=now+300;String amount=Formatter.formatFileSize(activity,bytes);
                            activity.runOnUiThread(()->{if(!closed&&progress.isShowing())progress.setMessage("Archivo "+index+" de "+uris.size()+" · "+amount);});}
                    });done++;
                }catch(StoragePolicy.Limited e){failed++;reason=e.getMessage();}
                catch(Exception e){if(!canceled.get())failed++;}
            }
            final String importSummary="Guardados o ya disponibles: "+done+". Fallidos: "+failed+(canceled.get()?". Operación cancelada.":".")
                +(reason.isEmpty()?"":" "+reason+".");
            activity.runOnUiThread(()->{if(progress.isShowing())progress.dismiss();if(!closed){refresh();toast(importSummary);}});
        });
    }
    private void details(Media.Item i){
        final String[] actions={"Abrir","Compartir copia",i.favorite?"Quitar de favoritos":"Añadir a favoritos","Eliminar copia"};
        new AlertDialog.Builder(activity).setTitle(i.name).setView(label("   "+summary(i)+"\n   "+i.mime,14)).setItems(actions,(d,n)->{
            if(n==0)open(i);else if(n==1)external(i,true);
            else if(n==2)change(()->media.favorite(i.hash,!i.favorite));
            else new AlertDialog.Builder(activity).setTitle("¿Eliminar esta copia?")
                .setMessage(i.name+" se eliminará de la biblioteca y de Estados. El archivo original se conserva.")
                .setNegativeButton("Cancelar",null).setPositiveButton("Eliminar",(dialog,which)->change(()->{media.delete(i.hash);thumbs.remove(i.hash);})).show();
        }).setNegativeButton("Cerrar",null).show();
    }
    private interface Action{void run()throws Exception;}
    private void change(Action action){io.execute(()->{try{action.run();activity.runOnUiThread(this::refresh);}
        catch(Exception e){activity.runOnUiThread(()->toast("No se pudo modificar la copia."));}});}
    void open(Media.Item i){
        if(i.mime.startsWith("image/")){
            ImageView picture=new ImageView(activity);picture.setContentDescription(i.name);picture.setAdjustViewBounds(true);
            AlertDialog dialog=new AlertDialog.Builder(activity).setTitle(i.name).setView(picture)
                .setNegativeButton("Cerrar",null).setNeutralButton("Abrir con…",(d,n)->external(i,false)).show();
            images.execute(()->{
                if(android.os.Build.VERSION.SDK_INT>=28&&(i.mime.equals("image/gif")||i.mime.equals("image/webp"))){
                    try{
                        android.graphics.drawable.Drawable anim=ImageDecoder.decodeDrawable(
                            ImageDecoder.createSource(activity.getContentResolver(),MediaProvider.uri(activity,i.hash)),
                            (decoder,info,source)->{int largest=Math.max(info.getSize().getWidth(),info.getSize().getHeight());decoder.setTargetSampleSize(Math.max(1,(largest+1599)/1600));});
                        activity.runOnUiThread(()->{if(!closed&&dialog.isShowing()){picture.setImageDrawable(anim);if(anim instanceof android.graphics.drawable.Animatable)((android.graphics.drawable.Animatable)anim).start();}});
                        return;
                    }catch(Exception ignored){}
                }
                Bitmap b=decode(i.hash,1600);activity.runOnUiThread(()->{
                if(!closed&&dialog.isShowing()){if(b!=null) picture.setImageBitmap(b);else toast("Vista previa no disponible.");}
            });});return;
        }
        if(i.mime.startsWith("video/")||i.mime.startsWith("audio/")){
            LinearLayout box=column();VideoView video=new VideoView(activity);box.addView(video,-1,dp(i.mime.startsWith("video/")?240:54));
            Button toggle=new Button(activity);toggle.setText(R.string.media_pause);box.addView(toggle);
            AlertDialog dlg=new AlertDialog.Builder(activity).setTitle(i.name).setView(box)
                .setNegativeButton("Cerrar",null).setNeutralButton("Abrir con…",(d,n)->external(i,false)).create();
            dlg.setOnDismissListener(d->video.stopPlayback()); dlg.show();
            video.setOnErrorListener((mp,w,x)->{toast("Formato no compatible con el reproductor del dispositivo.");toggle.setEnabled(false);return true;});
            video.setOnCompletionListener(mp->toggle.setText(R.string.media_play));
            toggle.setOnClickListener(v->{if(video.isPlaying()){video.pause();toggle.setText(R.string.media_play);}else{video.start();toggle.setText(R.string.media_pause);}});
            video.setVideoURI(MediaProvider.uri(activity,i.hash));video.start();return;
        }
        external(i,false);
    }
    private void external(Media.Item i,boolean share){
        Uri uri=MediaProvider.uri(activity,i.hash);
        Intent intent=share?new Intent(Intent.ACTION_SEND).setType(i.mime).putExtra(Intent.EXTRA_STREAM,uri):
            new Intent(Intent.ACTION_VIEW).setDataAndType(uri,i.mime);
        intent.setClipData(ClipData.newRawUri("Archivo",uri));intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{ activity.startActivity(Intent.createChooser(intent,share?"Compartir copia con":"Abrir copia con")); }
        catch(ActivityNotFoundException|SecurityException e){toast("No hay una aplicación disponible para esta acción.");}
    }
    public void close(){closed=true;io.shutdown();images.shutdownNow();thumbs.evictAll();}
}