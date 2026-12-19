package com.msgbackup.app;
import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
/** Local association with an observation UUID; does not assert identity of a remote message. */
final class ChatLinks {
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("chat_media_links",0);}
    static synchronized void add(Context c,String id,String hash,boolean manual){
        put(c,id,hash,manual?"m:":"a:");
    }
    static synchronized void addFolder(Context c,String id,String hash){put(c,id,hash,"f:");}
    private static void put(Context c,String id,String hash,String prefix){
        if(!valid(id)||!hash.matches("[0-9a-f]{64}"))throw new IllegalArgumentException();
        SharedPreferences p=prefs(c);Set<String> items=new HashSet<>(p.getStringSet(id,Collections.emptySet()));
        items.add(prefix+hash);
        if(!p.edit().putStringSet(id,items).commit())throw new IllegalStateException("No se pudo asociar");
        LocalEvents.changed();
    }
    static synchronized Map<String,Boolean> get(Context c,String id){
        Map<String,Boolean> result=new LinkedHashMap<>();
        if(valid(id))for(String x:new TreeSet<>(prefs(c).getStringSet(id,Collections.emptySet()))){
            if(x.matches("[amf]:[0-9a-f]{64}"))result.merge(x.substring(2),x.startsWith("m:"),(a,b)->a&&b);
        }
        return result;
    }
    static synchronized boolean folder(Context c,String id,String hash){
        if(!valid(id))return false;
        Set<String> set=prefs(c).getStringSet(id,Collections.emptySet());
        return set.contains("f:"+hash)&&!set.contains("a:"+hash);
    }
    static synchronized Set<String> linkedHashes(Context c){
        Set<String> result=new HashSet<>();
        for(Object value:prefs(c).getAll().values())if(value instanceof Set<?>){
            for(Object x:(Set<?>)value)if(x instanceof String&&((String)x).matches("[amf]:[0-9a-f]{64}"))result.add(((String)x).substring(2));
        }
        return result;
    }
    static synchronized void remove(Context c,String id){prefs(c).edit().remove(id).apply();}
    static synchronized void removeAll(Context c,Collection<String> ids){
        SharedPreferences.Editor editor=prefs(c).edit();
        for(String id:ids)editor.remove(id);
        editor.apply();
    }
    static synchronized void clear(Context c){prefs(c).edit().clear().apply();}
    static synchronized void prune(Context c,Collection<String> live){
        SharedPreferences p=prefs(c);SharedPreferences.Editor e=p.edit();
        for(String k:p.getAll().keySet())if(!live.contains(k))e.remove(k);
        e.apply();
    }
    private static boolean valid(String id){try{return UUID.fromString(id).toString().equals(id);}catch(Exception e){return false;}}
}
