package com.caf.fmradio;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Wavy "cookie" shaped backdrop for the big frequency read-out. It slowly rotates while
 * the radio is playing and turns dim when it is off.
 */
public class WaveBlobView extends View {

    private static final int LOBES = 11;
    private static final float AMPLITUDE = 0.055f;
    private static final int SEGMENTS = 240;
    private static final long ROTATION_MS = 60000L;

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mPath = new Path();
    private final int mColorOn;
    private final int mColorOff;

    private ValueAnimator mSpin;
    private float mRotation;
    private boolean mActive;

    public WaveBlobView(Context context) {
        this(context, null);
    }

    public WaveBlobView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public WaveBlobView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        mColorOn = context.getColor(R.color.fm2_blob);
        mColorOff = context.getColor(R.color.fm2_blob_off);
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setColor(mColorOff);
    }

    public void setActive(boolean active) {
        if (mActive == active) {
            return;
        }
        mActive = active;
        mPaint.setColor(active ? mColorOn : mColorOff);
        if (active) {
            startSpin();
        } else {
            stopSpin();
        }
        invalidate();
    }

    private void startSpin() {
        if (mSpin != null || !isAttachedToWindow()) {
            return;
        }
        mSpin = ValueAnimator.ofFloat(mRotation, mRotation + 360f);
        mSpin.setDuration(ROTATION_MS);
        mSpin.setInterpolator(new LinearInterpolator());
        mSpin.setRepeatCount(ValueAnimator.INFINITE);
        mSpin.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                mRotation = ((Float) animation.getAnimatedValue()) % 360f;
                invalidate();
            }
        });
        mSpin.start();
    }

    private void stopSpin() {
        if (mSpin != null) {
            mSpin.cancel();
            mSpin = null;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (mActive) {
            startSpin();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopSpin();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        buildPath(w, h);
    }

    private void buildPath(int w, int h) {
        mPath.reset();
        final float cx = w / 2f;
        final float cy = h / 2f;
        final float base = Math.min(w, h) / 2f / (1f + AMPLITUDE);
        for (int i = 0; i <= SEGMENTS; i++) {
            final double a = 2.0 * Math.PI * i / SEGMENTS;
            final float r = base * (1f + AMPLITUDE * (float) Math.cos(LOBES * a));
            final float x = cx + r * (float) Math.cos(a);
            final float y = cy + r * (float) Math.sin(a);
            if (i == 0) {
                mPath.moveTo(x, y);
            } else {
                mPath.lineTo(x, y);
            }
        }
        mPath.close();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.save();
        canvas.rotate(mRotation, getWidth() / 2f, getHeight() / 2f);
        canvas.drawPath(mPath, mPaint);
        canvas.restore();
    }
}
