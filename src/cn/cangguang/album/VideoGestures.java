package cn.cangguang.album;

import android.content.Context;
import android.media.AudioManager;
import android.provider.Settings;
import android.view.*;

/** Left/right drags move through the gallery. The timeline owns seeking. */
final class VideoGestures extends GestureDetector.SimpleOnGestureListener implements View.OnTouchListener {
    private static final int NONE=0, BRIGHTNESS=1, VOLUME=2, SLIDE=3;
    private final VideoPlayer video;
    private final Window window;
    private final AudioManager audio;
    private final GestureDetector detector;
    private final int slop;
    private final float original;
    private int mode, direction, maxVolume, baseVolume;
    private float baseBrightness;
    private boolean cancelled;

    VideoGestures(VideoPlayer video,Window window) {
        this.video=video;
        this.window=window;
        original=window.getAttributes().screenBrightness;
        Context context=video.getContext();
        audio=context.getSystemService(AudioManager.class);
        slop=ViewConfiguration.get(context).getScaledTouchSlop();
        detector=new GestureDetector(context,this);
        detector.setIsLongpressEnabled(false);
    }
    @Override public boolean onTouch(View v,MotionEvent event) {
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN) {
            cancelled=false;
            mode=NONE;
            direction=0;
        }
        if(action==MotionEvent.ACTION_POINTER_DOWN || action==MotionEvent.ACTION_CANCEL) cancelled=true;
        detector.onTouchEvent(event);
        if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL) {
            if(mode==SLIDE && direction!=0 && !cancelled) video.switchBy(direction);
            mode=NONE;
        }
        return true;
    }
    @Override public boolean onDown(MotionEvent event) { return true; }
    @Override public boolean onSingleTapConfirmed(MotionEvent event) {
        if(!cancelled) video.performClick();
        return true;
    }
    @Override public boolean onDoubleTap(MotionEvent event) {
        if(!video.interactive()) { video.performClick(); return true; }
        video.toggle();
        return true;
    }
    @Override public boolean onScroll(MotionEvent start,MotionEvent now,float dx,float dy) {
        if(start==null || cancelled || !video.interactive()) return false;
        float x=now.getX()-start.getX(), y=start.getY()-now.getY();
        if(mode==NONE) {
            if(Math.max(Math.abs(x),Math.abs(y))<slop*1.5f) return false;
            if(Math.abs(x)>Math.abs(y)) mode=SLIDE;
            else if(start.getX()<video.getWidth()*.5f) {
                mode=BRIGHTNESS;
                baseBrightness=window.getAttributes().screenBrightness;
                if(baseBrightness<0) baseBrightness=Settings.System.getInt(video.getContext().getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS,128)/255f;
            } else {
                mode=VOLUME;
                baseVolume=audio.getStreamVolume(AudioManager.STREAM_MUSIC);
                maxVolume=Math.max(1,audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            }
        }
        float delta=1.5f*y/Math.max(1,video.getHeight());
        if(mode==BRIGHTNESS) {
            float level=Math.max(.03f,Math.min(1f,baseBrightness+delta));
            brightness(level);
            video.feedback("亮度   "+Math.round(level*100)+"%");
        } else if(mode==VOLUME) {
            int target=Math.max(0,Math.min(maxVolume,baseVolume+Math.round(maxVolume*delta)));
            try {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC,target,0);
                int actual=audio.getStreamVolume(AudioManager.STREAM_MUSIC);
                video.feedback("媒体音量   "+Math.round(100f*actual/maxVolume)+"%");
            } catch(SecurityException e) { video.feedback("请使用手机音量键"); }
        } else if(mode==SLIDE) {
            int next=Math.abs(x)>Math.min(video.getWidth()*.20f,slop*12)?(x<0?1:-1):0;
            if(next!=direction) {
                direction=next;
                video.previewSwitch(next);
            }
        }
        return true;
    }
    private void brightness(float value) {
        WindowManager.LayoutParams attrs=window.getAttributes();
        attrs.screenBrightness=value;
        window.setAttributes(attrs);
    }
    void close() {
        cancelled=true;
        if(window.getAttributes().screenBrightness!=original) brightness(original);
    }
}
