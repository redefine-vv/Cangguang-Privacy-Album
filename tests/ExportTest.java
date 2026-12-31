package cn.cangguang.album;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.MediaStore.MediaColumns;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;
import static org.junit.Assert.*;
import java.io.*;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={30,35},manifest=Config.NONE)
public class ExportTest {
    /** Model pending MediaStore rows, including a provider that rejects one publication. */
    static final class Gallery extends ContentProvider {
        final ShadowContentResolver resolver;
        final Map<Uri,ContentValues> pending=new HashMap<>();
        final Map<Uri,ByteArrayOutputStream> writes=new HashMap<>();
        final Map<String,byte[]> published=new HashMap<>();
        final List<String> deleted=new ArrayList<>();
        int next;
        Gallery(ContentResolver cr) {resolver=Shadows.shadowOf(cr);}
        @Override public boolean onCreate() {return true;}
        @Override public Cursor query(Uri uri,String[] p,String s,String[] a,String order) {return null;}
        @Override public String getType(Uri uri) {return null;}
        @Override public Uri insert(Uri collection,ContentValues values) {
            assertEquals(Integer.valueOf(1),values.getAsInteger(MediaColumns.IS_PENDING));
            String name=values.getAsString(MediaColumns.DISPLAY_NAME);
            boolean movie=name.endsWith(".mp4");
            assertEquals(movie?"video/mp4":"image/png",values.getAsString(MediaColumns.MIME_TYPE));
            assertEquals(movie?"Movies/Cangguang":"Pictures/Cangguang",values.getAsString(MediaColumns.RELATIVE_PATH));
            assertEquals(movie?MediaStore.Video.Media.EXTERNAL_CONTENT_URI:MediaStore.Images.Media.EXTERNAL_CONTENT_URI,collection);
            Uri uri=ContentUris.withAppendedId(collection,++next);
            pending.put(uri,new ContentValues(values));
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            writes.put(uri,bytes);
            resolver.registerOutputStream(uri,bytes);
            return uri;
        }
        @Override public int update(Uri uri,ContentValues values,String s,String[] args) {
            assertEquals(Integer.valueOf(0),values.getAsInteger(MediaColumns.IS_PENDING));
            String name=pending.get(uri).getAsString(MediaColumns.DISPLAY_NAME);
            if(name.equals("reject.png")) return 0;
            pending.remove(uri);
            published.put(name,writes.remove(uri).toByteArray());
            return 1;
        }
        @Override public int delete(Uri uri,String s,String[] args) {
            deleted.add(pending.remove(uri).getAsString(MediaColumns.DISPLAY_NAME));
            writes.remove(uri);
            return 1;
        }
    }

    @Test public void exportsMixedSelection() throws Exception {batch(false);}
    @Test public void cleansFailedRowAndContinues() throws Exception {batch(true);}

    private void batch(boolean rejectOne) throws Exception {
        try(ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=c.get();
            Gallery gallery=new Gallery(a.getContentResolver());
            ShadowContentResolver.registerProviderInternal("media",gallery);
            byte[] key=Vault.master();
            Field session=MainActivity.class.getDeclaredField("key");
            session.setAccessible(true);
            session.set(a,key);
            Map<String,byte[]> originals=new LinkedHashMap<>();
            byte[] png=Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
            originals.put("照片.png",png);
            if(rejectOne) originals.put("reject.png",png);
            originals.put("视频.mp4",Files.readAllBytes(new File("build/sample.mp4").toPath()));
            List<Media> items=new ArrayList<>();
            for(Map.Entry<String,byte[]> entry:originals.entrySet()) {
                File file=new File(a.getDir("vault",Context.MODE_PRIVATE),UUID.randomUUID()+".vault");
                String name=entry.getKey();
                byte[] data=entry.getValue();
                Vault.store(file,key,new ByteArrayInputStream(data),data.length,
                        name.endsWith(".mp4")?"video/mp4":"image/png",name,n->{});
                items.add(Media.load(file,key));
            }
            a.export(items);
            Field io=MainActivity.class.getDeclaredField("io");
            io.setAccessible(true);
            ((ExecutorService)io.get(a)).submit(()->{}).get(30,TimeUnit.SECONDS);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(items.size(),gallery.next);
            assertTrue(gallery.pending.isEmpty());
            assertTrue(gallery.writes.isEmpty());
            assertEquals(rejectOne?Collections.singletonList("reject.png"):Collections.emptyList(),gallery.deleted);
            assertEquals(2,gallery.published.size());
            for(Media item:items) {
                byte[] expected=originals.get(item.name);
                if(!item.name.equals("reject.png"))assertArrayEquals(expected,gallery.published.get(item.name));
                else assertFalse(gallery.published.containsKey(item.name));
                try(Vault.Reader r=new Vault.Reader(item.file,key)) {
                    byte[] retained=new byte[expected.length];
                    new DataInputStream(r.stream()).readFully(retained);
                    assertArrayEquals(expected,retained);
                }
            }
        }
    }
}
