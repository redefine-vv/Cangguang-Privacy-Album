package cn.cangguang.album;

import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.text.*;
import android.view.*;
import android.view.accessibility.AccessibilityManager;
import android.widget.*;
import java.util.*;

import static cn.cangguang.album.PlayerIcon.*;
import static cn.cangguang.album.MainActivity.F;
import static cn.cangguang.album.MainActivity.W;
import static cn.cangguang.album.MainActivity.ACCENT;

/** Immersive, secure gallery viewer. The activity keeps it mounted through rotations. */
final class VideoPlayer extends FrameLayout {
    private final MainActivity host;
    private final Window window;
    private final int oldOrientation, oldCutout, oldBehavior, oldStream;
    private final byte[] key;
    private final List<Media> playlist=new ArrayList<>();
    private final Map<String,Integer> positions;
    private final VideoEngine engine;
    private final VideoGestures gestures;
    private final SurfaceView picture;
    private final ImageView cover;
    private final Runnable reveal=this::revealFrame;
    private final Runnable waiting=this::showSpinner;
    private Runnable transition;
    private boolean awaitingFrame;
    private final FrameLayout controls, touchGuard;
    private final LinearLayout top, bottom;
    private final PlayerIcon rotate, sound, fit;
    private final TextView title, index, elapsed, total, orientation, speed, message, restart, error;
    private final SeekBar timeline;
    private final ProgressBar spinner;
    private final AccessibilityManager accessibility;
    private FrameLayout sheet;
    private Media item;
    private boolean closed, wide, fill, locked, dragging, failed;
    private float rate=1;
    private int videoWidth, videoHeight, current, viewportWidth, viewportHeight;
    private Insets safe=Insets.NONE;
    private final Runnable hideControls=()->visible(false);
    private final Runnable dismissMessage=()->clearMessage();
    private final Runnable tick=new Runnable(){
        public void run() {
            if(closed || dragging || !engine.playing() || controls.getVisibility()!=VISIBLE) return;
            progress(engine.position());
            postDelayed(this,250);
        }
    };

