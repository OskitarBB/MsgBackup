package com.msgbackup.app;

import android.app.*;
import android.content.*;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.*;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import org.json.*;

public final class HistoryScreen {
    private static final ExecutorService reads=Executors.newSingleThreadExecutor();
    private static TextView text(Activity a,LinearLayout p,String s,int size) {
        TextView v=new TextView(a); v.setText(s); v.setTextSize(size);
        v.setPadding(0,8,0,8); p.addView(v); return v;
    }
    private static void button(Activity a,LinearLayout p,String label,Runnable action) {
        Button b=new Button(a); b.setAllCaps(false); b.setText(label); b.setOnClickListener(v->action.run()); p.addView(b);
    }
    private static EditText input(Activity a,LinearLayout p,String hint,String value) {
        EditText e=new EditText(a); e.setSingleLine(true); e.setHint(hint); e.setText(value); p.addView(e); return e;
    }
    private static void notice(Activity a,String s){Toast.makeText(a,s,Toast.LENGTH_LONG).show();}
    private static void confirm(Activity a,String msg,Runnable action) {
        new AlertDialog.Builder(a).setMessage(msg).setNegativeButton("Cancelar",null)
                .setPositiveButton("Eliminar",(d,w)->action.run()).show();
    }
    private static String instructions() {
        return "MsgBackup guarda en este dispositivo el contenido visible de las aplicaciones que elijas. Android puede ocultar texto y adjuntos. Los filtros descartan posibles códigos y credenciales, pero un texto sensible sin identificar puede pasar el filtro. Elige solo fuentes adecuadas.";
    }
    public static void privacy(Activity a,LinearLayout p) {
        p.removeAllViews();
        CaptureService.createChannel(a);
        text(a,p,"Privacidad y captura",26);
        text(a,p,instructions(),16);
        text(a,p,History.status(a),18);
        button(a,p,"Acceso a notificaciones en Android",()->{
            try { a.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); }
            catch(ActivityNotFoundException e){notice(a,"Abre Ajustes de Android y busca Acceso a notificaciones.");}
        });
        SharedPreferences prefs=History.prefs(a);
        boolean active=prefs.getBoolean("active",false);
        button(a,p,active?"Pausar captura":"Activar captura",()->{
            if(!active) {
                if(!History.granted(a)){notice(a,"Concede primero el acceso a notificaciones.");return;}
                if(History.allowed(a).isEmpty()){notice(a,"Selecciona primero una aplicación.");return;}
                if(!CaptureService.visible(a)){
                    if(Build.VERSION.SDK_INT>=33 && a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        a.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},164); notice(a,"Permite el indicador y vuelve a pulsar Activar captura.");
                    } else {
                        a.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,a.getPackageName()));
                    }
                    return;
                }
            }
            prefs.edit().putBoolean("active",!active).apply(); privacy(a,p);
        });
        text(a,p,"Aplicaciones autorizadas",20);
        Set<String> allowed=History.allowed(a);
        text(a,p,allowed.isEmpty()?"Ninguna seleccionada":android.text.TextUtils.join("\n",allowed),15);
        button(a,p,"Elegir aplicaciones",()->chooseApps(a,p));
        button(a,p,"Añadir por identificador",()->{
            EditText pkg=new EditText(a); pkg.setSingleLine(true); pkg.setHint("com.ejemplo.mensajes");
            new AlertDialog.Builder(a).setTitle("Identificador de aplicación").setView(pkg).setNegativeButton("Cancelar",null)
            .setPositiveButton("Añadir",(d,w)->{
                String key=pkg.getText().toString().trim();
                if(!History.PACKAGE.matcher(key).matches() || key.equals(a.getPackageName()) || key.length()>255){notice(a,"Identificador no válido.");return;}
                Set<String> next=History.allowed(a); next.add(key);
                prefs.edit().putStringSet("apps",next).apply(); privacy(a,p);
            }).show();
        });
        text(a,p,"Conversaciones excluidas",20);
        text(a,p,"Escribe un nombre o fragmento por línea. Se compara con el título y el remitente visibles.",15);
        EditText excluded=new EditText(a); excluded.setMinLines(2); excluded.setGravity(Gravity.TOP);
        excluded.setText(prefs.getString("excluded","")); excluded.setHint("Nombre visible"); p.addView(excluded);
        button(a,p,"Guardar exclusiones",()->{prefs.edit().putString("excluded",excluded.getText().toString()).apply();notice(a,"Exclusiones guardadas.");});
        text(a,p,"Retención del historial",20);
        button(a,p,"Conservar "+History.days(a)+" días",()->{
            int[] days={1,7,30,90,365};
            new AlertDialog.Builder(a).setTitle("Conservar registros durante").setItems(new String[]{"1 día","7 días","30 días","90 días","365 días"},(d,w)->{
                Runnable save=()->{prefs.edit().putInt("days",days[w]).apply(); History.prune(a);privacy(a,p);};
                if(days[w]<History.days(a)) confirm(a,"¿Eliminar registros anteriores a "+days[w]+" días?",save); else save.run();
            }).show();
        });
        text(a,p,"Una retirada solo indica que Android retiró una notificación. Una actualización describe un cambio del aviso. El estado del mensaje en la aplicación de origen es desconocido. Al pausar o revocar el acceso se detienen las nuevas observaciones.",15);
        button(a,p,"Eliminar todo el historial",()->confirm(a,"¿Eliminar todas las observaciones guardadas en este dispositivo?",()->{History.clear(a);notice(a,"Historial eliminado.");}));
    }
    private static void chooseApps(Activity a,LinearLayout p) {
        Set<String> selected=History.allowed(a);
        Map<String,String> labels=new TreeMap<>();
        for(String pkg:selected) labels.put(pkg,pkg);
        Intent launch=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for(ResolveInfo r:a.getPackageManager().queryIntentActivities(launch,0)){
            String pkg=r.activityInfo.packageName;
            if(!pkg.equals(a.getPackageName())) labels.put(pkg,r.loadLabel(a.getPackageManager())+"\n"+pkg);
        }
        String[] keys=labels.keySet().toArray(new String[0]), names=labels.values().toArray(new String[0]);
        boolean[] checked=new boolean[keys.length]; for(int i=0;i<keys.length;i++) checked[i]=selected.contains(keys[i]);
        new AlertDialog.Builder(a).setTitle("Fuentes autorizadas").setMultiChoiceItems(names,checked,(d,i,on)->{
            if(on)selected.add(keys[i]);else selected.remove(keys[i]);
        }).setNegativeButton("Cancelar",null).setPositiveButton("Guardar",(d,i)->{
            History.prefs(a).edit().putStringSet("apps",selected).apply();privacy(a,p);
        }).show();
    }
    public static void history(Activity a,LinearLayout p){ show(a,p,"","",0,0); }
    private static void show(Activity a,LinearLayout p,String term,String pkg,int period,int offset) {
        p.removeAllViews(); text(a,p,"Historial",26);
        EditText search=input(a,p,"Buscar texto, remitente o conversación",term);
        EditText source=input(a,p,"Identificador de aplicación",pkg);
        int[] days={0,1,7,30};
        Spinner date=new Spinner(a);
        date.setAdapter(new ArrayAdapter<>(a,android.R.layout.simple_spinner_dropdown_item,new String[]{"Todas las fechas","Últimas 24 horas","Últimos 7 días","Últimos 30 días"}));
        date.setSelection(period);p.addView(date);
        button(a,p,"Aplicar filtros",()->show(a,p,search.getText().toString().trim(),source.getText().toString().trim(),date.getSelectedItemPosition(),0));
        LinearLayout list=new LinearLayout(a); list.setOrientation(LinearLayout.VERTICAL);p.addView(list);
        reads.execute(()->{
            try {
                String sql="(instr(lower(body),lower(?))>0 OR instr(lower(topic),lower(?))>0 OR instr(lower(sender),lower(?))>0) AND (?='' OR pkg=?) AND at>=?";
                String[] args={term,term,term,pkg,pkg,""+(days[period]==0?0:System.currentTimeMillis()-History.DAY*days[period])};
                JSONArray rows=History.query(a,sql,args,"41 OFFSET "+offset);
                a.runOnUiThread(()->{
                    if(a.isDestroyed() || list.getParent()!=p)return;
                    if(rows.length()==0) text(a,list,"Sin registros para estos filtros. Comprueba las fuentes y el estado de captura en Privacidad.",16);
                    if(offset>0)button(a,list,"Página anterior",()->show(a,p,term,pkg,period,offset-40));
                    for(int i=0;i<Math.min(rows.length(),40);i++) {
                        JSONObject row=rows.optJSONObject(i);
                        String excerpt=row.optString("body");
                        String preview=excerpt.substring(0,Math.min(excerpt.length(),100));
                        button(a,list,History.backupLabel(row)+(preview.isEmpty()?"":"\n"+preview),()->detail(a,p,row,()->show(a,p,term,pkg,period,offset)));
                    }
                    if(rows.length()>40)button(a,list,"Página siguiente",()->show(a,p,term,pkg,period,offset+40));
                });
            }catch(Exception e){a.runOnUiThread(()->notice(a,"No se pudo consultar el historial."));}
        });
    }
    private static void detail(Activity a,LinearLayout p,JSONObject r,Runnable back) {
        p.removeAllViews();button(a,p,"Volver al historial",back);
        text(a,p,History.label(r.optString("kind")),24);
        text(a,p,r.optString("topic",""),20);
        text(a,p,r.optString("body").isEmpty()?"Sin texto visible":r.optString("body"),18).setTextIsSelectable(true);
        text(a,p,"Fuente · "+r.optString("pkg")+"\nIdentificador del aviso · "+r.optString("source")+"\nObservado · "+History.date(r.optLong("at"))+
            (r.optLong("sent")>0?"\nFecha publicada por la fuente · "+History.date(r.optLong("sent")):"")+
            (r.optString("sender").isEmpty()?"":"\nRemitente visible · "+r.optString("sender")),15);
        text(a,p,r.optInt("linked")==1?"Relación con el aviso anterior por la misma clave activa. La identidad del mensaje permanece sin confirmar.":"Observación independiente. Copia local disponible.",15);
        button(a,p,"Ver secuencia del mismo aviso",()->sequence(a,p,r,()->detail(a,p,r,back),false,0));
        if(!r.optString("topic").isEmpty()) button(a,p,"Ver avisos con el mismo título",()->sequence(a,p,r,()->detail(a,p,r,back),true,0));
        button(a,p,"Eliminar este registro",()->confirm(a,"¿Eliminar esta copia local?",()->{History.delete(a,r.optString("id"));back.run();}));
    }
    private static void sequence(Activity a,LinearLayout p,JSONObject r,Runnable back,boolean group,int offset) {
        p.removeAllViews();button(a,p,"Volver al detalle",back);
        text(a,p,group?"Misma fuente y título visible":"Secuencia de la notificación",22);
        text(a,p,"Los nombres visibles pueden coincidir. Las fechas indican cuándo MsgBackup observó cada evento.",15);
        LinearLayout list=new LinearLayout(a);list.setOrientation(LinearLayout.VERTICAL);p.addView(list);
        reads.execute(()->{
            try {
                String sql=group?"pkg=? AND topic=?":"pkg=? AND stream=?";
                JSONArray rows=History.query(a,sql,new String[]{r.optString("pkg"),r.optString(group?"topic":"stream")},"41 OFFSET "+offset);
                a.runOnUiThread(()->{
                    if(a.isDestroyed() || list.getParent()!=p) return;
                    if(offset>0)button(a,list,"Página anterior",()->sequence(a,p,r,back,group,offset-40));
                    for(int i=0;i<Math.min(rows.length(),40);i++){
                        JSONObject v=rows.optJSONObject(i);text(a,list,History.backupLabel(v),16);text(a,list,v.optString("body"),18).setTextIsSelectable(true);
                    }
                    if(rows.length()>40)button(a,list,"Página siguiente",()->sequence(a,p,r,back,group,offset+40));
                });
            }catch(Exception e){a.runOnUiThread(()->notice(a,"No se pudo consultar la secuencia."));}
        });
    }
}
