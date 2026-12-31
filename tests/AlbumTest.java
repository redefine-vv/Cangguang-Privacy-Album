package cn.cangguang.album;

import android.app.*;
import android.content.Context;
import android.os.Looper;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.junit.*;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import java.util.*;
import java.io.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={30,35},manifest=Config.NONE)
public class AlbumTest {
    MainActivity activity;
    ArrayList<TextView> fields=new ArrayList<>();
    void scan(View v) {
        if(v instanceof TextView) fields.add((TextView)v);
        if(v instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++)scan(g.getChildAt(i));
        }
    }
    TextView find(String s) {
        fields.clear();
        scan(activity.getWindow().getDecorView());
        for(TextView v:fields) if(s.equals(v.getText().toString()))return v;
        return null;
    }
    TextView waitFor(String s) throws Exception {
        for(int count=0;count<600;count++) {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            TextView v=find(s);
            if(v!=null)return v;
            Thread.sleep(30);
        }
        throw new AssertionError("Missing UI: "+s);
    }
    void type(String... values) {
        int i=0;
        for(TextView v:fields) if(v instanceof EditText) v.setText(values[i++]);
        assertEquals(i,values.length);
    }
    @Test public void vaultLifecycle() throws Exception {
        try(ActivityController<MainActivity> controller=Robolectric.buildActivity(MainActivity.class).setup()){
            activity=controller.get();
            assertTrue((activity.getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE)!=0);
            TextView create=waitFor("确定");
            type("abcdef","wrong123"); create.performClick();
            waitFor("两次输入的密码不一致");
            type("abcdef","abcdef"); create.performClick();
            waitFor("暂无照片和视频");
            Media m=new Media();
            m.mime="image/png";m.name="test.png";m.uri=Uri.parse("content://media/external/images/media/77");
            byte[] data=Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
            m.size=data.length;
            Shadows.shadowOf(activity.getContentResolver()).registerInputStream(m.uri,new ByteArrayInputStream(data));
            activity.transfer(Collections.singletonList(m));
            waitFor("共 1 项");
            assertEquals(1,activity.getDir("vault",Context.MODE_PRIVATE).list().length);
            controller.pause().stop().restart().start().resume().visible();
            TextView unlock=waitFor("解锁");
            type("wrongpw"); unlock.performClick();
            waitFor("密码错误，请重新输入");
            type("abcdef"); unlock.performClick();
            waitFor("共 1 项");
            waitFor("改密码").performClick();
            TextView save=waitFor("保存");
            type("abcdef","changed","changed"); save.performClick();
            waitFor("上锁").performClick();
            unlock=waitFor("解锁"); type("changed"); unlock.performClick();
            waitFor("共 1 项");
        }
    }
}
