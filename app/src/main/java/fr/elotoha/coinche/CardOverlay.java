package fr.elotoha.coinche;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.util.Collections;
import java.util.List;

final class CardOverlay extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final RectF photoBounds = new RectF();
    private final Paint imagePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private Bitmap photo;
    private final float density;
    private List<CardLocator.Corner> corners = Collections.emptyList();
    private List<YoloCards.Box> boxes = Collections.emptyList();
    private int played;

    CardOverlay(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void show(List<CardLocator.Corner> corners, int played) {
        this.corners = corners;
        this.played = played;
        invalidate();
    }

    void showPhoto(PhotoInspection.Result result, boolean neural) {
        photo = result.photo();
        boxes = neural ? result.boxes() : Collections.emptyList();
        show(neural ? Collections.emptyList() : result.corners(), 0);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        if (photo != null) {
            float scale = Math.min(width / photo.getWidth(), height / photo.getHeight());
            float left = (width - photo.getWidth() * scale) / 2;
            float top = (height - photo.getHeight() * scale) / 2;
            width = photo.getWidth() * scale;
            height = photo.getHeight() * scale;
            photoBounds.set(left, top, left + width, top + height);
            canvas.drawBitmap(photo, null, photoBounds, imagePaint);
            canvas.save();
            canvas.translate(left, top);
            canvas.clipRect(0, 0, width, height);
        }
        drawCorners(canvas, width, height);
        drawBoxes(canvas, width, height);
        if (photo != null) canvas.restore();
    }

    private void drawBoxes(Canvas canvas, float width, float height) {
        int color = 0xff97dbfa;
        for (YoloCards.Box detection : boxes) {
            float left = detection.left() * width;
            float top = detection.top() * height;
            float right = detection.right() * width;
            float bottom = detection.bottom() * height;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 * density);
            paint.setColor(color);
            box.set(left, top, right, bottom);
            canvas.drawRoundRect(box, 3 * density, 3 * density, paint);
            drawLabel(canvas, Game.cardName(detection.card()), (left + right) / 2, bottom, color, width, height);
        }
    }

    private void drawCorners(Canvas canvas, float width, float height) {
        for (CardLocator.Corner corner : corners) {
            int card = corner.card();
            int bit = card < 0 ? 0 : 1 << card;
            int color = card < 0 ? 0xffeeeeee : (played & bit) == 0 ? 0xffffc64d : 0xff86e5bd;
            float x = corner.x() * width;
            float y = corner.y() * height;
            float span = corner.span() * width;
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(2.3f * density);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(color);
            if (corner.outside() != 0) {
                drawCorner(canvas, corner, span, width, height);
            } else {
                canvas.save();
                canvas.rotate((float) -Math.toDegrees(Math.atan2(corner.downX(), corner.downY())), x, y);
                box.set(x - span * .34f, y - span * .57f, x + span * .34f, y + span * .57f);
                canvas.drawRoundRect(box, 4 * density, 4 * density, paint);
                canvas.restore();
            }
            if (card >= 0) drawLabel(canvas, Game.cardName(card), x, y + span * .60f, color, width, height);
        }
    }

    private void drawCorner(Canvas canvas, CardLocator.Corner corner, float span, float width, float height) {
        float x = corner.edgeX() * width;
        float y = corner.edgeY() * height;
        float length = span * .82f;
        canvas.drawLine(x, y, x + corner.downX() * length, y + corner.downY() * length, paint);
        canvas.drawLine(x, y, x - corner.outside() * corner.downY() * length,
                y + corner.outside() * corner.downX() * length, paint);
    }

    private void drawLabel(Canvas canvas, String caption, float x, float y, int color, float width, float height) {
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(13 * density);
        float halfWidth = paint.measureText(caption) / 2 + 6 * density;
        float labelHeight = 19 * density;
        x = Math.max(halfWidth, Math.min(width - halfWidth, x));
        y = Math.min(height - labelHeight, y);
        box.set(x - halfWidth, y, x + halfWidth, y + labelHeight);
        paint.setColor(0xee182e25);
        canvas.drawRoundRect(box, 5 * density, 5 * density, paint);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(color);
        canvas.drawText(caption, x, y + labelHeight / 2 - (paint.ascent() + paint.descent()) / 2, paint);
    }
}
