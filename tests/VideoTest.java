package cn.cangguang.album;

import android.content.pm.ActivityInfo;
import android.graphics.*;
import android.media.MediaPlayer;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowMediaPlayer;
import org.junit.*;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import java.lang.reflect.Field;
import java.util.*;
import java.io.*;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={30,35},qualifiers="w360dp-h800dp-xhdpi",manifest=Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class VideoTest {
    private MainActivity a;
    private VideoPlayer v;
    private VideoEngine e;
    private int decoders;
    private MediaPlayer player;

    static Field field(Object o,String name) throws Exception {
        Field f=o.getClass().getDeclaredField(name); f.setAccessible(true);return f;
    }
    private void idle(int ms) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(ms,TimeUnit.MILLISECONDS);
    }
    private View button(View view,String text) {
        if(text.contentEquals(view.getContentDescription()==null?"":view.getContentDescription())
                || view instanceof TextView && text.contentEquals(((TextView)view).getText()))return view;
        if(view instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)view;
            for(int i=0;i<g.getChildCount();i++) {
                View match=button(g.getChildAt(i),text);
                if(match!=null)return match;
            }
        }
        return null;
    }
    private void click(String label) {
        View b=button(v,label);
        assertNotNull("Missing "+label,b);
        assertTrue(label+" must be visible",b.isShown());
        assertTrue(label,b.performClick());
    }
    private void layout(int w,int h) {
        for(int i=0;i<2;i++) {
            v.measure(View.MeasureSpec.makeMeasureSpec(a.dp(w),View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(a.dp(h),View.MeasureSpec.EXACTLY));
            v.layout(0,0,a.dp(w),a.dp(h));
        }
    }
    private void validateBounds(View view) {
        if(view.getVisibility()!=View.VISIBLE) return;
        if(view instanceof PlayerIcon || view instanceof TextView) {
            Rect bounds=new Rect(0,0,view.getWidth(),view.getHeight());
            bounds.offset(view.getScrollX(),view.getScrollY());
            v.offsetDescendantRectToMyCoords(view,bounds);
            assertTrue("Clipped "+view+" "+bounds,new Rect(0,0,v.getWidth(),v.getHeight()).contains(bounds));
        }
        if(view instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)view;
            for(int i=0;i<g.getChildCount();i++) validateBounds(g.getChildAt(i));
        }
    }
    private void snapshot(String name) throws Exception {
        if(Build.VERSION.SDK_INT!=35) validateBounds(v);
        if(Build.VERSION.SDK_INT!=35)return;
        Bitmap bitmap=Bitmap.createBitmap(v.getWidth(),v.getHeight(),Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(bitmap);
        v.draw(c);
        try(OutputStream out=new FileOutputStream("build/"+name+".png")) {
            bitmap.compress(Bitmap.CompressFormat.PNG,100,out);
            validateBounds(v);
        }
    }
    private void doubleTap(int x,int y) {
        for(int i=0;i<2;i++) {
            long start=SystemClock.uptimeMillis();
            for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}) {
                MotionEvent m=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,a.dp(x),a.dp(y),0);
                v.dispatchTouchEvent(m);
                m.recycle();
                idle(55);
            }
        }
        idle(350);
    }
    private void scrub(float fraction) throws Exception {
        SeekBar bar=(SeekBar)field(v,"timeline").get(v);
        long start=SystemClock.uptimeMillis();
        for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP}) {
            MotionEvent m=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,
                    bar.getWidth()*(action==MotionEvent.ACTION_DOWN?.85f:fraction),bar.getHeight()*.5f,0);
            bar.dispatchTouchEvent(m);
            m.recycle();
            idle(50);
        }
    }
    private void swipe(int from,int to) { drag(v,from,to); }
    private void drag(View target,int from,int to) {
        long start=SystemClock.uptimeMillis();
        int[] actions={MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP};
        for(int i=0;i<actions.length;i++) {
            MotionEvent m=MotionEvent.obtain(start,start+i*50,actions[i],a.dp(i==0?from:to),a.dp(235),0);
            target.dispatchTouchEvent(m);
            m.recycle();
        }
    }
    @Test public void coverSkipsBlackFrames() {
        Bitmap black=Bitmap.createBitmap(48,48,Bitmap.Config.ARGB_8888);
        black.eraseColor(Color.BLACK);
        Bitmap scene=Bitmap.createBitmap(48,48,Bitmap.Config.ARGB_8888);
        scene.eraseColor(Color.BLUE);
        List<Long> times=new ArrayList<>();
        assertSame(scene,Media.chooseCover(12000,t->{ times.add(t);return t==2000000L?black:scene; }));
        assertEquals(Arrays.asList(2000000L,6000000L),times);
        times.clear();
        assertSame(scene,Media.chooseCover(900,t->{ times.add(t);return scene; }));
        assertEquals(Collections.singletonList(450000L),times);
        assertSame(black,Media.chooseCover(4000,t->black));
        assertSame(scene,Media.chooseCover(8000,t->t==2000000L?null:scene));
    }
    @Test public void playAndRotate() throws Exception {
        ShadowMediaPlayer.setMediaInfoProvider(src->new ShadowMediaPlayer.MediaInfo(15000,1));
        ShadowMediaPlayer.setCreateListener((p,shadow)->{decoders++;player=p;});
        try(ActivityController<MainActivity> controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            a=controller.get();
            byte[] key=Vault.master();
            field(a,"key").set(a,key);
            int previous=a.getRequestedOrientation();
            ArrayList<Media> clips=new ArrayList<>();
            for(int n=0;n<2;n++) {
                File dir=a.getDir("vault",0), f=new File(dir,"clip"+n+".vault");
                File input=new File("build/sample.mp4");
                try(InputStream in=new FileInputStream(input)){
                    Vault.store(f,key,in,input.length(),"video/mp4","旅行记录_0"+n+".mp4",p->{});
                }
                clips.add(Media.load(f,key));
                try(Media.Source s=new Media.Source(f,key)) {
                    assertEquals(input.length(),s.getSize());
                    byte[] b=new byte[4];
                    assertEquals(4,s.readAt(4,b,0,4));
                    assertEquals("ftyp",new String(b,"UTF-8"));
                    assertEquals(4,s.readAt(s.getSize()-4,b,0,4));
                }
            }
            android.util.LruCache<String,Bitmap> previews=(android.util.LruCache<String,Bitmap>)field(a,"cache").get(a);
            for(Media clip:clips)previews.put(clip.id(),Bitmap.createBitmap(64,36,Bitmap.Config.ARGB_8888));
            android.util.LruCache<String,Bitmap> covers=(android.util.LruCache<String,Bitmap>)field(a,"covers").get(a);
            Bitmap hd=Bitmap.createBitmap(1280,720,Bitmap.Config.ARGB_8888);
            covers.put(clips.get(1).id(),hd);
            a.view(clips.get(0),clips);
            v=(VideoPlayer)field(a,"video").get(a);
            e=(VideoEngine)field(v,"engine").get(v);
            SurfaceView surface=(SurfaceView)v.getChildAt(0);
            e.display(surface.getHolder());
            idle(150);
            assertTrue("prepared",e.ready());
            assertTrue("started",e.playing());
            assertTrue(player.isPlaying());
            v.videoSize(1920,1080);
            layout(360,800);
            assertEquals(a.dp(360),surface.getWidth());
            assertEquals(a.dp(360)*9f/16,surface.getHeight(),1);
            snapshot("portrait");
            assertEquals("1:02:03",VideoPlayer.clock(3723000));
            ((TextView)field(v,"total").get(v)).setText("1:02:03");
            layout(320,640);
            snapshot("compact");
            ((TextView)field(v,"total").get(v)).setText("0:15");
            layout(360,800);
            click("切换横屏");
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,a.getRequestedOrientation());
            layout(800,360);
            assertTrue(e.playing());
            assertEquals(a.dp(360),surface.getHeight());
            assertEquals(a.dp(640),surface.getWidth());
            snapshot("landscape");
            click("填满屏幕");
            layout(800,360);
            assertEquals(a.dp(800),surface.getWidth());
            assertEquals(a.dp(450),surface.getHeight());
            click("显示完整画面");
            assertNull(button(v,"暂停"));
            assertNull(button(v,"播放"));
            v.toggle();
            assertFalse(player.isPlaying());
            assertNull(button(v,"前进 5 秒"));
            assertNull(button(v,"后退 5 秒"));
            e.seek(5000);
            idle(100);
            assertTrue(e.position()>=5000);
            int paused=e.position();
            e.display(null);
            layout(360,800);
            e.display(surface.getHolder());
            assertFalse(e.playing());
            assertEquals(paused,e.position());
            assertEquals(1,decoders);
            layout(360,800);
            scrub(.5f);
            assertEquals(7500,e.position(),250);
            assertFalse(e.playing());
            doubleTap(45,200);
            assertTrue(e.playing());
            doubleTap(305,200);
            assertFalse(e.playing());
            assertEquals(7500,e.position(),1200);
            doubleTap(180,200);
            assertTrue(e.playing());
            doubleTap(180,200);
            assertFalse(e.playing());
            doubleTap(180,200);
            e.display(null);
            e.display(surface.getHolder());
            assertTrue(e.playing());
            assertEquals(1,decoders);
            click("静音");
            assertTrue(e.muted());
            a.sendBroadcast(new android.content.Intent(android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            idle(100);
            assertFalse(e.playing());
            doubleTap(180,200);
            click("锁定播放控件");
            assertFalse(v.interactive());
            click("解锁控件");
            assertTrue(v.interactive());
            click("更多");
            layout(360,800);
            snapshot("options");
            layout(800,360);
            snapshot("wideMenu");
            layout(360,800);
            click("开启单个循环");
            assertTrue(e.looping());
            click("播放速度");
            layout(360,800);
            snapshot("speeds");
            click("1×");
            v.videoSize(1080,1920);
            layout(800,360);
            assertEquals(a.dp(360),surface.getHeight());
            assertEquals(a.dp(360)*9f/16,surface.getWidth(),1);
            layout(360,800);
            e.seek(5000);
            idle(3800);
            assertFalse(button(v,"播放速度").isShown());
            v.performClick();
            assertTrue(button(v,"播放速度").isShown());
            swipe(300,45);
            idle(150);
            assertEquals(2,decoders);
            ImageView cover=(ImageView)field(v,"cover").get(v);
            assertTrue(cover.isShown());
            assertSame(hd,((android.graphics.drawable.BitmapDrawable)cover.getDrawable()).getBitmap());
            v.firstFrame();
            idle(250);
            assertFalse(cover.isShown());
            assertTrue(e.muted());
            assertTrue(e.playing());
            assertNotNull(button(v,"旅行记录_01.mp4"));
            v.switchBy(-1);
            idle(150);
            assertEquals(3,decoders);
            assertTrue("resume position",e.position()>=5000);
            assertTrue(v.back());
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,a.getRequestedOrientation());
            controller.pause().stop();
            assertEquals(previous,a.getRequestedOrientation());
            assertFalse(e.ready());
            assertNull(field(a,"video").get(a));
            assertTrue(((Map<?,?>)field(a,"positions").get(a)).isEmpty());
        }
    }
    @Test public void mixedGallery() throws Exception {
        ShadowMediaPlayer.setMediaInfoProvider(src->new ShadowMediaPlayer.MediaInfo(15000,1));
        try(ActivityController<MainActivity> controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            a=controller.get();
            byte[] key=Vault.master();
            field(a,"key").set(a,key);
            List<Media> list=new ArrayList<>();
            for(int i=0;i<3;i++) {
                File f=new File(a.getDir("vault",0),"sample"+i+".vault");
                byte[] bytes=i==2?Files.readAllBytes(new File("build/sample.mp4").toPath()):
                        Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
                Vault.store(f,key,new ByteArrayInputStream(bytes),bytes.length,i==2?"video/mp4":"image/png","item"+i,n->{});
                list.add(Media.load(f,key));
            }
            a.view(list.get(0),list);
            idle(250);
            FrameLayout root=(FrameLayout)field(a,"root").get(a);
            for(int i=0;i<2;i++) {
                View photo=((ViewGroup)root.getChildAt(0)).getChildAt(0);
                assertEquals("item"+i,photo.getContentDescription());
                if(i==0) { drag(photo,40,260);idle(200);assertTrue(photo.isAttachedToWindow()); }
                drag(photo,280,35);
                if(i==0) assertSame(photo,((ViewGroup)root.getChildAt(0)).getChildAt(0));
                idle(260);
            }
            v=(VideoPlayer)field(a,"video").get(a);
            assertNotNull(v);
            swipe(40,290);
            idle(250);
            assertNull(field(a,"video").get(a));
            assertEquals("item1",((ViewGroup)root.getChildAt(0)).getChildAt(0).getContentDescription());
        }
    }
    @Test public void longPhotoOpensAtScreenWidthWithoutGaps() throws Exception {
        try(ActivityController<MainActivity> controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            a=controller.get();
            byte[] key=Vault.master();
            field(a,"key").set(a,key);
            Bitmap shot=Bitmap.createBitmap(800,9600,Bitmap.Config.ARGB_8888);
            shot.eraseColor(Color.WHITE);
            shot.setPixel(401,20,Color.BLACK);
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            shot.compress(Bitmap.CompressFormat.PNG,100,out);
            File f=new File(a.getDir("vault",0),"tall.vault");
            Vault.store(f,key,new ByteArrayInputStream(out.toByteArray()),out.size(),"image/png","shot",n->{});
            Media m=Media.load(f,key);
            a.view(m,Collections.singletonList(m));
            idle(80);
            java.util.concurrent.ExecutorService io=(java.util.concurrent.ExecutorService)field(a,"io").get(a);
            io.submit(()->{}).get(15,TimeUnit.SECONDS);
            idle(300);
            FrameLayout root=(FrameLayout)field(a,"root").get(a);
            ViewGroup pager=(ViewGroup)((ViewGroup)root.getChildAt(0)).getChildAt(0);
            assertNull(button(root,"删除"));
            assertNull(button(root,"导回手机相册"));
            ScrollView scroll=(ScrollView)pager.getChildAt(0);
            assertEquals(0,scroll.getScrollY());
            assertEquals(scroll.getWidth()*12,scroll.getChildAt(0).getHeight(),2);
            for(int n=0;n<3;n++) {
                io.submit(()->{}).get(15,TimeUnit.SECONDS);
                idle(60);
            }
            View image=scroll.getChildAt(0);
            android.util.SparseArray<?> strips=(android.util.SparseArray<?>)field(image,"strips").get(image);
            Bitmap top=(Bitmap)strips.get(0);
            assertNotNull(top);
            assertEquals(800,top.getWidth());
            assertEquals(1,field(image,"sample").getInt(image));
            assertEquals(2056,top.getHeight());
            assertEquals(Color.BLACK,top.getPixel(401,20));
            assertEquals(Color.WHITE,top.getPixel(402,20));
            assertEquals(scroll.getWidth(),image.getWidth());
            assertEquals(scroll.getWidth()*12,image.getHeight(),2);
            assertEquals(0,scroll.getScrollX());
            Bitmap output=Bitmap.createBitmap(image.getWidth(),image.getHeight(),Bitmap.Config.ARGB_8888);
            image.draw(new Canvas(output));
            for(int row=2048;row<9600;row+=2048) {
                int seam=Math.round(row*image.getWidth()/800f);
                for(int y=seam-2;y<=seam+2;y++)
                    for(int x:new int[]{0,image.getWidth()/2,image.getWidth()-1})
                        assertEquals("gap at "+x+","+y,Color.WHITE,output.getPixel(x,y));
            }
            output.recycle();
            scroll.scrollTo(200,scroll.getHeight());
            assertTrue(scroll.getScrollY()>0);
            assertEquals(0,scroll.getScrollX());
        }
    }
}
