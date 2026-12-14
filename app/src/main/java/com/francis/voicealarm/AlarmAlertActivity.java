package com.francis.voicealarm;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

public class AlarmAlertActivity extends Activity {

    private PulseWaveView ambientView;
    private LinearLayout contentRoot;
    private View statusDot;
    private GradientDrawable statusDotDrawable;
    private TextView tvStatus;
    private TextView tvTime;
    private TextView tvDate;
    private LinearLayout labelCard;
    private TextView tvLabel;
    private LinearLayout btnSnooze;
    private TextView snoozeText;
    private TextView snoozeSub;

    private Handler handler;
    private Runnable timeUpdater;
    private ValueAnimator dotPulseAnimator;
    private long alarmId = -1;
    private AlarmItem currentAlarmItem;
    private boolean hasExplicitUserLabel = false;
    private boolean isAudioReceiverRegistered = false;

    private final BroadcastReceiver audioStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String phase = intent.getStringExtra(AlarmService.EXTRA_AUDIO_PHASE);
            float progress = intent.getFloatExtra(AlarmService.EXTRA_CRESCENDO_PROGRESS, 0f);
            String spokenRemark = intent.getStringExtra(AlarmService.EXTRA_SPOKEN_REMARK);
            if (!hasExplicitUserLabel && spokenRemark != null && !spokenRemark.trim().isEmpty()
                    && labelCard != null && tvLabel != null) {
                tvLabel.setText(spokenRemark.trim());
                labelCard.setVisibility(View.VISIBLE);
            }
            updateAudioStatusUi(phase, progress);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setVolumeControlStream(AudioManager.STREAM_ALARM);
        setupWindowFlags();

        alarmId = getIntent().getLongExtra(AlarmScheduler.EXTRA_ALARM_ID, -1);
        AlarmItem item = AlarmScheduler.readAlarmFromExtras(getIntent());
        if (item == null && alarmId != -1) {
            item = AlarmStorage.findAlarm(this, alarmId);
        }
        currentAlarmItem = item;

        buildUi(item);
        refreshSnoozeButtonUi();

