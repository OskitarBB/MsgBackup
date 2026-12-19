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
    private Dialog openViewer;
    private String search="",filter="Todos";
    private TextView empty;
    private GridView list;
    private boolean grid=true;
    private int generation;
    private boolean loading,refreshAgain;
    public MediaScreen(Activity activity){this.activity=activity;media=new Media(activity);}
    private int dp(int n){return (int)(activity.getResources().getDisplayMetrics().density*n+0.5f);}
    private LinearLayout column(){LinearLayout l=new LinearLayout(activity);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private TextView label(String text,int size){TextView t=new TextView(activity);t.setTextSize(size);t.setText(text);return t;}
    private void toast(String text){if(!closed) Toast.makeText(activity,text,Toast.LENGTH_LONG).show();}
    public View show(boolean statuses) {
        if(list==null || this.statuses!=statuses){search="";filter="Todos";}
        this.statuses=statuses;generation++;
        Design d=new Design(activity);
        LinearLayout root=d.col();root.setPadding(dp(16),dp(4),dp(16),dp(8));
        
        d.add(root,d.button(statuses?"+ Importar estado":"+ Importar archivos",true,false,v->pick(statuses)),12);
        EditText input=d.search("Buscar por nombre",search);d.add(root,input,8);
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
        empty=d.text("Consultando biblioteca…",15,d.muted,false);empty.setGravity(Gravity.CENTER);d.pad(empty,20);
        empty.setBackground(d.outline(d.surface,18));empty.setOnClickListener(v->refresh());d.add(root,empty,8);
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
        if(loading){refreshAgain=true;return;}
        loading=true;
        final int request=generation;final String term=search,type=filter;final boolean states=statuses;
        io.execute(()->{
            Media.Catalog catalog=null;
            try{
                catalog=media.catalog(states,term);
                if(catalog.unreadable>0)CaptureDiagnostics.add(activity,"catalogError");
                List<Media.Item> items=catalog.items;
                if(type.equals("Sin asociar")){Set<String> linked=ChatLinks.linkedHashes(activity);items.removeIf(i->linked.contains(i.hash));}
                else if(!type.equals("Todos"))items.removeIf(i->type.equals("Favoritos")?!i.favorite:!Media.kind(i.mime).equals(type));
            }catch(RuntimeException ex){catalog=null;CaptureDiagnostics.add(activity,"catalogError");}
            final Media.Catalog result=catalog;
            activity.runOnUiThread(()->{
                loading=false;if(closed)return;
                if(request==generation&&term.equals(search)&&type.equals(filter)&&states==statuses){
                    if(result==null){
                        empty.setText("No se pudo leer la biblioteca. Toca para reintentar. Tus copias no se han borrado.");
                        empty.setVisibility(View.VISIBLE);
                    }else{
                        list.setAdapter(new Rows(result.items));
                        String message=result.unreadable>0?result.unreadable+" archivos no se pudieron leer. Toca para reintentar.":
                            !term.isEmpty()||!type.equals("Todos")?"Sin coincidencias.":states?
                            "No hay estados guardados. Importa fotos o videos que tengas permiso para conservar.":
                            "No hay copias guardadas. Importa archivos o revisa Multimedia automática en Ajustes.";
                        empty.setText(message);
                        empty.setVisibility(result.items.isEmpty()||result.unreadable>0?View.VISIBLE:View.GONE);
                    }
                }else refreshAgain=true;
                if(refreshAgain){refreshAgain=false;refresh();}
            });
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
            LinearLayout row=grid?d.col():d.row();d.pad(row,10);
            row.setBackground(d.ripple(d.surface,16));row.setMinimumHeight(dp(grid?122:64));
            int res=i.mime.startsWith("image/")?R.drawable.mb_image:i.mime.startsWith("video/")?R.drawable.mb_video:
                i.mime.startsWith("audio/")?R.drawable.mb_audio:R.drawable.mb_file;
            ImageView icon=d.badge(res,d.accent,d.soft);
            if(grid){row.addView(icon,-1,dp(76));}
            else row.addView(icon,dp(44),dp(44));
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
    void dismissViewer(){if(openViewer!=null){openViewer.dismiss();openViewer=null;}}
    void open(Media.Item i){
        dismissViewer();
        if(i.mime.startsWith("image/")){
            Design d=new Design(activity);
            Dialog dialog=new Dialog(activity,android.R.style.Theme_Material_NoActionBar);
            LinearLayout viewer=d.col();viewer.setBackgroundColor(0xff211b18);
            LinearLayout controls=d.row();d.pad(controls,8);
            Button close=d.button("Cerrar",false,false,v->dialog.dismiss());controls.addView(close,-2,-2);
            TextView title=d.text(i.name,14,0xfff8efe5,true);title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.END);
            controls.addView(title,new LinearLayout.LayoutParams(0,-2,1));
            Button share=d.button("Compartir",false,false,v->external(i,true));controls.addView(share,-2,-2);
            viewer.addView(controls);
            FrameLayout canvas=new FrameLayout(activity);canvas.setClipChildren(true);viewer.addView(canvas,new LinearLayout.LayoutParams(-1,0,1));
            ImageView picture=new ImageView(activity);picture.setContentDescription(i.name);picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
            canvas.addView(picture,new FrameLayout.LayoutParams(-1,-1));
            final float[] scale={1f},last={0,0};
            ScaleGestureDetector zoom=new ScaleGestureDetector(activity,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
                @Override public boolean onScale(ScaleGestureDetector detector){
                    scale[0]=Math.max(1f,Math.min(4f,scale[0]*detector.getScaleFactor()));
                    picture.setScaleX(scale[0]);picture.setScaleY(scale[0]);
                    if(scale[0]==1f){picture.setTranslationX(0);picture.setTranslationY(0);}
                    return true;
                }
            });
            GestureDetector taps=new GestureDetector(activity,new GestureDetector.SimpleOnGestureListener(){
                @Override public boolean onDown(MotionEvent event){return true;}
                @Override public boolean onDoubleTap(MotionEvent event){
                    scale[0]=scale[0]>1f?1f:2.5f;picture.setScaleX(scale[0]);picture.setScaleY(scale[0]);
                    picture.setTranslationX(0);picture.setTranslationY(0);return true;
                }
            });
            canvas.setOnTouchListener((view,event)->{
                zoom.onTouchEvent(event);taps.onTouchEvent(event);
                if(event.getActionMasked()==MotionEvent.ACTION_DOWN||event.getActionMasked()==MotionEvent.ACTION_POINTER_UP){
                    int index=event.getActionMasked()==MotionEvent.ACTION_POINTER_UP&&event.getActionIndex()==0&&event.getPointerCount()>1?1:0;
                    last[0]=event.getX(index);last[1]=event.getY(index);
                }else if(event.getActionMasked()==MotionEvent.ACTION_MOVE){
                    if(!zoom.isInProgress()&&event.getPointerCount()==1&&scale[0]>1f){
                        float maxX=picture.getWidth()*(scale[0]-1)/2,maxY=picture.getHeight()*(scale[0]-1)/2;
                        picture.setTranslationX(Math.max(-maxX,Math.min(maxX,picture.getTranslationX()+event.getX()-last[0])));
                        picture.setTranslationY(Math.max(-maxY,Math.min(maxY,picture.getTranslationY()+event.getY()-last[1])));
                    }
                    last[0]=event.getX();last[1]=event.getY();
                }else if(event.getActionMasked()==MotionEvent.ACTION_UP)view.performClick();
                return true;
            });
            dialog.setContentView(viewer);
            dialog.setOnDismissListener(x->{if(picture.getDrawable() instanceof android.graphics.drawable.Animatable)((android.graphics.drawable.Animatable)picture.getDrawable()).stop();picture.setImageDrawable(null);});
            if(!activity.getSharedPreferences("interface",0).getBoolean("screenshots",false)&&dialog.getWindow()!=null)
                dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            openViewer=dialog;dialog.show();
            if(dialog.getWindow()!=null)dialog.getWindow().setLayout(-1,-1);
            images.execute(()->{
                if(android.os.Build.VERSION.SDK_INT>=28&&i.size<=64*StoragePolicy.MIB&&(i.mime.equals("image/gif")||i.mime.equals("image/webp"))){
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
            Design d=new Design(activity);
            LinearLayout box=column();d.pad(box,14);VideoView video=new VideoView(activity);
            boolean visual=i.mime.startsWith("video/");
            box.addView(video,-1,dp(visual?260:2));
            if(!visual){LinearLayout info=d.row();info.addView(d.badge(R.drawable.mb_audio,d.accent,d.soft),dp(42),dp(42));TextView name=d.text(i.name,14,d.ink,true);name.setPadding(dp(8),0,0,0);info.addView(name,new LinearLayout.LayoutParams(0,-2,1));box.addView(info);}
            SeekBar seek=new SeekBar(activity);seek.setEnabled(false);box.addView(seek,-1,-2);
            TextView elapsed=d.text("Preparando…",12,d.muted,false);box.addView(elapsed);
            Button toggle=d.button("Reproducir",true,false,v->{});toggle.setEnabled(false);box.addView(toggle);
            AlertDialog dlg=new AlertDialog.Builder(activity).setTitle(visual?"Video":"Audio").setView(box)
                .setNegativeButton("Cerrar",null).setNeutralButton("Abrir con…",(dialog,n)->external(i,false)).create();
            android.os.Handler timer=new android.os.Handler(android.os.Looper.getMainLooper());
            Runnable tick=new Runnable(){public void run(){
                if(!dlg.isShowing())return;
                int position=video.getCurrentPosition(),duration=video.getDuration();
                if(duration>0){seek.setProgress(position);elapsed.setText(clock(position)+" / "+clock(duration));}
                timer.postDelayed(this,500);
            }};
            dlg.setOnDismissListener(dialog->{timer.removeCallbacks(tick);video.stopPlayback();});
            if(!activity.getSharedPreferences("interface",0).getBoolean("screenshots",false)&&dlg.getWindow()!=null)
                dlg.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            openViewer=dlg;dlg.show();
            video.setOnPreparedListener(mp->{int duration=video.getDuration();seek.setMax(Math.max(1,duration));seek.setEnabled(duration>0);toggle.setEnabled(true);video.start();toggle.setText("Pausar");timer.post(tick);});
            video.setOnErrorListener((mp,w,x)->{timer.removeCallbacks(tick);elapsed.setText("Formato no compatible con el reproductor. Usa Abrir con…");toggle.setEnabled(false);seek.setEnabled(false);return true;});
            video.setOnCompletionListener(mp->toggle.setText("Reproducir"));
            toggle.setOnClickListener(v->{if(video.isPlaying()){video.pause();toggle.setText("Reproducir");}else{video.start();toggle.setText("Pausar");}});
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                public void onProgressChanged(SeekBar bar,int progress,boolean fromUser){if(fromUser)video.seekTo(progress);}
                public void onStartTrackingTouch(SeekBar bar){}
                public void onStopTrackingTouch(SeekBar bar){}
            });
            video.setVideoURI(MediaProvider.uri(activity,i.hash));return;
        }
        external(i,false);
    }
    private static String clock(int millis){int secs=Math.max(0,millis/1000);return String.format(Locale.ROOT,"%d:%02d",secs/60,secs%60);}
    private void external(Media.Item i,boolean share){
        Uri uri=MediaProvider.uri(activity,i.hash);
        Intent intent=share?new Intent(Intent.ACTION_SEND).setType(i.mime).putExtra(Intent.EXTRA_STREAM,uri):
            new Intent(Intent.ACTION_VIEW).setDataAndType(uri,i.mime);
        intent.setClipData(ClipData.newRawUri("Archivo",uri));intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{ activity.startActivity(Intent.createChooser(intent,share?"Compartir copia con":"Abrir copia con")); }
        catch(ActivityNotFoundException|SecurityException e){toast("No hay una aplicación disponible para esta acción.");}
    }
    public void close(){dismissViewer();closed=true;io.shutdown();images.shutdownNow();thumbs.evictAll();}
}