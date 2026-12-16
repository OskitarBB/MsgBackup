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
        paper = night ? 0xff101b22 : 0xfff1f6f4;
        ink = night ? 0xfff1f7ee : 0xff17333b;
        muted = night ? 0xffb4c8be : 0xff4f655f;
        card = night ? 0xff1b2b34 : 0xffffffff;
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
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private TextView label(String text,int size,int color,boolean bold){
        TextView v=new TextView(this);v.setText(text);v.setTextSize(size);v.setTextColor(color);
        if(bold) v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return v;
    }
    private GradientDrawable surface(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private Button action(String title,View.OnClickListener click){Button b=new Button(this);b.setAllCaps(false);b.setText(title);b.setOnClickListener(click);return b;}
    private LinearLayout scroll(){
        ScrollView s=new ScrollView(this);body.addView(s,-1,-1);
        LinearLayout content=column();pad(content,16);s.addView(content);return content;
    }
    private void display(String dest){
        if(locked() || isFinishing())return;
        if (!page.equals("Respaldos") && dest.equals("Respaldos")) backup.invalidateInventory();
        page=dest; liveStatus=null;
        root=column();root.setBackgroundColor(paper);setContentView(root);
        TextView bar=label("MsgBackup",18,0xffdaf5df,true);
        bar.setPadding(dp(18),dp(12),dp(18),dp(12));bar.setBackgroundColor(0xff163e39);root.addView(bar);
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
                Switch s=new Switch(this);s.setText(R.string.privacy_lock);pad(s,12);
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
        LinearLayout nav = new LinearLayout(this);
        nav.setBackgroundColor(card);
        nav.setPadding(dp(4), dp(5), dp(4), dp(5));

        root.addView(nav);

        String[] labels = {
            "Inicio", "Historial", "Archivos", "Estados", "Privacidad"
        };

        int[] icons = {
            android.R.drawable.ic_menu_view,
            android.R.drawable.ic_menu_agenda,
            android.R.drawable.ic_menu_gallery,
            android.R.drawable.ic_menu_camera,
            android.R.drawable.ic_menu_manage
        };

        for (int i = 0; i < labels.length; i++) {

            final String destination = labels[i];
            boolean selected = page.equals(destination);

            LinearLayout tab = column();
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(0, dp(5), 0, dp(5));
            tab.setMinimumHeight(dp(60));
            tab.setContentDescription(destination);
            tab.setFocusable(true);
            tab.setSelected(selected);

            ImageView icon = new ImageView(this);
            icon.setImageResource(icons[i]);
            icon.setColorFilter(selected ? accent : muted);

            tab.addView(icon, dp(24), dp(24));

            TextView caption = label(
                destination,
                11,
                selected ? accent : muted,
                selected
            );

            caption.setGravity(Gravity.CENTER);
            tab.addView(caption);

            tab.setOnClickListener(v -> display(destination));

            nav.addView(
                tab,
                new LinearLayout.LayoutParams(0, -2, 1)
            );
        }
    }
    private void home(LinearLayout c) {

        c.addView(label("Mi archivo", 32, ink, true));

        LinearLayout hero = column();
        pad(hero, 20);
        hero.setBackground(surface(0xff163e39, 20));

        LinearLayout.LayoutParams hp =
            new LinearLayout.LayoutParams(-1, -2);

        hp.setMargins(0, dp(14), 0, dp(18));

        c.addView(hero, hp);

        hero.addView(label(
            "Estado de captura",
            15,
            0xffbaf2ca,
            true
        ));

        liveStatus = label(
            History.status(this),
            22,
            0xffffffff,
            true
        );

        liveStatus.setPadding(0, dp(6), 0, dp(10));
        hero.addView(liveStatus);

        Button configure = action(
            "Configurar captura",
            v -> display("Privacidad")
        );

        configure.setTextColor(0xff163e39);
        configure.setBackground(surface(0xffbaf2ca, 12));
        configure.setMinHeight(dp(48));

        hero.addView(configure);

        c.addView(label("Mi historial", 20, ink, true));

        LinearLayout firstRow = new LinearLayout(this);
        LinearLayout secondRow = new LinearLayout(this);

        c.addView(firstRow);
        c.addView(secondRow);

        TextView total = metric(
            firstRow,
            "Avisos guardados",
            "Historial",
            accent,
            android.R.drawable.ic_menu_agenda
        );

        TextView removed = metric(
            firstRow,
            "Avisos retirados",
            "Historial",
            night ? 0xffffbd91 : 0xffa95720,
            android.R.drawable.ic_menu_delete
        );

        TextView updates = metric(
            secondRow,
            "Actualizaciones",
            "Historial",
            night ? 0xff98baff : 0xff365eaa,
            android.R.drawable.ic_menu_edit
        );

        TextView attachments = metric(
            secondRow,
            "Archivos",
            "Archivos",
            night ? 0xffd4b6ff : 0xff7353aa,
            android.R.drawable.ic_menu_gallery
        );

        tile(
            c,
            "Estados",
            "Imagenes y videos seleccionados"
        );

        tile(
            c,
            "Respaldos",
            "Exportar y restaurar copias cifradas"
        );

        final LinearLayout activeRoot = root;

        new Thread(() -> {

            try {
                int[] values = History.dashboardCounts(this);
                int fileCount = new Media(this).count();

                java.text.NumberFormat nf =
                    java.text.NumberFormat.getIntegerInstance();

                String[] formatted = {
                    nf.format(values[0]),
                    nf.format(values[1]),
                    nf.format(values[2]),
                    nf.format(fileCount)
                };

                runOnUiThread(() -> {
                    if (isDestroyed() || root != activeRoot) return;

                    total.setText(formatted[0]);
                    removed.setText(formatted[1]);
                    updates.setText(formatted[2]);
                    attachments.setText(formatted[3]);
                });

            } catch (Exception unavailable) {
                // Leave unavailable counters without exposing data.
            }

        }, "MsgBackup-dashboard").start();
    }

    private TextView metric(
        LinearLayout row,
        String name,
        String destination,
        int color,
        int iconId
    ) {
        LinearLayout item = column();

        pad(item, 15);
        item.setBackground(surface(card, 16));
        item.setMinimumHeight(dp(118));

        LinearLayout.LayoutParams lp =
            new LinearLayout.LayoutParams(0, -1, 1);

        lp.setMargins(dp(4), dp(7), dp(4), dp(7));

        row.addView(item, lp);

        ImageView icon = new ImageView(this);
        icon.setImageResource(iconId);
        icon.setColorFilter(color);

        item.addView(icon, dp(23), dp(23));

        TextView value = label(
            "--",
            29,
            color,
            true
        );

        value.setPadding(0, dp(5), 0, dp(4));

        item.addView(value);
        item.addView(label(name, 13, muted, false));

        item.setFocusable(true);
        item.setOnClickListener(v -> display(destination));

        return value;
    }

    private void tile(LinearLayout c,String name,String detail){
        LinearLayout box=column();pad(box,14);box.setBackground(surface(card,12));box.setFocusable(true);box.setOnClickListener(v->display(name));
        box.addView(label(name,20,ink,true));box.addView(label(detail,15,muted,false));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);c.addView(box,lp);
    }
    @Override public void onBackPressed(){if(!locked()&&!page.equals("Inicio"))display("Inicio");else super.onBackPressed();}
}

