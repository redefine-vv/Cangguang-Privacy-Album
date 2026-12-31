package cn.cangguang.album;

import android.content.*;
import android.media.*;
import android.os.*;
import android.view.SurfaceHolder;
import java.io.IOException;

/** One decoder per item, independent of the lifetime of the display surface. */
final class VideoEngine {
    private final VideoPlayer view;
    private final AudioManager audio;
    private final AudioAttributes attributes=new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build();
    private final AudioFocusRequest focus;
    private final BroadcastReceiver unplugged=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent) { view.pause(); }
    };
    private boolean open, hasFocus, wantsPlayback, ready, playing, ended;
    private boolean muted, looping;
    private float rate=1f, applied=1f;
    private Media.Source source;
    private MediaPlayer player;
    private SurfaceHolder display;
    private int duration, saved, pendingSeek=-1;
    private long seekDeadline;

    VideoEngine(VideoPlayer view) {
        this.view=view;
        audio=view.getContext().getSystemService(AudioManager.class);
        focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener(change->{
                    if(open && hasFocus && change<0) view.pause();
                }).build();
    }
    void open() {
        view.getContext().registerReceiver(unplugged,new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                Context.RECEIVER_NOT_EXPORTED);
        open=true;
    }
    void load(Media media,byte[] key,int position) {
        duration=0;
        applied=1f;
        pendingSeek=-1;
        wantsPlayback=true;
        saved=position;
        try {
            MediaPlayer p=player=new MediaPlayer();
            source=new Media.Source(media.file,key);
            p.setAudioAttributes(attributes);
            p.setDataSource(source);
            if(display!=null) p.setDisplay(display);
            p.setOnErrorListener((mp,a,b)->{
                if(mp==player) fail();
                return true;
            });
            p.setOnInfoListener((mp,what,extra)->{
                if(mp==player && what==MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START)view.firstFrame();
                return false;
            });
            p.setOnVideoSizeChangedListener((mp,w,h)->{
                if(mp==player) view.videoSize(w,h);
            });
            p.setOnPreparedListener(mp->{
                if(mp!=player)return;
                try {
                    ready=true;
                    duration=Math.max(0,mp.getDuration());
                    mp.setLooping(looping);
                    mute(muted);
                    view.videoSize(mp.getVideoWidth(),mp.getVideoHeight());
                    if(saved>0 && saved<duration-3000) seek(saved);
                    else saved=0;
                    view.prepared(saved);
                    if(wantsPlayback && display!=null) start();
                } catch(RuntimeException ex) { fail(); }
            });
            p.setOnSeekCompleteListener(mp->{if(player==mp) pendingSeek=-1;});
            p.setOnCompletionListener(mp->{
                if(mp!=player || !ready || looping)return;
                playing=wantsPlayback=false;
                ended=true;
                pendingSeek=-1;
                abandonFocus();
                view.stateChanged();
            });
            p.prepareAsync();
        } catch(Exception e) { fail(); }
    }
    private void fail() {
        release();
        view.failed();
    }
    void display(SurfaceHolder holder) {
        display=holder;
        if(player==null)return;
        try {
            // A rotation can replace the surface while the rest of the activity stays alive.
            if(holder==null && playing) pauseDecoder();
            player.setDisplay(holder);
            if(holder!=null && ready) {
                if(wantsPlayback && !playing) start();
                else if(!wantsPlayback && !ended) seek(position());
            }
        } catch(RuntimeException e) { fail(); }
    }
    boolean ready() { return ready; }
    boolean playing() { return playing; }
    boolean ended() { return ended; }
    boolean looping() { return looping; }
    boolean muted() { return muted; }
    int duration() { return duration; }
    int position() {
        if(!ready) return saved;
        if(ended) return duration;
        if(pendingSeek>=0 && SystemClock.uptimeMillis()<seekDeadline) return pendingSeek;
        try {return Math.max(0,player.getCurrentPosition());}
        catch(IllegalStateException ex) {return 0;}
    }
    private boolean requestFocus() {
        if(!hasFocus) hasFocus=audio.requestAudioFocus(focus)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        return hasFocus;
    }
    private void abandonFocus() {
        if(hasFocus) {
            hasFocus=false;
            audio.abandonAudioFocusRequest(focus);
        }
    }
    void start() {
        wantsPlayback=true;
        if(!ready || playing || display==null) return;
        try {
            if(!muted && !requestFocus()) {
                wantsPlayback=false;
                view.feedback("其他应用正在使用音频，请稍后播放");
                view.stateChanged();
                return;
            }
            if(ended) seek(0);
            player.start();
            playing=true;
            if(rate!=applied) speed(rate);
            view.stateChanged();
        } catch(RuntimeException ex) { fail(); }
    }
    private void pauseDecoder() {
        if(playing) {
            playing=false;
            try {player.pause();} catch(IllegalStateException ignored) {}
        }
        abandonFocus();
    }
    void pause() {
        wantsPlayback=false;
        pauseDecoder();
        view.stateChanged();
    }
    void seek(int target) {
        if(!ready || duration==0) return;
        target=Math.max(0,Math.min(duration-1,target));
        try {
            ended=false;
            pendingSeek=target;
            seekDeadline=SystemClock.uptimeMillis()+1600;
            player.seekTo(target,MediaPlayer.SEEK_CLOSEST);
        } catch(RuntimeException e) {fail();}
    }
    void loop(boolean enable) {
        looping=enable;
        if(ready) player.setLooping(looping);
    }
    void mute(boolean value) {
        if(playing && muted && !value && !requestFocus()) {
            view.feedback("暂时无法打开声音");
            return;
        }
        muted=value;
        if(ready) player.setVolume(value?0:1,value?0:1);
        if(muted) abandonFocus();
    }
    boolean speed(float factor) {
        rate=factor;
        // Setting PlaybackParams on a paused decoder would start playback.
        if(playing) {
            try {
                player.setPlaybackParams(new PlaybackParams().allowDefaults().setPitch(1f).setSpeed(factor));
                applied=factor;
            } catch(RuntimeException ex) {
                rate=1;
                view.rateUnsupported();
                return false;
            }
        }
        return true;
    }
    int release() {
        int ms=position();
        int resume=ready?(ms>=3000 && duration-ms>3000 ? ms : 0):saved;
        ready=ended=playing=wantsPlayback=false;
        if(player!=null) {
            MediaPlayer old=player;
            player=null;
            old.release();
        }
        if(source!=null) {
            try { source.close(); } catch(IOException ignored) {}
            source=null;
        }
        abandonFocus();
        return resume;
    }
    void close() {
        if(open) view.getContext().unregisterReceiver(unplugged);
        open=false;
        display=null;
    }
}
