package cn.cangguang.album;

import android.view.*;
import android.widget.*;
import java.util.List;

/** Only the current photo is decoded at display size. Its neighbors use gallery previews. */
final class PhotoPager extends FrameLayout {
    private final MainActivity host;
    private final List<Media> items;
    private int index;
    private final int slop;
    private final TextView counter;
    private float entrance;
    private ScrollView before,photo,after;
    private final LinearLayout bar;
    private float downX,downY;
    private long started;
    private boolean dragging,ignored;

    PhotoPager(MainActivity host,List<Media> items,int index) {
        super(host);
        this.host=host;
        this.items=items;
        this.index=index;
        slop=ViewConfiguration.get(host).getScaledTouchSlop();
        setContentDescription(items.get(index).name);
        bar=host.box(true);
        bar.setBackgroundColor(0xb0000000);
        PlayerIcon back=new PlayerIcon(host,PlayerIcon.BACK,"返回相册");
        back.setOnClickListener(v->host.album());
        host.add(bar,back,host.dp(52),host.dp(52),0,0);
        counter=host.add(bar,host.text((index+1)+" / "+items.size(),15,MainActivity.FG,false),-2,-2,0,0);
        bar.setVisibility(GONE);
        addView(bar,new LayoutParams(-1,host.dp(52)));
        before=tile(index-1);
        after=tile(index+1);
        photo=tile(index);
    }

    private ScrollView tile(int i) {
        if(i<0 || i>=items.size())return null;
        ScrollView viewport=new ScrollView(host);
        viewport.setFillViewport(true);
        viewport.setOverScrollMode(OVER_SCROLL_NEVER);
        viewport.setVerticalScrollBarEnabled(false);
        PhotoTile image=new PhotoTile(viewport);
        image.videoPreview=items.get(i).video();
        viewport.addView(image,new LayoutParams(-1,-2));
        image.setOnClickListener(v->bar.setVisibility(bar.getVisibility()==VISIBLE?GONE:VISIBLE));
        addView(viewport,getChildCount()-1,new LayoutParams(-1,-1));
        host.loadPhoto(image,items.get(i),i==index);
        return viewport;
    }

    private void move(View tile,float x,boolean animate) {
        if(tile==null)return;
        tile.animate().cancel();
        if(animate) tile.animate().translationX(x).setDuration(160).start();
        else tile.setTranslationX(x);
    }
    private void position(float x,boolean animate) {
        int distance=getWidth();
        move(before,x-distance,animate);
        move(photo,x,animate);
        move(after,x+distance,animate);
    }
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) {
        ignored=true;
        position(entrance*w,false);
        if(entrance!=0) {
            entrance=0;
            position(0,true);
        }
    }
    void enter(float fraction) { entrance=fraction; }

    private void turn(int step) {
        int next=index+step;
        Media target=items.get(next);
        if(target.video()) {
            host.view(target,items,0);
            return;
        }
        // Keep both visible views in place. Only the off-screen third tile is replaced.
        ScrollView retired=step>0?before:after;
        if(retired!=null) removeView(retired);
        index=next;
        if(step>0) {
            before=photo;
            photo=after;
            after=tile(index+1);
            move(after,getWidth(),false);
        } else {
            after=photo;
            photo=before;
            before=tile(index-1);
            move(before,-getWidth(),false);
        }
        bar.setVisibility(GONE);
        counter.setText((index+1)+" / "+items.size());
        setContentDescription(target.name);
        photo.scrollTo(0,0);
        position(0,true);
        host.loadPhoto((PhotoTile)photo.getChildAt(0),target,true);
    }
    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN) {
            downX=event.getX();
            downY=event.getY();
            started=event.getEventTime();
            dragging=ignored=false;
        } else if(action==MotionEvent.ACTION_POINTER_DOWN) ignored=true;
        else if(action==MotionEvent.ACTION_MOVE && !ignored) {
            float dx=Math.abs(event.getX()-downX);
            float dy=Math.abs(event.getY()-downY);
            if(Math.max(dx,dy)>slop) {
                if(dx>dy) dragging=true;
                else ignored=true;
            }
        }
        return dragging;
    }
    @Override public boolean onTouchEvent(MotionEvent event) {
        int action=event.getActionMasked();
        float x=event.getX(),y=event.getY();
        if(action==MotionEvent.ACTION_DOWN) {
            downX=x;
            downY=y;
            started=event.getEventTime();
            dragging=ignored=false;
            return true;
        }
        if(action==MotionEvent.ACTION_POINTER_DOWN || action==MotionEvent.ACTION_CANCEL) {
            ignored=true;
            position(0,true);
        }
        if(ignored)return true;
        float dx=x-downX,dy=y-downY;
        if(!dragging && Math.max(Math.abs(dx),Math.abs(dy))>slop) {
            if(Math.abs(dx)<=Math.abs(dy)) {ignored=true;return true;}
            dragging=true;
        }
        if(dragging && action==MotionEvent.ACTION_MOVE) {
            boolean edge=dx>0?before==null:after==null;
            position(edge?dx*.18f:dx,false);
        }
        if(action==MotionEvent.ACTION_UP && dragging) {
            int step=dx<0?1:-1;
            int next=index+step;
            float distance=Math.abs(dx);
            float speed=distance*1000/Math.max(1,event.getEventTime()-started);
            if(next>=0 && next<items.size() && (distance>getWidth()*.20f ||
                    (distance>host.dp(28) && speed>host.dp(450)))) {
                turn(step);
            } else position(0,true);
        }
        return true;
    }
}
