package com.francis.voicealarm;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.NotificationManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class MainActivity extends Activity {

    private static final int REQUEST_PICK_RINGTONE = 201;
    private static final int REQUEST_PICK_CUSTOM_AUDIO = 202;

    private LinearLayout headerLayout;
    private TextView tvRingtoneLabel;
    private TextView tvRingtoneName;
    private TextView tvSnoozeSummary;
    private TextView tvQuoteText;
    private int currentQuoteIndex = 0;
    private MediaPlayer ringtonePreviewPlayer;
    private LinearLayout quickChipRow;
    private TextView tvQuickManage;
    private boolean isQuickManageMode = false;
    private LinearLayout alarmListContainer;
    private LinearLayout emptyContainer;
    private FrameLayout fabContainer;
    private boolean hasPromptedSpecialPermission = false;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable countdownTickRunnable = new Runnable() {
        @Override
        public void run() {
            refreshAlarmList();
            uiHandler.postDelayed(this, 30_000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setVolumeControlStream(AudioManager.STREAM_ALARM);
        BuiltinVoiceSpeaker.getInstance(this).warmupTts();
        requestPermissionsIfNeeded();
        buildUi();
        refreshAlarmList();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateSnoozeSummaryDisplay();
        refreshQuickMinuteChips();
        refreshAlarmList();
        checkSpecialPermissions();
        uiHandler.removeCallbacks(countdownTickRunnable);
        uiHandler.postDelayed(countdownTickRunnable, 30_000L);
    }

    @Override
    protected void onPause() {
        uiHandler.removeCallbacks(countdownTickRunnable);
        stopRingtonePreview();
        super.onPause();
    }

    private void requestPermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(new String[]{
                    "android.permission.POST_NOTIFICATIONS"
            }, 101);
        }
    }

    private void checkSpecialPermissions() {
        if (hasPromptedSpecialPermission) return;

        // 1. Android 14+ (API 34) 锁屏全屏提醒特别权限检查
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && !nm.canUseFullScreenIntent()) {
                hasPromptedSpecialPermission = true;
                new AlertDialog.Builder(this)
                        .setTitle("开启锁屏全屏提醒权限")
                        .setMessage("为了在锁屏时直接唤醒屏幕并全屏展示闹钟（无需解锁手机或下拉通知栏，直接一键关闭），请开启「全屏提醒通知」权限。")
                        .setPositiveButton("前往开启", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                try {
                                    Intent intent = new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT);
                                    intent.setData(Uri.parse("package:" + getPackageName()));
                                    startActivity(intent);
                                } catch (Exception e) {
                                    try {
                                        Intent fallback = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                                        fallback.setData(Uri.parse("package:" + getPackageName()));
                                        startActivity(fallback);
                                    } catch (Exception ignored) {}
                                }
                            }
                        })
                        .setNegativeButton("稍后", null)
                        .show();
                return;
            }
        }

        // 2. Android 12+ (API 31) 精确闹钟权限检查
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            if (am != null && !am.canScheduleExactAlarms()) {
                hasPromptedSpecialPermission = true;
                new AlertDialog.Builder(this)
                        .setTitle("开启精确闹钟权限")
                        .setMessage("为了确保语音闹钟在设定的时间准时响铃唤醒，需要开启系统的精确闹钟权限。")
                        .setPositiveButton("前往开启", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                try {
                                    Intent intent = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM);
                                    intent.setData(Uri.parse("package:" + getPackageName()));
                                    startActivity(intent);
                                } catch (Exception e) {
                                    try {
                                        Intent fallback = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                                        fallback.setData(Uri.parse("package:" + getPackageName()));
                                        startActivity(fallback);
                                    } catch (Exception ignored) {}
                                }
                            }
                        })
                        .setNegativeButton("稍后", null)
                        .show();
            }
        }
    }

    private void buildUi() {
        final FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(getResources().getColor(R.color.bg_light));

        final LinearLayout contentLayout = new LinearLayout(this);
        contentLayout.setOrientation(LinearLayout.VERTICAL);

        // 1. 顶部 Header 仪表盘 (纯净大标题与副标题，无赘余横幅)
        headerLayout = new LinearLayout(this);
        headerLayout.setOrientation(LinearLayout.VERTICAL);
        headerLayout.setPadding(dp(24), dp(24), dp(24), dp(12));

        TextView title = new TextView(this);
        title.setText(GirlfriendPhrases.isGirlfriendEdition() ? "小葡萄语音闹钟" : "语音报时闹钟");
        title.setTextSize(28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(getResources().getColor(R.color.text_main_light));
        headerLayout.addView(title);

        TextView subTitle = new TextView(this);
        subTitle.setText(GirlfriendPhrases.isGirlfriendEdition()
                ? "专属音乐渐强穿插甜言报时，每天都要被宠爱"
                : "手机渐强铃声穿插真人报时，唤醒更从容");
        subTitle.setTextSize(14);
        subTitle.setTextColor(getResources().getColor(R.color.text_sub_light));
        subTitle.setPadding(0, dp(4), 0, 0);
        headerLayout.addView(subTitle);

        if (GirlfriendPhrases.isGirlfriendEdition()) {
            buildGirlfriendQuoteBanner(headerLayout);
        }

        // 1.1 手机铃声 / 自定义音乐选择器胶囊
        LinearLayout ringtoneRow = new LinearLayout(this);
        ringtoneRow.setOrientation(LinearLayout.HORIZONTAL);
        ringtoneRow.setGravity(Gravity.CENTER_VERTICAL);
        ringtoneRow.setPadding(dp(14), dp(10), dp(14), dp(10));
        ringtoneRow.setClickable(true);
        ringtoneRow.setFocusable(true);

        GradientDrawable ringtoneBg = new GradientDrawable();
        ringtoneBg.setShape(GradientDrawable.RECTANGLE);
        ringtoneBg.setCornerRadius(dp(14));
        ringtoneBg.setColor(getResources().getColor(R.color.surface_light));
        ringtoneBg.setStroke(dp(1), getResources().getColor(R.color.divider_light));
        ringtoneRow.setBackground(ringtoneBg);

        ImageView ivRingtone = new ImageView(this);
        ivRingtone.setImageResource(R.drawable.ic_volume_up);
        ivRingtone.setColorFilter(getResources().getColor(R.color.primary_light));
        LinearLayout.LayoutParams rIconLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        rIconLp.setMargins(0, 0, dp(8), 0);
        ringtoneRow.addView(ivRingtone, rIconLp);

        tvRingtoneLabel = new TextView(this);
        tvRingtoneLabel.setText("闹钟铃声 · ");
        tvRingtoneLabel.setTextSize(13);
        tvRingtoneLabel.setTextColor(getResources().getColor(R.color.text_sub_light));
        ringtoneRow.addView(tvRingtoneLabel);

        tvRingtoneName = new TextView(this);
        tvRingtoneName.setTextSize(13);
        tvRingtoneName.setTypeface(Typeface.DEFAULT_BOLD);
        tvRingtoneName.setTextColor(getResources().getColor(R.color.text_main_light));
        tvRingtoneName.setSingleLine(true);
        tvRingtoneName.setEllipsize(TextUtils.TruncateAt.END);
        ringtoneRow.addView(tvRingtoneName, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        TextView tvRingtoneAction = new TextView(this);
        tvRingtoneAction.setText("更换 ›");
        tvRingtoneAction.setTextSize(13);
        tvRingtoneAction.setTypeface(Typeface.DEFAULT_BOLD);
        tvRingtoneAction.setTextColor(getResources().getColor(R.color.primary_light));
        tvRingtoneAction.setPadding(dp(8), 0, 0, 0);
        ringtoneRow.addView(tvRingtoneAction);

        LinearLayout.LayoutParams rrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rrLp.setMargins(0, dp(12), 0, 0);
        headerLayout.addView(ringtoneRow, rrLp);

        ringtoneRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                HapticUtil.lightClick(v);
                openRingtoneSourceDialog();
            }
        });
        updateRingtoneDisplay();

        // 1.1b 全局默认延后提醒规则胶囊（与铃声栏组成统一设置组）
        LinearLayout snoozeRow = new LinearLayout(this);
        snoozeRow.setOrientation(LinearLayout.HORIZONTAL);
        snoozeRow.setGravity(Gravity.CENTER_VERTICAL);
        snoozeRow.setPadding(dp(14), dp(10), dp(14), dp(10));
        snoozeRow.setClickable(true);
        snoozeRow.setFocusable(true);

        GradientDrawable snoozeBg = new GradientDrawable();
        snoozeBg.setShape(GradientDrawable.RECTANGLE);
        snoozeBg.setCornerRadius(dp(14));
        snoozeBg.setColor(getResources().getColor(R.color.surface_light));
        snoozeBg.setStroke(dp(1), getResources().getColor(R.color.divider_light));
        snoozeRow.setBackground(snoozeBg);

        ImageView ivSnooze = new ImageView(this);
        ivSnooze.setImageResource(R.drawable.ic_snooze);
        ivSnooze.setColorFilter(getResources().getColor(R.color.primary_light));
        LinearLayout.LayoutParams sIconLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        sIconLp.setMargins(0, 0, dp(8), 0);
        snoozeRow.addView(ivSnooze, sIconLp);

        TextView tvSnoozeLabel = new TextView(this);
        tvSnoozeLabel.setText("延后规则 · ");
        tvSnoozeLabel.setTextSize(13);
        tvSnoozeLabel.setTextColor(getResources().getColor(R.color.text_sub_light));
        snoozeRow.addView(tvSnoozeLabel);

        tvSnoozeSummary = new TextView(this);
        tvSnoozeSummary.setTextSize(13);
        tvSnoozeSummary.setTypeface(Typeface.DEFAULT_BOLD);
        tvSnoozeSummary.setTextColor(getResources().getColor(R.color.text_main_light));
        tvSnoozeSummary.setSingleLine(true);
        tvSnoozeSummary.setEllipsize(TextUtils.TruncateAt.END);
        snoozeRow.addView(tvSnoozeSummary, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        TextView tvSnoozeAction = new TextView(this);
        tvSnoozeAction.setText("设置 ›");
        tvSnoozeAction.setTextSize(13);
        tvSnoozeAction.setTypeface(Typeface.DEFAULT_BOLD);
        tvSnoozeAction.setTextColor(getResources().getColor(R.color.primary_light));
        tvSnoozeAction.setPadding(dp(8), 0, 0, 0);
        snoozeRow.addView(tvSnoozeAction);

        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.setMargins(0, dp(8), 0, 0);
        headerLayout.addView(snoozeRow, srLp);

        snoozeRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                HapticUtil.lightClick(v);
                openGlobalSnoozeDialog();
            }
        });
        updateSnoozeSummaryDisplay();

        contentLayout.addView(headerLayout);

        // 1.2 快速设闹钟（多少分钟后响铃快捷入口）
        buildQuickCountdownSection(contentLayout);

        // 2. 闹钟列表容器
        ScrollView scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);

        alarmListContainer = new LinearLayout(this);
        alarmListContainer.setOrientation(LinearLayout.VERTICAL);
        alarmListContainer.setPadding(dp(20), dp(8), dp(20), dp(100)); // 留白避让底部悬浮按钮

        // 空状态视图
        buildEmptyView();
        alarmListContainer.addView(emptyContainer);

        scrollView.addView(alarmListContainer);
        contentLayout.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));

        root.addView(contentLayout, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 3. 悬浮添加按钮 (FAB) - 具备顶级平滑圆形 Outline 与轻柔弥散光影，绝无毛边
        fabContainer = new FrameLayout(this);
        fabContainer.setBackgroundResource(R.drawable.bg_fab);

        ImageView fabIcon = new ImageView(this);
        fabIcon.setImageResource(R.drawable.ic_add);
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(dp(28), dp(28));
        iconLp.gravity = Gravity.CENTER;
        fabContainer.addView(fabIcon, iconLp);

        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(dp(60), dp(60));
        fabLp.gravity = Gravity.BOTTOM | Gravity.END;
        fabLp.setMargins(0, 0, dp(24), dp(28));
        fabContainer.setLayoutParams(fabLp);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            fabContainer.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
            fabContainer.setElevation(dp(6));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                fabContainer.setOutlineAmbientShadowColor(Color.parseColor("#15000000"));
                fabContainer.setOutlineSpotShadowColor(Color.parseColor(
                        GirlfriendPhrases.isGirlfriendEdition() ? "#4DD9468F" : "#4D1A73E8"));
            }
        }

        fabContainer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                HapticUtil.lightClick(v);
                openAlarmEditor(null);
            }
        });
        root.addView(fabContainer);

        // 4. 适配现代 Android Edge-to-Edge 边到边全面屏避让
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override
                public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    int topInset = insets.getSystemWindowInsetTop();
                    int bottomInset = insets.getSystemWindowInsetBottom();

                    headerLayout.setPadding(dp(24), topInset + dp(16), dp(24), dp(12));
                    FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) fabContainer.getLayoutParams();
                    flp.setMargins(0, 0, dp(24), bottomInset + dp(28));
                    fabContainer.setLayoutParams(flp);

                    alarmListContainer.setPadding(dp(20), dp(8), dp(20), bottomInset + dp(100));
                    return insets;
                }
            });
        }

        setContentView(root);
    }

    private void buildEmptyView() {
        emptyContainer = new LinearLayout(this);
        emptyContainer.setOrientation(LinearLayout.VERTICAL);
        emptyContainer.setGravity(Gravity.CENTER);
        emptyContainer.setPadding(dp(28), dp(36), dp(28), dp(40));

        ImageView ivEmpty = new ImageView(this);
        ivEmpty.setImageResource(R.drawable.ic_empty_state);
        emptyContainer.addView(ivEmpty, new LinearLayout.LayoutParams(dp(96), dp(96)));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(GirlfriendPhrases.isGirlfriendEdition()
                ? "又是小葡萄爱老公的一天"
                : "生活张弛有度，时间清脆可闻");
        tvTitle.setTextSize(17);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(getResources().getColor(R.color.text_main_light));
        tvTitle.setPadding(0, dp(20), 0, dp(4));
        emptyContainer.addView(tvTitle);

        TextView tvDesc = new TextView(this);
        tvDesc.setText(GirlfriendPhrases.isGirlfriendEdition()
                ? "设个专属小闹钟，让温柔甜言准时叫醒你"
                : "添加闹钟，在清晨被温柔精确的报时声唤醒");
        tvDesc.setTextSize(14);
        tvDesc.setTextColor(getResources().getColor(R.color.text_sub_light));
        emptyContainer.addView(tvDesc);

        TextView btnAddFirst = new TextView(this);
        btnAddFirst.setText("+ 添加第一个闹钟");
        btnAddFirst.setTextSize(14);
        btnAddFirst.setTypeface(Typeface.DEFAULT_BOLD);
        btnAddFirst.setTextColor(Color.WHITE);
        btnAddFirst.setBackgroundResource(R.drawable.bg_button_primary);
        btnAddFirst.setPadding(dp(24), dp(12), dp(24), dp(12));

        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.setMargins(0, dp(24), 0, 0);
        btnAddFirst.setLayoutParams(btnLp);

        btnAddFirst.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                HapticUtil.lightClick(v);
                openAlarmEditor(null);
            }
        });
        emptyContainer.addView(btnAddFirst);
    }

    private void refreshAlarmList() {
        List<AlarmItem> alarms = AlarmStorage.loadAlarms(this);

        // 按时间先后排序展示
        Collections.sort(alarms, new Comparator<AlarmItem>() {
            @Override
            public int compare(AlarmItem o1, AlarmItem o2) {
                if (o1.hour != o2.hour) {
                    return Integer.compare(o1.hour, o2.hour);
                }
                return Integer.compare(o1.minute, o2.minute);
            }
        });

        alarmListContainer.removeAllViews();

        if (alarms.isEmpty()) {
            emptyContainer.setVisibility(View.VISIBLE);
            alarmListContainer.addView(emptyContainer);
        } else {
            emptyContainer.setVisibility(View.GONE);
            for (final AlarmItem alarm : alarms) {
                alarmListContainer.addView(createAlarmCardView(alarm));
            }
        }
    }

    private View createAlarmCardView(final AlarmItem alarm) {
        final LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card_ripple);
        card.setPadding(dp(20), dp(18), dp(20), dp(18));

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.setMargins(0, 0, 0, dp(14));
        card.setLayoutParams(cardLp);

        // 主行：时间、周期、开关
        LinearLayout mainRow = new LinearLayout(this);
        mainRow.setOrientation(LinearLayout.HORIZONTAL);
        mainRow.setGravity(Gravity.CENTER_VERTICAL);

        // 左侧主要信息
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        // 时间行 (如: 07:30 [早上])
        LinearLayout timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setGravity(Gravity.BOTTOM);
        timeRow.setBaselineAligned(true);

        final TextView tvTime = new TextView(this);
        tvTime.setText(alarm.getFormattedTime());
        tvTime.setTextSize(36);
        tvTime.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        timeRow.addView(tvTime);

        final TextView tvPeriod = new TextView(this);
        tvPeriod.setText("  " + alarm.getPeriodLabel());
        tvPeriod.setTextSize(14);
        tvPeriod.setTypeface(Typeface.DEFAULT_BOLD);
        timeRow.addView(tvPeriod);

        left.addView(timeRow);

        // 标签与周期行
        LinearLayout descRow = new LinearLayout(this);
        descRow.setOrientation(LinearLayout.HORIZONTAL);
        descRow.setGravity(Gravity.CENTER_VERTICAL);
        descRow.setPadding(0, dp(6), 0, 0);

        // 周期胶囊 Badge
        final TextView tvBadge = new TextView(this);
        tvBadge.setText(alarm.isSnoozeInstance
                ? ("延后第" + Math.max(1, alarm.snoozeCountUsed) + "次")
                : alarm.getRepeatDescription());
        tvBadge.setTextSize(11);
        tvBadge.setTypeface(Typeface.DEFAULT_BOLD);
        tvBadge.setBackgroundResource(R.drawable.bg_badge_pill);
        tvBadge.setPadding(dp(10), dp(3), dp(10), dp(3));
        descRow.addView(tvBadge);

        // 语音备注（旧版延后占位「稍后提醒」不再展示，其信息已由「延后第 N 次」胶囊承载）
        if (alarm.label != null && !alarm.label.isEmpty()
                && !TTSPreviewHelper.LEGACY_SNOOZE_LABEL.equals(alarm.label.trim())) {
            final TextView tvLabel = new TextView(this);
            tvLabel.setText(" · " + alarm.label);
            tvLabel.setTextSize(13);
            tvLabel.setTextColor(getResources().getColor(
                    alarm.enabled ? R.color.text_sub_light : R.color.text_tertiary_light));
            tvLabel.setMaxLines(1);
            tvLabel.setEllipsize(TextUtils.TruncateAt.END);
            descRow.addView(tvLabel);
        }

        left.addView(descRow);

        // 单闹钟专属延后规则标识（独立一行避免与长标签/多星期挤压换行）
        if (!alarm.isSnoozeInstance && alarm.useCustomSnooze && alarm.customSnoozePolicy != null) {
            TextView tvSnoozeTag = new TextView(this);
            tvSnoozeTag.setText("延后 · " + alarm.customSnoozePolicy.formatCompactSummary());
            tvSnoozeTag.setTextSize(11);
            tvSnoozeTag.setTypeface(Typeface.DEFAULT_BOLD);
            tvSnoozeTag.setTextColor(getResources().getColor(
                    alarm.enabled ? R.color.primary_light : R.color.text_tertiary_light));
            tvSnoozeTag.setSingleLine(true);
            tvSnoozeTag.setEllipsize(TextUtils.TruncateAt.END);
            tvSnoozeTag.setPadding(0, dp(4), 0, 0);
            left.addView(tvSnoozeTag);
        }

        if (alarm.enabled) {
            TextView tvRemaining = new TextView(this);
            tvRemaining.setText(alarm.getTimeRemainingDescription());
            tvRemaining.setTextSize(12);
            tvRemaining.setTextColor(getResources().getColor(R.color.text_sub_light));
            tvRemaining.setPadding(0, dp(4), 0, 0);
            left.addView(tvRemaining);
        }

        mainRow.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        // 右侧操作：试听小喇叭 + 开关
        final ImageButton btnPreview = new ImageButton(this);
        btnPreview.setImageResource(R.drawable.ic_volume_up);
        btnPreview.setBackgroundColor(Color.TRANSPARENT);
        btnPreview.setPadding(dp(10), dp(10), dp(10), dp(10));
        btnPreview.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        btnPreview.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                HapticUtil.lightClick(v);
                TTSPreviewHelper helper = TTSPreviewHelper.getInstance(MainActivity.this);
                if (helper.isPlaying()) {
                    helper.stopPreview();
                } else {
                    helper.speakPreview(MainActivity.this, alarm.hour, alarm.minute, alarm.label, null);
                }
            }
        });
        mainRow.addView(btnPreview);

        Switch sw = new Switch(this);
        sw.setChecked(alarm.enabled);
        sw.setPadding(dp(8), 0, 0, 0);
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                HapticUtil.toggleSwitch(MainActivity.this);
                alarm.enabled = isChecked;
                AlarmStorage.updateAlarm(MainActivity.this, alarm);
                if (isChecked) {
                    AlarmScheduler.scheduleAlarm(MainActivity.this, alarm);
                    Toast.makeText(MainActivity.this, "已开启 " + alarm.getFormattedTime() + " 闹钟", Toast.LENGTH_SHORT).show();
                } else {
                    AlarmScheduler.cancelAlarm(MainActivity.this, alarm);
                }
                refreshAlarmList();
            }
        });
        mainRow.addView(sw);

        card.addView(mainRow);

        // 设置开/关状态下的视觉淡化层次
        if (alarm.enabled) {
            card.setAlpha(1.0f);
            tvTime.setTextColor(getResources().getColor(R.color.text_main_light));
            tvPeriod.setTextColor(getResources().getColor(R.color.primary_light));
            tvBadge.setTextColor(getResources().getColor(R.color.primary_light));
            btnPreview.setColorFilter(getResources().getColor(R.color.primary_light));
        } else {
            card.setAlpha(0.55f);
            tvTime.setTextColor(getResources().getColor(R.color.text_tertiary_light));
            tvPeriod.setTextColor(getResources().getColor(R.color.text_tertiary_light));
            tvBadge.setTextColor(getResources().getColor(R.color.text_tertiary_light));
            btnPreview.setColorFilter(getResources().getColor(R.color.text_tertiary_light));
        }

        // 点击卡片直接打开编辑
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                HapticUtil.lightClick(v);
                openAlarmEditor(alarm);
            }
        });

        // 长按卡片弹出删除确认
        card.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                HapticUtil.heavyConfirm(MainActivity.this);
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("删除闹钟")
                        .setMessage("确定删除 " + alarm.getFormattedTime() + " 的语音闹钟吗？")
                        .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                AlarmScheduler.cancelAlarm(MainActivity.this, alarm);
                                AlarmStorage.deleteAlarm(MainActivity.this, alarm.id);
                                refreshAlarmList();
                                Toast.makeText(MainActivity.this, "闹钟已删除", Toast.LENGTH_SHORT).show();
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
                return true;
            }
        });

        return card;
    }

    private void buildQuickCountdownSection(LinearLayout parent) {
        LinearLayout quickHeader = new LinearLayout(this);
        quickHeader.setOrientation(LinearLayout.HORIZONTAL);
        quickHeader.setGravity(Gravity.CENTER_VERTICAL);
        quickHeader.setPadding(dp(24), dp(2), dp(24), dp(8));

        TextView tvQuickTitle = new TextView(this);
        tvQuickTitle.setText("快速闹钟 · 几分钟后响");
        tvQuickTitle.setTextSize(12);
        tvQuickTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvQuickTitle.setTextColor(getResources().getColor(R.color.text_sub_light));
        quickHeader.addView(tvQuickTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        tvQuickManage = new TextView(this);
        tvQuickManage.setTextSize(12);
        tvQuickManage.setTypeface(Typeface.DEFAULT_BOLD);
        tvQuickManage.setPadding(dp(8), dp(2), 0, dp(2));
        tvQuickManage.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                HapticUtil.lightClick(v);
                isQuickManageMode = !isQuickManageMode;
                refreshQuickMinuteChips();
            }
        });
        quickHeader.addView(tvQuickManage);
        parent.addView(quickHeader);

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(dp(20), 0, dp(20), dp(10));

        quickChipRow = new LinearLayout(this);
        quickChipRow.setOrientation(LinearLayout.HORIZONTAL);
        quickChipRow.setGravity(Gravity.CENTER_VERTICAL);

        scroll.addView(quickChipRow);
        parent.addView(scroll);

        refreshQuickMinuteChips();
    }

    private void refreshQuickMinuteChips() {
        if (quickChipRow == null) return;
        List<Integer> saved = AlarmStorage.loadQuickMinutes(this);
        if (saved.isEmpty()) {
            isQuickManageMode = false;
        }

        if (tvQuickManage != null) {
            if (saved.isEmpty()) {
                tvQuickManage.setVisibility(View.GONE);
            } else {
                tvQuickManage.setVisibility(View.VISIBLE);
                tvQuickManage.setText(isQuickManageMode ? "完成" : "管理");
                tvQuickManage.setTextColor(getResources().getColor(
                        isQuickManageMode ? R.color.primary_light : R.color.text_sub_light));
            }
        }

        quickChipRow.removeAllViews();

        for (final int mins : saved) {
            final String label = QuickMinuteHelper.formatChipLabel(mins);
            TextView chip = new TextView(this);
            chip.setText(isQuickManageMode ? (label + "  ✕") : label);
            chip.setTextSize(12);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setPadding(dp(13), 0, dp(13), 0);

            if (isQuickManageMode) {
                chip.setBackgroundResource(R.drawable.bg_chip_pill_delete);
                chip.setTextColor(getResources().getColor(R.color.accent_danger));
            } else {
                chip.setBackgroundResource(R.drawable.bg_chip_pill);
                chip.setTextColor(getResources().getColor(R.color.text_main_light));
            }

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            clp.setMargins(0, 0, dp(8), 0);
            chip.setLayoutParams(clp);

            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (isQuickManageMode) {
                        HapticUtil.lightClick(v);
                        AlarmStorage.removeQuickMinute(MainActivity.this, mins);
                        refreshQuickMinuteChips();
                    } else {
                        createQuickAlarmAfterMinutes(mins);
                    }
                }
            });

            if (!isQuickManageMode) {
                chip.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override
                    public boolean onLongClick(View v) {
                        HapticUtil.heavyConfirm(MainActivity.this);
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("删除快捷按钮")
                                .setMessage("确定删除「" + label + "」快捷按钮吗？")
                                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        AlarmStorage.removeQuickMinute(MainActivity.this, mins);
                                        refreshQuickMinuteChips();
                                    }
                                })
                                .setNegativeButton("取消", null)
                                .show();
                        return true;
                    }
                });
            }

            quickChipRow.addView(chip);
        }

        if (!isQuickManageMode) {
            TextView addChip = new TextView(this);
            addChip.setText(saved.isEmpty() ? "+ 添加快捷时长（如 25分、35分、1.5h）" : "+ 添加");
            addChip.setTextSize(12);
            addChip.setTypeface(Typeface.DEFAULT_BOLD);
            addChip.setTextColor(getResources().getColor(R.color.primary_light));
            addChip.setGravity(Gravity.CENTER);
            addChip.setSingleLine(true);
            addChip.setBackgroundResource(R.drawable.bg_chip_pill_accent);
            addChip.setPadding(dp(14), 0, dp(14), 0);
            addChip.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
            addChip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    HapticUtil.lightClick(v);
                    openCustomMinutesQuickDialog();
                }
            });
            quickChipRow.addView(addChip);
        }
    }

    private void openCustomMinutesQuickDialog() {
        QuickMinuteHelper.showCustomMinutesDialog(this, true, new QuickMinuteHelper.OnQuickMinuteActionListener() {
            @Override
            public void onSetAlarmOnce(int minutes) {
                createQuickAlarmAfterMinutes(minutes);
            }

            @Override
            public void onSaveShortcut(int minutes) {
                boolean added = AlarmStorage.addQuickMinute(MainActivity.this, minutes);
                refreshQuickMinuteChips();
                String label = QuickMinuteHelper.formatChipLabel(minutes);
                Toast.makeText(MainActivity.this,
                        added ? ("已添加快捷按钮: " + label) : ("快捷按钮已存在: " + label),
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void createQuickAlarmAfterMinutes(int minutes) {
        String quickLabel = GirlfriendPhrases.isGirlfriendEdition()
                ? GirlfriendPhrases.pickRandomEntry().text
                : "定时提醒";
        AlarmItem item = AlarmItem.createAfterMinutes(minutes, quickLabel);
        AlarmStorage.updateAlarm(this, item);
        AlarmScheduler.scheduleAlarm(this, item);
        BuiltinVoiceSpeaker.getInstance(this).prepareCustomRemarkAsync(item.label);
        HapticUtil.heavyConfirm(this);
        refreshAlarmList();
        Toast.makeText(this,
                "已设 " + item.getFormattedTime() + " 闹钟（" + QuickMinuteHelper.formatChipLabel(minutes) + "）",
                Toast.LENGTH_SHORT).show();
    }

    private void openGlobalSnoozeDialog() {
        SnoozePolicy current = AlarmStorage.loadGlobalSnoozePolicy(this);
        SnoozeConfigDialog.forGlobal(this, current, new SnoozeConfigDialog.OnSnoozeConfigListener() {
            @Override
            public void onSave(boolean useCustom, SnoozePolicy policy) {
                AlarmStorage.saveGlobalSnoozePolicy(MainActivity.this, policy);
                updateSnoozeSummaryDisplay();
                Toast.makeText(MainActivity.this,
                        "已更新默认延后规则：" + policy.formatCompactSummary(),
                        Toast.LENGTH_SHORT).show();
            }
        }).show();
    }

    private void updateSnoozeSummaryDisplay() {
        if (tvSnoozeSummary == null) return;
        SnoozePolicy policy = AlarmStorage.loadGlobalSnoozePolicy(this);
        tvSnoozeSummary.setText(policy.formatCompactSummary());
    }

    private void openAlarmEditor(final AlarmItem existing) {
        AlarmEditDialog dialog = new AlarmEditDialog(this, existing, new AlarmEditDialog.OnAlarmSaveListener() {
            @Override
            public void onSave(AlarmItem item) {
                AlarmStorage.updateAlarm(MainActivity.this, item);
                AlarmScheduler.scheduleAlarm(MainActivity.this, item);
                BuiltinVoiceSpeaker.getInstance(MainActivity.this).prepareCustomRemarkAsync(item.label);
                refreshAlarmList();
                Toast.makeText(MainActivity.this, "闹钟已保存: " + item.getFormattedTime(), Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onDelete(AlarmItem item) {
                AlarmScheduler.cancelAlarm(MainActivity.this, item);
                AlarmStorage.deleteAlarm(MainActivity.this, item.id);
                refreshAlarmList();
                Toast.makeText(MainActivity.this, "闹钟已删除", Toast.LENGTH_SHORT).show();
            }
        });
        dialog.show();
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void buildGirlfriendQuoteBanner(LinearLayout parent) {
        currentQuoteIndex = (int) (System.currentTimeMillis() % GirlfriendPhrases.ENTRIES.length);
        final LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setBackgroundResource(R.drawable.bg_banner_gradient);
        banner.setPadding(dp(14), dp(10), dp(10), dp(10));
        banner.setClickable(true);
        banner.setFocusable(true);

        tvQuoteText = new TextView(this);
        tvQuoteText.setText("🍇 " + GirlfriendPhrases.getEntry(currentQuoteIndex).text);
        tvQuoteText.setTextSize(13);
        tvQuoteText.setTypeface(Typeface.DEFAULT_BOLD);
        tvQuoteText.setTextColor(getResources().getColor(R.color.on_primary_container_light));
        tvQuoteText.setMaxLines(2);
        tvQuoteText.setEllipsize(TextUtils.TruncateAt.END);
        banner.addView(tvQuoteText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        TextView tvSwap = new TextView(this);
        tvSwap.setText("换一句");
        tvSwap.setTextSize(11);
        tvSwap.setTypeface(Typeface.DEFAULT_BOLD);
        tvSwap.setTextColor(getResources().getColor(R.color.primary_light));
        tvSwap.setPadding(dp(8), dp(4), dp(4), dp(4));
        banner.addView(tvSwap);

        ImageButton btnSpeakQuote = new ImageButton(this);
        btnSpeakQuote.setImageResource(R.drawable.ic_volume_up);
        btnSpeakQuote.setColorFilter(getResources().getColor(R.color.primary_light));
        btnSpeakQuote.setBackgroundColor(Color.TRANSPARENT);
        btnSpeakQuote.setPadding(dp(6), dp(6), dp(6), dp(6));
        btnSpeakQuote.setLayoutParams(new LinearLayout.LayoutParams(dp(34), dp(34)));
        banner.addView(btnSpeakQuote);

        banner.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                HapticUtil.lightClick(v);
                currentQuoteIndex = (currentQuoteIndex + 1) % GirlfriendPhrases.ENTRIES.length;
                tvQuoteText.setText("🍇 " + GirlfriendPhrases.getEntry(currentQuoteIndex).text);
            }
        });

        btnSpeakQuote.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                HapticUtil.lightClick(v);
                GirlfriendPhrases.Entry entry = GirlfriendPhrases.getEntry(currentQuoteIndex);
                TTSPreviewHelper helper = TTSPreviewHelper.getInstance(MainActivity.this);
                if (helper.isPlaying()) {
                    helper.stopPreview();
                } else {
                    helper.speakClipPreview(MainActivity.this, entry.clipName, null);
                }
            }
        });

        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.setMargins(0, dp(12), 0, 0);
        parent.addView(banner, bLp);
    }

    private void openRingtoneSourceDialog() {
        stopRingtonePreview();

        final Dialog dialog = new Dialog(this, R.style.AppTheme_Dialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(16), dp(18), dp(18));

        GradientDrawable rootBg = new GradientDrawable();
        rootBg.setShape(GradientDrawable.RECTANGLE);
        rootBg.setCornerRadius(dp(24));
        rootBg.setColor(getResources().getColor(R.color.surface_light));
        root.setBackground(rootBg);

        // 标题栏
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(2), 0, dp(2), dp(6));

        TextView tvTitle = new TextView(this);
        tvTitle.setText("选择闹钟音乐与铃声");
        tvTitle.setTextSize(18);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(getResources().getColor(R.color.text_main_light));
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        TextView btnClose = new TextView(this);
        btnClose.setText("✕");
        btnClose.setTextSize(17);
        btnClose.setTextColor(getResources().getColor(R.color.text_tertiary_light));
        btnClose.setPadding(dp(8), dp(4), dp(4), dp(4));
        btnClose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        header.addView(btnClose);
        root.addView(header);

        final TextView tvCurrent = new TextView(this);
        boolean isCustom = AlarmStorage.isAlarmRingtoneCustom(this);
        String currentName = (tvRingtoneName != null && tvRingtoneName.getText() != null)
                ? tvRingtoneName.getText().toString()
                : AlarmStorage.getAlarmRingtoneTitle(this);
        tvCurrent.setText("当前：" + currentName + (isCustom ? "（自定义音乐）" : ""));
        tvCurrent.setTextSize(12);
        tvCurrent.setTextColor(getResources().getColor(R.color.text_sub_light));
        tvCurrent.setSingleLine(true);
        tvCurrent.setEllipsize(TextUtils.TruncateAt.END);
        tvCurrent.setPadding(dp(2), 0, dp(2), dp(14));
        root.addView(tvCurrent);

        // 选项 1：选择本地音乐文件
        root.addView(createPickerOptionCard(
                "选择本地音乐文件",
                "从手机存储挑选 MP3 / M4A / FLAC / WAV 等歌曲",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        HapticUtil.lightClick(v);
                        dialog.dismiss();
                        openDocumentAudioPicker();
                    }
                }));

        // 选项 2：从其他 App 选择音频（始终弹出 App 选择器，不会锁死）
        root.addView(createPickerOptionCard(
                "从其他 App 选择音频",
                "每次弹出 App 列表（音乐 App、文件管理等自由切换）",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        HapticUtil.lightClick(v);
                        dialog.dismiss();
                        openOtherAppAudioPicker();
                    }
                }));

        // 选项 3：系统内置闹钟铃声（包裹 createChooser 避免被单个默认 App 锁死）
        root.addView(createPickerOptionCard(
                "系统内置闹钟铃声",
                "调用系统铃声列表（同样支持切换不同铃声来源）",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        HapticUtil.lightClick(v);
                        dialog.dismiss();
                        openSystemRingtonePicker();
                    }
                }));

        // 底部操作栏：试听铃声 + 恢复默认
        LinearLayout bottomRow = new LinearLayout(this);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        bottomRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brLp.setMargins(0, dp(6), 0, 0);
        bottomRow.setLayoutParams(brLp);

        final Button btnPreview = new Button(this);
        btnPreview.setText("试听闹钟铃声");
        btnPreview.setTextSize(14);
        btnPreview.setTypeface(Typeface.DEFAULT_BOLD);
        btnPreview.setTextColor(Color.WHITE);
        btnPreview.setBackgroundResource(R.drawable.bg_button_primary);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            btnPreview.setStateListAnimator(null);
            btnPreview.setElevation(0);
        }
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(0, dp(44), 1.2f);
        btnPreview.setLayoutParams(prevLp);
        btnPreview.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                HapticUtil.lightClick(v);
                toggleRingtonePreview(btnPreview);
            }
        });
        bottomRow.addView(btnPreview);

        if (AlarmStorage.getAlarmRingtoneUri(this) != null) {
            prevLp.setMargins(0, 0, dp(8), 0);
            btnPreview.setLayoutParams(prevLp);

            Button btnReset = new Button(this);
            btnReset.setText("恢复默认");
            btnReset.setTextSize(14);
            btnReset.setTextColor(getResources().getColor(R.color.text_sub_light));
            btnReset.setBackgroundResource(R.drawable.bg_button_secondary);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                btnReset.setStateListAnimator(null);
                btnReset.setElevation(0);
            }
            btnReset.setLayoutParams(new LinearLayout.LayoutParams(0, dp(44), 0.9f));
            btnReset.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    HapticUtil.lightClick(v);
                    stopRingtonePreview();
                    AlarmStorage.resetAlarmRingtoneToDefault(MainActivity.this);
                    updateRingtoneDisplay();
                    dialog.dismiss();
                    Toast.makeText(MainActivity.this, "已恢复系统默认闹钟铃声", Toast.LENGTH_SHORT).show();
                }
            });
            bottomRow.addView(btnReset);
        }

        root.addView(bottomRow);
        dialog.setContentView(root);
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                stopRingtonePreview();
            }
        });

        Window window = dialog.getWindow();
        if (window != null) {
            window.setVolumeControlStream(AudioManager.STREAM_ALARM);
            int screenWidth = getResources().getDisplayMetrics().widthPixels;
            int dialogWidth = Math.min((int) (screenWidth * 0.92f), dp(360));
            window.setLayout(dialogWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.CENTER);
        }
        dialog.show();
    }

    private View createPickerOptionCard(String title, String subtitle, View.OnClickListener listener) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card_ripple);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(listener);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextSize(15);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(getResources().getColor(R.color.text_main_light));
        textCol.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setText(subtitle);
        tvSub.setTextSize(12);
        tvSub.setTextColor(getResources().getColor(R.color.text_sub_light));
        tvSub.setPadding(0, dp(2), 0, 0);
        textCol.addView(tvSub);

        card.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        TextView tvArrow = new TextView(this);
        tvArrow.setText("›");
        tvArrow.setTextSize(20);
        tvArrow.setTextColor(getResources().getColor(R.color.primary_light));
        tvArrow.setPadding(dp(8), 0, 0, 0);
        card.addView(tvArrow);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(10));
        card.setLayoutParams(lp);
        return card;
    }

    private void toggleRingtonePreview(final Button btnPreview) {
        if (ringtonePreviewPlayer != null) {
            stopRingtonePreview();
            btnPreview.setText("试听闹钟铃声");
            return;
        }

        Uri targetUri = AlarmStorage.getAlarmRingtoneUri(this);
        if (targetUri == null) {
            try {
                targetUri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM);
            } catch (Throwable ignored) {}
            if (targetUri == null) {
                targetUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            }
        }
        if (targetUri == null) {
            Toast.makeText(this, "未找到可试听的铃声", Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                int curVol = am.getStreamVolume(AudioManager.STREAM_ALARM);
                int maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM);
                if (curVol == 0) {
                    am.setStreamVolume(AudioManager.STREAM_ALARM, Math.max(1, (int) (maxVol * 0.5f)), AudioManager.FLAG_SHOW_UI);
                }
            }

            MediaPlayer mp = new MediaPlayer();
            if ("file".equals(targetUri.getScheme()) && targetUri.getPath() != null) {
                mp.setDataSource(targetUri.getPath());
            } else {
                mp.setDataSource(this, targetUri);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                mp.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
            } else {
                mp.setAudioStreamType(AudioManager.STREAM_ALARM);
            }
            mp.setLooping(true);
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer player, int what, int extra) {
                    stopRingtonePreview();
                    btnPreview.setText("试听闹钟铃声");
                    Toast.makeText(MainActivity.this, "该铃声无法试听", Toast.LENGTH_SHORT).show();
                    return true;
                }
            });
            mp.prepare();
            mp.start();
            ringtonePreviewPlayer = mp;
            btnPreview.setText("停止试听");
        } catch (Throwable t) {
            stopRingtonePreview();
            btnPreview.setText("试听闹钟铃声");
            Toast.makeText(this, "铃声加载失败，请更换其他音频", Toast.LENGTH_SHORT).show();
        }
    }

    private void stopRingtonePreview() {
        if (ringtonePreviewPlayer != null) {
            try {
                if (ringtonePreviewPlayer.isPlaying()) {
                    ringtonePreviewPlayer.stop();
                }
            } catch (Throwable ignored) {}
            try {
                ringtonePreviewPlayer.release();
            } catch (Throwable ignored) {}
            ringtonePreviewPlayer = null;
        }
    }

    private void openDocumentAudioPicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("audio/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                    "audio/*", "application/ogg", "application/x-flac"
            });
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(intent, REQUEST_PICK_CUSTOM_AUDIO);
        } catch (Throwable t) {
            openOtherAppAudioPicker();
        }
    }

    private void openOtherAppAudioPicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("audio/*");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent chooser = Intent.createChooser(intent, "选择音乐或文件 App");
            startActivityForResult(chooser, REQUEST_PICK_CUSTOM_AUDIO);
        } catch (Throwable t) {
            Toast.makeText(this, "未找到可用的音频选择应用", Toast.LENGTH_SHORT).show();
        }
    }

    private void openSystemRingtonePicker() {
        try {
            Uri existingUri = AlarmStorage.isAlarmRingtoneCustom(this) ? null : AlarmStorage.getAlarmRingtoneUri(this);
            if (existingUri == null) {
                existingUri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM);
            }
            if (existingUri == null) {
                existingUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            }

            Intent intent = new Intent(RingtoneManager.ACTION_RINGTONE_PICKER);
            intent.putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM);
            intent.putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "选择手机闹钟铃声");
            intent.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true);
            intent.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false);
            intent.putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI,
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM));
            if (existingUri != null) {
                intent.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, existingUri);
            }
            startActivityForResult(Intent.createChooser(intent, "选择铃声应用"), REQUEST_PICK_RINGTONE);
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开系统铃声选择器", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;

        if (requestCode == REQUEST_PICK_RINGTONE) {
            Uri pickedUri = data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
            if (pickedUri != null) {
                try {
                    getContentResolver().takePersistableUriPermission(
                            pickedUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Throwable ignored) {}

                String title = resolveRingtoneTitle(pickedUri);
                AlarmStorage.saveAlarmRingtone(this, pickedUri, title);
                updateRingtoneDisplay();
                Toast.makeText(this, "已选用铃声: " + title, Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQUEST_PICK_CUSTOM_AUDIO) {
            final Uri pickedUri = data.getData();
            if (pickedUri != null) {
                try {
                    getContentResolver().takePersistableUriPermission(
                            pickedUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Throwable ignored) {}

                Toast.makeText(this, "正在导入音乐文件...", Toast.LENGTH_SHORT).show();
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final AlarmStorage.AudioImportResult result =
                                AlarmStorage.importCustomAudioFromUri(MainActivity.this, pickedUri);
                        uiHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (result.success) {
                                    updateRingtoneDisplay();
                                    Toast.makeText(MainActivity.this,
                                            "已设为闹钟音乐: " + result.title, Toast.LENGTH_SHORT).show();
                                } else {
                                    Toast.makeText(MainActivity.this,
                                            result.error != null ? result.error : "导入音乐失败",
                                            Toast.LENGTH_SHORT).show();
                                }
                            }
                        });
                    }
                }, "ImportCustomAudioThread").start();
            }
        }
    }

    private void updateRingtoneDisplay() {
        if (tvRingtoneName == null) return;
        boolean isCustom = AlarmStorage.isAlarmRingtoneCustom(this);
        if (tvRingtoneLabel != null) {
            tvRingtoneLabel.setText(isCustom ? "自定义音乐 · " : "闹钟铃声 · ");
        }
        Uri savedUri = AlarmStorage.getAlarmRingtoneUri(this);
        if (savedUri == null) {
            String defaultTitle = null;
            try {
                Uri sysDefault = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM);
                if (sysDefault != null) {
                    defaultTitle = resolveRingtoneTitle(sysDefault);
                }
            } catch (Throwable ignored) {}
            if (defaultTitle != null && !defaultTitle.isEmpty()) {
                tvRingtoneName.setText("系统默认 (" + defaultTitle + ")");
            } else {
                tvRingtoneName.setText("系统默认闹钟");
            }
        } else {
            tvRingtoneName.setText(AlarmStorage.getAlarmRingtoneTitle(this));
        }
    }

    private String resolveRingtoneTitle(Uri uri) {
        try {
            Ringtone ringtone = RingtoneManager.getRingtone(this, uri);
            if (ringtone != null) {
                String title = ringtone.getTitle(this);
                if (title != null && !title.trim().isEmpty()) {
                    return title.trim();
                }
            }
        } catch (Throwable ignored) {}
        return "系统闹钟铃声";
    }
}
