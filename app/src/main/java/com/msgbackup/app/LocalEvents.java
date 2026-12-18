package com.msgbackup.app;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.CopyOnWriteArrayList;
final class LocalEvents {
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<Runnable> listeners=new CopyOnWriteArrayList<>();
    static void add(Runnable r){listeners.addIfAbsent(r);}
    static void remove(Runnable r){listeners.remove(r);}
    private static final java.util.concurrent.atomic.AtomicLong VERSION=new java.util.concurrent.atomic.AtomicLong();
    static long version(){return VERSION.get();}
    static void changed(){VERSION.incrementAndGet();MAIN.post(()->{for(Runnable r:listeners)r.run();});}
}
