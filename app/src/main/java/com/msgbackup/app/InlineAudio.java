package com.msgbackup.app;

import android.app.Activity;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.View;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.Locale;

/** One user-initiated local audio player. All media I/O stays off the UI thread. */
final class InlineAudio {
    private final Activity host;
    private final Handler main=new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler work;
    private MediaPlayer player; // worker only
    private boolean prepared; // worker only
    private volatile long epoch;
    private volatile boolean closed;
    private Binding active; // UI only
    private static final class Binding{
        final Media.Item item;final TextView button,time;final SeekBar seek;final Runnable fallback;
        boolean dragging;
        Binding(Media.Item i,TextView b,TextView t,SeekBar s,Runnable f){item=i;button=b;time=t;seek=s;fallback=f;}
    }
    InlineAudio(Activity host){this.host=host;}
    private void ensureWorker(){
        if(work!=null)return;
        thread=new HandlerThread("MsgBackup-audio");thread.start();work=new Handler(thread.getLooper());
    }
    private void reset(Binding b){
        if(b==null)return;
        b.button.setText("▶");b.button.setContentDescription("Reproducir audio");
        b.time.setText("Audio");b.seek.setEnabled(false);b.seek.setProgress(0);
    }
    void bind(View row,Media.Item i,TextView button,TextView time,SeekBar seek,Runnable fallback){
        Binding b=new Binding(i,button,time,seek,fallback);reset(b);
        button.setOnClickListener(v->toggle(b));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){b.dragging=true;}
            public void onStopTrackingTouch(SeekBar s){
                b.dragging=false;int target=s.getProgress();long id=epoch;
                if(b==active&&work!=null)work.post(()->{if(id==epoch&&prepared&&player!=null)try{player.seekTo(target);}catch(RuntimeException ignored){}});
            }
            public void onProgressChanged(SeekBar s,int n,boolean user){}
        });
        row.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View v){}
            public void onViewDetachedFromWindow(View v){if(active==b)stop();}
        });
    }
    private void toggle(Binding b){
        if(closed)return;
        if(b.item.size>64*StoragePolicy.MIB){b.fallback.run();return;}
        ensureWorker();
        if(b==active){
            long id=epoch;work.post(()->{
                if(id!=epoch||!prepared||player==null)return;
                try{if(player.isPlaying())player.pause();else player.start();publish(b,id);}
                catch(RuntimeException ex){fail(b,id);}
            });return;
        }
        reset(active);active=b;long id=++epoch;b.time.setText("Abriendo…");
        work.post(()->{
            release();if(closed||id!=epoch)return;
            try{
                MediaPlayer local=new MediaPlayer();player=local;
                local.setAudioAttributes(new android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build());
                local.setOnPreparedListener(mp->{
                    if(id!=epoch||mp!=player)return;
                    try{prepared=true;mp.start();publish(b,id);tick(b,id);}
                    catch(RuntimeException ex){fail(b,id);}
                });
                local.setOnCompletionListener(mp->{if(id!=epoch||mp!=player)return;try{mp.seekTo(0);publish(b,id);}catch(RuntimeException ex){fail(b,id);}});
                local.setOnErrorListener((mp,what,extra)->{if(id==epoch&&mp==player)fail(b,id);return true;});
                local.setDataSource(host.getApplicationContext(),MediaProvider.uri(host,b.item.hash));
                if(id!=epoch||closed){release();return;}
                local.prepareAsync();
            }catch(Exception ex){fail(b,id);}
        });
    }
    private void tick(Binding b,long id){
        if(closed||id!=epoch||!prepared||player==null)return;
        try{publish(b,id);work.postDelayed(()->tick(b,id),350);}catch(RuntimeException ex){fail(b,id);}
    }
    private void publish(Binding b,long id){
        MediaPlayer mp=player;if(mp==null||!prepared)return;
        int duration=Math.max(0,mp.getDuration()),pos=Math.max(0,mp.getCurrentPosition());boolean playing=mp.isPlaying();
        main.post(()->{if(closed||id!=epoch||active!=b)return;
            b.button.setText(playing?"Ⅱ":"▶");b.button.setContentDescription(playing?"Pausar audio":"Reproducir audio");
            b.seek.setMax(Math.max(1,duration));b.seek.setEnabled(duration>0);
            if(!b.dragging)b.seek.setProgress(pos);
            b.time.setText(clock(pos)+" / "+clock(duration));
        });
    }
    private static String clock(int millis){int sec=millis/1000;return String.format(Locale.ROOT,"%d:%02d",sec/60,sec%60);}
    private void fail(Binding b,long id){
        if(id!=epoch)return;release();
        main.post(()->{if(closed||id!=epoch||active!=b)return;reset(b);active=null;
            b.time.setText("Abrir con reproductor");b.button.setOnClickListener(v->b.fallback.run());});
    }
    private void release(){prepared=false;if(player!=null){try{player.release();}catch(RuntimeException ignored){}player=null;}}
    void stop(){++epoch;reset(active);active=null;if(work!=null){work.removeCallbacksAndMessages(null);work.post(this::release);}}
    void close(){closed=true;stop();if(thread!=null)thread.quitSafely();}
}
