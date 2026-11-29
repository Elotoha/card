package fr.elotoha.coinche;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.util.List;
import java.util.Collections;

final class CardOverlay extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final float density;
    private List<CardLocator.Corner> corners = Collections.emptyList();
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

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int labelled = 0;
        for (CardLocator.Corner corner : corners) {
            int card = corner.card();
            int bit = card < 0 ? 0 : 1 << card;
            int color = card < 0 ? 0xffeeeeee : (played & bit) == 0 ? 0xffffc64d : 0xff86e5bd;
            float x = corner.x() * getWidth();
            float y = corner.y() * getHeight();
            float span = corner.span() * getWidth();
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(2.3f * density);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(color);
            if (corner.outside() != 0) {
                drawCorner(canvas, corner, span);
            } else {
                canvas.save();
                canvas.rotate((float) -Math.toDegrees(Math.atan2(corner.downX(), corner.downY())), x, y);
                box.set(x - span * .34f, y - span * .57f, x + span * .34f, y + span * .57f);
                canvas.drawRoundRect(box, 4 * density, 4 * density, paint);
                canvas.restore();
            }
            if (card >= 0 && (labelled & bit) == 0) {
                drawLabel(canvas, Game.cardName(card), x, y + span * .60f, color);
                labelled |= bit;
            }
        }
    }

    private void drawCorner(Canvas canvas, CardLocator.Corner corner, float span) {
        float x = corner.edgeX() * getWidth();
        float y = corner.edgeY() * getHeight();
        float length = span * .82f;
        canvas.drawLine(x, y, x + corner.downX() * length, y + corner.downY() * length, paint);
        canvas.drawLine(x, y, x - corner.outside() * corner.downY() * length,
                y + corner.outside() * corner.downX() * length, paint);
    }

    private void drawLabel(Canvas canvas, String caption, float x, float y, int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(13 * density);
        float halfWidth = paint.measureText(caption) / 2 + 6 * density;
        float height = 19 * density;
        x = Math.max(halfWidth, Math.min(getWidth() - halfWidth, x));
        y = Math.min(getHeight() - height, y);
        box.set(x - halfWidth, y, x + halfWidth, y + height);
        paint.setColor(0xee182e25);
        canvas.drawRoundRect(box, 5 * density, 5 * density, paint);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(color);
        canvas.drawText(caption, x, y + height / 2 - (paint.ascent() + paint.descent()) / 2, paint);
    }
}
