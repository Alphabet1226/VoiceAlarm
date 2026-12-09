package com.francis.voicealarm;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.TimePicker;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * 顶级一站式闹钟设定与编辑交互面板
 * 原生全尺寸触控大表盘，精准灵敏零误触；一屏完整容纳，无冗余元素
 */
public class AlarmEditDialog extends Dialog {

    public interface OnAlarmSaveListener {
        void onSave(AlarmItem item);
        void onDelete(AlarmItem item);
    }

    private final AlarmItem alarmItem;
    private final boolean isNew;
    private final OnAlarmSaveListener listener;

    private TimePicker timePicker;
    private TextView tvCountdownPreview;
    private EditText etLabel;
    private TextView tvSnoozeConfigValue;
    private final TextView[] dayButtons = new TextView[7];
    private final TextView[] quickChips = new TextView[4];
    private final List<TextView> quickMinuteChips = new ArrayList<>();
    private TextView customMinuteChip;
    private int selectedQuickMinuteChipIdx = -1; // -1=无选中, -2=自定义, >=0=用户快捷索引
    private boolean isProgrammaticTimeUpdate = false;

    public AlarmEditDialog(Context context, AlarmItem existing, OnAlarmSaveListener listener) {
        super(context, R.style.AppTheme_Dialog);
        this.isNew = (existing == null);
        this.alarmItem = (existing != null) ? existing.copy() : new AlarmItem();
        this.listener = listener;

        initDialog();
    }

    private void initDialog() {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setCancelable(true);
        setCanceledOnTouchOutside(true);

        ScrollView scrollView = new ScrollView(getContext());
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(getContext());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(16));

        GradientDrawable rootBg = new GradientDrawable();
        rootBg.setShape(GradientDrawable.RECTANGLE);
        rootBg.setCornerRadius(dp(24));
        rootBg.setColor(getContext().getResources().getColor(R.color.surface_light));
        root.setBackground(rootBg);

