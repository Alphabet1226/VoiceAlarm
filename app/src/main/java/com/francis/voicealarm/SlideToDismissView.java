package com.francis.voicealarm;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;

/**
 * 旗舰级“滑动关闭闹钟”触控胶囊控件
 * 防止半梦半醒间误触关闭导致睡过头，同时在锁屏态下提供丝滑、高阻尼、带震动节点的关闭体验。
 */
public class SlideToDismissView extends View {

    public interface OnDismissListener {
        void onDismiss();
    }

    private static final float TRIGGER_THRESHOLD = 0.74f;

    private final Paint trackBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint chevronPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF trackRect = new RectF();
    private final Path chevronPath = new Path();

    private OnDismissListener dismissListener;
    private ValueAnimator shimmerAnimator;
    private ValueAnimator settleAnimator;

    private float shimmerPhase = 0f;
    private float dragProgress = 0f; // [0f, 1f]
    private float thumbScale = 1f;
    private boolean isDragging = false;
    private boolean hasCrossedThreshold = false;
    private boolean hasTriggered = false;
    private float downX = 0f;
    private float startProgress = 0f;

    public SlideToDismissView(Context context) {
        super(context);
        init();
    }

    public SlideToDismissView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        trackBgPaint.setStyle(Paint.Style.FILL);
        trackBgPaint.setColor(Color.parseColor("#26E11D48"));

        trackBorderPaint.setStyle(Paint.Style.STROKE);
        trackBorderPaint.setStrokeWidth(dp(1.5f));
        trackBorderPaint.setColor(Color.parseColor("#54FF6B6B"));

        progressPaint.setStyle(Paint.Style.FILL);

        labelPaint.setColor(Color.parseColor("#FFFFFF"));
        labelPaint.setTextSize(sp(21f));
        labelPaint.setTypeface(Typeface.DEFAULT_BOLD);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setLetterSpacing(0.06f);

