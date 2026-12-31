package cn.cangguang.album;

import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.media.*;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.MediaStore.MediaColumns;
import android.util.Size;
import java.io.*;
import java.util.*;

final class Media {
    File file;
    Uri uri;
    String name, mime;
    long size, generation;
    private volatile long durationMs;
    // Returning from the viewer recreates Media rows but can reuse the same thumbnail.
    // Never retain a frame or file identifier just to label the duration.
    private static final Map<Bitmap,Long> durations =
            Collections.synchronizedMap(new WeakHashMap<Bitmap,Long>());
    boolean video() { return mime.startsWith("video/"); }
    String id() { return file!=null ? file.getName() : uri.toString(); }

    String videoTime(Bitmap thumbnail) {
        Long cached=thumbnail==null?null:durations.get(thumbnail);
        long ms=cached==null?durationMs:cached;
        if(ms<=0) return "视频";
        long s=Math.max(1,ms/1000);
        return s>=3600 ? String.format(Locale.ROOT,"%d:%02d:%02d",s/3600,s/60%60,s%60)
                       : String.format(Locale.ROOT,"%d:%02d",s/60,s%60);
    }

    static List<Media> phone(ContentResolver cr) {
        ArrayList<Media> all = new ArrayList<>();
        for (Uri collection : new Uri[]{MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                                          MediaStore.Video.Media.EXTERNAL_CONTENT_URI}) {
            String[] columns = {"_id","_display_name","mime_type","_size","generation_modified","date_added","volume_name"};
            if (collection.equals(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)) {
                columns = Arrays.copyOf(columns,8);
                columns[7] = MediaColumns.DURATION;
            }
            try (Cursor c = cr.query(collection,columns,"is_pending=0 AND is_trashed=0",null,null)) {
                while (c!=null && c.moveToNext()) {
                    Media m = new Media();
                    m.name = c.getString(1);
                    m.mime = c.getString(2);
                    m.size = c.getLong(3);
                    if (m.mime==null || m.name==null || m.size<=0) continue;
                    m.generation = c.getLong(4);
                    m.date = c.getLong(5);
                    if (columns.length==8 && !c.isNull(7)) m.durationMs=c.getLong(7);
                    Uri vol = m.video() ? MediaStore.Video.Media.getContentUri(c.getString(6))
                                        : MediaStore.Images.Media.getContentUri(c.getString(6));
                    m.uri = ContentUris.withAppendedId(vol,c.getLong(0));
                    all.add(m);
                }
            } catch (SecurityException ignored) {}
        }
        Collections.sort(all,(a,b)->Long.compare(b.date,a.date));
        return all;
    }
    private long date;

    boolean unchanged(ContentResolver cr) {
        try (Cursor c = cr.query(uri,new String[]{"generation_modified","_size","_display_name"},null,null,null)) {
            return c!=null && c.moveToFirst() && generation==c.getLong(0) && size==c.getLong(1)
                    && name.equals(c.getString(2));
        } catch (Exception e) { return false; }
    }

    static Media load(File file,byte[] key) throws IOException {
        Media m = new Media();
        m.file = file;
        try (Vault.Reader r = new Vault.Reader(file,key)) {
            m.name = r.name;
            m.mime = r.mime;
            m.size = r.length;
        }
        return m;
    }

    static final class Source extends MediaDataSource {
        private final Vault.Reader reader;
        Source(File file,byte[] key) throws IOException { reader = new Vault.Reader(file,key); }
        public int readAt(long pos,byte[] b,int off,int size) throws IOException {
            return reader.read(pos,b,off,size);
        }
        public long getSize() { return reader.length; }
        public void close() throws IOException { reader.close(); }
    }

    Bitmap thumbnail(ContentResolver cr,byte[] key) throws Exception {
        if (uri!=null) return cr.loadThumbnail(uri,new Size(340,340),null);
        if (!video()) return picture(key,420);
        return videoFrame(key,400);
    }

