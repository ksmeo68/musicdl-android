package local.musicdl.player;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

final class MusicIcon extends Drawable {
    enum Shape { SEARCH, FOLDER, PLAYLIST, NOTE, PLAY, PAUSE, NEXT, PREVIOUS, DOWNLOAD, MORE, LINK, DOWN, UP, BACK, DISC, HEART, LIKED }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Shape shape;
    private final int size;
    private final int tint;
    private int alpha = 255;

    MusicIcon(Shape shape, int size, int tint) {
        this.shape = shape;
        this.size = size;
        this.tint = tint;
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    @Override public void setAlpha(int alpha) { this.alpha = alpha; invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        canvas.save();
        canvas.translate(bounds.left, bounds.top);
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f);
        paint.setColor(tint);
        paint.setAlpha(alpha);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.75f);
        switch (shape) {
            case HEART: case LIKED:
                Path heart = new Path();
                heart.moveTo(12, 20);
                heart.cubicTo(9, 17, 3, 13, 3, 8.6f);
                heart.cubicTo(3, 3.5f, 9, 2, 12, 6.5f);
                heart.cubicTo(15, 2, 21, 3.5f, 21, 8.6f);
                heart.cubicTo(21, 13, 15, 17, 12, 20);
                if (shape == Shape.LIKED) paint.setStyle(Paint.Style.FILL);
                canvas.drawPath(heart, paint);
                break;
            case SEARCH:
                canvas.drawCircle(10.5f, 10.5f, 5.5f, paint);
                canvas.drawLine(14.5f, 14.5f, 19.5f, 19.5f, paint);
                break;
            case FOLDER:
                line(canvas, 3, 18, 3, 6, 9, 6, 11, 8, 21, 8, 21, 18, 3, 18);
                break;
            case PLAYLIST:
                canvas.drawLine(4, 6, 20, 6, paint);
                canvas.drawLine(4, 11, 20, 11, paint);
                canvas.drawLine(4, 16, 12, 16, paint);
                line(canvas, 16, 14, 20, 17, 16, 20);
                break;
            case NOTE:
                line(canvas, 10, 16, 10, 5, 18, 3, 18, 14);
                canvas.drawLine(10, 8, 18, 6, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawOval(5, 14, 11, 18.5f, paint);
                canvas.drawOval(13, 12, 19, 16.5f, paint);
                break;
            case PLAY:
                paint.setStyle(Paint.Style.FILL);
                line(canvas, 8, 5, 19, 12, 8, 19, 8, 5);
                break;
            case PAUSE:
                paint.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(6, 5, 10, 19, 1.2f, 1.2f, paint);
                canvas.drawRoundRect(14, 5, 18, 19, 1.2f, 1.2f, paint);
                break;
            case PREVIOUS:
            case NEXT:
                if (shape == Shape.PREVIOUS) { canvas.translate(24, 0); canvas.scale(-1, 1); }
                paint.setStyle(Paint.Style.FILL);
                line(canvas, 5, 6, 15, 12, 5, 18, 5, 6);
                canvas.drawRoundRect(16, 6, 19, 18, 1, 1, paint);
                break;
            case DOWNLOAD:
                line(canvas, 5, 16, 5, 20, 19, 20, 19, 16);
                line(canvas, 8, 11, 12, 15, 16, 11);
                canvas.drawLine(12, 4, 12, 15, paint);
                break;
            case MORE:
                paint.setStyle(Paint.Style.FILL);
                for (int x = 6; x <= 18; x += 6) canvas.drawCircle(x, 12, 1.35f, paint);
                break;
            case LINK:
                line(canvas, 12, 5, 5, 5, 5, 19, 19, 19, 19, 12);
                line(canvas, 14, 5, 19, 5, 19, 10);
                canvas.drawLine(11, 13, 19, 5, paint);
                break;
            case DOWN: line(canvas, 6, 9, 12, 15, 18, 9); break;
            case UP: line(canvas, 6, 15, 12, 9, 18, 15); break;
            case BACK: line(canvas, 14, 5, 7, 12, 14, 19); break;
            case DISC: disc(canvas); break;
        }
        canvas.restore();
    }

    private void disc(Canvas canvas) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff272142);
        canvas.drawCircle(12, 12, 8.6f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(.1f);
        paint.setColor(0xff5c4f77);
        for (float radius = 4.1f; radius < 8.3f; radius += .51f) canvas.drawCircle(12, 12, radius, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(tint);
        canvas.drawCircle(12, 12, 3.55f, paint);
        paint.setColor(0xffeee8fc);
        canvas.drawCircle(12, 12, .51f, paint);
    }

    private void line(Canvas canvas, float... points) {
        Path path = new Path();
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
        canvas.drawPath(path, paint);
    }
}