        chevronPaint.setStyle(Paint.Style.STROKE);
        chevronPaint.setStrokeWidth(dp(2.6f));
        chevronPaint.setStrokeCap(Paint.Cap.ROUND);
        chevronPaint.setStrokeJoin(Paint.Join.ROUND);

        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setColor(Color.WHITE);
        iconPaint.setStrokeWidth(dp(3.4f));
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);

        startShimmer();
    }

    public void setOnDismissListener(OnDismissListener listener) {
        this.dismissListener = listener;
    }

    private void startShimmer() {
        if (shimmerAnimator != null) shimmerAnimator.cancel();
        shimmerAnimator = ValueAnimator.ofFloat(0f, 1f);
        shimmerAnimator.setDuration(1900);
        shimmerAnimator.setRepeatCount(ValueAnimator.INFINITE);
        shimmerAnimator.setInterpolator(new LinearInterpolator());
        shimmerAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                shimmerPhase = (float) animation.getAnimatedValue();
                invalidate();
            }
        });
        shimmerAnimator.start();
    }

    private float getThumbInset() {
        return dp(8f);
    }

    private float getThumbRadius() {
        return Math.max(dp(20f), getHeight() * 0.5f - getThumbInset());
    }

    private float getMaxTravel() {
        float inset = getThumbInset();
        float r = getThumbRadius();
        return Math.max(1f, getWidth() - (inset + r) * 2f);
    }

    private float getThumbCenterX() {
        return getThumbInset() + getThumbRadius() + dragProgress * getMaxTravel();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float corner = h * 0.5f;
        float halfStroke = trackBorderPaint.getStrokeWidth() * 0.5f;
        trackRect.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke);

        // 1. 轨道磨砂底色与边框
        canvas.drawRoundRect(trackRect, corner, corner, trackBgPaint);
        canvas.drawRoundRect(trackRect, corner, corner, trackBorderPaint);

        float thumbX = getThumbCenterX();
        float thumbY = h * 0.5f;
        float thumbR = getThumbRadius();

        // 2. 滑动尾迹渐变填充
        if (dragProgress > 0.01f) {
            float trailRight = Math.min(w - halfStroke, thumbX + thumbR + getThumbInset() * 0.5f);
            progressPaint.setShader(new LinearGradient(
                    0f, 0f, trailRight, 0f,
                    Color.parseColor("#33FF6B6B"),
                    Color.parseColor("#88E11D48"),
                    Shader.TileMode.CLAMP
            ));
            RectF trailRect = new RectF(halfStroke, halfStroke, trailRight, h - halfStroke);
            canvas.drawRoundRect(trailRect, corner, corner, progressPaint);
        }

        // 3. 居中引导文字（居中于滑块右侧与箭头左侧之间的空隙，随右滑顺滑淡出）
        float textAlpha = Math.max(0f, 1f - dragProgress * 2.2f);
        if (textAlpha > 0.01f) {
            labelPaint.setAlpha((int) (245 * textAlpha));
            Paint.FontMetrics fm = labelPaint.getFontMetrics();
            float textY = thumbY - (fm.ascent + fm.descent) * 0.5f;
            float chevBaseX = w - dp(48f);
            float openStart = getThumbInset() + thumbR * 2f;
            float textCenterX = Math.max(w * 0.57f, (openStart + chevBaseX - dp(10f)) * 0.5f);
            canvas.drawText("滑动关闭闹钟", textCenterX, textY, labelPaint);

            // 右侧三枚流光方向箭头 (› › ›)
            float chevSize = dp(6.2f);
            float chevGap = dp(10.5f);
            for (int i = 0; i < 3; i++) {
                float wave = (float) Math.sin((shimmerPhase - i * 0.18f) * Math.PI * 2.0);
                float norm = 0.32f + 0.58f * Math.max(0f, wave);
                int cAlpha = (int) (255 * norm * textAlpha);
                chevronPaint.setColor(Color.argb(cAlpha, 255, 228, 230));
                float cx = chevBaseX + i * chevGap;
                chevronPath.reset();
                chevronPath.moveTo(cx - chevSize * 0.45f, thumbY - chevSize);
                chevronPath.lineTo(cx + chevSize * 0.45f, thumbY);
                chevronPath.lineTo(cx - chevSize * 0.45f, thumbY + chevSize);
                canvas.drawPath(chevronPath, chevronPaint);
            }
        }

        // 4. 滑块发光光晕
        float haloR = thumbR * 1.48f * thumbScale;
        thumbHaloPaint.setShader(new RadialGradient(
                thumbX, thumbY, haloR,
                new int[]{
                        Color.argb(hasCrossedThreshold ? 130 : 85, 244, 63, 94),
                        Color.TRANSPARENT
                },
                new float[]{0.35f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(thumbX, thumbY, haloR, thumbHaloPaint);

        // 5. 滑块主圆形（渐变珊瑚红，抵达阈值时微微提亮）
        float drawR = thumbR * thumbScale;
        int startColor = hasCrossedThreshold ? Color.parseColor("#FF7A7A") : Color.parseColor("#FF6363");
        int endColor = hasCrossedThreshold ? Color.parseColor("#F43F5E") : Color.parseColor("#E11D48");
        thumbPaint.setShader(new LinearGradient(
                thumbX - drawR, thumbY - drawR,
                thumbX + drawR, thumbY + drawR,
                startColor, endColor, Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(thumbX, thumbY, drawR, thumbPaint);

        // 6. 滑块内部简洁关闭/确认图标（跨越阈值时平滑过渡为对勾）
        float iconR = dp(11f) * thumbScale;
        if (hasCrossedThreshold) {
            // 抵达关闭阈值：绘制确认对勾
            Path check = new Path();
            check.moveTo(thumbX - iconR * 0.75f, thumbY + iconR * 0.05f);
            check.lineTo(thumbX - iconR * 0.15f, thumbY + iconR * 0.65f);
            check.lineTo(thumbX + iconR * 0.85f, thumbY - iconR * 0.55f);
            canvas.drawPath(check, iconPaint);
        } else {
            // 初始态：简洁关闭叉号
            canvas.drawLine(thumbX - iconR * 0.65f, thumbY - iconR * 0.65f,
                    thumbX + iconR * 0.65f, thumbY + iconR * 0.65f, iconPaint);
            canvas.drawLine(thumbX + iconR * 0.65f, thumbY - iconR * 0.65f,
                    thumbX - iconR * 0.65f, thumbY + iconR * 0.65f, iconPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (hasTriggered) return true;

        float x = event.getX();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float thumbX = getThumbCenterX();
                float hitRadius = getThumbRadius() + dp(28f);
                // 允许点按滑块或轨道左侧区域直接起拖，睡眼惺忪也极易命中
                if (Math.abs(x - thumbX) <= hitRadius || x <= getWidth() * 0.35f) {
                    if (settleAnimator != null) settleAnimator.cancel();
                    isDragging = true;
                    hasCrossedThreshold = false;
                    downX = x;
                    startProgress = dragProgress;
                    thumbScale = 1.07f;
                    HapticUtil.lightClick(this);
                    getParent().requestDisallowInterceptTouchEvent(true);
                    invalidate();
                    return true;
                }
                return false;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!isDragging) return false;
                float dx = x - downX;
                float next = startProgress + dx / getMaxTravel();
                dragProgress = Math.max(0f, Math.min(1f, next));

                boolean nowCrossed = dragProgress >= TRIGGER_THRESHOLD;
                if (nowCrossed && !hasCrossedThreshold) {
                    hasCrossedThreshold = true;
                    HapticUtil.toggleSwitch(getContext());
                } else if (!nowCrossed && hasCrossedThreshold) {
                    hasCrossedThreshold = false;
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (!isDragging) return false;
                isDragging = false;
                thumbScale = 1f;
                float dx = Math.abs(x - downX);

                if (dragProgress >= TRIGGER_THRESHOLD) {
                    completeDismiss();
                } else if (dx < dp(8f)) {
                    // 用户轻点而非拖动时，给出友好的微弹暗示“向右滑动”
                    playNudgeHint();
                } else {
                    springBack();
                }
                return true;
            }
        }
        return super.onTouchEvent(event);
    }

    private void completeDismiss() {
        hasTriggered = true;
        HapticUtil.heavyConfirm(getContext());
        if (settleAnimator != null) settleAnimator.cancel();
        settleAnimator = ValueAnimator.ofFloat(dragProgress, 1f);
        settleAnimator.setDuration(120);
        settleAnimator.setInterpolator(new DecelerateInterpolator());
        settleAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                dragProgress = (float) animation.getAnimatedValue();
                invalidate();
            }
        });
        settleAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (dismissListener != null) {
                    dismissListener.onDismiss();
                }
            }
        });
        settleAnimator.start();
    }

    private void springBack() {
        hasCrossedThreshold = false;
        if (settleAnimator != null) settleAnimator.cancel();
        settleAnimator = ValueAnimator.ofFloat(dragProgress, 0f);
        settleAnimator.setDuration(240);
        settleAnimator.setInterpolator(new DecelerateInterpolator(1.6f));
        settleAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                dragProgress = (float) animation.getAnimatedValue();
                invalidate();
            }
        });
        settleAnimator.start();
    }

    private void playNudgeHint() {
        hasCrossedThreshold = false;
        if (settleAnimator != null) settleAnimator.cancel();
        settleAnimator = ValueAnimator.ofFloat(0f, 0.14f, 0f);
        settleAnimator.setDuration(360);
        settleAnimator.setInterpolator(new DecelerateInterpolator());
        settleAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                dragProgress = (float) animation.getAnimatedValue();
                invalidate();
            }
        });
        settleAnimator.start();
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private float sp(float value) {
        return value * getResources().getDisplayMetrics().scaledDensity;
    }

    @Override
    protected void onDetachedFromWindow() {
        if (shimmerAnimator != null) {
            shimmerAnimator.cancel();
            shimmerAnimator = null;
        }
        if (settleAnimator != null) {
            settleAnimator.cancel();
            settleAnimator = null;
        }
        super.onDetachedFromWindow();
    }
}
