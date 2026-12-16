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
    private MediaScreen media;
    private BackupScreen backup;
    private LinearLayout root, body;
    private String page = "Inicio";
    private boolean unlocked, verifying, night;
    private Intent pendingData;
    private int pendingRequest, pendingResult;
    private int paper, ink, muted, card, accent;
    private TextView liveStatus;
    private final Handler clock = new Handler(Looper.getMainLooper());
    private final Runnable refresh = new Runnable() {
        public void run() {
            if (liveStatus != null) liveStatus.setText(History.status(MainActivity.this));
            clock.postDelayed(this, 2000);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        paper = night ? 0xff112023 : 0xfff5f5ef;
        ink = night ? 0xfff1f7ee : 0xff17333b;
        muted = night ? 0xffb4c8be : 0xff4f655f;
        card = night ? 0xff203539 : 0xffffffff;
        accent = night ? 0xffbaf2ca : 0xff08695b;
        if (state != null) page = state.getString("page", "Inicio");
        media = new MediaScreen(this);
        backup = new BackupScreen(this);
    }
    private boolean locked() { return getSharedPreferences("interface",0).getBoolean("lock",false) && !unlocked; }
    @Override protected void onResume() {
        super.onResume();
        if (locked()) { gate(); if (!verifying) verify(); }
        else { display(page); deliverPending(); }
        clock.removeCallbacks(refresh);
        clock.post(refresh);
    }
    @Override protected void onPause() { clock.removeCallbacks(refresh); super.onPause(); }
    @Override protected void onStop() {
        super.onStop();
        unlocked = false;
        if (locked()) gate();
    }
    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); out.putString("page",page); }
    @Override protected void onDestroy(){ media.close(); super.onDestroy(); }
    private void gate() {
        liveStatus = null;
        LinearLayout panel = column();
        panel.setGravity(Gravity.CENTER); pad(panel,24);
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
        if(!backup.onActivityResult(req,pendingResult,data)) media.onResult(req,pendingResult,data);
    }
    private int dp(int v){return (int)(getResources().getDisplayMetrics().density*v+0.5f);}
    private void pad(View v,int n){int d=dp(n);v.setPadding(d,d,d,d);}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(1);return l;}
    private TextView label(String text,int size,int color,boolean bold){
        TextView v=new TextView(this);v.setText(text);v.setTextSize(size);v.setTextColor(color);
        if(bold) v.setTypeface(Typeface.create("sans-serif-medium",0));return v;
    }
    private GradientDrawable surface(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private Button action(String title,View.OnClickListener click){Button b=new Button(this);b.setAllCaps(false);b.setText(title);b.setOnClickListener(click);return b;}
    private LinearLayout scroll(){
        ScrollView s=new ScrollView(this);body.addView(s,-1,-1);
        LinearLayout content=column();pad(content,16);s.addView(content);return content;
    }
    private void display(String dest){
        if(locked() || isFinishing())return;
        page=dest; liveStatus=null;
        root=column();root.setBackgroundColor(paper);setContentView(root);
        TextView bar=label("MsgBackup",18,0xffdaf5df,true);
        bar.setPadding(dp(18),dp(12),dp(18),dp(12));bar.setBackgroundColor(0xff163e46);root.addView(bar);
        if(!page.equals("Inicio")){
            TextView heading=label(page,26,ink,true);heading.setPadding(dp(16),dp(10),dp(16),dp(4));root.addView(heading);
        }
        body=column();root.addView(body,new LinearLayout.LayoutParams(-1,0,1));
        switch(page){
            case "Historial": HistoryScreen.history(this,scroll());break;
            case "Archivos":case "Estados":body.addView(media.show(page.equals("Estados")),-1,-1);break;
            case "Respaldos":body.addView(backup.view(),-1,-1);break;
            case "Privacidad":{
                LinearLayout c=scroll();HistoryScreen.privacy(this,c);
                Switch s=new Switch(this);s.setText("Bloquear al salir de MsgBackup");pad(s,12);
                s.setChecked(getSharedPreferences("interface",0).getBoolean("lock",false));c.addView(s);
                s.setOnCheckedChangeListener((b,checked)->{
                    if(checked&&!getSystemService(KeyguardManager.class).isDeviceSecure()){
                        Toast.makeText(this,"Primero configura un PIN, patrón o contraseña en Android.",Toast.LENGTH_LONG).show();
                        b.setChecked(false);return;
                    }
                    getSharedPreferences("interface",0).edit().putBoolean("lock",checked).apply();
                    if(checked){unlocked=false;gate();verify();}
                });break;}
            default:home(scroll());
        }
        LinearLayout nav=new LinearLayout(this);nav.setBackgroundColor(card);root.addView(nav);
        for(String name:new String[]{"Inicio","Historial","Archivos","Privacidad"}){
            TextView tab=label(name,14,page.equals(name)?accent:muted,page.equals(name));tab.setGravity(Gravity.CENTER);
            tab.setMinHeight(dp(52));tab.setPadding(dp(2),dp(6),dp(2),dp(6));tab.setSelected(page.equals(name));tab.setFocusable(true);
            tab.setOnClickListener(v->display(name));nav.addView(tab,new LinearLayout.LayoutParams(0,-2,1));
        }
    }
    private void home(LinearLayout c){
        TextView title=label("Mi archivo",34,ink,true);c.addView(title);
        LinearLayout hero=column();pad(hero,18);hero.setBackground(surface(0xff163e46,16));
        LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(-1,-2);hp.setMargins(0,dp(12),0,dp(8));c.addView(hero,hp);
        hero.addView(label("Captura de notificaciones",16,0xffbaf2ca,true));
        liveStatus=label(History.status(this),22,0xffffffff,true);hero.addView(liveStatus);
        Button settings=action("Configurar captura",v->display("Privacidad"));hero.addView(settings);
        tile(c,"Historial","Consultar conversaciones y cambios observados.");
        tile(c,"Archivos","Importar y abrir copias de tus archivos.");
        tile(c,"Estados","Organizar imágenes y videos seleccionados.");
        tile(c,"Respaldos","Exportar selecciones y restaurar una copia.");
        TextView version=label("MsgBackup 1.0.0  ·  Archivo local",14,muted,false);pad(version,8);c.addView(version);
    }
    private void tile(LinearLayout c,String name,String detail){
        LinearLayout box=column();pad(box,14);box.setBackground(surface(card,12));box.setFocusable(true);box.setOnClickListener(v->display(name));
        box.addView(label(name,20,ink,true));box.addView(label(detail,15,muted,false));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);c.addView(box,lp);
    }
    @Override public void onBackPressed(){if(!locked()&&!page.equals("Inicio"))display("Inicio");else super.onBackPressed();}
}

