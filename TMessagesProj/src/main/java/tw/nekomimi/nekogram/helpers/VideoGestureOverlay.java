package tw.nekomimi.nekogram.helpers;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.View;

/**
 * 手势反馈浮层：滑动调亮度/音量时显示图标与进度条，调进度时显示时间文字。
 *
 * <p>直接画在 PhotoViewer 的 containerView 里，因此不额外创建窗口，也不需要悬浮窗权限。
 */
public final class VideoGestureOverlay extends View {

    /** 调亮度。 */
    public static final int KIND_BRIGHTNESS = 0;
    /** 调音量。 */
    public static final int KIND_VOLUME = 1;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();
    private final float unit;

    private int kind = KIND_BRIGHTNESS;
    private float progress;
    private String text;

    public VideoGestureOverlay(Context context, float density) {
        super(context);
        this.unit = density;
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(0xFFFFFFFF);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setColor(0xFFFFFFFF);
        textPaint.setColor(0xFFFFFFFF);
        textPaint.setTextSize(unit * 15.0f);
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    /** 显示一行文字（调进度时的时间、切换视频的提示）。 */
    public void showText(String value) {
        this.text = value;
        requestLayout();
        invalidate();
    }

    /** 显示亮度/音量进度条。 */
    public void showMeter(int meterKind, float value) {
        this.text = null;
        this.kind = meterKind;
        this.progress = VideoGestureState.clamp(value, 0.0f, 1.0f);
        requestLayout();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float width;
        float height;
        if (text != null) {
            width = unit * 20.0f * 2.0f + textPaint.measureText(text);
            height = unit * 11.0f * 2.0f + unit * 18.0f;
        } else {
            width = unit * 20.0f * 2.0f + unit * 22.0f + unit * 10.0f + unit * 84.0f;
            height = unit * 11.0f * 2.0f + unit * 22.0f;
        }
        setMeasuredDimension(Math.round(width), Math.round(height));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float width = getWidth();
        float height = getHeight();
        if (text != null) {
            Paint.FontMetrics metrics = textPaint.getFontMetrics();
            canvas.drawText(text, width * 0.5f,
                    height * 0.5f - (metrics.ascent + metrics.descent) * 0.5f, textPaint);
            return;
        }
        float iconSize = unit * 22.0f;
        float left = unit * 20.0f;
        float centerY = height * 0.5f;
        float top = centerY - iconSize * 0.5f;
        if (kind == KIND_BRIGHTNESS) {
            drawSun(canvas, left, top, iconSize);
        } else {
            drawSpeaker(canvas, left, top, iconSize);
        }
        float barLeft = left + iconSize + unit * 10.0f;
        float barWidth = unit * 84.0f;
        float barHeight = unit * 4.0f;
        float radius = barHeight * 0.5f;
        float barTop = centerY - radius;
        float barBottom = centerY + radius;
        fillPaint.setColor(0x4DFFFFFF);
        rect.set(barLeft, barTop, barLeft + barWidth, barBottom);
        canvas.drawRoundRect(rect, radius, radius, fillPaint);
        fillPaint.setColor(0xFFFFFFFF);
        float filled = barWidth * progress;
        if (filled > barHeight) {
            rect.set(barLeft, barTop, barLeft + filled, barBottom);
            canvas.drawRoundRect(rect, radius, radius, fillPaint);
        } else if (filled > 0.0f) {
            canvas.drawCircle(barLeft + radius, centerY, radius, fillPaint);
        }
    }

    /** 画太阳图标（亮度）。 */
    private void drawSun(Canvas canvas, float left, float top, float size) {
        float radius = size * 0.5f;
        float centerX = left + radius;
        float centerY = top + radius;
        float core = size * 0.3f;
        float rayOuter = core * 1.45f;
        float rayInner = size * 0.48f;
        strokePaint.setColor(0xFFFFFFFF);
        for (int i = 0; i < 8; i++) {
            float degrees = i * 45.0f;
            boolean bright = degrees <= 90.0f || degrees >= 270.0f;
            double radians = Math.toRadians(degrees);
            if (bright) {
                strokePaint.setAlpha(255);
                strokePaint.setStrokeWidth(size * 0.085f);
            } else {
                strokePaint.setAlpha(120);
                strokePaint.setStrokeWidth(size * 0.055f);
            }
            canvas.drawLine(
                    centerX + (float) Math.cos(radians) * rayOuter,
                    centerY + (float) Math.sin(radians) * rayOuter,
                    centerX + (float) Math.cos(radians) * rayInner,
                    centerY + (float) Math.sin(radians) * rayInner,
                    strokePaint);
        }
        fillPaint.setColor(0xFFFFFFFF);
        rect.set(centerX - core, centerY - core, centerX + core, centerY + core);
        canvas.drawArc(rect, 90.0f, 180.0f, true, fillPaint);
        strokePaint.setAlpha(255);
        strokePaint.setStrokeWidth(size * 0.055f);
        canvas.drawArc(rect, 0.0f, 360.0f, false, strokePaint);
    }

    /** 画喇叭图标（音量）。 */
    private void drawSpeaker(Canvas canvas, float left, float top, float size) {
        float radius = size * 0.5f;
        float centerY = top + radius;
        fillPaint.setColor(0xFFFFFFFF);
        path.reset();
        float bodyLeft = left + size * 0.08f;
        float halfBody = size * 0.1f;
        float bodyTop = centerY - halfBody;
        float bodyBottom = centerY + halfBody;
        path.moveTo(bodyLeft, bodyTop);
        float coneLeft = left + size * 0.26f;
        path.lineTo(coneLeft, bodyTop);
        float coneTip = left + size * 0.44f;
        float coneHalf = size * 0.26f;
        path.lineTo(coneTip, centerY - coneHalf);
        path.lineTo(coneTip, centerY + coneHalf);
        path.lineTo(coneLeft, bodyBottom);
        path.lineTo(bodyLeft, bodyBottom);
        path.close();
        canvas.drawPath(path, fillPaint);

        strokePaint.setColor(0xFFFFFFFF);
        strokePaint.setAlpha(255);
        strokePaint.setStrokeWidth(size * 0.06f);
        float arcCenterX = left + radius;
        if (progress <= 0.001f) {
            float crossHalf = size * 0.16f;
            float crossRight = arcCenterX + coneHalf;
            canvas.drawLine(arcCenterX, centerY - crossHalf, crossRight, centerY + crossHalf, strokePaint);
            canvas.drawLine(arcCenterX, centerY + crossHalf, crossRight, centerY - crossHalf, strokePaint);
            return;
        }
        float innerRadius = size * 0.11f;
        rect.set(arcCenterX - innerRadius, centerY - innerRadius,
                arcCenterX + innerRadius, centerY + innerRadius);
        canvas.drawArc(rect, -50.0f, 100.0f, false, strokePaint);
        float outerRadius = size * 0.25f;
        rect.set(arcCenterX - outerRadius, centerY - outerRadius,
                arcCenterX + outerRadius, centerY + outerRadius);
        strokePaint.setAlpha(progress > 0.34f ? 255 : 110);
        canvas.drawArc(rect, -50.0f, 100.0f, false, strokePaint);
        strokePaint.setAlpha(255);
    }

    /**
     * 右下角的"模块/原生手势"切换按钮。
     *
     * <p>点一下在"启用手势"和"交还原生"之间切换，选择持久化在配置里。
     */
    public static final class ToggleView extends View {

        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final float unit;

        private Runnable onToggle;
        private boolean activeMode = true;

        public ToggleView(Context context, float density) {
            super(context);
            this.unit = density;
            setClickable(true);
            setFocusable(false);
            setBackground(null);
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(0xFFFFFFFF);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
            strokePaint.setColor(0xFFFFFFFF);
        }

        public void setOnToggle(Runnable runnable) {
            this.onToggle = runnable;
        }

        /** 切换图标表现：true 表示手势生效，false 表示已交还原生。 */
        public void setActiveMode(boolean active) {
            this.activeMode = active;
            invalidate();
        }

        @Override
        public boolean performClick() {
            super.performClick();
            if (onToggle != null) {
                onToggle.run();
            }
            return true;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int size = Math.round(unit * 40.0f);
            setMeasuredDimension(size, size);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            drawFallback(canvas);
        }

        /**
         * 用 Path 直接画图标，不依赖位图资源。
         *
         * <p>外层是一个圆角矩形代表播放器，右侧叠加双向箭头（手势生效）
         * 或一只手掌（已暂停）。
         */
        private void drawFallback(Canvas canvas) {
            float size = unit * 22.0f;
            float half = size * 0.5f;
            float left = getWidth() * 0.5f - half;
            float top = getHeight() * 0.5f - half;
            float bottom = top + size * 0.72f;
            float right = left + size * 0.68f;
            float corner = size * 0.17f;
            strokePaint.setStrokeWidth(unit * 2.0f);
            path.reset();
            path.moveTo(right, top + (bottom - top) * 0.5f);
            path.lineTo(right, top + corner);
            path.quadTo(right, top, right - corner, top);
            path.lineTo(left + corner, top);
            path.quadTo(left, top, left, top + corner);
            path.lineTo(left, bottom - corner);
            path.quadTo(left, bottom, left + corner, bottom);
            path.lineTo(left + (right - left) * 0.62f, bottom);
            canvas.drawPath(path, strokePaint);
            if (activeMode) {
                drawSwapArrow(canvas, right, bottom, size);
            } else {
                drawHand(canvas, right, bottom, size);
            }
        }

        /** 双向箭头：表示手势模式生效。 */
        private void drawSwapArrow(Canvas canvas, float right, float bottom, float size) {
            float centerX = right + size * 0.1f;
            float centerY = bottom - size * 0.04f;
            float halfSpan = size * 0.27f;
            float arrow = size * 0.13f;
            strokePaint.setStrokeWidth(unit * 1.8f);
            canvas.drawLine(centerX - halfSpan + arrow, centerY,
                    centerX + halfSpan - arrow, centerY, strokePaint);
            path.reset();
            path.moveTo(centerX - halfSpan, centerY);
            path.lineTo(centerX - halfSpan + arrow, centerY - size * 0.1f);
            path.lineTo(centerX - halfSpan + arrow, centerY + size * 0.1f);
            path.close();
            canvas.drawPath(path, fillPaint);
            path.reset();
            path.moveTo(centerX + halfSpan, centerY);
            path.lineTo(centerX + halfSpan - arrow, centerY - size * 0.1f);
            path.lineTo(centerX + halfSpan - arrow, centerY + size * 0.1f);
            path.close();
            canvas.drawPath(path, fillPaint);
        }

        /** 手掌：表示已交还原生手势。 */
        private void drawHand(Canvas canvas, float right, float bottom, float size) {
            float centerX = right + size * 0.15f;
            float handTop = bottom - size * 0.62f;
            float handBottom = bottom - size * 0.08f;
            strokePaint.setStrokeWidth(unit * 1.7f);
            canvas.drawLine(centerX, handTop, centerX, handBottom, strokePaint);
            canvas.drawLine(centerX - size * 0.12f, handBottom,
                    centerX + size * 0.12f, handBottom, strokePaint);
        }
    }
}
