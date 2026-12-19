package com.msgbackup.app;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

final class BackupScreen {
    private static final int CREATE = 8251, OPEN = 8252;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final Activity host;
    private TextView status;
    private String statusText="";
    private Button export, restore, historyButton, mediaButton;
    private JSONArray history = new JSONArray(), files = new JSONArray();
    private boolean[] records = {}, media = {};
    private boolean loaded, busy;
    BackupScreen(Activity host) { this.host = host; }

    private int dp(int n) { return Math.round(host.getResources().getDisplayMetrics().density * n); }
    private void setStatus(String value) { statusText=value; if(status!=null)status.setText(value); }
    void invalidateInventory() { if (!busy) loaded = false; }

    View view() {
        Design d=new Design(host);ScrollView scroll=new ScrollView(host);
        LinearLayout list=d.col();list.setPadding(dp(16),dp(4),dp(16),dp(24));scroll.addView(list);
        LinearLayout create=d.card(list);
        create.addView(d.badge(R.drawable.mb_backup,d.accent,d.soft),dp(48),dp(48));
        d.section(create,"Exportar copia cifrada");
        d.note(create,"Elige qué guardar y el destino del archivo .mbk. Necesitarás la misma contraseña para restaurarlo.");
        historyButton=d.button("Elegir registros",false,false,v->choose(true));d.add(create,historyButton,8);
        mediaButton=d.button("Elegir archivos",false,false,v->choose(false));d.add(create,mediaButton,12);
        export=d.button("Exportar selección",true,false,v->document(true));d.add(create,export,0);
        LinearLayout recovery=d.card(list);
        recovery.addView(d.badge(R.drawable.mb_archive,d.blue,d.blueSoft),dp(48),dp(48));
        d.section(recovery,"Restaurar una copia");
        d.note(recovery,"Se incorporan elementos compatibles con tus reglas de privacidad y retención. Los duplicados se omiten.");
        restore=d.button("Abrir una copia",false,false,v->document(false));d.add(recovery,restore,0);
        LinearLayout feedback=d.card(list);status=d.text(statusText,14,d.muted,false);feedback.addView(status);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        if (!busy && !loaded) refresh("Selecciona registros o archivos para exportar.");
        update();return scroll;
    }
    private void refresh(String msg) {
        loaded = false;
        busy = true;
        setStatus(host.getString(R.string.backup_loading));
        update();
        IO.execute(() -> {
            try {
                JSONArray h = History.exportRows(host), f = Media.exportRows(host);
                ui(() -> {
                    history = h; files = f;
                    records = new boolean[h.length()];
                    media = new boolean[f.length()];
                    loaded = true;
                    finish(msg);
                });
            } catch (Exception ex) { ui(() -> finish("No se pudo leer el inventario.")); }
        });
    }
    private void ui(Runnable task) { host.runOnUiThread(() -> { if (!host.isDestroyed() && !host.isFinishing()) task.run(); }); }
    private void finish(String msg) { busy = false; setStatus(msg); update(); }
    private static int count(boolean[] checked) { int n = 0; for (boolean b : checked) if (b) n++; return n; }
    private void update() {
        historyButton.setText(host.getString(R.string.backup_select_records, count(records)));
        mediaButton.setText(host.getString(R.string.backup_select_files, count(media)));
        Design d=new Design(host);
        d.buttonState(historyButton,loaded && !busy && history.length() > 0);
        d.buttonState(mediaButton,loaded && !busy && files.length() > 0);
        d.buttonState(export,loaded && !busy && (count(records) + count(media) > 0));
        d.buttonState(restore,!busy);
    }
    private void choose(boolean isHistory) {
        JSONArray src = isHistory ? history : files;
        boolean[] chosen = (isHistory ? records : media).clone();
        String[] names = new String[src.length()];
        try {
            for (int i = 0; i < names.length; i++)
                names[i] = isHistory ? History.backupLabel(src.getJSONObject(i)) : Media.backupLabel(src.getJSONObject(i));
        } catch (Exception e) { finish("No se pudo abrir la selección."); return; }
        AlertDialog dialog = new AlertDialog.Builder(host)
                .setTitle(isHistory ? "Registros recientes (hasta 5000)" : "Archivos locales")
                .setMultiChoiceItems(names, chosen, (d,i,on) -> chosen[i] = on)
                .setPositiveButton("Aplicar", (d,w) -> { if (isHistory) records = chosen; else media = chosen; update(); })
                .setNeutralButton("Todos", null)
                .setNegativeButton("Cancelar", null).create();
        dialog.show();
        dialog.getButton(-3).setOnClickListener(v -> {
            boolean on = count(chosen) < chosen.length;
            Arrays.fill(chosen, on);
            for (int i = 0; i < chosen.length; i++) dialog.getListView().setItemChecked(i,on);
        });
    }
    private void document(boolean create) {
        Intent intent = new Intent(create ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(create ? "application/octet-stream" : "*/*");
        if (create) intent.putExtra(Intent.EXTRA_TITLE, "MsgBackup.mbk");
        try { host.startActivityForResult(intent,create ? CREATE : OPEN); }
        catch (ActivityNotFoundException e) { finish("Android no dispone de un selector de documentos."); }
    }
    boolean onActivityResult(int code, int result, Intent data) {
        if (code != CREATE && code != OPEN) return false;
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) return true;
        if (status == null || busy || (code == CREATE && count(records) + count(media) == 0)) {
            Toast.makeText(host,"Vuelve a abrir Copias de seguridad y selecciona los elementos.",Toast.LENGTH_LONG).show();
            return true;
        }
        password(data.getData(), code == CREATE);
        return true;
    }
    private EditText secret(LinearLayout box, String hint) {
        EditText value = new EditText(host);
        value.setSingleLine(true);
        value.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        value.setHint(hint);
        value.setSaveEnabled(false);
        value.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        box.addView(value);
        return value;
    }
    private void password(Uri uri, boolean create) {
        LinearLayout box = new LinearLayout(host);
        box.setPadding(dp(20),0,dp(20),0);
        box.setOrientation(LinearLayout.VERTICAL);
        EditText first = secret(box,"Contraseña");
        EditText again = create ? secret(box,"Repetir contraseña") : null;
        AlertDialog d = new AlertDialog.Builder(host).setTitle(create ? "Proteger la copia" : "Restaurar la copia")
                .setMessage(create ? "Usa al menos 12 caracteres. Guarda la contraseña en un lugar seguro para poder restaurar." : "Introduce la contraseña que usaste al exportar.")
                .setView(box).setPositiveButton(create ? "Guardar" : "Restaurar",null).setNegativeButton("Cancelar",null).create();
        d.getWindow();
        d.show();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.getButton(-1).setOnClickListener(v -> {
            if (first.length() < (create ? 12 : 1) || first.length() > 1024) {
                first.setError(create ? "Entre 12 y 1024 caracteres" : "Introduce la contraseña"); return;
            }
            if (create && !android.text.TextUtils.equals(first.getText(),again.getText())) {
                again.setError("Las contraseñas deben coincidir"); return;
            }
            char[] pass = new char[first.length()];
            first.getText().getChars(0,pass.length,pass,0);
            first.getText().clear();
            if (again != null) again.getText().clear();
            d.dismiss();
            start(uri,create,pass);
        });
    }
    private static JSONArray selected(JSONArray src, boolean[] checked) {
        JSONArray out = new JSONArray();
        for (int i = 0; i < checked.length; i++) if (checked[i]) out.put(src.opt(i));
        return out;
    }
    private void start(Uri uri, boolean create, char[] pass) {
        busy = true;
        setStatus(create ? "Preparando y cifrando…" : "Verificando y restaurando…");
        update();
        JSONArray rows = selected(history,records), attachments = selected(files,media);
        IO.execute(() -> {
            File dir = null;
            try {
                dir = Backup.scratch(host);
                if (create) {
                    File payload = Backup.pack(host,dir,rows,attachments);
                    try (InputStream in = new BufferedInputStream(new FileInputStream(payload));
                         OutputStream out = host.getContentResolver().openOutputStream(uri,"wt")) {
                        if (out == null) throw new IOException();
                        BackupCipher.encrypt(in,out,pass);
                    }
                    ui(() -> finish("Copia cifrada guardada."));
                } else {
                    File payload = new File(dir,"payload");
                    try (InputStream in = host.getContentResolver().openInputStream(uri);
                         OutputStream out = new BufferedOutputStream(new StoragePolicy(host).guarded(new FileOutputStream(payload),dir))) {
                        if (in == null) throw new IOException();
                        BackupCipher.decrypt(in,out,pass);
                    }
                    int[] n = Backup.unpack(host,payload,dir);
                    ui(() -> refresh("Restauración completada. Registros nuevos: " + n[0] + " · Archivos nuevos: " + n[1]));
                }
            } catch (Exception e) {
                ui(() -> finish(create ? "No se completó la copia. Revisa la selección (máximo 512 MiB y 1000 archivos), el espacio y el destino. Descarta cualquier archivo parcial." :
                    "No se completó la restauración. Revisa la contraseña, el espacio y la integridad de la copia. Puedes reintentar sin duplicar los elementos importados."));
            } finally {
                Arrays.fill(pass,'\0');
                if (dir != null) Backup.clean(dir);
            }
        });
    }
}
