package com.caf.fmradio;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.OverScroller;

import java.util.Locale;

/**
 * Horizontal tuning dial: a strip of ticks that is dragged under a fixed centre indicator.
 * All frequencies are in kHz, like the rest of the app.
 */
public class FrequencyDialView extends View {

    public interface Listener {
        /** Called while the dial moves (finger down or flinging). */
        void onPreview(int kHz);

        /** Called once the dial has settled on a station frequency. */
        void onCommit(int kHz);
    }

    private static final float DP_PER_MHZ = 76f;

    private final Paint mTickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mLabelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mIndicatorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final OverScroller mScroller;

    private final float mDensity;
    private final float mPxPerKHz;
    private final int mMinFling;
    private final int mMaxFling;

    private int mMin = 87500;
    private int mMax = 108000;
    private int mStep = 100;
    private float mValue = 98100f;

    private boolean mDragging;
    private boolean mFlinging;
    private float mLastX;
    private VelocityTracker mVelocity;
    private Listener mListener;

    public FrequencyDialView(Context context) {
        this(context, null);
    }

    public FrequencyDialView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public FrequencyDialView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        mDensity = context.getResources().getDisplayMetrics().density;
        mPxPerKHz = DP_PER_MHZ * mDensity / 1000f;
        ViewConfiguration vc = ViewConfiguration.get(context);
        mMinFling = vc.getScaledMinimumFlingVelocity();
        mMaxFling = vc.getScaledMaximumFlingVelocity();
        mScroller = new OverScroller(context);

        mTickPaint.setColor(context.getColor(R.color.fm2_tick));
        mTickPaint.setStrokeWidth(1.5f * mDensity);
        mTickPaint.setStrokeCap(Paint.Cap.ROUND);

        mLabelPaint.setColor(context.getColor(R.color.fm2_tick));
        mLabelPaint.setTextSize(11f * context.getResources().getDisplayMetrics().scaledDensity);
        mLabelPaint.setTextAlign(Paint.Align.CENTER);

        mIndicatorPaint.setColor(context.getColor(R.color.fm2_primary));
        mIndicatorPaint.setStrokeWidth(3.5f * mDensity);
        mIndicatorPaint.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setListener(Listener listener) {
        mListener = listener;
    }

    /** Sets the tunable range and the distance between two stations (all in kHz). */
    public void setRange(int minKHz, int maxKHz, int stepKHz) {
        if (maxKHz <= minKHz || stepKHz <= 0) {
            return;
        }
        mMin = minKHz;
        mMax = maxKHz;
        mStep = stepKHz;
        mValue = clamp(mValue);
        invalidate();
    }

    /** Moves the dial to a frequency, unless the user is currently touching it. */
    public void setValue(int kHz) {
        if (mDragging || mFlinging) {
            return;
        }
        mValue = clamp(kHz);
        invalidate();
    }

    public boolean isUserInteracting() {
        return mDragging || mFlinging;
    }

    private float clamp(float v) {
        return Math.max(mMin, Math.min(mMax, v));
    }

    private int snap(float v) {
        int idx = Math.round((v - mMin) / (float) mStep);
        int f = mMin + idx * mStep;
        return (int) clamp(f);
    }

    private float dp(float v) {
        return v * mDensity;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        final int w = getWidth();
        final int h = getHeight();
        if (w == 0 || h == 0) {
            return;
        }
        final float cx = w / 2f;
        final float visibleKHz = w / mPxPerKHz;
        final float baseY = h - dp(10);
        final float labelPad = dp(8);

        int first = (int) Math.floor((mValue - visibleKHz / 2f - mMin) / mStep) - 1;
        if (first < 0) {
            first = 0;
        }
        for (int i = first; ; i++) {
            final int f = mMin + i * mStep;
            if (f > mMax) {
                break;
            }
            final float x = cx + (f - mValue) * mPxPerKHz;
            if (x > w + labelPad) {
                break;
            }
            if (x < -labelPad) {
                continue;
            }
            final boolean major = f % 1000 == 0;
            final boolean mid = f % 500 == 0;
            final float len = major ? dp(18) : (mid ? dp(14) : dp(10));
            canvas.drawLine(x, baseY, x, baseY - len, mTickPaint);
            if (major) {
                canvas.drawText(String.format(Locale.US, "%d", f / 1000), x,
                        baseY - len - dp(6), mLabelPaint);
            }
        }

        canvas.drawLine(cx, dp(10), cx, h - dp(8), mIndicatorPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) {
            return false;
        }
        if (mVelocity == null) {
            mVelocity = VelocityTracker.obtain();
        }
        mVelocity.addMovement(e);

        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mScroller.forceFinished(true);
                mFlinging = false;
                mDragging = true;
                mLastX = e.getX();
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                return true;

            case MotionEvent.ACTION_MOVE: {
                final float dx = e.getX() - mLastX;
                mLastX = e.getX();
                mValue = clamp(mValue - dx / mPxPerKHz);
                invalidate();
                notifyPreview();
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                mVelocity.computeCurrentVelocity(1000, mMaxFling);
                final float vx = mVelocity.getXVelocity();
                mVelocity.recycle();
                mVelocity = null;
                mDragging = false;
                if (e.getActionMasked() == MotionEvent.ACTION_UP && Math.abs(vx) > mMinFling * 2) {
                    startFling(vx);
                } else {
                    commit();
                }
                return true;
            }
            default:
                return true;
        }
    }

    private void startFling(float velocityX) {
        final int pos = Math.round((mValue - mMin) * mPxPerKHz);
        final int max = Math.round((mMax - mMin) * mPxPerKHz);
        mScroller.fling(pos, 0, Math.round(-velocityX), 0, 0, max, 0, 0);
        mFlinging = true;
        postInvalidateOnAnimation();
    }

    @Override
    public void computeScroll() {
        if (!mFlinging) {
            return;
        }
        final boolean more = mScroller.computeScrollOffset();
        mValue = clamp(mMin + mScroller.getCurrX() / mPxPerKHz);
        notifyPreview();
        if (more) {
            postInvalidateOnAnimation();
        } else {
            mFlinging = false;
            commit();
        }
    }

    private void notifyPreview() {
        if (mListener != null) {
            mListener.onPreview(snap(mValue));
        }
    }

    private void commit() {
        final int snapped = snap(mValue);
        mValue = snapped;
        invalidate();
        if (mListener != null) {
            mListener.onCommit(snapped);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        mScroller.forceFinished(true);
        mFlinging = false;
        mDragging = false;
        if (mVelocity != null) {
            mVelocity.recycle();
            mVelocity = null;
        }
    }
}
