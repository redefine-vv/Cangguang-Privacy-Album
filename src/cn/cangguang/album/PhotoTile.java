package cn.cangguang.album;

import android.graphics.*;
import android.widget.*;
import java.io.*;
import java.util.concurrent.ExecutorService;

/** Scroll a sampled overview immediately and refine the visible strip from encrypted storage. */
final class PhotoTile extends ImageView {
    private final ScrollView viewport;
    private Bitmap overview;
    boolean videoPreview;
    private final android.util.SparseArray<Bitmap> strips=new android.util.SparseArray<>();
    private int sample=1, rows;
    private final RectF destination=new RectF();
    private final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
    private ExecutorService worker;
    private BitmapRegionDecoder decoder;
    private int sourceWidth,sourceHeight;
    private boolean pending, complete;
    private static final int ROWS=2048, BLEED=8;
    private volatile boolean closed;
    private boolean requestedFull;
    private volatile boolean fullLoaded;
    boolean request(boolean full) {
        if(closed || requestedFull)return false;
        requestedFull=full;
        return true;
    }
    boolean accepts(boolean full) { return !closed && (full || !fullLoaded); }

    PhotoTile(ScrollView viewport) {
        super(viewport.getContext());
        this.viewport=viewport;
        viewport.setOnScrollChangeListener((v,x,y,oldX,oldY)->refine());
    }
    boolean isLongPhoto() {
        return !videoPreview && overview!=null && overview.getHeight()>=overview.getWidth()*1.9f;
    }
    void show(Bitmap bitmap,boolean full) {
        fullLoaded=full;
        overview=bitmap;
        setScaleType(ScaleType.FIT_CENTER);
        setImageBitmap(bitmap);
        requestLayout();
    }
    @Override protected void onMeasure(int widthSpec,int heightSpec) {
        int width=MeasureSpec.getSize(widthSpec);
        int height=MeasureSpec.getSize(heightSpec);
        if(sourceHeight>0) height=Math.max(height,Math.round(width*(float)sourceHeight/sourceWidth));
        else if(isLongPhoto()) height=Math.max(height,Math.round(width*(float)overview.getHeight()/overview.getWidth()));
        setMeasuredDimension(width,height);
    }
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) {
        super.onSizeChanged(w,h,oldW,oldH);
        post(this::refine);
    }
    void loadDetail(Media item,byte[] key,ExecutorService executor) {
        if(closed)return;
        worker=executor;
        executor.execute(()->{
            if(closed)return;
            try(Vault.Reader reader=new Vault.Reader(item.file,key)) {
                BitmapRegionDecoder source=BitmapRegionDecoder.newInstance(reader.stream(),false);
                if(source==null)return;
                if(closed || source.getHeight()<=overview.getHeight() || source.getHeight()<source.getWidth()*1.9f) {
                    source.recycle();
                    return;
                }
                int w=source.getWidth(),h=source.getHeight();
                // Decode ordinary screenshots in one pass. Keep textures GPU-sized and
                // bound peak memory while the original and its strips coexist.
                if(w<=2048 && (long)w*h<=Math.min(12000000L,Runtime.getRuntime().maxMemory()/28)) {
                    Bitmap original=BitmapFactory.decodeStream(reader.stream());
                    if(original!=null && original.getWidth()==w && original.getHeight()==h) {
                        source.recycle();
                        android.util.SparseArray<Bitmap> pieces=new android.util.SparseArray<>();
                        for(int y=0;y<h;y+=ROWS) {
                            if(closed)return;
                            int start=Math.max(0,y-BLEED), end=Math.min(h,y+ROWS+BLEED);
                            Bitmap piece=Bitmap.createBitmap(original,0,start,w,end-start);
                            piece.prepareToDraw();
                            pieces.put(y/ROWS,piece);
                        }
                        if(pieces.valueAt(0)!=original)original.recycle();
                        post(()->{
                            if(closed)return;
                            sourceWidth=w;
                            sourceHeight=h;
                            rows=ROWS;
                            complete=true;
                            for(int i=0;i<pieces.size();i++)strips.put(i,pieces.valueAt(i));
                            requestLayout();
                            invalidate();
                        });
                        return;
                    }
                }
                decoder=source;
                post(()->{
                    if(closed)return;
                    sourceWidth=source.getWidth();
                    sourceHeight=source.getHeight();
                    // A tall viewport must never force a drop in horizontal detail.
                    while(sourceWidth/sample>2048)sample*=2;
                    rows=ROWS*sample;
                    requestLayout();
                    refine();
                });
            } catch(IOException | RuntimeException ignored) { /* The overview remains scrollable. */ }
        });
    }
    private void refine() {
        if(closed || complete || pending || sourceHeight==0 || getHeight()==0 || getWidth()==0)return;
        float scale=(float)sourceWidth/getWidth();
        int last=(sourceHeight-1)/rows;
        int first=Math.max(0,Math.min(last,(int)(viewport.getScrollY()*scale)/rows));
        int end=Math.min(last,(int)((viewport.getScrollY()+viewport.getHeight())*scale)/rows);
        int low=Math.max(0,first-1), high=Math.min(last,end+1);
        for(int i=strips.size()-1;i>=0;i--) {
            int id=strips.keyAt(i);
            if(id<low || id>high)strips.removeAt(i);
        }
        for(int id=first;id<=high;id++) {
            if(strips.indexOfKey(id)<0) { decode(id);return; }
        }
        if(strips.indexOfKey(low)<0)decode(low);
    }
    private void decode(int id) {
        int pad=BLEED*sample;
        Rect region=new Rect(0,Math.max(0,id*rows-pad),sourceWidth,Math.min(sourceHeight,(id+1)*rows+pad));
        BitmapFactory.Options opt=new BitmapFactory.Options();
        opt.inSampleSize=sample;
        pending=true;
        worker.execute(()->{
            if(closed)return;
            Bitmap result=null;
            try { result=decoder.decodeRegion(region,opt); }
            catch(RuntimeException ignored) { /* Keep the overview for unsupported formats. */ }
            Bitmap strip=result;
            post(()->{
                if(closed)return;
                pending=false;
                strips.put(id,strip);
                invalidate();
                refine();
            });
        });
    }
    @Override protected void onDraw(Canvas canvas) {
        if(!isLongPhoto()) { super.onDraw(canvas);return; }
        // Match the overview and detail strips to exactly the same horizontal bounds.
        if(!complete) {
            int h=sourceHeight>0?sourceHeight:overview.getHeight();
            int w=sourceWidth>0?sourceWidth:overview.getWidth();
            destination.set(0,0,getWidth(),Math.round(getWidth()*(float)h/w));
            canvas.drawBitmap(overview,null,destination,paint);
        }
        for(int i=0;i<strips.size();i++) {
            Bitmap strip=strips.valueAt(i);
            if(strip==null)continue;
            int top=strips.keyAt(i)*rows;
            float scale=(float)getWidth()/sourceWidth;
            int bottom=Math.min(sourceHeight,top+rows);
            int pad=BLEED*sample;
            // One global transform and adjacent integer clips preserve filtering
            // across strip boundaries even when display and source widths differ.
            destination.set(0,Math.max(0,top-pad)*scale,getWidth(),Math.min(sourceHeight,bottom+pad)*scale);
            canvas.save();
            if(canvas.clipRect(0,Math.round(top*scale),getWidth(),Math.round(bottom*scale)))
                canvas.drawBitmap(strip,null,destination,paint);
            canvas.restore();
        }
    }
    @Override protected void onDetachedFromWindow() {
        closed=true;
        if(worker!=null && !worker.isShutdown())worker.execute(()->{
            if(decoder!=null)decoder.recycle();
        });
        super.onDetachedFromWindow();
    }
}
