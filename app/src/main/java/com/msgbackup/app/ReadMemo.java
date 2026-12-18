package com.msgbackup.app;

import android.content.Context;
import android.util.LruCache;

/** Activity-scoped, foreground-only memo of authenticated reads. Never persisted. */
final class ReadMemo {
    private final LruCache<String,String> values=new LruCache<String,String>(262144){
        @Override protected int sizeOf(String k,String v){return 2*(k.length()+v.length())+64;}
    };
    private long epoch,version=-1;
    private boolean active;
    synchronized void start(){active=true;reset();}
    synchronized void stop(){active=false;reset();}
    synchronized void reset(){epoch++;version=LocalEvents.invalidation();values.evictAll();}
    synchronized Session session(){
        if(version!=LocalEvents.invalidation())reset();
        return new Session(epoch,version);
    }
    synchronized int size(){return values.size();}
    final class Session {
        private final long generation,observed;
        private Session(long g,long v){generation=g;observed=v;}
        private boolean valid(){return active&&epoch==generation&&version==observed&&LocalEvents.invalidation()==observed;}
        String reveal(Context c,String value,String domain){
            String key=domain.length()+":"+domain+value;
            synchronized(ReadMemo.this){
                if(valid()){String hit=values.get(key);if(hit!=null)return hit;}
            }
            String plain=Vault.reveal(c,value,domain);
            synchronized(ReadMemo.this){if(valid()&&!Thread.currentThread().isInterrupted())values.put(key,plain);}
            return plain;
        }
    }
}
