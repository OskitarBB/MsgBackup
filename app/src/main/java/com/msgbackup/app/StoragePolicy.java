package com.msgbackup.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import java.io.*;

/** Limits apply to new copies, never to access or deletion of existing copies. */
final class StoragePolicy {
    static final long MIB=1L<<20, GIB=1L<<30;
    // Keep frame counters bounded, including the authenticated terminator.
    static final long FORMAT_MAX=1L<<40;
    static final long DEFAULT_RESERVE=512*MIB;
    static final class Limited extends IOException {
        Limited(String reason){super(reason);}
    }
    private final Context context;
    StoragePolicy(Context c){context=c.getApplicationContext();}
    private SharedPreferences prefs(){return context.getSharedPreferences("storage_policy",Context.MODE_PRIVATE);}
    long fileLimit(){return prefs().getLong("file",0);}
    long quota(){return prefs().getLong("quota",0);}
    long reserve(){return prefs().getLong("reserve",DEFAULT_RESERVE);}
    static boolean fits(long limit,long used,long next){
        return used>=0&&next>=0&&(limit==0||used<=limit&&next<=limit-used);
    }
    static boolean spaceFits(long free,long reserve,long next){
        return free>=0&&reserve>=0&&next>=0&&free>=reserve&&next<=free-reserve;
    }
    static long encryptedBytes(long bytes){
        if(bytes<0||bytes>FORMAT_MAX)throw new IllegalArgumentException("Tamaño inválido");
        return 64+bytes+20*((bytes+65535)/65536+1);
    }
    void checkFile(long size)throws Limited{
        if(size<0||size>FORMAT_MAX||!fits(fileLimit(),0,size))throw new Limited("Límite por archivo alcanzado");
    }
    void checkQuota(long used,long size)throws Limited{
        if(!fits(quota(),used,size))throw new Limited("Límite de biblioteca alcanzado");
    }
    void requireSpace(File dir,long next)throws Limited{
        if(!spaceFits(dir.getUsableSpace(),reserve(),next))throw new Limited("Reserva de espacio libre alcanzada");
    }
    OutputStream guarded(OutputStream target,File dir){
        return new FilterOutputStream(target){
            @Override public void write(int b)throws IOException{requireSpace(dir,1);out.write(b);}
            @Override public void write(byte[] b,int off,int len)throws IOException{requireSpace(dir,len);out.write(b,off,len);}
        };
    }
    private String label(long bytes){return bytes==0?"Sin límite fijo":bytes%GIB==0?(bytes/GIB)+" GiB":(bytes/MIB)+" MiB";}
    String summary(){return "Por archivo: "+label(fileLimit())+" · Biblioteca: "+label(quota())+"\nReserva libre: "+label(reserve());}
    void show(Activity a,Runnable refresh){
        String[] names={"Tamaño máximo por archivo","Cuota total de biblioteca","Espacio libre protegido"};
        new AlertDialog.Builder(a).setTitle("Almacenamiento")
            .setItems(names,(d,i)->{
                long[] values=i==0?new long[]{0,256*MIB,512*MIB,GIB,2*GIB}:
                    i==1?new long[]{0,GIB,5*GIB,10*GIB,20*GIB}:new long[]{256*MIB,512*MIB,GIB,2*GIB};
                String key=i==0?"file":i==1?"quota":"reserve";
                long current=i==0?fileLimit():i==1?quota():reserve();
                String[] labels=new String[values.length];int selected=-1;
                for(int j=0;j<values.length;j++){labels[j]=label(values[j]);if(values[j]==current)selected=j;}
                new AlertDialog.Builder(a).setTitle(names[i]).setSingleChoiceItems(labels,selected,(choice,j)->{
                    prefs().edit().putLong(key,values[j]).apply();choice.dismiss();refresh.run();
                }).setNegativeButton("Cancelar",null).show();
            }).setPositiveButton("Cerrar",null).show();
    }
}