        handler = new Handler(Looper.getMainLooper());
        timeUpdater = new Runnable() {
            @Override
            public void run() {
                updateTimeDisplay();
                handler.postDelayed(this, 1000);
            }
        };
        handler.post(timeUpdater);
    }

    @Override
    protected void onStart() {
        super.onStart();
        registerAudioStateReceiver();
    }

    @Override
    protected void onStop() {
        unregisterAudioStateReceiver();
        super.onStop();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        setupWindowFlags();
        if (intent != null) {
            alarmId = intent.getLongExtra(AlarmScheduler.EXTRA_ALARM_ID, -1);
            AlarmItem item = AlarmScheduler.readAlarmFromExtras(intent);
            if (item == null && alarmId != -1) {
                item = AlarmStorage.findAlarm(this, alarmId);
            }
            currentAlarmItem = item;
            String label = intent.getStringExtra(AlarmScheduler.EXTRA_ALARM_LABEL);
            String displayLabel = (item != null && item.label != null)
                    ? item.label.trim()
                    : (label != null ? label.trim() : "");
            if (labelCard != null && tvLabel != null) {
                if (!displayLabel.isEmpty()) {
                    hasExplicitUserLabel = true;
                    tvLabel.setText(displayLabel);
                    labelCard.setVisibility(View.VISIBLE);
                } else if (GirlfriendPhrases.isGirlfriendEdition()) {
                    hasExplicitUserLabel = false;
                    tvLabel.setText(GirlfriendPhrases.pickRandomEntry().text);
                    labelCard.setVisibility(View.VISIBLE);
                } else {
                    hasExplicitUserLabel = false;
                    labelCard.setVisibility(View.GONE);
                }
            }
            updateTimeDisplay();
            refreshSnoozeButtonUi();
        }
    }

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setupWindowFlags();
    }

    @Override
    protected void onResume() {
        super.onResume();
        setupWindowFlags();
    }

    private void registerAudioStateReceiver() {
        if (isAudioReceiverRegistered) return;
        IntentFilter filter = new IntentFilter(AlarmService.ACTION_AUDIO_STATE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(audioStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(audioStateReceiver, filter);
        }
        isAudioReceiverRegistered = true;
    }

    private void unregisterAudioStateReceiver() {
        if (!isAudioReceiverRegistered) return;
        try {
            unregisterReceiver(audioStateReceiver);
        } catch (Throwable ignored) {}
        isAudioReceiverRegistered = false;
    }

    /**
     * 关键锁屏全屏 Flags 配置：
     * 1. 穿透锁屏在锁屏上层直接显示 (无需输入密码/手势解锁)
     * 2. 强制物理点亮屏幕
     * 3. 保持屏幕常亮防止几秒后自动休眠
     * 4. 兼容 Android 8.0 - 15 及各大定制系统 (MIUI/HyperOS, ColorOS, OriginOS, EMUI)
     */
    private void setupWindowFlags() {
        Window win = getWindow();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }

        win.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
                        | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_ALLOW_LOCK_WHILE_SCREEN_ON
        );

        win.setStatusBarColor(Color.TRANSPARENT);
        win.setNavigationBarColor(Color.TRANSPARENT);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            View decor = win.getDecorView();
            int flags = decor.getSystemUiVisibility();
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            decor.setSystemUiVisibility(flags);
        }
    }

    private void buildUi(AlarmItem item) {
        FrameLayout rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(Color.parseColor("#050810"));

        // 0. 全屏晨曦氛围光晕与微光声波底图
        ambientView = new PulseWaveView(this);
        ambientView.setFocalYFraction(0.34f);
        rootFrame.addView(ambientView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 1. 居室级极简视觉层级容器
        contentRoot = new LinearLayout(this);
        contentRoot.setOrientation(LinearLayout.VERTICAL);
        contentRoot.setGravity(Gravity.CENTER_HORIZONTAL);
        contentRoot.setPadding(dp(20), dp(44), dp(20), dp(22));

        // 1.1 顶部磨砂态实时状态胶囊
        LinearLayout statusPill = new LinearLayout(this);
        statusPill.setOrientation(LinearLayout.HORIZONTAL);
        statusPill.setGravity(Gravity.CENTER_VERTICAL);
        statusPill.setPadding(dp(14), dp(7), dp(16), dp(7));

        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setShape(GradientDrawable.RECTANGLE);
        pillBg.setCornerRadius(dp(18));
        pillBg.setColor(Color.parseColor("#18FFFFFF"));
        pillBg.setStroke(dp(1), Color.parseColor("#26FFFFFF"));
        statusPill.setBackground(pillBg);

        statusDot = new View(this);
        statusDotDrawable = new GradientDrawable();
        statusDotDrawable.setShape(GradientDrawable.OVAL);
        statusDotDrawable.setColor(Color.parseColor("#FFB74D"));
        statusDot.setBackground(statusDotDrawable);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.setMargins(0, 0, dp(8), 0);
        statusPill.addView(statusDot, dotLp);

        tvStatus = new TextView(this);
        tvStatus.setText("铃声渐强中");
        tvStatus.setTextColor(Color.parseColor("#E2E8F0"));
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvStatus.setTypeface(Typeface.DEFAULT_BOLD);
        tvStatus.setLetterSpacing(0.06f);
        statusPill.addView(tvStatus);

        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.setMargins(0, dp(8), 0, 0);
        contentRoot.addView(statusPill, statusLp);

        startDotPulse();

        // 1.2 上部弹性留白，使时钟自然落在上半部光晕中心
        View topSpacer = new View(this);
        contentRoot.addView(topSpacer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.45f));

        // 1.3 巨幅等宽时间主视觉
        tvTime = new TextView(this);
        tvTime.setTextColor(Color.parseColor("#F8FAFC"));
        tvTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 88);
        tvTime.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        tvTime.setLetterSpacing(-0.03f);
        tvTime.setSingleLine(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            tvTime.setAutoSizeTextTypeUniformWithConfiguration(
                    56, 88, 2, TypedValue.COMPLEX_UNIT_SP);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            tvTime.setFontFeatureSettings("tnum");
        }
        tvTime.setShadowLayer(28f, 0f, 6f, Color.parseColor("#4D000000"));
        tvTime.setGravity(Gravity.CENTER);
        contentRoot.addView(tvTime, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 1.4 日期、星期与时段副标题
        tvDate = new TextView(this);
        tvDate.setTextColor(Color.parseColor("#A8B3C5"));
        tvDate.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tvDate.setLetterSpacing(0.06f);
        tvDate.setGravity(Gravity.CENTER);
        tvDate.setPadding(0, dp(6), 0, 0);
        contentRoot.addView(tvDate);

        // 1.5 磨砂玻璃日程备注卡片 (仅当用户填写了备注时展示，绝不强塞内置鸡汤文案)
        labelCard = new LinearLayout(this);
        labelCard.setOrientation(LinearLayout.HORIZONTAL);
        labelCard.setGravity(Gravity.CENTER);
        labelCard.setPadding(dp(18), dp(13), dp(20), dp(13));

        GradientDrawable labelBg = new GradientDrawable();
        labelBg.setShape(GradientDrawable.RECTANGLE);
        labelBg.setCornerRadius(dp(20));
        labelBg.setColor(Color.parseColor("#14FFFFFF"));
        labelBg.setStroke(dp(1), Color.parseColor("#24FFFFFF"));
        labelCard.setBackground(labelBg);

        ImageView labelIcon = new ImageView(this);
        labelIcon.setImageResource(R.drawable.ic_alarm_clock);
        labelIcon.setColorFilter(Color.parseColor(
                GirlfriendPhrases.isGirlfriendEdition() ? "#F472B6" : "#8AB4F8"));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        iconLp.setMargins(0, 0, dp(10), 0);
        labelCard.addView(labelIcon, iconLp);

        tvLabel = new TextView(this);
        tvLabel.setTextColor(Color.parseColor("#F1F5F9"));
        tvLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tvLabel.setTypeface(Typeface.DEFAULT_BOLD);
        tvLabel.setMaxLines(2);
        tvLabel.setEllipsize(TextUtils.TruncateAt.END);
        labelCard.addView(tvLabel);

        String initialLabel = (item != null && item.label != null) ? item.label.trim() : "";
        if (!initialLabel.isEmpty()) {
            hasExplicitUserLabel = true;
            tvLabel.setText(initialLabel);
            labelCard.setVisibility(View.VISIBLE);
        } else if (GirlfriendPhrases.isGirlfriendEdition()) {
            hasExplicitUserLabel = false;
            tvLabel.setText(GirlfriendPhrases.pickRandomEntry().text);
            labelCard.setVisibility(View.VISIBLE);
        } else {
            hasExplicitUserLabel = false;
            labelCard.setVisibility(View.GONE);
        }

        LinearLayout.LayoutParams lcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lcLp.setMargins(dp(16), dp(26), dp(16), 0);
        contentRoot.addView(labelCard, lcLp);

        // 1.6 下部弹性留白
        View bottomSpacer = new View(this);
        contentRoot.addView(bottomSpacer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.55f));

        // 1.7 底部超大醒睡交互舱（占屏幕底部核心热区：稍后提醒大卡片 + 超大滑动关闭轨道）
        LinearLayout actionDock = new LinearLayout(this);
        actionDock.setOrientation(LinearLayout.VERTICAL);
        actionDock.setGravity(Gravity.CENTER_HORIZONTAL);

        // 稍后提醒大卡片 (108dp 高，铺满宽度，睡眼惺忪一拍即中)
        btnSnooze = new LinearLayout(this);
        btnSnooze.setOrientation(LinearLayout.HORIZONTAL);
        btnSnooze.setGravity(Gravity.CENTER);
        btnSnooze.setClickable(true);
        btnSnooze.setFocusable(true);
        btnSnooze.setPadding(dp(24), 0, dp(24), 0);
        btnSnooze.setBackgroundResource(R.drawable.bg_button_secondary_alarm);

        ImageView snoozeIcon = new ImageView(this);
        snoozeIcon.setImageResource(R.drawable.ic_snooze);
        snoozeIcon.setColorFilter(Color.parseColor("#F8FAFC"));
        LinearLayout.LayoutParams sIconLp = new LinearLayout.LayoutParams(dp(28), dp(28));
        sIconLp.setMargins(0, 0, dp(14), 0);
        btnSnooze.addView(snoozeIcon, sIconLp);

        LinearLayout snoozeTextCol = new LinearLayout(this);
        snoozeTextCol.setOrientation(LinearLayout.VERTICAL);
        snoozeTextCol.setGravity(Gravity.CENTER_VERTICAL);

        snoozeText = new TextView(this);
        snoozeText.setText("稍后提醒 · 5 分钟");
        snoozeText.setTextColor(Color.parseColor("#FFFFFF"));
        snoozeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21);
        snoozeText.setTypeface(Typeface.DEFAULT_BOLD);
        snoozeTextCol.addView(snoozeText);

        snoozeSub = new TextView(this);
        snoozeSub.setText("点击或按音量键即可推迟");
        snoozeSub.setTextColor(Color.parseColor("#CBD5E1"));
        snoozeSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        snoozeSub.setPadding(0, dp(2), 0, 0);
        snoozeTextCol.addView(snoozeSub);

        btnSnooze.addView(snoozeTextCol, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams snoozeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(108));
        snoozeLp.setMargins(0, 0, 0, dp(16));
        actionDock.addView(btnSnooze, snoozeLp);

        // 超大滑动关闭闹钟轨道 (112dp 高 + 96dp 滑块，防止误触且极其醒目)
        SlideToDismissView slideToDismiss = new SlideToDismissView(this);
        LinearLayout.LayoutParams dismissLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(112));
        actionDock.addView(slideToDismiss, dismissLp);

        contentRoot.addView(actionDock, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        rootFrame.addView(contentRoot, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 适配打孔屏与手势导条的全面屏避让
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            contentRoot.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override
                public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    int topInset = insets.getSystemWindowInsetTop();
                    int bottomInset = insets.getSystemWindowInsetBottom();
                    contentRoot.setPadding(dp(16), topInset + dp(16), dp(16), bottomInset + dp(20));
                    return insets;
                }
            });
        }

        setContentView(rootFrame);

        btnSnooze.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerSnooze();
            }
        });

        slideToDismiss.setOnDismissListener(new SlideToDismissView.OnDismissListener() {
            @Override
            public void onDismiss() {
                dismissAlarm();
            }
        });
    }

    private void startDotPulse() {
        if (dotPulseAnimator != null) dotPulseAnimator.cancel();
        dotPulseAnimator = ValueAnimator.ofFloat(0.45f, 1.0f);
        dotPulseAnimator.setDuration(900);
        dotPulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
        dotPulseAnimator.setRepeatMode(ValueAnimator.REVERSE);
        dotPulseAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                if (statusDot != null) {
                    statusDot.setAlpha((float) animation.getAnimatedValue());
                }
            }
        });
        dotPulseAnimator.start();
    }

    private void updateAudioStatusUi(String phase, float progress) {
        if (tvStatus == null || statusDotDrawable == null || ambientView == null) return;
        boolean isVoice = AlarmService.PHASE_NAME_VOICE.equals(phase);
        boolean isGf = GirlfriendPhrases.isGirlfriendEdition();
        ambientView.setAudioState(isVoice, progress);

        if (isVoice) {
            statusDotDrawable.setColor(Color.parseColor(isGf ? "#F472B6" : "#8AB4F8"));
            tvStatus.setText(isGf ? "甜言语音报时中" : "语音报时中");
        } else if (AlarmService.PHASE_NAME_FALLBACK.equals(phase)) {
            statusDotDrawable.setColor(Color.parseColor(isGf ? "#F472B6" : "#8AB4F8"));
            tvStatus.setText(isGf ? "小葡萄专属唤醒中" : "语音唤醒中");
        } else {
            statusDotDrawable.setColor(Color.parseColor(isGf ? "#FB7185" : "#FFB74D"));
            int pct = Math.max(10, Math.min(100, Math.round(progress * 100f)));
            if (pct < 98) {
                tvStatus.setText((isGf ? "专属音乐渐强中 · " : "铃声渐强中 · ") + pct + "%");
            } else {
                tvStatus.setText(isGf ? "小葡萄起床啦" : "铃声唤醒中");
            }
        }
    }

    private void dismissAlarm() {
        // 确保若为一次性闹钟直接从存储中删除
        if (alarmId != -1) {
            AlarmItem cur = AlarmStorage.findAlarm(AlarmAlertActivity.this, alarmId);
            if (cur != null && cur.repeatDays == 0) {
                AlarmStorage.deleteAlarm(AlarmAlertActivity.this, alarmId);
            }
        }
        Intent stopIntent = new Intent(AlarmAlertActivity.this, AlarmService.class);
        stopIntent.setAction(AlarmService.ACTION_STOP_ALARM);
        stopIntent.putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarmId);
        startService(stopIntent);
        finish();
    }

    private void triggerSnooze() {
        SnoozePolicy.SnoozeDecision decision = SnoozePolicy.evaluate(
                this, currentAlarmItem, System.currentTimeMillis());
        if (!decision.allowed) {
            refreshSnoozeButtonUi();
            String msg = (decision.denyReason != null && !decision.denyReason.isEmpty())
                    ? decision.denyReason
                    : "已达延后上限，请滑动关闭闹钟";
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
            return;
        }

        HapticUtil.lightClick(getWindow().getDecorView());
        String targetClock = SnoozePolicy.formatTime(decision.nextScheduledHour, decision.nextScheduledMinute);
        String toastMsg = decision.clampedByDeadline
                ? ("已做最后延后，将于 " + targetClock + " 再次提醒")
                : ("闹钟已推迟 " + decision.intervalMinutes + " 分钟（" + targetClock + " 提醒）");
        Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show();

        Intent snoozeIntent = new Intent(AlarmAlertActivity.this, AlarmService.class);
        snoozeIntent.setAction(AlarmService.ACTION_SNOOZE_ALARM);
        if (currentAlarmItem != null) {
            AlarmScheduler.writeAlarmExtras(snoozeIntent, currentAlarmItem);
        } else {
            snoozeIntent.putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarmId);
            // 沿用原始备注，绝不复用界面展示文案（界面可能已被「第 N 次 / 最后一次」收尾覆盖）
            snoozeIntent.putExtra(AlarmScheduler.EXTRA_ALARM_LABEL,
                    getIntent().getStringExtra(AlarmScheduler.EXTRA_ALARM_LABEL));
        }
        startService(snoozeIntent);
        finish();
    }

    private void refreshSnoozeButtonUi() {
        if (btnSnooze == null || snoozeText == null || snoozeSub == null) return;
        SnoozePolicy.SnoozeDecision decision = SnoozePolicy.evaluate(
                this, currentAlarmItem, System.currentTimeMillis());
        SnoozePolicy policy = SnoozePolicy.resolveEffectivePolicy(this, currentAlarmItem);

        if (!decision.allowed) {
            btnSnooze.setEnabled(false);
            btnSnooze.setClickable(false);
            btnSnooze.setAlpha(0.38f);
            snoozeText.setText("已达延后上限");
            snoozeSub.setText(decision.denyReason != null ? decision.denyReason : "请滑动下方关闭闹钟");
            return;
        }

        btnSnooze.setEnabled(true);
        btnSnooze.setClickable(true);
        btnSnooze.setAlpha(1.0f);

        if (decision.clampedByDeadline) {
            String targetClock = SnoozePolicy.formatTime(decision.nextScheduledHour, decision.nextScheduledMinute);
            snoozeText.setText("最后延后 · 至 " + targetClock);
            snoozeSub.setText("约 " + decision.intervalMinutes + " 分钟后最终提醒 · 点击或按音量键");
        } else {
            snoozeText.setText("稍后提醒 · " + decision.intervalMinutes + " 分钟");
            if (policy.limitMode == SnoozePolicy.LIMIT_BY_DEADLINE) {
                snoozeSub.setText("最晚至 " + SnoozePolicy.formatTime(policy.deadlineHour, policy.deadlineMinute)
                        + (decision.nextWillBeHalved ? " · 下次减半" : "") + " · 可按音量键");
            } else {
                snoozeSub.setText("还可延后 " + decision.remainingCount + " 次"
                        + (decision.nextWillBeHalved ? " · 下次减半" : "") + " · 可按音量键");
            }
        }
    }

    private void updateTimeDisplay() {
        Date now = new Date();
        SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm", Locale.getDefault());
        SimpleDateFormat dateFormat = new SimpleDateFormat("M月d日 EEEE", Locale.CHINESE);
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String period = getPeriodLabel(hour);

        tvTime.setText(timeFormat.format(now));
        tvDate.setText(dateFormat.format(now) + " · " + period);
        refreshSnoozeButtonUi();
    }

    private String getPeriodLabel(int hour) {
        if (hour >= 0 && hour < 6) return "凌晨";
        if (hour < 9) return "早上";
        if (hour < 12) return "上午";
        if (hour == 12) return "中午";
        if (hour < 18) return "下午";
        return "晚上";
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // 允许用户在睡梦中盲按音量键推迟闹钟 (Snooze)
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            triggerSnooze();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onDestroy() {
        unregisterAudioStateReceiver();
        if (dotPulseAnimator != null) {
            dotPulseAnimator.cancel();
            dotPulseAnimator = null;
        }
        if (handler != null && timeUpdater != null) {
            handler.removeCallbacks(timeUpdater);
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        // 防止误触返回键意外退出闹钟
    }
}
