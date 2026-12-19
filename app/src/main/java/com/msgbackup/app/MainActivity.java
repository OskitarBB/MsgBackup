package com.msgbackup.app;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;

public final class MainActivity extends Activity {
    private static final int VERIFY = 16400;
    private Design design;
    private MediaScreen media;
    private BackupScreen backup;
    private ConversationScreen chats;
    private LinearLayout root, body;
    private String page = "Inicio";
    private boolean unlocked, verifying, night, gated;
    private Intent pendingData;
    private int pendingRequest, pendingResult;
    private int paper, ink, muted, card, accent;
    private TextView liveStatus;
    private final LocalEvents.Listener chatChanged=(pkg,topic)->{if(chats!=null)chats.dataChanged(pkg,topic,!gated&&page.equals("Inicio"));if(pkg==null&&!gated&&(page.equals("Archivos")||page.equals("Estados"))&&media!=null)media.refresh();};
    private final Handler clock = new Handler(Looper.getMainLooper());
    private final Runnable refresh = new Runnable() {
        public void run() {
            if (liveStatus != null) updateCaptureStatus(liveStatus);
            clock.postDelayed(this, 2000);
        }
    };

    @Override protected void attachBaseContext(Context base){
        String selected=base.getSharedPreferences("interface",0).getString("appearance","system");
        if("light".equals(selected)||"dark".equals(selected)){
            Configuration cfg=new Configuration(base.getResources().getConfiguration());
            cfg.uiMode=(cfg.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | ("dark".equals(selected)?Configuration.UI_MODE_NIGHT_YES:Configuration.UI_MODE_NIGHT_NO);
            super.attachBaseContext(base.createConfigurationContext(cfg));
        }else super.attachBaseContext(base);
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        applyScreenshotSetting();
        design = new Design(this);
        night=design.dark; paper=design.bg; ink=design.ink; muted=design.muted; card=design.surface; accent=design.accent;
        getWindow().setStatusBarColor(paper);getWindow().setNavigationBarColor(card);
        getWindow().getDecorView().setSystemUiVisibility(night?0:View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        if (state != null) page = state.getString("page", "Inicio");
        media = new MediaScreen(this);
        backup = new BackupScreen(this);
        chats=new ConversationScreen(this,media);chats.restore(state);
        Context storageContext=getApplicationContext();
        new Thread(()->{
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            try{
                History.get(storageContext).getWritableDatabase();
                new Media(storageContext).migrateAll();
                History.pruneLinks(storageContext);
            }catch(Exception e){
                runOnUiThread(()->{
                    if(!isFinishing()&&!isDestroyed())Toast.makeText(this,
                        "No se completó la protección local. Conserva tus respaldos.",Toast.LENGTH_LONG).show();
                });
            }
        },"MsgBackup-local-protection").start();
    }
    private boolean locked() { return getSharedPreferences("interface",0).getBoolean("lock",false) && !unlocked; }
    @Override protected void onResume() {
        super.onResume();
        LocalEvents.add(chatChanged);CaptureService.reconnect(this);AutoMedia.kick(this);
        if (locked()) { gate(); if (!verifying) verify(); }
        else {
            chats.resumeCache();
            if(root==null || gated || page.equals("Privacidad") || page.equals("Fuentes") || page.equals("Multimedia") || page.equals("Almacenamiento"))display(page);
            else if(page.equals("Inicio"))chats.changed();
            else if(page.equals("Archivos")||page.equals("Estados"))media.refresh();
            deliverPending();
        }
        clock.removeCallbacks(refresh);
        clock.post(refresh);
    }
    @Override protected void onPause() { clock.removeCallbacks(refresh); LocalEvents.remove(chatChanged); if(chats!=null)chats.pauseCache(); super.onPause(); }
    @Override protected void onStop() {
        super.onStop();
        unlocked = false;
        if (locked()) {if(media!=null)media.dismissViewer();gate();}
    }
    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); out.putString("page",page); chats.save(out); }
    @Override protected void onDestroy(){ LocalEvents.remove(chatChanged);chats.close();media.close(); super.onDestroy(); }
    private void gate() {
        liveStatus = null; gated=true; if(chats!=null){chats.pauseCache();chats.suspend();}
        LinearLayout panel = column(); panel.setBackgroundColor(paper);
        panel.setGravity(Gravity.CENTER); pad(panel,24);
        panel.addView(design.badge(R.drawable.mb_lock,accent,design.soft),dp(64),dp(64));
        panel.addView(label("Archivo protegido",26,ink,true));
        panel.addView(action("Desbloquear con Android",v -> verify()));
        setContentView(panel);
    }
    private void verify() {
        if (verifying) return;
        KeyguardManager km = getSystemService(KeyguardManager.class);
        Intent intent = km.createConfirmDeviceCredentialIntent("MsgBackup","Desbloquea tu archivo local");
        if (intent != null) { verifying=true; startActivityForResult(intent,VERIFY); }
        else Toast.makeText(this,"Configura una credencial en los ajustes de seguridad de Android.",Toast.LENGTH_LONG).show();
    }
    @Override protected void onActivityResult(int req,int result,Intent data) {
        super.onActivityResult(req,result,data);
        if(req==VERIFY){ verifying=false; unlocked=result==RESULT_OK; if(!unlocked) finish(); return; }
        pendingRequest=req; pendingResult=result; pendingData=data;
        if(!locked()) deliverPending();
    }
    private void deliverPending(){
        int req=pendingRequest;
        if(req==0) return;
        pendingRequest=0;
        Intent data=pendingData; pendingData=null;
        if(req==AutoMedia.ACCESS){
            boolean ok=AutoMedia.configureExpanded(this);
            Toast.makeText(this,ok?"Acceso ampliado activado.":"No se concedió el permiso de almacenamiento.",Toast.LENGTH_LONG).show();
            display("Multimedia");return;
        }
        if(req==AutoMedia.PICK){
            if(pendingResult==RESULT_OK&&data!=null){
                boolean ok=AutoMedia.configure(this,data.getData());
                Toast.makeText(this,ok?"Carpeta autorizada. Se copiarán archivos nuevos.":"Elige la carpeta Media compartida de WhatsApp o una de sus carpetas admitidas.",Toast.LENGTH_LONG).show();
            }
            display("Multimedia");return;
        }
        if(!chats.result(req,pendingResult,data)&&!backup.onActivityResult(req,pendingResult,data)) media.onResult(req,pendingResult,data);
    }
    private int dp(int v){return (int)(getResources().getDisplayMetrics().density*v+0.5f);}
    private void pad(View v,int n){int d=dp(n);v.setPadding(d,d,d,d);}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private TextView label(String text,int size,int color,boolean bold){
        TextView v=new TextView(this);v.setText(text);v.setTextSize(size);v.setTextColor(color);
        if(bold) v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return v;
    }
    private GradientDrawable surface(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private Button action(String title,View.OnClickListener click){return design.button(title,true,false,click);}
    private LinearLayout scroll(){
        ScrollView s=new ScrollView(this);body.addView(s,-1,-1);
        LinearLayout content=column();pad(content,16);s.addView(content);return content;
    }
    void showChats(){
        boolean entering=chats.isDetail();
        display("Inicio");
        if(root!=null){
            root.setTranslationX(dp(entering?12:-12));root.setAlpha(.97f);
            root.animate().translationX(0).alpha(1f).setDuration(160)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }
    }
    void showSettings(){display("Fuentes");}
    void setCaptureStatus(TextView status){liveStatus=status;updateCaptureStatus(status);}
    void updateCaptureStatus(TextView target){
        String state=History.status(this);target.setText(state);
        GradientDrawable dot=surface(state.equals("Captura activa")?(night?0xff75d99a:0xff267b48):design.muted,12);
        dot.setBounds(0,0,dp(10),dp(10));target.setCompoundDrawables(dot,null,null,null);target.setCompoundDrawablePadding(dp(8));
    }
    private void applyScreenshotSetting(){
        if(getSharedPreferences("interface",0).getBoolean("screenshots",false))
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private void display(String dest){
        if(locked() || isFinishing())return;
        if (!page.equals("Respaldos") && dest.equals("Respaldos")) backup.invalidateInventory();
        boolean transition=root!=null&&!gated&&!page.equals(dest);
        chats.suspend();page=dest; liveStatus=null; gated=false;
        root=column();root.setBackgroundColor(paper);setContentView(root);
        if(transition){root.setAlpha(.93f);root.animate().alpha(1f).setDuration(160).start();}
        LinearLayout bar=design.row();
        bar.setPadding(dp(18),dp(12),dp(12),dp(10));
        bar.addView(design.icon(R.drawable.mb_archive,accent),dp(42),dp(42));
        TextView brand=design.text("MsgBackup",30,ink,true);
        brand.setPadding(dp(12),0,0,0);
        bar.addView(brand,new LinearLayout.LayoutParams(0,-2,1));
        ImageView backupIcon=design.icon(R.drawable.mb_more,ink);
        FrameLayout target=new FrameLayout(this);
        target.setBackground(design.ripple(paper,24));
        target.addView(backupIcon,new FrameLayout.LayoutParams(dp(24),dp(24),Gravity.CENTER));
        target.setContentDescription("Más opciones");target.setFocusable(true);
        target.setOnClickListener(v->{
            PopupMenu menu=new PopupMenu(this,v);menu.getMenu().add("Ajustes");menu.getMenu().add("Respaldos");menu.getMenu().add("Diagnóstico");
            menu.setOnMenuItemClickListener(item->{String action=item.getTitle().toString();
                if(action.equals("Diagnóstico"))CaptureDiagnostics.show(this);else display(action.equals("Ajustes")?"Privacidad":"Respaldos");return true;});menu.show();
        });
        bar.addView(target,dp(48),dp(48));if(page.equals("Inicio")&&!chats.isDetail())root.addView(bar);
        if(!page.equals("Inicio")){
            TextView heading=design.text(page.equals("Privacidad")?"Ajustes":page.equals("Fuentes")?"Captura y privacidad":page,30,ink,true);
            boolean subpage=page.equals("Fuentes")||page.equals("Multimedia")||page.equals("Almacenamiento")||page.equals("Respaldos");
            if(subpage){
                LinearLayout titleBar=design.row();titleBar.setPadding(dp(12),dp(10),dp(16),dp(10));
                FrameLayout back=new FrameLayout(this);back.setBackground(design.ripple(paper,24));
                ImageView arrow=design.icon(R.drawable.mb_chevron,accent);arrow.setRotation(180);
                back.addView(arrow,new FrameLayout.LayoutParams(dp(24),dp(24),Gravity.CENTER));
                back.setContentDescription("Volver a Ajustes");back.setFocusable(true);back.setOnClickListener(v->display("Privacidad"));
                titleBar.addView(back,dp(48),dp(48));heading.setTextSize(26);
                titleBar.addView(heading,new LinearLayout.LayoutParams(0,-2,1));root.addView(titleBar);
            }else{heading.setPadding(dp(20),dp(18),dp(20),dp(12));root.addView(heading);}
        }
        body=column();root.addView(body,new LinearLayout.LayoutParams(-1,0,1));
        switch(page){
            case "Historial": body.addView(chats.view(),-1,-1);break;
            case "Archivos":case "Estados":body.addView(media.show(page.equals("Estados")),-1,-1);break;
            case "Respaldos":body.addView(backup.view(),-1,-1);break;
            case "Fuentes":{
                LinearLayout c=scroll();
                HistoryScreen.privacy(this,c);break;}
            case "Privacidad":{
                LinearLayout c=scroll();
                LinearLayout appearance=design.card(c);
                LinearLayout appearanceTitle=design.row();appearanceTitle.addView(design.icon(R.drawable.mb_moon,accent),dp(27),dp(27));
                TextView appearanceLabel=design.text("Apariencia",21,ink,true);appearanceLabel.setPadding(dp(10),0,0,0);
                appearanceTitle.addView(appearanceLabel);design.add(appearance,appearanceTitle,12);
                LinearLayout modes=design.row();modes.setBackground(design.outline(paper,15));
                String[] modeKeys={"system","light","dark"},modeNames={"Sistema","Claro","Oscuro"};
                String activeMode=getSharedPreferences("interface",0).getString("appearance","system");
                for(int j=0;j<modeKeys.length;j++){
                    final String key=modeKeys[j];
                    Button option=design.button(modeNames[j],key.equals(activeMode),false,v->{
                        if(!key.equals(activeMode)){getSharedPreferences("interface",0).edit().putString("appearance",key).apply();recreate();}
                    });
                    option.setSelected(key.equals(activeMode));option.setTextSize(13);option.setMinHeight(dp(70));option.setMinimumHeight(dp(70));
                    android.graphics.drawable.Drawable modeIcon=getDrawable(new int[]{R.drawable.mb_auto,R.drawable.mb_sun,R.drawable.mb_moon}[j]).mutate();
                    modeIcon.setTint(key.equals(activeMode)?design.onAccent:accent);modeIcon.setBounds(0,0,dp(24),dp(24));
                    option.setCompoundDrawables(null,modeIcon,null,null);option.setCompoundDrawablePadding(dp(6));
                    if(!key.equals(activeMode))option.setBackground(design.ripple(paper,12));
                    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.setMargins(dp(2),0,dp(2),0);
                    modes.addView(option,lp);
                }appearance.addView(modes);
                LinearLayout storagePanel=design.card(c);
                settingsRow(storagePanel,R.drawable.mb_storage,"Espacio del dispositivo",deviceStorageLabel(),"Almacenamiento");
                storageMeter(storagePanel);
                LinearLayout group=design.card(c);group.setPadding(0,dp(3),0,dp(3));
                settingsRow(group,R.drawable.mb_shield,"Captura y privacidad","Permisos, fuentes y retención","Fuentes");separator(group);
                settingsRow(group,R.drawable.mb_image,"Multimedia automática",AutoMedia.status(this),"Multimedia");separator(group);
                settingsRow(group,R.drawable.mb_backup,"Respaldos","Exportar y restaurar copias cifradas","Respaldos");separator(group);
                settingsRow(group,R.drawable.mb_activity,"Diagnóstico","Estado de captura y rendimiento","Diagnóstico");
                if(Build.VERSION.SDK_INT>=28&&getSystemService(ActivityManager.class).isBackgroundRestricted())
                    design.note(c,"Android ha restringido la actividad en segundo plano.");
                design.add(c,design.button("Ajustes de batería y actividad",false,false,v->{
                    startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:"+getPackageName())));
                }),8);

                LinearLayout features=design.card(c);design.section(features,"Privacidad del dispositivo");
                Switch ss=new Switch(this);ss.setText("Permitir capturas de pantalla");pad(ss,12);
                ss.setChecked(getSharedPreferences("interface",0).getBoolean("screenshots",false));features.addView(ss);
                ss.setOnCheckedChangeListener((b,on)->{
                    getSharedPreferences("interface",0).edit().putBoolean("screenshots",on).apply();applyScreenshotSetting();
                });

                LinearLayout lockCard=design.card(c); design.section(lockCard,"Bloqueo de la aplicación");
                Switch s=new Switch(this);s.setText(R.string.privacy_lock);pad(s,12);
                s.setChecked(getSharedPreferences("interface",0).getBoolean("lock",false));lockCard.addView(s);
                s.setOnCheckedChangeListener((b,checked)->{
                    if(checked&&!getSystemService(KeyguardManager.class).isDeviceSecure()){
                        Toast.makeText(this,"Primero configura un PIN, patrón o contraseña en Android.",Toast.LENGTH_LONG).show();
                        b.setChecked(false);return;
                    }
                    getSharedPreferences("interface",0).edit().putBoolean("lock",checked).apply();
                    if(checked){unlocked=false;gate();verify();}
                });break;}
            case "Almacenamiento":{
                LinearLayout c=scroll();
                LinearLayout storage=design.card(c);design.section(storage,"Espacio del dispositivo");
                StoragePolicy policy=new StoragePolicy(this);
                design.note(storage,deviceStorageLabel());storageMeter(storage);
                if(getFilesDir().getTotalSpace()>0)design.note(storage,"Espacio utilizable: "+android.text.format.Formatter.formatFileSize(this,getFilesDir().getUsableSpace()));
                LinearLayout limits=design.card(c);design.section(limits,"Límites de las copias");
                design.note(limits,policy.summary());
                design.note(limits,"No se borran copias automáticamente. Los respaldos .mbk conservan su límite portátil de 512 MiB.");
                design.add(limits,design.button("Configurar límites",false,false,v->policy.show(this,()->{AutoMedia.rescan(this);display("Almacenamiento");})),8);
                break;}
            case "Multimedia":{
                LinearLayout c=scroll();
                LinearLayout features=design.card(c);design.section(features,"Preferencias de captura");
                Switch a=new Switch(this);a.setText("Guardar adjuntos y vistas previas disponibles");pad(a,12);
                a.setChecked(History.prefs(this).getBoolean("capture_media",false));features.addView(a);
                design.note(features,"Solo archivos y vistas previas publicados por la fuente autorizada. No se accede a carpetas privadas.");
                a.setOnCheckedChangeListener((b,on)->{History.prefs(this).edit().putBoolean("capture_media",on).apply();AutoMedia.invalidate(this,"capture_media");});
                LinearLayout sync=design.card(c);design.section(sync,"Multimedia automática");
                design.note(sync,AutoMedia.status(this));
                design.note(sync,"Copia archivos nuevos normales de las fuentes WhatsApp seleccionadas. Sin coincidencia única por nombre quedan en la biblioteca. No se accede a carpetas privadas, estados ocultos ni enviados. Las exclusiones de chats pausan ambos motores de carpeta.");
                if(Build.VERSION.SDK_INT>=30){
                    design.add(sync,design.button(AutoMedia.expanded(this)?"Revisar acceso total":"Activar acceso total",true,false,v->new AlertDialog.Builder(this)
                        .setTitle("Acceso ampliado al almacenamiento")
                        .setMessage("Android concede lectura y escritura del almacenamiento compartido. MsgBackup utilizará este permiso únicamente para leer y copiar archivos multimedia normales de WhatsApp y WhatsApp Business seleccionados como fuentes. No modifica originales, ni revisa otros archivos del teléfono. Puedes revocar el permiso en Android.")
                        .setNegativeButton("Cancelar",null).setPositiveButton("Continuar",(dlg,which)->{
                            if(AutoMedia.expandedPermission()){
                                if(!AutoMedia.expanded(this))AutoMedia.configureExpanded(this);
                                else try{startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,android.net.Uri.parse("package:"+getPackageName())));}catch(ActivityNotFoundException ignored){}
                                display("Multimedia");
                            }else try{
                                startActivityForResult(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                    android.net.Uri.parse("package:"+getPackageName())),AutoMedia.ACCESS);
                            }catch(ActivityNotFoundException e){Toast.makeText(this,"Ajuste de acceso total no disponible",Toast.LENGTH_LONG).show();}
                        }).show()),8);
                    if(AutoMedia.expanded(this))design.add(sync,design.button("Desactivar acceso total en MsgBackup",false,false,v->{
                        AutoMedia.leaveExpanded(this);
                        Toast.makeText(this,"Modo ampliado desactivado. Puedes revocar el permiso en ajustes de Android.",Toast.LENGTH_LONG).show();
                        display("Multimedia");
                    }),8);
                }
                design.add(sync,design.button("Autorizar carpeta",true,false,v->new AlertDialog.Builder(this)
                    .setTitle("Guardar multimedia automáticamente")
                    .setMessage("Se creará una copia cifrada de los archivos nuevos de la carpeta compartida que elijas, incluso si no sabemos a qué chat pertenecen. No se modifican los originales. Puedes retirar el acceso cuando quieras.")
                    .setNegativeButton("Cancelar",null).setPositiveButton("Elegir carpeta",(dlg,which)->{
                        try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),AutoMedia.PICK);}
                        catch(ActivityNotFoundException e){Toast.makeText(this,"Selector no disponible",Toast.LENGTH_SHORT).show();}
                    }).show()),8);
                if(AutoMedia.configured(this)){
                    design.add(sync,design.button("Buscar nuevos archivos",false,false,v->{AutoMedia.rescan(this);Toast.makeText(this,"Revisión programada; consulta la biblioteca en unos segundos.",Toast.LENGTH_LONG).show();}),8);
                    design.add(sync,design.button("Desactivar captura de carpetas",false,false,v->{AutoMedia.disable(this);display("Multimedia");}),8);
                }
                break;}
            default:body.addView(chats.view(),-1,-1);
        }
        LinearLayout nav = new LinearLayout(this);
        nav.setBackgroundColor(paper);
        nav.setPadding(dp(4), dp(3), dp(4), dp(3));

        if(!page.equals("Inicio")||!chats.isDetail()){
            View divider=new View(this);divider.setBackgroundColor(design.line);root.addView(divider,-1,dp(1));root.addView(nav);
        }

        String[] labels = {
            "Inicio", "Archivos", "Estados", "Privacidad"
        };

        int[] icons = {
            R.drawable.mb_chat, R.drawable.mb_folder, R.drawable.mb_status, R.drawable.mb_settings
        };
        for (int i = 0; i < labels.length; i++) {

            final String destination = labels[i];
            boolean selected = page.equals(destination)||(destination.equals("Privacidad")&&(page.equals("Fuentes")||page.equals("Almacenamiento")||page.equals("Multimedia")||page.equals("Respaldos")));

            LinearLayout tab = column();
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(0, dp(5), 0, dp(5));
            tab.setMinimumHeight(dp(56));
            tab.setContentDescription(destination);
            tab.setFocusable(true);
            tab.setSelected(selected);

            ImageView icon = new ImageView(this);
            icon.setImageResource(icons[i]);
            icon.setColorFilter(selected ? design.onAccent : ink);

            FrameLayout marker=new FrameLayout(this);
            marker.setBackground(surface(selected?accent:paper,22));
            marker.addView(icon,new FrameLayout.LayoutParams(dp(24),dp(24),Gravity.CENTER));
            tab.addView(marker,dp(62),dp(34));

            TextView caption = label(
                destination.equals("Inicio")?"Chats":destination.equals("Privacidad")?"Ajustes":destination,
                12,
                selected ? ink : muted,
                selected
            );

            caption.setGravity(Gravity.CENTER);
            tab.addView(caption);

            tab.setOnClickListener(v -> {if(destination.equals("Inicio"))chats.home();else display(destination);});

            nav.addView(
                tab,
                new LinearLayout.LayoutParams(0, -2, 1)
            );
        }
    }
    private void settingsRow(LinearLayout parent,int icon,String title,String description,String dest){
        LinearLayout row=design.row();pad(row,13);row.setMinimumHeight(dp(70));row.setBackground(design.ripple(card,12));
        row.addView(design.icon(icon,accent),dp(30),dp(30));
        LinearLayout texts=design.col();texts.setPadding(dp(12),0,dp(8),0);
        texts.addView(design.text(title,18,ink,true));texts.addView(label(description,13,muted,false));
        row.addView(texts,new LinearLayout.LayoutParams(0,-2,1));row.addView(design.icon(R.drawable.mb_chevron,muted),dp(22),dp(22));
        row.setOnClickListener(v->{if(dest.equals("Diagnóstico"))CaptureDiagnostics.show(this);else display(dest);});row.setFocusable(true);design.add(parent,row,0);
    }
    private void separator(LinearLayout group){
        View line=new View(this);line.setBackgroundColor(design.line);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(1));lp.leftMargin=dp(16);lp.rightMargin=dp(16);group.addView(line,lp);
    }
    private String deviceStorageLabel(){
        long total=getFilesDir().getTotalSpace(),free=getFilesDir().getFreeSpace();
        if(total<=0)return "Espacio no disponible";
        return android.text.format.Formatter.formatFileSize(this,total-Math.min(total,free))+" de "+android.text.format.Formatter.formatFileSize(this,total)+" usados";
    }
    private void storageMeter(LinearLayout panel){
        long total=getFilesDir().getTotalSpace(),free=getFilesDir().getFreeSpace();if(total<=0)return;
        int used=(int)Math.max(0,Math.min(100,Math.round(100d*(total-Math.min(total,free))/total)));
        LinearLayout row=design.row();
        View meter=new View(this){
            private final android.graphics.Paint paint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(android.graphics.Canvas canvas){
                super.onDraw(canvas);float w=getWidth(),h=getHeight(),r=h/2f;
                paint.setColor(design.line);canvas.drawRoundRect(0,0,w,h,r,r,paint);
                if(used>0){float end=w*used/100f;paint.setColor(accent);canvas.drawRoundRect(0,0,end,h,Math.min(r,end/2f),r,paint);}
            }
        };
        meter.setContentDescription("Espacio del dispositivo usado: "+used+" por ciento");meter.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        row.addView(meter,new LinearLayout.LayoutParams(0,dp(10),1));
        TextView percent=design.text(used+" %",12,ink,true);percent.setPadding(dp(10),0,0,0);row.addView(percent);design.add(panel,row,2);
    }
    @Override public void onBackPressed(){
        if(!locked()&&page.equals("Inicio")&&chats.isDetail())chats.home();
        else if(!locked()&&(page.equals("Fuentes")||page.equals("Almacenamiento")||page.equals("Multimedia")||page.equals("Respaldos")))display("Privacidad");
        else if(!locked()&&!page.equals("Inicio"))display("Inicio");
        else super.onBackPressed();
    }
}
