package com.francis.voicealarm;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * 晨曦夜幕氛围背景与微光声波光环视图
 * 以极低眩光的深邃夜幕为基底，围绕时钟主视觉投射温和呼吸的晨曦光晕与纤细同心声波，
 * 并随“渐强铃声 / 语音报时”状态无缝过渡光色氛围。
 */
public class PulseWaveView extends View {

    private static final int RING_COUNT = 3;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint primaryGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint secondaryGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private LinearGradient bgGradient;
    private int lastW = -1;
    private int lastH = -1;

    private ValueAnimator animator;
    private float animPhase = 0f;

    // 音频状态同步：voiceBlend 在 0（暖橙铃声氛围）与 1（清透蓝语音氛围）之间平滑插值
    private float targetVoiceBlend = 0f;
    private float currentVoiceBlend = 0f;
    private float crescendoProgress = 0.15f;

    private float focalYFraction = 0.37f;

    public PulseWaveView(Context context) {
        super(context);
        init();
    }

    public PulseWaveView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(dp(1.25f));
        startAnimation();
    }

    public void setFocalYFraction(float fraction) {
        this.focalYFraction = Math.max(0.2f, Math.min(0.6f, fraction));
        invalidate();
    }

    /**
     * 同步闹钟音频引擎状态，使视觉光晕随声压与播报状态呼吸变化
     */
    public void setAudioState(boolean isVoiceActive, float crescendoProgress) {
        this.targetVoiceBlend = isVoiceActive ? 1.0f : 0.0f;
        this.crescendoProgress = Math.max(0f, Math.min(1f, crescendoProgress));
    }

    private void startAnimation() {
        if (animator != null) {
            animator.cancel();
        }
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(4400);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                animPhase = (float) animation.getAnimatedValue();
                // 平滑追随目标光色
                currentVoiceBlend += (targetVoiceBlend - currentVoiceBlend) * 0.08f;
                invalidate();
            }
        });
        animator.start();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0 && (w != lastW || h != lastH)) {
            lastW = w;
            lastH = h;
            int[] bgColors = GirlfriendPhrases.isGirlfriendEdition()
                    ? new int[]{
                            Color.parseColor("#0A0610"),
                            Color.parseColor("#180B1E"),
                            Color.parseColor("#08050D")
                    }
                    : new int[]{
                            Color.parseColor("#050810"),
                            Color.parseColor("#0B1120"),
                            Color.parseColor("#060A13")
                    };
            bgGradient = new LinearGradient(
                    0f, 0f, 0f, h,
                    bgColors,
                    new float[]{0f, 0.45f, 1f},
                    Shader.TileMode.CLAMP
            );
            bgPaint.setShader(bgGradient);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        // 1. 深邃夜幕底色渐变
        canvas.drawRect(0, 0, w, h, bgPaint);

        float cx = w * 0.5f;
        float cy = h * focalYFraction;
        float minDim = Math.min(w, h);
        float breath = (float) Math.sin(animPhase * Math.PI * 2.0); // [-1, 1]

        // 根据渐强进度小幅提亮光晕，提供柔和递增的晨光感
        float intensity = 0.55f + 0.45f * crescendoProgress;

        // 2. 次级氛围光晕（偏右下，增加画面纵深）
        float secRadius = minDim * (0.68f + 0.04f * breath);
        int secAlpha = (int) (24 * intensity);
        int secColor1 = GirlfriendPhrases.isGirlfriendEdition()
                ? Color.argb(secAlpha, 192, 108, 252)
                : Color.argb(secAlpha, 99, 102, 241);
        int secColor2 = GirlfriendPhrases.isGirlfriendEdition()
                ? Color.argb(secAlpha / 3, 244, 114, 182)
                : Color.argb(secAlpha / 3, 56, 189, 248);
        secondaryGlowPaint.setShader(new RadialGradient(
                cx + w * 0.14f,
                cy + h * 0.18f,
                secRadius,
                new int[]{
                        secColor1,
                        secColor2,
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(cx + w * 0.14f, cy + h * 0.18f, secRadius, secondaryGlowPaint);

        // 3. 主视觉晨曦/语音光晕（围绕时间中心）
        boolean isGf = GirlfriendPhrases.isGirlfriendEdition();
        int r = lerpInt(isGf ? 255 : 255, isGf ? 244 : 96, currentVoiceBlend);
        int g = lerpInt(isGf ? 118 : 132, isGf ? 114 : 165, currentVoiceBlend);
        int b = lerpInt(isGf ? 168 : 88, isGf ? 182 : 250, currentVoiceBlend);

        int rMid = lerpInt(isGf ? 251 : 251, isGf ? 216 : 56, currentVoiceBlend);
        int gMid = lerpInt(isGf ? 150 : 176, isGf ? 120 : 189, currentVoiceBlend);
        int bMid = lerpInt(isGf ? 190 : 108, isGf ? 248 : 248, currentVoiceBlend);

        float mainRadius = minDim * (0.62f + 0.06f * breath);
        int coreAlpha = (int) ((44 + 10 * breath) * intensity);
        int midAlpha = (int) (18 * intensity);

        primaryGlowPaint.setShader(new RadialGradient(
                cx, cy, mainRadius,
                new int[]{
                        Color.argb(coreAlpha, r, g, b),
                        Color.argb(midAlpha, rMid, gMid, bMid),
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.52f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(cx, cy, mainRadius, primaryGlowPaint);

        // 4. 纤细同心声波光环（置于时钟后方，低对比度且两端羽化渐隐）
        float startRadius = minDim * 0.24f;
        float endRadius = minDim * 0.64f;
        for (int i = 0; i < RING_COUNT; i++) {
            float phase = (animPhase + (float) i / RING_COUNT) % 1.0f;
            float radius = startRadius + (endRadius - startRadius) * phase;
            // 正弦包络：出现与消散皆柔和无突兀
            float envelope = (float) Math.sin(phase * Math.PI);
            int ringAlpha = (int) (42 * envelope * intensity);
            ringPaint.setColor(Color.argb(ringAlpha, r, g, b));
            ringPaint.setStrokeWidth(dp(1.2f * (1.0f - 0.35f * phase)));
            canvas.drawCircle(cx, cy, radius, ringPaint);
        }
    }

    private int lerpInt(int a, int b, float t) {
        return (int) (a + (b - a) * t);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        super.onDetachedFromWindow();
    }
}
