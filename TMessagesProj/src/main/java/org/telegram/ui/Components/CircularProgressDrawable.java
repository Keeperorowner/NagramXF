package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;

import com.google.android.material.loadingindicator.LoadingIndicator;

import org.telegram.messenger.AndroidUtilities;

public class CircularProgressDrawable extends Drawable implements Drawable.Callback {

    public static final int STYLE_CLASSIC = 0;
    public static final int STYLE_M3_LOADING = 1;

    public float size = AndroidUtilities.dp(18);
    public float thickness = AndroidUtilities.dp(2.25f);

    private int currentStyle = STYLE_CLASSIC;
    private int currentColor = 0xffffffff;
    private LoadingIndicator m3IndicatorView;
    private Drawable m3Drawable;
    private boolean updatingM3Visibility;
    private long lastDrawTime;

    public CircularProgressDrawable() {
        this(0xffffffff);
    }

    public CircularProgressDrawable(int color) {
        this.currentColor = color;
        setStyle(STYLE_M3_LOADING, AndroidUtilities.getActivity());
        setColor(color);
    }

    public CircularProgressDrawable(float size, float thickness, int color) {
        this.size = size;
        this.thickness = thickness;
        this.currentColor = color;
        setStyle(STYLE_M3_LOADING, AndroidUtilities.getActivity());
        setColor(color);
    }

    public void setStyle(int style, @Nullable Context context) {
        if (currentStyle == style && (style != STYLE_M3_LOADING || m3Drawable != null)) {
            return;
        }
        Drawable oldM3 = m3Drawable;
        currentStyle = style;
        if (style == STYLE_M3_LOADING && context != null) {
            if (m3IndicatorView == null) {
                m3IndicatorView = new LoadingIndicator(context);
                m3IndicatorView.setContainerColor(Color.TRANSPARENT);
            }
            m3IndicatorView.setIndicatorSize(Math.max(1, (int) size));
            m3IndicatorView.setIndicatorColor(currentColor);
            m3Drawable = m3IndicatorView.getDrawable();
            if (m3Drawable != null) {
                m3Drawable.setCallback(this);
                forceUpdateM3Visibility();
                if (!getBounds().isEmpty()) {
                    updateM3Bounds(getBounds());
                }
            }
        } else {
            m3Drawable = null;
            m3IndicatorView = null;
        }
        if (oldM3 != null && oldM3 != m3Drawable) {
            oldM3.setVisible(false, false);
            oldM3.setCallback(null);
        }
        invalidateSelf();
    }

    private long start = -1;
    public static final FastOutSlowInInterpolator interpolator = new FastOutSlowInInterpolator();
    private final float[] segment = new float[2];

    private void updateSegment() {
        final long now = SystemClock.elapsedRealtime();
        final long t = (now - start) % 5400;
        getSegments(t, segment);
    }

    public static void getSegments(float t, float[] segments) {
        segments[0] = Math.max(0, 1520 * t / 5400f - 20);
        segments[1] = 1520 * t / 5400f;
        for (int i = 0; i < 4; ++i) {
            segments[1] += interpolator.getInterpolation((t - i * 1350) / 667f) * 250;
            segments[0] += interpolator.getInterpolation((t - (667 + i * 1350)) / 667f) * 250;
        }
    }

    private final Paint paint = new Paint(); {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    private float angleOffset;
    private final RectF bounds = new RectF();

    @Override
    public void draw(@NonNull Canvas canvas) {
        if (currentStyle == STYLE_M3_LOADING && m3Drawable != null) {
            lastDrawTime = SystemClock.elapsedRealtime();
            ensureManualDrawVisible();
            updateM3Visibility(false);
            m3Drawable.draw(canvas);
            return;
        }
        if (start < 0) {
            start = SystemClock.elapsedRealtime();
        }
        updateSegment();
        canvas.drawArc(
            bounds,
            angleOffset + segment[0],
            segment[1] - segment[0],
            false,
            paint
        );
        invalidateSelf();
    }

    public void reset() {
        start = -1;
    }

    public void setAngleOffset(float angleOffset) {
        this.angleOffset = angleOffset;
    }

    @Override
    public void setBounds(int left, int top, int right, int bottom) {
        super.setBounds(left, top, right, bottom);
        int width = right - left, height = bottom - top;
        bounds.set(
            left + (width - thickness / 2f - size) / 2f,
            top + (height - thickness / 2f - size) / 2f,
            left + (width + thickness / 2f + size) / 2f,
            top + (height + thickness / 2f + size) / 2f
        );
        paint.setStrokeWidth(thickness);
        updateM3Bounds(getBounds());
    }

    private void updateM3Bounds(Rect rect) {
        if (m3Drawable != null) {
            int s = Math.max(1, (int) size);
            int l = rect.left + (rect.width() - s) / 2;
            int t = rect.top + (rect.height() - s) / 2;
            m3Drawable.setBounds(l, t, l + s, t + s);
        }
    }

    public void setColor(int color) {
        currentColor = color;
        paint.setColor(color);
        if (m3IndicatorView != null) {
            m3IndicatorView.setIndicatorColor(color);
        }
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        if (m3Drawable != null) {
            m3Drawable.setAlpha(alpha);
        }
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        if (m3Drawable != null) {
            m3Drawable.setColorFilter(colorFilter);
        }
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSPARENT;
    }

    @Override
    public int getIntrinsicWidth() {
        return (int) (size + thickness);
    }

    @Override
    public int getIntrinsicHeight() {
        return (int) (size + thickness);
    }

    @Override
    public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        updateM3Visibility(restart);
        return changed;
    }

    @Override
    public void invalidateDrawable(@NonNull Drawable who) {
        invalidateSelf();
    }

    @Override
    public void invalidateSelf() {
        super.invalidateSelf();
        if (!updatingM3Visibility && getCallback() == null && SystemClock.elapsedRealtime() - lastDrawTime > 1000L) {
            stopM3Drawables();
        }
    }

    @Override
    public void scheduleDrawable(@NonNull Drawable who, @NonNull Runnable what, long when) {
        scheduleSelf(what, when);
    }

    @Override
    public void unscheduleDrawable(@NonNull Drawable who, @NonNull Runnable what) {
        unscheduleSelf(what);
    }

    private void updateM3Visibility(boolean restart) {
        boolean visible = isVisible();
        updatingM3Visibility = true;
        if (m3Drawable != null && (m3Drawable.isVisible() != visible || restart)) {
            m3Drawable.setVisible(visible, restart && visible);
        }
        updatingM3Visibility = false;
    }

    private void forceUpdateM3Visibility() {
        boolean visible = isVisible();
        updatingM3Visibility = true;
        if (m3Drawable != null) {
            m3Drawable.setVisible(visible, false);
        }
        updatingM3Visibility = false;
    }

    private void stopM3Drawables() {
        if (m3Drawable != null && m3Drawable.isVisible()) {
            m3Drawable.setVisible(false, false);
        }
    }

    private void ensureManualDrawVisible() {
        if (getCallback() == null && !isVisible()) {
            setVisible(true, false);
        }
    }
}
