package dev.rohit.phoneagents;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/** Pre-built 24dp vector line icons with zero draw-time allocations. */
final class Symbol extends Drawable {
    private final int size;
    private final Paint strokePen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path strokePath = new Path();
    private final Path fillPath = new Path();
    private boolean hasStroke;
    private boolean hasFill;
    private float angle;

    Symbol(String name, int color, int size) {
        this.size = size;
        strokePen.setColor(color);
        strokePen.setStyle(Paint.Style.STROKE);
        strokePen.setStrokeCap(Paint.Cap.ROUND);
        strokePen.setStrokeJoin(Paint.Join.ROUND);
        strokePen.setStrokeWidth(1.85f);

        fillPen.setColor(color);
        fillPen.setStyle(Paint.Style.FILL);

        buildGeometry(name);
        setBounds(0, 0, size, size);
    }

    void setAngle(float degrees) {
        if (angle != degrees) {
            angle = degrees;
            invalidateSelf();
        }
    }

    private void buildGeometry(String name) {
        switch (name) {
            case "close":
                line(6, 6, 18, 18);
                line(18, 6, 6, 18);
                break;
            case "settings":
                for (int y = 6; y <= 18; y += 6) {
                    int x = y == 12 ? 15 : 9;
                    line(3, y, x - 2.5f, y);
                    line(x + 2.5f, y, 21, y);
                    strokeCircle(x, y, 2.4f);
                }
                break;
            case "refresh":
                strokePath.addArc(4, 4, 20, 20, -30, 304);
                strokePath.moveTo(20, 3);
                strokePath.lineTo(20, 9);
                strokePath.lineTo(14, 9);
                hasStroke = true;
                break;
            case "restart":
                strokePath.addArc(4.2f, 4.2f, 19.8f, 19.8f, -45, 290);
                strokePath.moveTo(19.5f, 3.8f);
                strokePath.lineTo(19.5f, 9.2f);
                strokePath.lineTo(14.1f, 9.2f);
                hasStroke = true;
                break;
            case "more":
                for (int x = 5; x <= 19; x += 7) {
                    fillPath.addCircle(x, 12, 1.65f, Path.Direction.CW);
                }
                hasFill = true;
                break;
            case "terminal":
                strokePath.moveTo(4, 6);
                strokePath.lineTo(10.5f, 12);
                strokePath.lineTo(4, 18);
                line(12.5f, 18, 20.5f, 18);
                hasStroke = true;
                break;
            case "stop":
                fillPath.addRoundRect(5.5f, 5.5f, 18.5f, 18.5f, 3f, 3f, Path.Direction.CW);
                hasFill = true;
                break;
            case "open":
                line(5, 19, 18, 6);
                strokePath.moveTo(7, 6);
                strokePath.lineTo(18, 6);
                strokePath.lineTo(18, 17);
                hasStroke = true;
                break;
            case "next":
                strokePath.moveTo(9, 5);
                strokePath.lineTo(16, 12);
                strokePath.lineTo(9, 19);
                hasStroke = true;
                break;
            case "pin":
                strokePath.addRoundRect(3, 3, 10, 10, 1.8f, 1.8f, Path.Direction.CW);
                strokePath.addRoundRect(14, 3, 21, 10, 1.8f, 1.8f, Path.Direction.CW);
                strokePath.addRoundRect(3, 14, 10, 21, 1.8f, 1.8f, Path.Direction.CW);
                line(14, 17.5f, 21, 17.5f);
                line(17.5f, 14, 17.5f, 21);
                hasStroke = true;
                break;
            case "phone":
                strokePath.addRoundRect(5, 2, 19, 22, 3f, 3f, Path.Direction.CW);
                line(10, 18.5f, 14, 18.5f);
                hasStroke = true;
                break;
            case "starred":
            case "star":
                Path star = new Path();
                for (int i = 0; i < 10; i++) {
                    double theta = Math.PI * (i * 0.2 - 0.5);
                    float radius = (i % 2 == 0) ? 9.4f : 4.8f;
                    float x = 12f + radius * (float) Math.cos(theta);
                    float y = 12f + radius * (float) Math.sin(theta);
                    if (i == 0) star.moveTo(x, y);
                    else star.lineTo(x, y);
                }
                star.close();
                strokePath.addPath(star);
                hasStroke = true;
                if ("starred".equals(name)) {
                    fillPath.addPath(star);
                    hasFill = true;
                }
                break;
            case "dot":
                fillPath.addCircle(12, 12, 8f, Path.Direction.CW);
                hasFill = true;
                break;
            case "start":
                fillPath.moveTo(6.5f, 4.5f);
                fillPath.lineTo(19.5f, 12f);
                fillPath.lineTo(6.5f, 19.5f);
                fillPath.close();
                hasFill = true;
                break;
            case "copy":
                strokePath.addRoundRect(8.5f, 8.5f, 19.5f, 19.5f, 2.2f, 2.2f, Path.Direction.CW);
                strokePath.moveTo(15.5f, 8.5f);
                strokePath.lineTo(15.5f, 6.3f);
                strokePath.quadTo(15.5f, 4.5f, 13.7f, 4.5f);
                strokePath.lineTo(6.3f, 4.5f);
                strokePath.quadTo(4.5f, 4.5f, 4.5f, 6.3f);
                strokePath.lineTo(4.5f, 13.7f);
                strokePath.quadTo(4.5f, 15.5f, 6.3f, 15.5f);
                strokePath.lineTo(8.5f, 15.5f);
                hasStroke = true;
                break;
            case "check":
                strokePath.moveTo(4.8f, 12.6f);
                strokePath.lineTo(9.8f, 17.4f);
                strokePath.lineTo(19.2f, 7.2f);
                hasStroke = true;
                break;
            case "alert":
                strokeCircle(12, 12, 9.2f);
                line(12, 7.6f, 12, 12.8f);
                fillPath.addCircle(12, 16.3f, 1.15f, Path.Direction.CW);
                hasFill = true;
                break;
            case "lock":
                strokePath.addRoundRect(5.5f, 11f, 18.5f, 20.5f, 2.4f, 2.4f, Path.Direction.CW);
                strokePath.moveTo(8.2f, 11f);
                strokePath.lineTo(8.2f, 7.8f);
                strokePath.addArc(8.2f, 4f, 15.8f, 11.6f, 180f, 180f);
                strokePath.lineTo(15.8f, 11f);
                hasStroke = true;
                break;
            case "resume":
                strokePath.addArc(4.5f, 4.5f, 19.5f, 19.5f, -150f, 295f);
                strokePath.moveTo(4.2f, 5.4f);
                strokePath.lineTo(4.6f, 10.2f);
                strokePath.lineTo(9.4f, 9.4f);
                strokePath.moveTo(12f, 8.2f);
                strokePath.lineTo(12f, 12.2f);
                strokePath.lineTo(15.1f, 14f);
                hasStroke = true;
                break;
            case "plus":
                line(12, 5, 12, 19);
                line(5, 12, 19, 12);
                break;
            case "battery":
                strokePath.addRoundRect(2.8f, 6.8f, 18.8f, 17.2f, 2.2f, 2.2f, Path.Direction.CW);
                line(21.2f, 10f, 21.2f, 14f);
                strokePath.moveTo(11.4f, 9.2f);
                strokePath.lineTo(8.8f, 12.2f);
                strokePath.lineTo(11.4f, 12.2f);
                strokePath.lineTo(10.2f, 15f);
                strokePath.lineTo(12.8f, 12f);
                hasStroke = true;
                break;
            case "power":
                strokePath.addArc(4.8f, 4.8f, 19.2f, 19.2f, -55f, 290f);
                line(12f, 3.5f, 12f, 11.5f);
                hasStroke = true;
                break;
            default:
                strokeCircle(12, 12, 7f);
                break;
        }
    }

    private void line(float x1, float y1, float x2, float y2) {
        strokePath.moveTo(x1, y1);
        strokePath.lineTo(x2, y2);
        hasStroke = true;
    }

    private void strokeCircle(float cx, float cy, float r) {
        strokePath.addCircle(cx, cy, r, Path.Direction.CW);
        hasStroke = true;
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        c.save();
        c.translate(b.left, b.top);
        c.scale(b.width() / 24f, b.height() / 24f);
        if (angle != 0f) {
            c.rotate(angle, 12f, 12f);
        }
        if (hasFill) c.drawPath(fillPath, fillPen);
        if (hasStroke) c.drawPath(strokePath, strokePen);
        c.restore();
    }

    @Override
    public int getIntrinsicWidth() {
        return size;
    }

    @Override
    public int getIntrinsicHeight() {
        return size;
    }

    @Override
    public void setAlpha(int alpha) {
        strokePen.setAlpha(alpha);
        fillPen.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
        strokePen.setColorFilter(filter);
        fillPen.setColorFilter(filter);
        invalidateSelf();
    }

    @Override
    @SuppressWarnings("deprecation")
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
