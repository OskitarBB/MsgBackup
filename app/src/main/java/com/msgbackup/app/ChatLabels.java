package com.msgbackup.app;
import android.content.*;
import java.util.*;
/** User-confirmed labels, separate from notification evidence. No message text is stored. */
final class ChatLabels {
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("chat_confirmations",Context.MODE_PRIVATE);}
    static synchronized void set(Context c,String id,String label,boolean enabled){
        if(!History.contains(c,id)||(!"edited".equals(label)&&!"deleted".equals(label)))return;
        SharedPreferences p=prefs(c);Set<String> flags=new HashSet<>(p.getStringSet(id,Collections.emptySet()));
        if(enabled)flags.add(label);else flags.remove(label);
        if(!p.edit().putStringSet(id,flags).commit())throw new IllegalStateException("No se pudo guardar la marca");
        LocalEvents.changed();
    }
    static boolean has(Context c,String id,String label){return prefs(c).getStringSet(id,Collections.emptySet()).contains(label);}
    static void remove(Context c,String id){prefs(c).edit().remove(id).apply();}
    static synchronized void removeAll(Context c,Collection<String> ids){
        SharedPreferences.Editor editor=prefs(c).edit();
        for(String id:ids)editor.remove(id);
        editor.apply();
    }
    static void clear(Context c){prefs(c).edit().clear().apply();}
    static void prune(Context c,Collection<String> id){
        SharedPreferences p=prefs(c);SharedPreferences.Editor e=p.edit();
        for(String k:p.getAll().keySet())if(!id.contains(k))e.remove(k);e.apply();
    }
}