        // 1. 顶部 Header (标题 + 关闭图标)
        LinearLayout header = new LinearLayout(getContext());
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(4), 0, dp(4), dp(4));

        TextView tvTitle = new TextView(getContext());
        tvTitle.setText(isNew ? "添加语音闹钟" : "编辑语音闹钟");
        tvTitle.setTextSize(18);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(getContext().getResources().getColor(R.color.text_main_light));
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        TextView btnClose = new TextView(getContext());
        btnClose.setText("✕");
        btnClose.setTextSize(17);
        btnClose.setTextColor(getContext().getResources().getColor(R.color.text_tertiary_light));
        btnClose.setPadding(dp(8), dp(4), dp(4), dp(4));
        btnClose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismiss();
            }
        });
        header.addView(btnClose);
        root.addView(header);

        // 2. 原生大表盘 (100% 原始尺寸，绝不缩放，全热区，零裁切，触控极其精准灵敏)
        timePicker = new TimePicker(getContext());
        timePicker.setIs24HourView(true);
        setPickerTime(alarmItem.hour, alarmItem.minute);
        timePicker.setOnTimeChangedListener(new TimePicker.OnTimeChangedListener() {
            @Override
            public void onTimeChanged(TimePicker view, int hourOfDay, int minute) {
                alarmItem.hour = hourOfDay;
                alarmItem.minute = minute;
                if (!isProgrammaticTimeUpdate) {
                    selectedQuickMinuteChipIdx = -1;
                    if (customMinuteChip != null) {
                        customMinuteChip.setText("自定义");
                    }
                    updateQuickMinuteChips();
                }
                updateCountdownPreview();
            }
        });
        LinearLayout.LayoutParams tpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tpLp.gravity = Gravity.CENTER_HORIZONTAL;
        tpLp.setMargins(0, 0, 0, dp(4));
        root.addView(timePicker, tpLp);

        // 2.1 实时倒计时预览
        tvCountdownPreview = new TextView(getContext());
        tvCountdownPreview.setTextSize(12);
        tvCountdownPreview.setTypeface(Typeface.DEFAULT_BOLD);
        tvCountdownPreview.setTextColor(getContext().getResources().getColor(R.color.primary_light));
        tvCountdownPreview.setGravity(Gravity.CENTER);
        tvCountdownPreview.setPadding(0, 0, 0, dp(8));
        root.addView(tvCountdownPreview);

        // 2.2 多少分钟之后快捷设定条 (自定义 + 10/15/30/35/45/60分钟后)
        buildQuickMinuteRow(root);

        // 3. 周期模式快捷胶囊 (单次/工作日/每天/周末，绝不换行)
        LinearLayout chipsContainer = new LinearLayout(getContext());
        chipsContainer.setOrientation(LinearLayout.HORIZONTAL);

        final String[] chipLabels = {"单次", "工作日", "每天", "周末"};
        final int[] chipValues = {0, 62, 127, 65};

        for (int i = 0; i < 4; i++) {
            final int index = i;
            TextView chip = new TextView(getContext());
            chip.setText(chipLabels[i]);
            chip.setTextSize(12);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setMaxLines(1);
            chip.setPadding(dp(4), dp(6), dp(4), dp(6));

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(32), 1.0f);
            if (i > 0) clp.setMargins(dp(6), 0, 0, 0);
            chip.setLayoutParams(clp);

            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    HapticUtil.lightClick(v);
                    alarmItem.repeatDays = chipValues[index];
                    updateRepeatViews();
                }
            });
            quickChips[i] = chip;
            chipsContainer.addView(chip);
        }
        root.addView(chipsContainer);

        // 4. 周一至周日 7 颗圆球自选
        LinearLayout daysContainer = new LinearLayout(getContext());
        daysContainer.setOrientation(LinearLayout.HORIZONTAL);
        daysContainer.setGravity(Gravity.CENTER);
        daysContainer.setPadding(0, dp(8), 0, dp(10));

        final String[] dayLabels = {"日", "一", "二", "三", "四", "五", "六"};
        for (int i = 0; i < 7; i++) {
            final int dayIndex = i;
            TextView dayBtn = new TextView(getContext());
            dayBtn.setText(dayLabels[i]);
            dayBtn.setTextSize(12);
            dayBtn.setTypeface(Typeface.DEFAULT_BOLD);
            dayBtn.setGravity(Gravity.CENTER);

            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(32), dp(32));
            if (i > 0) dlp.setMargins(dp(5), 0, 0, 0);
            dayBtn.setLayoutParams(dlp);

            dayBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    HapticUtil.lightClick(v);
                    boolean currentSelected = alarmItem.isDaySelected(dayIndex);
                    alarmItem.setDaySelected(dayIndex, !currentSelected);
                    updateRepeatViews();
                }
            });

            dayButtons[i] = dayBtn;
            daysContainer.addView(dayBtn);
        }
        root.addView(daysContainer);

        // 4.5 女友版专属甜言快捷标签（仅在女友版展示）
        if (GirlfriendPhrases.isGirlfriendEdition()) {
            buildGirlfriendPhraseRow(root);
        }

        // 5. 语音备注输入框 (纯净无占位文字，极简留白输入)
        etLabel = new EditText(getContext());
        etLabel.setText(alarmItem.label != null ? alarmItem.label : "");
        etLabel.setHint(""); // 输入框内不需要任何提示字
        etLabel.setTextSize(14);
        etLabel.setTextColor(getContext().getResources().getColor(R.color.text_main_light));
        etLabel.setBackgroundResource(R.drawable.bg_input_field);
        etLabel.setPadding(dp(14), dp(8), dp(14), dp(8));
        etLabel.setSingleLine(true);
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        etLp.setMargins(0, 0, 0, dp(8));
        etLabel.setLayoutParams(etLp);
        root.addView(etLabel);

        // 5.5 延后提醒规则入口（默认跟随全局，可针对此闹钟覆盖次数或最晚截止时刻）
        LinearLayout snoozeEntryRow = new LinearLayout(getContext());
        snoozeEntryRow.setOrientation(LinearLayout.HORIZONTAL);
        snoozeEntryRow.setGravity(Gravity.CENTER_VERTICAL);
        snoozeEntryRow.setBackgroundResource(R.drawable.bg_input_field);
        snoozeEntryRow.setPadding(dp(14), 0, dp(12), 0);
        snoozeEntryRow.setClickable(true);
        snoozeEntryRow.setFocusable(true);
        LinearLayout.LayoutParams seLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        seLp.setMargins(0, 0, 0, dp(12));
        snoozeEntryRow.setLayoutParams(seLp);

        TextView tvSnoozeKey = new TextView(getContext());
        tvSnoozeKey.setText("延后规则");
        tvSnoozeKey.setTextSize(13);
        tvSnoozeKey.setTextColor(getContext().getResources().getColor(R.color.text_sub_light));
        snoozeEntryRow.addView(tvSnoozeKey);

        tvSnoozeConfigValue = new TextView(getContext());
        tvSnoozeConfigValue.setTextSize(13);
        tvSnoozeConfigValue.setTypeface(Typeface.DEFAULT_BOLD);
        tvSnoozeConfigValue.setTextColor(getContext().getResources().getColor(R.color.primary_light));
        tvSnoozeConfigValue.setGravity(Gravity.END);
        tvSnoozeConfigValue.setSingleLine(true);
        tvSnoozeConfigValue.setEllipsize(TextUtils.TruncateAt.END);
        tvSnoozeConfigValue.setPadding(dp(8), 0, 0, 0);
        snoozeEntryRow.addView(tvSnoozeConfigValue, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        snoozeEntryRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                HapticUtil.lightClick(v);
                syncTimeFromPicker();
                SnoozePolicy globalPolicy = AlarmStorage.loadGlobalSnoozePolicy(getContext());
                SnoozeConfigDialog.forAlarm(
                        getContext(),
                        alarmItem.hour,
                        alarmItem.minute,
                        alarmItem.useCustomSnooze,
                        alarmItem.customSnoozePolicy,
                        globalPolicy,
                        new SnoozeConfigDialog.OnSnoozeConfigListener() {
                            @Override
                            public void onSave(boolean useCustom, SnoozePolicy policy) {
                                alarmItem.useCustomSnooze = useCustom;
                                alarmItem.customSnoozePolicy = useCustom ? policy : null;
                                updateSnoozeConfigSummary();
                            }
                        }
                ).show();
            }
        });
        root.addView(snoozeEntryRow);
        updateSnoozeConfigSummary();

        // 6. 底部操作栏 (取消/保存/删除)
        LinearLayout bottomActions = new LinearLayout(getContext());
        bottomActions.setOrientation(LinearLayout.HORIZONTAL);
        bottomActions.setGravity(Gravity.CENTER_VERTICAL);

        if (!isNew) {
            Button btnDelete = new Button(getContext());
            btnDelete.setText("删除");
            btnDelete.setTextSize(14);
            btnDelete.setTextColor(getContext().getResources().getColor(R.color.accent_danger));
            btnDelete.setBackgroundResource(R.drawable.bg_button_secondary);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                btnDelete.setStateListAnimator(null);
                btnDelete.setElevation(0);
            }
            LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(dp(68), dp(44));
            delLp.setMargins(0, 0, dp(8), 0);
            btnDelete.setLayoutParams(delLp);
            btnDelete.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    HapticUtil.heavyConfirm(getContext());
                    if (listener != null) {
                        listener.onDelete(alarmItem);
                    }
                    dismiss();
                }
            });
            bottomActions.addView(btnDelete);
        }

        Button btnCancel = new Button(getContext());
        btnCancel.setText("取消");
        btnCancel.setTextSize(14);
        btnCancel.setTextColor(getContext().getResources().getColor(R.color.text_sub_light));
        btnCancel.setBackgroundResource(R.drawable.bg_button_secondary);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            btnCancel.setStateListAnimator(null);
            btnCancel.setElevation(0);
        }
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(0, dp(44), 1.0f);
        cancelLp.setMargins(0, 0, dp(8), 0);
        btnCancel.setLayoutParams(cancelLp);
        btnCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismiss();
            }
        });
        bottomActions.addView(btnCancel);

        Button btnSave = new Button(getContext());
        btnSave.setText("保存闹钟");
        btnSave.setTextSize(14);
        btnSave.setTypeface(Typeface.DEFAULT_BOLD);
        btnSave.setTextColor(Color.WHITE);
        btnSave.setBackgroundResource(R.drawable.bg_button_primary);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            btnSave.setStateListAnimator(null);
            btnSave.setElevation(0);
        }
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(0, dp(44), 1.2f);
        btnSave.setLayoutParams(saveLp);
        btnSave.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                HapticUtil.heavyConfirm(getContext());
                syncTimeFromPicker();
                alarmItem.label = etLabel.getText().toString().trim();
                alarmItem.enabled = true;
                alarmItem.isSnoozeInstance = false;
                alarmItem.snoozeCountUsed = 0;
                alarmItem.snoozeDeadlineMillis = 0L;
                alarmItem.snoozeOrigHour = -1;
                alarmItem.snoozeOrigMinute = -1;
                if (!alarmItem.useCustomSnooze) {
                    alarmItem.customSnoozePolicy = null;
                }
                if (listener != null) {
                    listener.onSave(alarmItem);
                }
                dismiss();
            }
        });
        bottomActions.addView(btnSave);

        root.addView(bottomActions);

        scrollView.addView(root);
        setContentView(scrollView);

        updateQuickMinuteChips();
        updateRepeatViews();
    }

    private void buildQuickMinuteRow(LinearLayout parent) {
        HorizontalScrollView scroll = new HorizontalScrollView(getContext());
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, 0, 0, dp(10));

        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        customMinuteChip = createMinuteChip("自定义");
        LinearLayout.LayoutParams customLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
        customMinuteChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                HapticUtil.lightClick(v);
                QuickMinuteHelper.showCustomMinutesDialog(getContext(), false,
                        new QuickMinuteHelper.OnQuickMinuteActionListener() {
                            @Override
                            public void onSetAlarmOnce(int minutes) {
                                if (customMinuteChip != null) {
                                    customMinuteChip.setText(QuickMinuteHelper.formatShortChipLabel(minutes));
                                }
                                applyMinutesFromNow(minutes, -2);
                            }

                            @Override
                            public void onSaveShortcut(int minutes) {}
                        });
            }
        });
        row.addView(customMinuteChip, customLp);

        quickMinuteChips.clear();
        List<Integer> savedMinutes = AlarmStorage.loadQuickMinutes(getContext());
        if (!savedMinutes.isEmpty()) {
            customLp.setMargins(0, 0, dp(6), 0);
            customMinuteChip.setLayoutParams(customLp);
        }
        for (int i = 0; i < savedMinutes.size(); i++) {
            final int index = i;
            final int mins = savedMinutes.get(i);
            TextView chip = createMinuteChip(QuickMinuteHelper.formatShortChipLabel(mins));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
            if (i < savedMinutes.size() - 1) {
                clp.setMargins(0, 0, dp(6), 0);
            }
            chip.setLayoutParams(clp);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    HapticUtil.lightClick(v);
                    if (customMinuteChip != null) {
                        customMinuteChip.setText("自定义");
                    }
                    applyMinutesFromNow(mins, index);
                }
            });
            quickMinuteChips.add(chip);
            row.addView(chip);
        }

        scroll.addView(row);
        parent.addView(scroll);
    }

    private void buildGirlfriendPhraseRow(LinearLayout parent) {
        HorizontalScrollView scroll = new HorizontalScrollView(getContext());
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, 0, 0, dp(8));

        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        for (int i = 0; i < GirlfriendPhrases.ENTRIES.length; i++) {
            final GirlfriendPhrases.Entry entry = GirlfriendPhrases.ENTRIES[i];
            TextView chip = createMinuteChip(entry.shortLabel);
            chip.setBackgroundResource(R.drawable.bg_chip_pill_accent);
            chip.setTextColor(getContext().getResources().getColor(R.color.on_primary_container_light));

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
            if (i < GirlfriendPhrases.ENTRIES.length - 1) {
                clp.setMargins(0, 0, dp(6), 0);
            }
            chip.setLayoutParams(clp);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    HapticUtil.lightClick(v);
                    if (etLabel != null) {
                        etLabel.setText(entry.text);
                        etLabel.setSelection(entry.text.length());
                    }
                }
            });
            row.addView(chip);
        }

        scroll.addView(row);
        parent.addView(scroll);
    }

    private TextView createMinuteChip(String text) {
        TextView chip = new TextView(getContext());
        chip.setText(text);
        chip.setTextSize(12);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setMaxLines(1);
        chip.setPadding(dp(11), 0, dp(11), 0);
        return chip;
    }

    private void applyMinutesFromNow(int minutes, int chipIdx) {
        Calendar target = AlarmItem.computeTargetAfterMinutes(minutes);
        alarmItem.hour = target.get(Calendar.HOUR_OF_DAY);
        alarmItem.minute = target.get(Calendar.MINUTE);
        alarmItem.repeatDays = 0;
        selectedQuickMinuteChipIdx = chipIdx;

        setPickerTime(alarmItem.hour, alarmItem.minute);
        updateQuickMinuteChips();
        updateRepeatViews();
    }

    private void setPickerTime(int hour, int minute) {
        isProgrammaticTimeUpdate = true;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                timePicker.setHour(hour);
                timePicker.setMinute(minute);
            } else {
                timePicker.setCurrentHour(hour);
                timePicker.setCurrentMinute(minute);
            }
        } finally {
            isProgrammaticTimeUpdate = false;
        }
    }

    private void updateQuickMinuteChips() {
        if (customMinuteChip != null) {
            styleQuickMinuteChip(customMinuteChip, selectedQuickMinuteChipIdx == -2, true);
        }
        for (int i = 0; i < quickMinuteChips.size(); i++) {
            styleQuickMinuteChip(quickMinuteChips.get(i), selectedQuickMinuteChipIdx == i, false);
        }
    }

    private void styleQuickMinuteChip(TextView chip, boolean selected, boolean isCustomChip) {
        if (selected) {
            chip.setBackgroundResource(R.drawable.bg_chip_pill_selected);
            chip.setTextColor(Color.WHITE);
        } else if (isCustomChip) {
            chip.setBackgroundResource(R.drawable.bg_chip_pill_accent);
            chip.setTextColor(getContext().getResources().getColor(R.color.primary_light));
        } else {
            chip.setBackgroundResource(R.drawable.bg_chip_pill);
            chip.setTextColor(getContext().getResources().getColor(R.color.text_sub_light));
        }
    }

    private void updateSnoozeConfigSummary() {
        if (tvSnoozeConfigValue == null) return;
        if (alarmItem.useCustomSnooze && alarmItem.customSnoozePolicy != null) {
            tvSnoozeConfigValue.setText("自定义 · " + alarmItem.customSnoozePolicy.formatCompactSummary() + " ›");
        } else {
            SnoozePolicy global = AlarmStorage.loadGlobalSnoozePolicy(getContext());
            tvSnoozeConfigValue.setText("跟随全局 (" + global.formatCompactSummary() + ") ›");
        }
    }

    private void updateCountdownPreview() {
        if (tvCountdownPreview != null) {
            tvCountdownPreview.setText(
                    alarmItem.getRepeatDescription() + " · " + alarmItem.getTimeRemainingDescription());
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        Window window = getWindow();
        if (window != null) {
            window.setVolumeControlStream(AudioManager.STREAM_ALARM);
            int screenWidth = getContext().getResources().getDisplayMetrics().widthPixels;
            int dialogWidth = Math.min((int) (screenWidth * 0.94f), dp(360));
            window.setLayout(dialogWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.CENTER);
        }
    }

    private void syncTimeFromPicker() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarmItem.hour = timePicker.getHour();
            alarmItem.minute = timePicker.getMinute();
        } else {
            alarmItem.hour = timePicker.getCurrentHour();
            alarmItem.minute = timePicker.getCurrentMinute();
        }
    }

    private void updateRepeatViews() {
        int repeat = alarmItem.repeatDays;
        int activeChipIdx = -1;
        if (repeat == 0) activeChipIdx = 0;
        else if (repeat == 62) activeChipIdx = 1;
        else if (repeat == 127) activeChipIdx = 2;
        else if (repeat == 65) activeChipIdx = 3;

        for (int i = 0; i < 4; i++) {
            if (i == activeChipIdx) {
                quickChips[i].setBackgroundResource(R.drawable.bg_chip_pill_selected);
                quickChips[i].setTextColor(Color.WHITE);
            } else {
                quickChips[i].setBackgroundResource(R.drawable.bg_chip_pill);
                quickChips[i].setTextColor(getContext().getResources().getColor(R.color.text_sub_light));
            }
        }

        // 7个周几圆球状态
        for (int i = 0; i < 7; i++) {
            boolean selected = alarmItem.isDaySelected(i);
            if (selected) {
                dayButtons[i].setBackgroundResource(R.drawable.bg_weekday_circle_selected);
                dayButtons[i].setTextColor(Color.WHITE);
            } else {
                dayButtons[i].setBackgroundResource(R.drawable.bg_weekday_circle);
                dayButtons[i].setTextColor(getContext().getResources().getColor(R.color.text_sub_light));
            }
        }

        updateCountdownPreview();
    }

    private int dp(int value) {
        return (int) (value * getContext().getResources().getDisplayMetrics().density + 0.5f);
    }
}
