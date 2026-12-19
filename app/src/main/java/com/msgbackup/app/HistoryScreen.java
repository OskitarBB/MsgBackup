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
        Design d=new Design(a);TextView t=d.text(s,size,size>=19?d.ink:d.muted,size>=19);d.add(p,t,10);return t;
    }
    private static void button(Activity a,LinearLayout p,String title,Runnable action) {
        Design d=new Design(a);boolean destructive=title.startsWith("Eliminar");
        boolean primary=title.equals("Activar captura")||title.equals("Aplicar filtros")||title.equals("Guardar exclusiones");
        d.add(p,d.button(title,primary,destructive,v->action.run()),8);
    }
    private static EditText input(Activity a,LinearLayout p,String hint,String value) {
        Design d=new Design(a);EditText e=d.field(hint,value,true);d.add(p,e,8);return e;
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
        Design ui=new Design(a); LinearLayout statusCard=ui.card(p);
        eventHeader(a,statusCard,"Estado de captura",History.status(a),R.drawable.mb_shield,ui.accent,ui.soft);
        ui.note(statusCard,instructions());
        button(a,statusCard,"Diagnóstico de captura",()->CaptureDiagnostics.show(a));
        button(a,statusCard,"Acceso a notificaciones en Android",()->{
            try { a.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); }
            catch(ActivityNotFoundException e){notice(a,"Abre Ajustes de Android y busca Acceso a notificaciones.");}
        });
        SharedPreferences prefs=History.prefs(a);
        boolean active=prefs.getBoolean("active",false);
        button(a,statusCard,active?"Pausar captura":"Activar captura",()->{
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
            prefs.edit().putBoolean("active",!active).apply();AutoMedia.invalidate(a,"active"); privacy(a,p);
        });
        LinearLayout apps=ui.card(p);ui.section(apps,"Aplicaciones autorizadas");
        Set<String> allowed=History.allowed(a);
        text(a,apps,allowed.isEmpty()?"Ninguna seleccionada":android.text.TextUtils.join("\n",allowed),15);
        button(a,apps,"Elegir aplicaciones",()->chooseApps(a,p));
        button(a,apps,"Añadir por identificador",()->{
            EditText pkg=new EditText(a); pkg.setSingleLine(true); pkg.setHint("com.ejemplo.mensajes");
            new AlertDialog.Builder(a).setTitle("Identificador de aplicación").setView(pkg).setNegativeButton("Cancelar",null)
            .setPositiveButton("Añadir",(d,w)->{
                String key=pkg.getText().toString().trim();
                if(!History.PACKAGE.matcher(key).matches() || key.equals(a.getPackageName()) || key.length()>255){notice(a,"Identificador no válido.");return;}
                Set<String> next=History.allowed(a); next.add(key);
                prefs.edit().putStringSet("apps",next).apply();AutoMedia.invalidate(a,"apps"); privacy(a,p);
            }).show();
        });
        LinearLayout exclusions=ui.card(p);ui.section(exclusions,"Conversaciones excluidas");
        text(a,exclusions,"Escribe un nombre o fragmento por línea. Se compara con el título y el remitente visibles.",15);
        EditText excluded=ui.field("Nombre visible",prefs.getString("excluded",""),false); excluded.setMinLines(2); excluded.setGravity(Gravity.TOP); ui.add(exclusions,excluded,8);
        button(a,exclusions,"Guardar exclusiones",()->{prefs.edit().putString("excluded",excluded.getText().toString()).apply();AutoMedia.invalidate(a,"excluded");notice(a,"Exclusiones guardadas.");});
        LinearLayout retention=ui.card(p);ui.section(retention,"Retención del historial");
        button(a,retention,"Conservar "+History.days(a)+" días",()->{
            int[] days={1,7,30,90,365};
            new AlertDialog.Builder(a).setTitle("Conservar registros durante").setItems(new String[]{"1 día","7 días","30 días","90 días","365 días"},(d,w)->{
                Runnable save=()->{prefs.edit().putInt("days",days[w]).apply(); LocalEvents.changed(); History.prune(a);privacy(a,p);};
                if(days[w]<History.days(a)) confirm(a,"¿Eliminar registros anteriores a "+days[w]+" días?",save); else save.run();
            }).show();
        });
        text(a,retention,"Una retirada solo indica que Android retiró una notificación. Una actualización describe un cambio del aviso. El estado del mensaje en la aplicación de origen es desconocido. Al pausar o revocar el acceso se detienen las nuevas observaciones.",15);
        button(a,retention,"Eliminar todo el historial",()->confirm(a,"¿Eliminar todas las observaciones guardadas en este dispositivo?",()->{History.clear(a);notice(a,"Historial eliminado.");}));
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
            History.prefs(a).edit().putStringSet("apps",selected).apply();AutoMedia.invalidate(a,"apps");privacy(a,p);
        }).show();
    }
    public static void history(Activity a,LinearLayout p){ show(a,p,"","",0,0,true,0); }
    private static void show(Activity a,LinearLayout p,String term,String pkg,int period,int kind,boolean grouped,int offset) {
        p.removeAllViews(); Design d=new Design(a);
        LinearLayout filters=d.card(p);
        EditText search=input(a,filters,"Buscar texto, remitente o conversación",term);
        EditText source=input(a,filters,"Identificador de aplicación",pkg);
        int[] days={0,1,7,30};
        String[] kinds={"",History.POST,History.MESSAGE,History.UPDATE,History.REMOVE,History.GROUP};
        Spinner date=d.spinner(new String[]{"Todas las fechas","Últimas 24 horas","Últimos 7 días","Últimos 30 días"},period);
        Spinner types=d.spinner(new String[]{"Todos los eventos","Notificaciones observadas","Mensajes observados","Actualizaciones","Retiradas","Resúmenes agrupados"},kind);
        d.add(filters,date,4); d.add(filters,types,4);
        Switch grouping=new Switch(a);grouping.setText(a.getString(R.string.group_by_title));grouping.setTextColor(d.ink);
        grouping.setChecked(grouped);grouping.setMinHeight(d.dp(48));d.add(filters,grouping,8);
        button(a,filters,"Aplicar filtros",()->show(a,p,search.getText().toString().trim(),source.getText().toString().trim(),
                date.getSelectedItemPosition(),types.getSelectedItemPosition(),grouping.isChecked(),0));
        if(grouped)d.note(p,"Agrupación por aplicación y título visible; no identifica de forma inequívoca una conversación.");
        LinearLayout list=d.col();p.addView(list);
        reads.execute(()->{
            try {
                JSONArray rows=History.search(a,term,pkg,days[period]==0?0:System.currentTimeMillis()-History.DAY*days[period],kinds[kind],grouped,offset);
                a.runOnUiThread(()->{
                    if(a.isDestroyed() || list.getParent()!=p)return;
                    if(rows.length()==0)d.empty(list,"Sin registros","Comprueba los filtros y el estado de captura en Privacidad.");
                    if(offset>0)button(a,list,"Página anterior",()->show(a,p,term,pkg,period,kind,grouped,offset-40));
                    for(int i=0;i<Math.min(rows.length(),40);i++) {
                        JSONObject r=rows.optJSONObject(i);
                        Runnable back=()->show(a,p,term,pkg,period,kind,grouped,offset);
                        if(grouped) groupCard(a,list,r,()->sequence(a,p,r,back,true,0));
                        else eventCard(a,list,r,()->detail(a,p,r,back));
                    }
                    if(rows.length()>40)button(a,list,"Página siguiente",()->show(a,p,term,pkg,period,kind,grouped,offset+40));
                });
            }catch(Exception e){a.runOnUiThread(()->notice(a,"No se pudo consultar el historial."));}
        });
    }
    private static String topic(JSONObject r){
        String title=r.optString("topic");return title.isEmpty()?r.optString("pkg"):title;
    }
    private static LinearLayout eventHeader(Activity a,LinearLayout card,String title,String desc,int icon,int color,int tint){
        Design d=new Design(a);LinearLayout row=d.row();
        row.addView(d.badge(icon,color,tint),d.dp(44),d.dp(44));
        LinearLayout names=d.col();names.setPadding(d.dp(12),0,d.dp(7),0);
        names.addView(d.text(title,17,d.ink,true));names.addView(d.text(desc,13,color,false));
        row.addView(names,new LinearLayout.LayoutParams(0,-2,1));d.add(card,row,10);return row;
    }
    private static void groupCard(Activity a,LinearLayout p,JSONObject r,Runnable action){
        Design d=new Design(a);LinearLayout card=d.card(p);
        eventHeader(a,card,topic(r),a.getResources().getQuantityString(R.plurals.observation_count,(int)r.optLong("n"),r.optLong("n")),R.drawable.mb_chat,d.accent,d.soft);
        d.note(card,r.optString("pkg")+" · "+History.date(r.optLong("at")));
        card.setBackground(d.ripple(d.surface,18));card.setFocusable(true);card.setOnClickListener(v->action.run());
    }
    private static void eventCard(Activity a,LinearLayout p,JSONObject r,Runnable action){
        Design d=new Design(a);LinearLayout card=d.card(p);
        String kind=r.optString("kind");int icon=R.drawable.mb_chat, color=d.accent,tint=d.soft;
        if(History.REMOVE.equals(kind)){icon=R.drawable.mb_trash;color=d.orange;tint=d.orangeSoft;}
        else if(History.UPDATE.equals(kind)){icon=R.drawable.mb_edit;color=d.blue;tint=d.blueSoft;}
        else if(History.GROUP.equals(kind)){icon=R.drawable.mb_group;color=d.purple;tint=d.purpleSoft;}
        eventHeader(a,card,topic(r),History.label(kind),icon,color,tint);
        String body=r.optString("body");
        if(body.isEmpty() && History.REMOVE.equals(kind))body="Aviso retirado por Android. Consulta la secuencia para ver el contenido previo observado.";
        if(!body.isEmpty()){
            TextView message=d.text(body,15,d.ink,false);
            if(action!=null){message.setMaxLines(4);message.setEllipsize(android.text.TextUtils.TruncateAt.END);}
            else message.setTextIsSelectable(true);
            d.add(card,message,10);
        }
        d.note(card,History.date(r.optLong("at")));
        if(action!=null){card.setBackground(d.ripple(d.surface,18));card.setFocusable(true);card.setOnClickListener(v->action.run());}
    }

    private static void detail(Activity a,LinearLayout p,JSONObject r,Runnable back) {
        p.removeAllViews();button(a,p,"Volver al historial",back);
        eventCard(a,p,r,null);
        text(a,p,"Fuente · "+r.optString("pkg")+"\nIdentificador del aviso · "+r.optString("source")+"\nObservado · "+History.date(r.optLong("at"))+
            (r.optLong("sent")>0?"\nFecha publicada por la fuente · "+History.date(r.optLong("sent")):"")+
            (r.optString("sender").isEmpty()?"":"\nRemitente visible · "+r.optString("sender")),15);
        text(a,p,r.optInt("linked")==1?"Relación con el aviso anterior por la misma clave activa. La identidad del mensaje permanece sin confirmar.":"Observación independiente. Copia local disponible.",15);
        button(a,p,"Ver secuencia del mismo aviso",()->sequence(a,p,r,()->detail(a,p,r,back),false,0));
        if(!r.optString("topic").isEmpty()) button(a,p,"Ver avisos con el mismo título",()->sequence(a,p,r,()->detail(a,p,r,back),true,0));
        button(a,p,"Eliminar este registro",()->confirm(a,"¿Eliminar esta copia local?",()->{History.delete(a,r.optString("id"));back.run();}));
    }
    private static void sequence(Activity a,LinearLayout p,JSONObject r,Runnable back,boolean group,int offset) {
        p.removeAllViews();button(a,p,"Volver",back);
        text(a,p,group?"Misma fuente y título visible":"Secuencia de la notificación",22);
        text(a,p,"Los nombres visibles pueden coincidir. Las fechas indican cuándo MsgBackup observó cada evento.",15);
        LinearLayout list=new LinearLayout(a);list.setOrientation(LinearLayout.VERTICAL);p.addView(list);
        reads.execute(()->{
            try {
                JSONArray rows=History.sequence(a,r.optString("pkg"),r.optString(group?"topic":"stream"),group,offset);
                a.runOnUiThread(()->{
                    if(a.isDestroyed() || list.getParent()!=p) return;
                    if(offset>0)button(a,list,"Página anterior",()->sequence(a,p,r,back,group,offset-40));
                    for(int i=0;i<Math.min(rows.length(),40);i++){
                        JSONObject v=rows.optJSONObject(i);eventCard(a,list,v,null);
                    }
                    if(rows.length()>40)button(a,list,"Página siguiente",()->sequence(a,p,r,back,group,offset+40));
                });
            }catch(Exception e){a.runOnUiThread(()->notice(a,"No se pudo consultar la secuencia."));}
        });
    }
}
