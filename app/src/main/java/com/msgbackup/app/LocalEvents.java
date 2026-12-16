package com.msgbackup.app;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.CopyOnWriteArrayList;
final class LocalEvents {
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<Runnable> listeners=new CopyOnWriteArrayList<>();
    static void add(Runnable r){listeners.addIfAbsent(r);}
    static void remove(Runnable r){listeners.remove(r);}
    static void changed(){MAIN.post(()->{for(Runnable r:listeners)r.run();});}
}
