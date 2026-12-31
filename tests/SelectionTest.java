package cn.cangguang.album;

import android.app.*;
import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import org.junit.Test;
import static org.junit.Assert.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowContentResolver;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={30,35},qualifiers="w360dp-h800dp-xhdpi",manifest=Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class SelectionTest {
    MainActivity a;
    FrameLayout root;
    GridView grid;
    ExecutorService io;
    static Field field(String name) throws Exception {
        Field f=MainActivity.class.getDeclaredField(name);f.setAccessible(true);return f;
    }
    void idle(int ms) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(ms,TimeUnit.MILLISECONDS);
    }
    void settle() throws Exception {
        io.submit(()->{}).get(30,TimeUnit.SECONDS);
        idle(80);
    }
    View find(View parent,String label) {
        if(parent.getVisibility()!=View.VISIBLE) return null;
        if(parent instanceof TextView && label.contentEquals(((TextView)parent).getText()))return parent;
        if(parent instanceof GridView && label.equals("grid"))return parent;
        if(parent instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)parent;
            for(int i=0;i<g.getChildCount();i++) {
                View result=find(g.getChildAt(i),label);
                if(result!=null)return result;
            }
        }
        return null;
    }
    View expect(String label) {
        View v=find(root,label);
        assertNotNull("Missing "+label,v);
        return v;
    }
    void click(String label) {
        assertTrue(expect(label).performClick());
        idle(80);
    }
    void press(int index,boolean longPress) {
        View tile=grid.getChildAt(index);
        assertNotNull(tile);
        long time=SystemClock.uptimeMillis();
        for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}) {
            MotionEvent ev=MotionEvent.obtain(time,SystemClock.uptimeMillis(),action,
                    tile.getLeft()+tile.getWidth()/2,tile.getTop()+tile.getHeight()/2,0);
            grid.dispatchTouchEvent(ev);
            ev.recycle();
            idle(action==MotionEvent.ACTION_DOWN && longPress?ViewConfiguration.getLongPressTimeout()+250:160);
        }
    }
    void dialogChoice(int which) throws Exception {
        AlertDialog d=(AlertDialog)field("dialog").get(a);
        assertNotNull(d);
        assertTrue(d.isShowing());
        assertTrue((d.getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE)!=0);
        d.getButton(which).performClick();
        idle(100);
    }
    void capture() throws Exception {
        if(Build.VERSION.SDK_INT!=35)return;
        Bitmap b=Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(b));
        try(OutputStream out=new FileOutputStream("build/selection.png")) {
            b.compress(Bitmap.CompressFormat.PNG,100,out);
        }
    }

    @Test public void longPressWithoutStartingVideo() throws Exception {
        try(ActivityController<MainActivity> controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            a=controller.get();
            io=(ExecutorService)field("io").get(a);
            root=(FrameLayout)field("root").get(a);
            ExportTest.Gallery gallery=new ExportTest.Gallery(a.getContentResolver());
            ShadowContentResolver.registerProviderInternal("media",gallery);
            byte[] k=Vault.master();
            field("key").set(a,k);
            File[] files=new File[3];
            byte[] movie=Files.readAllBytes(new File("build/sample.mp4").toPath());
            byte[] png=Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
            for(int i=0;i<files.length;i++) {
                boolean video=i==0;
                files[i]=new File(a.getDir("vault",Context.MODE_PRIVATE),i+".vault");
                byte[] bytes=video?movie:png;
                Vault.store(files[i],k,new ByteArrayInputStream(bytes),bytes.length,
                        video?"video/mp4":"image/png",video?"旅行.mp4":"相片"+i+".png",v->{});
                assertTrue(files[i].setLastModified(500000-i*1000));
                Bitmap cover=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888);
                cover.eraseColor(new int[]{0xff8e735b,0xff5777a4,0xff5f9874}[i]);
                ((android.util.LruCache<String,Bitmap>)field("cache").get(a)).put(files[i].getName(),cover);
            }
            a.album();
            settle();
            grid=(GridView)expect("grid");
            assertEquals(3,grid.getCount());
            assertTrue(((Media)grid.getItemAtPosition(0)).video());
            press(0,true);
            expect("已选 1 项");
            assertNull(field("video").get(a));
            assertFalse(field("viewing").getBoolean(a));
            press(1,false);
            expect("已选 2 项");
            capture();
            click("照片");
            click("全选");
            expect("已选 3 项");
            click("取消全选");
            expect("已选 1 项");
            click("全部");
            press(1,false);
            click("导回手机相册");
            dialogChoice(AlertDialog.BUTTON_NEGATIVE);
            assertEquals(0,gallery.next);
            expect("已选 2 项");
            click("导回手机相册");
            dialogChoice(AlertDialog.BUTTON_POSITIVE);
            settle();
            settle();
            assertEquals(2,gallery.next);
            assertArrayEquals(movie,gallery.published.get("旅行.mp4"));
            assertArrayEquals(png,gallery.published.get("相片1.png"));
            for(File f:files) assertTrue(f.exists());
            grid=(GridView)expect("grid");
            press(1,true);
            click("删除");
            dialogChoice(AlertDialog.BUTTON_NEGATIVE);
            assertTrue(files[1].exists());
            a.onBackPressed();
            idle(80);
            expect("选择");
            click("选择");
            assertFalse(expect("删除").isEnabled());
            assertFalse(expect("导回手机相册").isEnabled());
            click("取消");
            press(1,true);
            press(2,false);
            click("删除");
            dialogChoice(AlertDialog.BUTTON_POSITIVE);
            settle();
            settle();
            assertTrue(files[0].exists());
            assertFalse(files[1].exists());
            assertFalse(files[2].exists());
            assertEquals(2,gallery.published.size());
            grid=(GridView)expect("grid");
            press(0,true);
            controller.pause().stop();
            assertNull(field("selection").get(a));
            assertNull(field("key").get(a));
        }
    }
}