    VideoPlayer(MainActivity host,Media first,List<Media> shown,byte[] key,Map<String,Integer> positions) {
        super(host);
        this.host=host;
        this.key=key;
        this.positions=positions;
        playlist.addAll(shown);
        current=playlist.indexOf(first);
        item=first;
        window=host.getWindow();
        oldOrientation=host.getRequestedOrientation();
        oldCutout=window.getAttributes().layoutInDisplayCutoutMode;
        oldBehavior=window.getInsetsController().getSystemBarsBehavior();
        oldStream=host.getVolumeControlStream();
        accessibility=host.getSystemService(AccessibilityManager.class);
        engine=new VideoEngine(this);
        setBackgroundColor(Color.BLACK);
        picture=new SurfaceView(host);
        picture.setSecure(true);
        picture.getHolder().addCallback(new SurfaceHolder.Callback(){
            public void surfaceCreated(SurfaceHolder holder) { if(!closed) engine.display(holder); }
            public void surfaceChanged(SurfaceHolder holder,int format,int width,int height) {}
            public void surfaceDestroyed(SurfaceHolder holder) { if(!closed) engine.display(null); }
        });
        addView(picture,new LayoutParams(F,F,Gravity.CENTER));
        cover=new ImageView(host);
        cover.setBackgroundColor(Color.BLACK);
        addView(cover,new LayoutParams(F,F));
        controls=new FrameLayout(host);
        gestures=new VideoGestures(this,window);
        setOnTouchListener(gestures);
        setOnClickListener(v->{
            if(closed) return;
            if(locked) revealUnlock();
            else visible(failed || controls.getVisibility()!=VISIBLE);
        });
        spinner=new ProgressBar(host);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        addView(spinner,new LayoutParams(d(38),d(38),Gravity.CENTER));

        addView(controls,new LayoutParams(F,F));
        top=host.box(true);
        top.setBackground(gradient(true));
        controls.addView(top,new LayoutParams(F,W,Gravity.TOP));
        icon(top,BACK,"返回相册",host::album);
        LinearLayout heading=host.add(top,host.box(false),0,W,0,1);
        heading.setPadding(d(6),0,d(6),0);
        title=host.add(heading,label("",16),F,W,0,0);
        title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        index=host.add(heading,label("",11),F,W,0,0);
        index.setTextColor(0xffbbbbbe);
        icon(top,LOCK,"锁定播放控件",this::lockControls);
        icon(top,MORE,"更多",this::options);

        bottom=host.box(false);
        bottom.setBackground(gradient(false));
        controls.addView(bottom,new LayoutParams(F,W,Gravity.BOTTOM));
        LinearLayout time=host.add(bottom,host.box(true),F,d(48),0,0);
        elapsed=host.add(time,label("0:00",12),W,W,0,0);
        elapsed.setPadding(d(10),0,0,0);
        timeline=host.add(time,new SeekBar(host),0,d(44),0,1);
        timeline.setContentDescription("拖动调整进度");
        timeline.setProgressTintList(ColorStateList.valueOf(ACCENT));
        timeline.setProgressBackgroundTintList(ColorStateList.valueOf(0x66ffffff));
        timeline.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        total=host.add(time,label("0:00",12),W,W,0,0);
        total.setPadding(0,0,d(10),0);
        LinearLayout tools=host.add(bottom,host.box(true),F,d(48),0,0);
        sound=icon(tools,SOUND,"静音",()->mute(!engine.muted()));
        speed=host.add(tools,label("倍速",15),d(66),F,0,0);
        speed.setGravity(Gravity.CENTER);
        speed.setContentDescription("播放速度");
        speed.setOnClickListener(v->speeds());
        host.add(tools,new View(host),0,1,0,1);
        fit=icon(tools,FILL,"填满屏幕",this::toggleFit);
        LinearLayout turn=host.add(tools,host.box(true),W,d(44),0,0);
        turn.setBackground(host.panel(0x32ffffff,24));
        turn.setPadding(d(12),0,d(14),0);
        turn.setOnClickListener(v->rotateScreen());
        rotate=host.add(turn,new PlayerIcon(host,LANDSCAPE,""),d(23),d(24),0,0);
        rotate.setClickable(false);
        rotate.setFocusable(false);
        rotate.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        space(turn,6);
        orientation=host.add(turn,label("横屏",14),W,W,0,0);
        turn.setContentDescription("切换横屏");
        touchGuard=new FrameLayout(host);
        addView(touchGuard,new LayoutParams(F,F));
        LinearLayout unlock=host.box(true);
        unlock.setBackground(host.panel(0xbd242426,26));
        unlock.setPadding(0,0,d(16),0);
        touchGuard.addView(unlock,new LayoutParams(W,d(50),Gravity.CENTER));
        PlayerIcon symbol=icon(unlock,UNLOCK,"解锁控件",this::unlockControls);
        symbol.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        unlock.setOnClickListener(v->unlockControls());
        host.add(unlock,label("解锁控件",14),W,W,0,0);
        touchGuard.setVisibility(GONE);

        error=label("视频暂时无法播放  ·  点此重试",15);
        error.setBackground(host.panel(0xd9263540,24));
        error.setPadding(d(16),d(12),d(16),d(12));
        error.setVisibility(GONE);
        error.setOnClickListener(v->load());
        addView(error,new LayoutParams(W,W,Gravity.CENTER));
        message=label("",14);
        restart=label("",13);
        for(TextView box:new TextView[]{message,restart}) {
            box.setBackground(host.panel(0xe5242426,24));
            box.setPadding(d(18),d(10),d(18),d(10));
            box.setVisibility(GONE);
            addView(box,new LayoutParams(W,W,Gravity.TOP|Gravity.CENTER_HORIZONTAL));
        }
        restart.setTextColor(ACCENT);
        restart.setOnClickListener(v->{seek(0);clearMessage();});
        timeline.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar bar) {
                dragging=true;
                removeCallbacks(hideControls);
                removeCallbacks(tick);
                clearMessage();
            }
            public void onProgressChanged(SeekBar bar,int value,boolean user) {
                if(user && dragging) {
                    elapsed.setText(clock(value));
                } else if(user) seek(value);
            }
            public void onStopTrackingTouch(SeekBar bar) {
                dragging=false;
                seek(bar.getProgress());
            }
        });
    }

    private int d(int n) { return host.dp(n); }
    private TextView label(String text,int size) {
        TextView v=host.text(text,size,Color.WHITE,false);
        v.setSingleLine(true);
        v.setHorizontallyScrolling(false);
        v.setIncludeFontPadding(false);
        v.setShadowLayer(3,0,1,0x99000000);
        v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        return v;
    }
    private GradientDrawable gradient(boolean down) {
        return new GradientDrawable(down?GradientDrawable.Orientation.TOP_BOTTOM:GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xd9000000,0x7f000000,0x00000000});
    }
    private void space(LinearLayout row,int size) {host.add(row,new View(host),d(size),1,0,0);}
    private PlayerIcon icon(LinearLayout row,int type,String desc,Runnable click) {
        PlayerIcon v=host.add(row,new PlayerIcon(host,type,desc),d(48),d(48),0,0);
        v.setOnClickListener(b->{if(!closed){scheduleHide();click.run();}});
        return v;
    }
    static String clock(int ms) {
        int s=Math.max(0,ms)/1000;
        return s>=3600?String.format(Locale.ROOT,"%d:%02d:%02d",s/3600,s/60%60,s%60)
                :String.format(Locale.ROOT,"%d:%02d",s/60,s%60);
    }

    void open() {
        host.setVolumeControlStream(AudioManager.STREAM_MUSIC);
        cutoutMode(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS);
        immersive();
        engine.open();
        mute(host.viewerMuted);
        load();
    }
    private void cutoutMode(int mode) {
        WindowManager.LayoutParams a=window.getAttributes();
        if(a.layoutInDisplayCutoutMode!=mode) {
            a.layoutInDisplayCutoutMode=mode;
            window.setAttributes(a);
        }
    }
    private void immersive() {
        WindowInsetsController c=window.getInsetsController();
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        c.hide(WindowInsets.Type.systemBars());
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if(focused && !closed && window!=null) immersive();
    }
    void applyInsets(WindowInsets insets) {
        Insets next=insets.getInsets(WindowInsets.Type.displayCutout()|WindowInsets.Type.mandatorySystemGestures());
        if(!safe.equals(next)) {
            safe=next;
            padControls();
            requestLayout();
        }
    }
    private void padControls() {
        int side=d(wide?18:10);
        int left=side+safe.left, right=side+safe.right;
        top.setPadding(left,safe.top+d(6),right,d(32));
        bottom.setPadding(left,d(35),right,safe.bottom+d(10));
        int offset=safe.top+Math.max(d(56),(viewportHeight-safe.top-safe.bottom)*23/100);
        for(View v:new View[]{restart,message}) {
            LayoutParams lp=(LayoutParams)v.getLayoutParams();
            if(lp.topMargin!=offset) {lp.topMargin=offset;v.setLayoutParams(lp);}
        }
        if(sheet!=null) {
            sheet.setPadding(safe.left+d(12),safe.top+d(8),safe.right+d(12),safe.bottom+d(12));
            View card=sheet.getChildAt(0);
            LayoutParams params=(LayoutParams)card.getLayoutParams();
            int width=Math.max(1,Math.min(d(410),viewportWidth-safe.left-safe.right-d(24)));
            if(params.width!=width) {params.width=width;card.setLayoutParams(params);}
        }
    }
    private void resizeControls(int w,int h) {
        viewportWidth=w;
        viewportHeight=h;
        wide=w>h;
        rotate.setIcon(wide?PORTRAIT:LANDSCAPE,"");
        orientation.setText(wide?"竖屏":"横屏");
        ((View)orientation.getParent()).setContentDescription(wide?"切换竖屏":"切换横屏");
        padControls();
        if(controls.getVisibility()==VISIBLE) scheduleHide();
    }
    @Override protected void onMeasure(int widthSpec,int heightSpec) {
        int w=MeasureSpec.getSize(widthSpec),h=MeasureSpec.getSize(heightSpec);
        if(w!=viewportWidth || h!=viewportHeight) resizeControls(w,h);
        LayoutParams lp=(LayoutParams)picture.getLayoutParams();
        if(videoWidth>0 && videoHeight>0 && w>0 && h>0) {
            float x=(float)w/videoWidth, y=(float)h/videoHeight;
            float scale=fill?Math.max(x,y):Math.min(x,y);
            lp.width=Math.max(1,Math.round(videoWidth*scale));
            lp.height=Math.max(1,Math.round(videoHeight*scale));
        } else {lp.width=F;lp.height=F;}
        super.onMeasure(widthSpec,heightSpec);
    }
    void videoSize(int w,int h) {
        if(w>0 && h>0 && (w!=videoWidth || h!=videoHeight)) {
            videoWidth=w;
            videoHeight=h;
            requestLayout();
        }
    }
    private void rotateScreen() {
        if(host.isInMultiWindowMode()) {feedback("请先退出系统分屏");return;}
        host.setRequestedOrientation(wide?ActivityInfo.SCREEN_ORIENTATION_PORTRAIT:
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        visible(true);
    }
    boolean back() {
        if(sheet!=null) { dismissSheet();return true; }
        if(locked) { unlockControls();return true; }
        if(host.getRequestedOrientation()==ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
            host.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            visible(true);
            return true;
        }
        return false;
    }
    private void toggleFit() {
        fill=!fill;
        fit.setIcon(fill?FIT:FILL,fill?"显示完整画面":"填满屏幕");
        feedback(fill?"已填满屏幕，边缘会裁切":"已显示完整画面");
        requestLayout();
    }

    private void showSpinner() { spinner.setVisibility(VISIBLE); }
    private void cancelCover() {
        removeCallbacks(waiting);
        removeCallbacks(reveal);
        cover.animate().cancel();
        spinner.setVisibility(GONE);
    }
    void coverReady(Media target,Bitmap bitmap) {
        if(!closed && target==item && transition==null && awaitingFrame) {
            cover.setImageBitmap(bitmap);
            cover.setVisibility(VISIBLE);
        }
    }
    private void coverWith(Media target) {
        cancelCover();
        awaitingFrame=true;
        cover.setAlpha(1f);
        cover.setScaleType(fill?ImageView.ScaleType.CENTER_CROP:ImageView.ScaleType.FIT_CENTER);
        Bitmap bitmap=host.videoCover(target);
        cover.setImageBitmap(bitmap);
        cover.setVisibility(bitmap==null?GONE:VISIBLE);
    }
    void firstFrame() {
        if(closed || failed || transition!=null)return;
        removeCallbacks(reveal);
        postOnAnimation(reveal);
    }
    private void revealFrame() {
        if(closed || failed)return;
        awaitingFrame=false;
        // Do not blend unrelated frames together when the decoder starts.
        cover.setVisibility(GONE);
        cover.setImageDrawable(null);
    }
    private void load() {
        failed=false;
        dragging=false;
        title.setText(item.name);
        index.setText((current+1)+" / "+playlist.size());
        index.setVisibility(playlist.size()>1?VISIBLE:GONE);
        timeline.setEnabled(false);
        timeline.setMax(1);
        progress(0);
        total.setText("0:00");
        clearMessage();
        coverWith(item);
        postDelayed(waiting,350);
        error.setVisibility(GONE);
        for(int i=Math.max(0,current-1);i<=Math.min(current+1,playlist.size()-1);i++)
            host.warmCover(playlist.get(i),this);
        visible(true);
        engine.load(item,key,positions.getOrDefault(item.id(),0));
    }
    void prepared(int resume) {
        removeCallbacks(waiting);
        // Some vendors omit MEDIA_INFO_VIDEO_RENDERING_START.
        postDelayed(reveal,1500);
        spinner.setVisibility(GONE);
        timeline.setMax(Math.max(1,engine.duration()));
        timeline.setEnabled(engine.duration()>0);
        total.setText(clock(engine.duration()));
        stateChanged();
        if(resume>0) {
            restart.setText("已续播至 "+clock(resume)+"    从头播放");
            restart.setVisibility(VISIBLE);
            postDelayed(dismissMessage,3000);
        }
    }
    private void progress(int ms) {
        timeline.setProgress(ms);
        String now=clock(ms);
        if(!TextUtils.equals(elapsed.getText(),now)) elapsed.setText(now);
    }
    void stateChanged() {
        if(closed) return;
        setKeepScreenOn(engine.playing());
        if(locked && !engine.playing()) unlockControls();
        if(!dragging) {
            progress(engine.position());
            visible(true);
        }
    }
    void failed() {
        failed=true;
        awaitingFrame=false;
        cancelCover();
        cover.setVisibility(GONE);
        setKeepScreenOn(false);
        spinner.setVisibility(GONE);
        error.setVisibility(VISIBLE);
        locked=false;
        touchGuard.setVisibility(GONE);
        timeline.setEnabled(false);
        dragging=false;
        visible(true);
    }
    void pause() {
        if(closed) return;
        if(transition!=null) {
            removeCallbacks(transition);
            transition=null;
            awaitingFrame=false;
            cover.setVisibility(GONE);
        }
        dragging=false;
        engine.pause();
    }
    void toggle() {
        if(!interactive() || !engine.ready()) return;
        if(engine.playing()) pause();
        else engine.start();
    }
    private void seek(int ms) {
        if(!engine.ready()) return;
        engine.seek(ms);
        stateChanged();
    }
    void mute(boolean enabled) {
        engine.mute(enabled);
        host.viewerMuted=engine.muted();
        sound.setIcon(engine.muted()?MUTED:SOUND,engine.muted()?"取消静音":"静音");
    }
    void rateUnsupported() {
        rate=1;
        speed.setText("倍速");
        feedback("此视频暂不支持该倍速");
    }

    boolean interactive() { return !closed && !locked && sheet==null && !dragging; }
    private void visible(boolean show) {
        removeCallbacks(hideControls);
        removeCallbacks(tick);
        if(closed || locked || sheet!=null) return;
        controls.setVisibility(show?VISIBLE:INVISIBLE);
        if(show) {
            tick.run();
            scheduleHide();
        } else clearMessage();
    }
    private void scheduleHide() {
        removeCallbacks(hideControls);
        if(engine.playing() && !dragging && !accessibility.isTouchExplorationEnabled())
            postDelayed(hideControls,3500);
    }
    private void clearMessage() {
        removeCallbacks(dismissMessage);
        message.setVisibility(GONE);
        restart.setVisibility(GONE);
    }
    void feedback(String text) {
        if(closed) return;
        clearMessage();
        message.setText(text);
        message.setVisibility(VISIBLE);
        postDelayed(dismissMessage,1050);
    }
    private final Runnable hideUnlock=()->hideGuard();
    private void hideGuard() {touchGuard.setVisibility(GONE);}
    private void revealUnlock() {
        touchGuard.setVisibility(VISIBLE);
        removeCallbacks(hideUnlock);
        if(engine.playing() && !accessibility.isTouchExplorationEnabled()) postDelayed(hideUnlock,2600);
    }
    private void lockControls() {
        if(!engine.ready())return;
        visible(false);
        locked=true;
        revealUnlock();
    }
    private void unlockControls() {
        locked=false;
        removeCallbacks(hideUnlock);
        hideGuard();
        visible(true);
    }
    void previewSwitch(int step) {
        if(step==0) clearMessage();
        else if(current+step<0) feedback("已是第一项");
        else if(current+step>=playlist.size()) feedback("已是最后一项");
        else clearMessage();
    }
    void switchBy(int step) {
        if(transition!=null || !interactive() || step==0 || current+step<0 || current+step>=playlist.size())return;
        Media next=playlist.get(current+step);
        if(!next.video()) {
            host.view(next,playlist,.25f*step);
            return;
        }
        clearMessage();
        coverWith(next);
        // Let the window draw the cover before the old decoder detaches.
        transition=()->{
            if(closed)return;
            transition=null;
            saveAndRelease();
            current+=step;
            item=next;
            load();
        };
        postOnAnimation(()->{ if(transition!=null)post(transition); });
    }
    private void saveAndRelease() {
        setKeepScreenOn(false);
        int position=engine.release();
        if(position>0) positions.put(item.id(),position);
        else positions.remove(item.id());
    }
    void close() {
        if(closed)return;
        closed=true;
        cancelCover();
        if(transition!=null)removeCallbacks(transition);
        transition=null;
        removeCallbacks(hideControls);
        removeCallbacks(tick);
        removeCallbacks(hideUnlock);
        removeCallbacks(dismissMessage);
        gestures.close();
        saveAndRelease();
        engine.close();
        host.setVolumeControlStream(oldStream);
        window.getInsetsController().setSystemBarsBehavior(oldBehavior);
        window.getInsetsController().show(WindowInsets.Type.systemBars());
        cutoutMode(oldCutout);
        if(host.getRequestedOrientation()!=oldOrientation) host.setRequestedOrientation(oldOrientation);
    }

    private LinearLayout panel(String heading) {
        visible(false);
        sheet=new FrameLayout(host);
        sheet.setBackgroundColor(0x70000000);
        sheet.setOnClickListener(v->dismissSheet());
        ScrollView scroller=new ScrollView(host);
        scroller.setBackground(host.panel(0xf0242426,22));
        scroller.setClipToOutline(true);
        LinearLayout content=host.box(false);
        content.setPadding(d(12),d(14),d(12),d(12));
        scroller.addView(content,new LayoutParams(F,W));
        sheet.addView(scroller,new LayoutParams(F,W,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL));
        addView(sheet,new LayoutParams(F,F));
        padControls();
        TextView header=host.add(content,label(heading,14),F,d(34),0,0);
        header.setPadding(d(14),0,0,0);
        header.setTextColor(ACCENT);
        return content;
    }
    private void dismissSheet() {
        if(sheet!=null) {
            removeView(sheet);
            sheet=null;
            visible(true);
        }
    }
    private void option(LinearLayout menu,String text,int color,Runnable action) {
        TextView button=host.add(menu,label(text,16),F,d(48),0,0);
        button.setTextColor(color);
        button.setPadding(d(14),0,d(14),0);
        button.setOnClickListener(v->{
            dismissSheet();
            if(!closed) action.run();
        });
    }
    private void speeds() {
        LinearLayout list=panel("播放速度");
        LinearLayout row=host.add(list,host.box(true),F,d(52),6,0);
        for(float r:new float[]{.5f,1,1.25f,1.5f,2}) {
            String s=(r==(int)r?Integer.toString((int)r):Float.toString(r))+"×";
            TextView button=host.add(row,label(s,15),0,d(46),0,1);
            button.setGravity(Gravity.CENTER);
            button.setShadowLayer(0,0,0,0);
            if(rate==r) {button.setBackground(host.panel(ACCENT,14));button.setTextColor(MainActivity.BG);}
            button.setOnClickListener(v->{
                dismissSheet();
                if(!closed && engine.speed(r)) {
                    rate=r;
                    speed.setText(r==1?"倍速":s);
                    feedback("播放速度   "+s);
                }
            });
        }
    }
    private void options() {
        LinearLayout menu=panel("播放选项");
        option(menu,engine.looping()?"关闭单个循环":"开启单个循环",Color.WHITE,()->{
            engine.loop(!engine.looping());
            feedback(engine.looping()?"已开启单个循环":"已关闭单个循环");
        });
        option(menu,"手势说明",Color.WHITE,this::help);
        option(menu,"导回手机相册",Color.WHITE,()->{pause();host.confirmExport(item);});
        option(menu,"删除视频",MainActivity.DANGER,()->{pause();host.confirmDelete(item);});
    }
    private void help() {
        LinearLayout list=panel("播放手势");
        TextView body=host.label(list,"单击画面显示或隐藏控件\n双击画面暂停或继续\n左右滑动切换照片或视频\n左侧上下滑调亮度，右侧上下滑调媒体音量\n拖动进度条，松开跳转",14,Color.WHITE,4);
        body.setPadding(d(14),0,d(14),d(10));
        body.setLineSpacing(d(7),1);
        host.add(list,host.action("知道了",true,this::dismissSheet),F,d(48),4,0);
    }
}
