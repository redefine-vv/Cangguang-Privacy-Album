package cn.cangguang.album;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;
import android.widget.Button;

final class PlayerIcon extends View {
    static final int BACK=0, MORE=1, PLAY=2, PAUSE=3, REPLAY=4, LANDSCAPE=5, PORTRAIT=6,
            MUTED=7, SOUND=8, FIT=9, FILL=10, LOCK=11, UNLOCK=12, REWIND=13, FORWARD=14;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float density;
    private int icon;

    PlayerIcon(Context context, int icon, String label) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        paint.setColor(Color.WHITE);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(10.5f);
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(Color.WHITE);
        setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff), null, mask));
        setFocusable(true);
        setClickable(true);
        setIcon(icon, label);
    }

    void setIcon(int icon, String label) {
        this.icon = icon;
        setContentDescription(label);
        invalidate();
    }

    @Override public CharSequence getAccessibilityClassName() { return Button.class.getName(); }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int size = Math.round(48 * density);
        setMeasuredDimension(resolveSize(size,widthSpec), resolveSize(size,heightSpec));
    }

    @Override protected void onDraw(Canvas c) {
        float scale = Math.min(density, Math.min(getWidth(), getHeight()) / 24f);
        c.save();
        c.translate(getWidth() / 2f - 12*scale, getHeight() / 2f - 12*scale);
        c.scale(scale, scale);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2);
        paint.setAlpha(isEnabled() ? 255 : 100);
        path.rewind();
        switch (icon) {
            case BACK:
                path.moveTo(10,4.5f); path.lineTo(2.5f,12); path.lineTo(10,19.5f);
                c.drawPath(path,paint);
                c.drawLine(3,12,21,12,paint);
                break;
            case MORE:
                paint.setStyle(Paint.Style.FILL);
                for (int x=5; x<=19; x+=7) c.drawCircle(x,12,1.85f,paint);
                break;
            case PLAY:
                paint.setStyle(Paint.Style.FILL);
                path.moveTo(5.5f,5);
                path.quadTo(5.5f,2,8,3.5f);
                path.lineTo(20,10.5f);
                path.quadTo(22.5f,12,20,13.5f);
                path.lineTo(8,20.5f);
                path.quadTo(5.5f,22,5.5f,19);
                path.close();
                c.drawPath(path,paint);
                break;
            case PAUSE:
                paint.setStyle(Paint.Style.FILL);
                c.drawRoundRect(5,3.5f,10,20.5f,1.3f,1.3f,paint);
                c.drawRoundRect(14,3.5f,19,20.5f,1.3f,1.3f,paint);
                break;
            case REPLAY: case REWIND: case FORWARD:
                c.save();
                if (icon==FORWARD) c.scale(-1,1,12,12);
                c.drawArc(3.5f,4,20.5f,21,-135,-315,false,paint);
                path.moveTo(13.5f,1.5f); path.lineTo(10.5f,4); path.lineTo(13.5f,6.5f);
                c.drawPath(path,paint);
                c.restore();
                if (icon!=REPLAY) {
                    paint.setStyle(Paint.Style.FILL);
                    c.drawText("5",12,16.5f,paint);
                }
                break;
            case LANDSCAPE: case PORTRAIT:
                // Expand or collapse the four viewport corners.
                for (int i=0;i<4;i++) {
                    path.rewind();
                    if (icon==LANDSCAPE) {
                        path.moveTo(3,9); path.lineTo(3,4); path.lineTo(8,4);
                    } else {
                        path.moveTo(3,9); path.lineTo(8,9); path.lineTo(8,4);
                    }
                    c.drawPath(path,paint);
                    c.scale(i%2==0 ? -1 : 1,i%2==0 ? 1 : -1,12,12);
                }
                break;
            case SOUND: case MUTED:
                path.moveTo(2,9); path.lineTo(6,9); path.lineTo(11,4.5f);
                path.lineTo(11,19.5f); path.lineTo(6,15); path.lineTo(2,15); path.close();
                c.drawPath(path,paint);
                if (icon==SOUND) {
                    c.drawArc(6,7,16,17,-42,84,false,paint);
                    c.drawArc(1,2,21,22,-42,84,false,paint);
                } else {
                    c.drawLine(16,9.5f,21,14.5f,paint);
                    c.drawLine(16,14.5f,21,9.5f,paint);
                }
                break;
            case FIT: case FILL:
                c.drawRoundRect(2,5,22,19,2,2,paint);
                paint.setStyle(Paint.Style.FILL);
                float inset = icon==FIT ? 8 : 5;
                c.drawRoundRect(inset,8,24-inset,16,0.8f,0.8f,paint);
                break;
            case LOCK: case UNLOCK:
                c.drawRoundRect(4.5f,10,19.5f,21,2.5f,2.5f,paint);
                c.drawLine(12,14.5f,12,16.5f,paint);
                c.drawLine(7.5f,10,7.5f,6.5f,paint);
                c.drawArc(7.5f,2,16.5f,11,180,180,false,paint);
                if (icon==LOCK) c.drawLine(16.5f,6.5f,16.5f,10,paint);
                break;
        }
        c.restore();
    }
}
