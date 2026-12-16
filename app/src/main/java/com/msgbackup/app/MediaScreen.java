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
    private static final String[] FILTERS={"Todos","Favoritos","Imágenes","Videos","Audios","Documentos","Comprimidos"};
    private final Activity activity;
    private final Media media;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final ThreadPoolExecutor images=new ThreadPoolExecutor(1,1,0L,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(64),new ThreadPoolExecutor.DiscardOldestPolicy());
    private final LruCache<String,Bitmap> thumbs=new LruCache<String,Bitmap>(4096){
        protected int sizeOf(String k,Bitmap b){return Math.max(1,b.getByteCount()/1024);}
    };
    private boolean statuses,closed;
    private String search="",filter="Todos";
    private TextView empty;
    private ListView list;
    private int generation;
    public MediaScreen(Activity activity){this.activity=activity;media=new Media(activity);}
    private int dp(int n){return (int)(activity.getResources().getDisplayMetrics().density*n+0.5f);}
    private LinearLayout column(){LinearLayout l=new LinearLayout(activity);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private TextView label(String text,int size){TextView t=new TextView(activity);t.setTextSize(size);t.setText(text);return t;}
    private void toast(String text){if(!closed) Toast.makeText(activity,text,Toast.LENGTH_LONG).show();}
    public View show(boolean statuses) {
        this.statuses=statuses; search="";filter="Todos";
        LinearLayout root=column(); root.setPadding(dp(14),0,dp(14),0);
        Button add=new Button(activity);add.setAllCaps(false);add.setText(statuses?"Importar imágenes o videos":"Importar archivos");
        add.setOnClickListener(v->pick(statuses)); root.addView(add);
        EditText input=new EditText(activity);input.setSingleLine();input.setHint("Buscar por nombre");root.addView(input);
        Spinner types=new Spinner(activity);String[] choices=statuses?Arrays.copyOf(FILTERS,4):FILTERS;
        types.setAdapter(new ArrayAdapter<String>(activity,android.R.layout.simple_spinner_dropdown_item,choices));
        types.setContentDescription("Filtrar archivos");root.addView(types,-1,dp(48));
        empty=label("",16);empty.setGravity(Gravity.CENTER);empty.setPadding(0,dp(12),0,dp(12));root.addView(empty);
        list=new ListView(activity);root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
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
    private void refresh(){
        if(closed || list==null)return;
        final int request=++generation; final String term=search,type=filter; final boolean states=statuses;
        io.execute(()->{
            try {
                List<Media.Item> items=media.list(states,term);
                if(!type.equals("Todos")) items.removeIf(i->type.equals("Favoritos")?!i.favorite:!Media.kind(i.mime).equals(type));
                activity.runOnUiThread(()->{
                    if(closed||request!=generation)return;
                    list.setAdapter(new Rows(items));
                    empty.setVisibility(items.isEmpty()?View.VISIBLE:View.GONE);
                    empty.setText(!term.isEmpty()||!type.equals("Todos")?"Sin coincidencias.":states?
                        "Selecciona una imagen o un video de estado que tengas permiso para guardar.":"Elige un archivo para guardar una copia local.");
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
            Media.Item i=items.get(p);
            LinearLayout row=reuse==null?new LinearLayout(activity):(LinearLayout)reuse;
            row.removeAllViews();row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(0,dp(8),0,dp(8));row.setMinimumHeight(dp(64));
            if(i.mime.startsWith("image/")){
                ImageView icon=new ImageView(activity);icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(icon,dp(48),dp(48)); icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
                Bitmap cached=thumbs.get(i.hash);
                if(cached!=null)icon.setImageBitmap(cached);
                else images.execute(()->{Bitmap bm=decode(media.file(i.hash),144);if(bm!=null){
                    thumbs.put(i.hash,bm);activity.runOnUiThread(()->{if(!closed)icon.setImageBitmap(bm);});}});
            }
            LinearLayout text=column();text.setPadding(dp(10),0,dp(4),0);TextView title=label(i.name,17);
            title.setMaxLines(2);title.setEllipsize(TextUtils.TruncateAt.END);text.addView(title);text.addView(label(summary(i),13));
            row.addView(text,new LinearLayout.LayoutParams(0,-2,1));return row;
        }
    }
    private String summary(Media.Item i){
        return (i.favorite?"★  ":"")+Media.kind(i.mime)+" · "+Formatter.formatFileSize(activity,i.size)+" · "+
            DateFormat.getDateInstance(DateFormat.SHORT).format(new Date(i.date));
    }
    private static Bitmap decode(File file,int max){
        BitmapFactory.Options opt=new BitmapFactory.Options();opt.inJustDecodeBounds=true;
        try {
            BitmapFactory.decodeFile(file.getPath(),opt);
            if(opt.outWidth<1||opt.outHeight<1)return null;
            opt.inJustDecodeBounds=false;opt.inSampleSize=1;
            while(Math.max(opt.outWidth,opt.outHeight)/opt.inSampleSize>max) opt.inSampleSize*=2;
            return BitmapFactory.decodeFile(file.getPath(),opt);
        }catch(RuntimeException e){return null;}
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
        toast("Importando la selección…");
        io.execute(()->{
            int failed=0; for(Uri uri:uris){try{media.importUri(uri,request==PICK_STATUS);}catch(Exception e){failed++;}}
            final int errors=failed;
            activity.runOnUiThread(()->{if(!closed){refresh();toast(errors==0?"Selección guardada. Los duplicados comparten una copia.":
                "Guardados o ya disponibles: "+(uris.size()-errors)+". Fallidos: "+errors+". Revisa el formato, el espacio libre y el límite de 256 MiB.");}});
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
    private void open(Media.Item i){
        if(i.mime.startsWith("image/")){
            ImageView picture=new ImageView(activity);picture.setContentDescription(i.name);picture.setAdjustViewBounds(true);
            AlertDialog dialog=new AlertDialog.Builder(activity).setTitle(i.name).setView(picture)
                .setNegativeButton("Cerrar",null).setNeutralButton("Abrir con…",(d,n)->external(i,false)).show();
            images.execute(()->{Bitmap b=decode(media.file(i.hash),1600);activity.runOnUiThread(()->{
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