    Bitmap videoFrame(byte[] key,int edge) throws Exception {
        try (Source source = new Source(file,key)) {
            try (MediaMetadataRetriever rr = new MediaMetadataRetriever()) {
                rr.setDataSource(source);
                try { durationMs=Long.parseLong(rr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)); }
                catch (NumberFormatException ignored) {}
                // CLOSEST_SYNC can jump back to a black opening keyframe.
                Bitmap frame=chooseCover(durationMs,us->rr.getScaledFrameAtTime(us,
                        MediaMetadataRetriever.OPTION_CLOSEST,edge,edge));
                if(frame==null)frame=rr.getScaledFrameAtTime(-1,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,edge,edge);
                if (frame!=null && durationMs>0) durations.put(frame,durationMs);
                return frame;
            }
        }
    }

    interface FrameSource { Bitmap at(long microseconds); }

    static Bitmap chooseCover(long ms,FrameSource source) {
        long length=ms>0?ms*1000L:8000000L;
        long middle=length/2;
        long preferred=length>2000000L?2000000L:middle;
        Bitmap fallback=null;
        HashSet<Long> tried=new HashSet<>();
        for(long time:new long[]{preferred,middle,length*3/4,length/4}) {
            if(!tried.add(time))continue;
            Bitmap frame;
            try { frame=source.at(time); }
            catch(RuntimeException unavailable) { continue; }
            if(frame==null)continue;
            if(fallback==null)fallback=frame;
            // A sparse grid avoids copying every pixel and ignores isolated bright specks.
            int lit=0;
            for(int y=1;y<24;y+=2)for(int x=1;x<24;x+=2) {
                int c=frame.getPixel(x*frame.getWidth()/24,y*frame.getHeight()/24);
                if(Math.max(Color.red(c),Math.max(Color.green(c),Color.blue(c)))>24 && ++lit>=5)
                    return frame;
            }
        }
        return fallback;
    }

    Bitmap picture(byte[] key,int max) throws IOException {
        try (Vault.Reader r = new Vault.Reader(file,key)) {
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(r.stream(),null,opt);
            opt.inSampleSize = 1;
            while (Math.max(opt.outWidth,opt.outHeight) / opt.inSampleSize > max*1.4) opt.inSampleSize*=2;
            // Preserve one more level of detail if it fits the viewer's texture budget.
            if(max>=1500 && opt.inSampleSize>1) {
                int finer=opt.inSampleSize/2;
                int w=opt.outWidth/finer,h=opt.outHeight/finer;
                if(Math.max(w,h)<=4096 && (long)w*h<=6000000)opt.inSampleSize=finer;
            }
            opt.inJustDecodeBounds = false;
            Bitmap b = BitmapFactory.decodeStream(r.stream(),null,opt);
            if (b==null) throw new IOException();
            try {
                ExifInterface exif = new ExifInterface(new BufferedInputStream(r.stream()));
                Matrix matrix = new Matrix();
                int o=exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,1);
                if(o==2 || o==4 || o==5 || o==7) matrix.postScale(-1,1);
                if(o==3 || o==4) matrix.postRotate(180);
                if(o==6 || o==7) matrix.postRotate(90);
                if(o==5 || o==8) matrix.postRotate(-90);
                if (!matrix.isIdentity())
                    return Bitmap.createBitmap(b,0,0,b.getWidth(),b.getHeight(),matrix,true);
            } catch (Exception ignored) {}
            return b;
        }
    }

    void export(ContentResolver cr,byte[] key,Vault.Progress progress) throws Exception {
        progress.update(0);
        ContentValues values = new ContentValues();
        values.put(MediaColumns.DISPLAY_NAME,name);
        values.put(MediaColumns.MIME_TYPE,mime);
        values.put(MediaColumns.RELATIVE_PATH,video() ? "Movies/Cangguang" : "Pictures/Cangguang");
        values.put(MediaColumns.IS_PENDING,1);
        Uri to = cr.insert(video() ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI :
                                     MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
        if (to==null) throw new IOException();
        try {
            try (Vault.Reader r = new Vault.Reader(file,key); OutputStream out = cr.openOutputStream(to,"w")) {
                byte[] block = new byte[262144];
                for (long pos=0;pos<size;) {
                    int n = r.read(pos,block,0,block.length);
                    out.write(block,0,n);
                    pos+=n;
                    progress.update(pos);
                }
            }
            // Do not publish an interrupted export when the stream closes slowly.
            progress.update(size);
            values.clear();
            values.put(MediaColumns.IS_PENDING,0);
            if (cr.update(to,values,null,null)!=1) throw new IOException();
        } catch (Exception e) {
            cr.delete(to,null,null);
            throw e;
        }
    }
}
