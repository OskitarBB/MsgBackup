package com.msgbackup.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;

/** Optional local counters. Never stores names, notification text, URIs or identifiers. */
final class CaptureDiagnostics {
    static final String[] KEYS={"connected","disconnected","received","queued","processed","guards","private","excluded","unsupported","empty","duplicate","saved","removed","summary","error","storage","mediaSaved","mediaError","homeHit","chatHit","individual","summaryReceived","messageArray","mediaUri","mediaPreview","mediaOff","mediaDenied","autoScan","autoSaved","autoLinked","autoPending","autoError","autoLimit","autoEvent","autoRootMissing","autoImage","autoVideo","autoAudio","autoDocument","autoSticker","catalogError","autoDuration"};
    private static final String[] LABELS={"Conexiones","Desconexiones","Avisos recibidos de fuentes autorizadas","Avisos encolados","Avisos procesados","Descartados por estado de captura","Descartados por privacidad","Descartados por exclusiones","Formato no admitido","Sin contenido visible","Duplicados","Mensajes o avisos guardados","Retiradas registradas","Resúmenes registrados","Errores de procesamiento","Errores de almacenamiento","Adjuntos asociados","Errores al leer adjuntos","Chats mostrados desde memoria","Conversaciones mostradas desde memoria","Avisos individuales recibidos","Avisos de resumen recibidos","Avisos individuales con lista de mensajes","URI de adjuntos publicada","Vistas previas publicadas","Adjuntos o vistas previas con guardado desactivado","URI de adjuntos no admitida o sin acceso","Revisiones de carpeta completadas","Archivos procesados automáticamente","Coincidencias automáticas asociadas","Archivos en revisión de asociación","Errores del motor de carpeta","Límites de espacio o catálogo alcanzados","Eventos de archivos detectados","Carpetas compartidas no disponibles","Imágenes guardadas","Videos guardados","Audios guardados","Documentos y otros guardados","Archivos WebP guardados (incl. stickers)","Errores al leer biblioteca","Coincidencias por duración asociadas"};
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("capture_diagnostics",Context.MODE_PRIVATE);}
    static synchronized void add(Context c,String key){
        SharedPreferences p=prefs(c);
        if(!p.getBoolean("enabled",false))return;
        boolean known=false;for(String item:KEYS)if(item.equals(key)){known=true;break;}
        if(!known)return;
        long n=p.getLong(key,0);
        if(n<Long.MAX_VALUE)p.edit().putLong(key,n+1).apply();
    }
    static synchronized void duration(Context c,String key,long ms){
        if(!"home_ms".equals(key)&&!"chat_ms".equals(key)&&!"delete_ms".equals(key)&&!"home_ui_ms".equals(key)&&!"chat_ui_ms".equals(key))return;
        SharedPreferences p=prefs(c);
        if(p.getBoolean("enabled",false))p.edit().putLong(key,Math.max(0,ms)).apply();
    }
    static synchronized void enable(Context c,boolean on){prefs(c).edit().putBoolean("enabled",on).apply();}
    static synchronized void reset(Context c){boolean on=prefs(c).getBoolean("enabled",false);prefs(c).edit().clear().putBoolean("enabled",on).apply();}
    static synchronized long count(Context c,String key){return prefs(c).getLong(key,0);}
    private static synchronized String report(Context c){
        SharedPreferences p=prefs(c);
        StringBuilder s=new StringBuilder("Estado: ").append(History.status(c)).append("\nDiagnóstico: ").append(p.getBoolean("enabled",false)?"activado":"desactivado").append("\n\n");
        for(int i=0;i<KEYS.length;i++)s.append(LABELS[i]).append(": ").append(p.getLong(KEYS[i],0)).append('\n');
        for(String key:new String[]{"home_ms","chat_ms","delete_ms","home_ui_ms","chat_ui_ms"}){
            String label=key.equals("home_ms")?"Última carga de chats":key.equals("chat_ms")?"Última carga de conversación":key.equals("delete_ms")?"Última eliminación local":key.equals("home_ui_ms")?"Chats hasta dibujado (aprox.)":"Conversación hasta dibujado (aprox.)";
            s.append(label).append(": ").append(p.contains(key)?p.getLong(key,0)+" ms":"sin medición").append('\n');
        }
        s.append("\nLos contadores describen avisos y registros, no mensajes únicos. No incluyen contenido privado.");
        return s.toString();
    }
    static void show(Activity a){
        boolean on=prefs(a).getBoolean("enabled",false);
        new AlertDialog.Builder(a).setTitle("Diagnóstico de captura")
            .setMessage(report(a))
            .setPositiveButton("Actualizar",(d,w)->show(a))
            .setNeutralButton(on?"Desactivar y borrar":"Activar diagnóstico",(d,w)->{
                if(on){enable(a,false);reset(a);}else{reset(a);enable(a,true);}
                show(a);
            }).setNegativeButton("Cerrar",null).show();
    }
}
