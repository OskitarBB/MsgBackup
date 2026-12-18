package com.msgbackup.app;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
final class LocalEvents {
    interface Listener { void changed(String pkg,String topic); }
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<Listener> listeners=new CopyOnWriteArrayList<>();
    static void add(Listener r){listeners.addIfAbsent(r);}
    static void remove(Listener r){listeners.remove(r);}
    private static final AtomicLong VERSION=new AtomicLong(), INVALIDATION=new AtomicLong();
    static long version(){return VERSION.get();}
    static long invalidation(){return INVALIDATION.get();}
    // Only append-only observations preserve authenticated immutable reads.
    static void appended(String pkg,String topic){VERSION.incrementAndGet();dispatch(pkg,topic);}
    static void changed(){INVALIDATION.incrementAndGet();VERSION.incrementAndGet();dispatch(null,null);}
    private static void dispatch(String pkg,String topic){MAIN.post(()->{for(Listener r:listeners)r.changed(pkg,topic);});}
}
