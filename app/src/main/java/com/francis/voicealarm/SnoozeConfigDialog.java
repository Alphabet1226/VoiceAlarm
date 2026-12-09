package com.francis.voicealarm;

import android.app.Dialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Build;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.DigitsKeyListener;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.TimePicker;

/**
 * 延后提醒规则设定弹窗（支持「全局默认策略」与「单闹钟独立覆盖」双模式）
 */
public class SnoozeConfigDialog extends Dialog {

    public interface OnSnoozeConfigListener {
        void onSave(boolean useCustom, SnoozePolicy policy);
    }

    private static final int[] PRESET_MINUTES = {3, 5, 10, 15};
    private static final int[] DEADLINE_OFFSETS = {15, 30, 45, 60};

    private final boolean isPerAlarm;
    private final int alarmHour;
    private final int alarmMinute;
    private final SnoozePolicy globalPolicy;
    private final OnSnoozeConfigListener listener;

    private boolean useCustom;
    private final SnoozePolicy workingPolicy;
    private boolean isCustomMinuteSelected;

    // UI 控件
    private TextView tabFollowGlobal;
    private TextView tabCustom;
    private LinearLayout globalSummaryCard;
    private TextView tvGlobalSummary;
    private LinearLayout customContainer;

    private final TextView[] minuteChips = new TextView[PRESET_MINUTES.length + 1];
    private LinearLayout customMinuteInputRow;
    private EditText etCustomMinutes;
    private Switch swHalving;

    private TextView tabLimitCount;
    private TextView tabLimitDeadline;
    private LinearLayout countLimitBox;
    private TextView btnCountMinus;
    private TextView tvCountValue;
    private TextView btnCountPlus;

    private LinearLayout deadlineLimitBox;
    private TextView tvDeadlineTime;
    private final TextView[] deadlineOffsetChips = new TextView[DEADLINE_OFFSETS.length];

    private LinearLayout previewCard;
    private TextView tvPreview;
    private Button btnSave;

    private boolean suppressTextWatcher = false;

    public static SnoozeConfigDialog forGlobal(Context context, SnoozePolicy currentGlobal,
                                               OnSnoozeConfigListener listener) {
        return new SnoozeConfigDialog(context, false, 7, 30, false, currentGlobal, currentGlobal, listener);
    }

    public static SnoozeConfigDialog forAlarm(Context context, int alarmHour, int alarmMinute,
                                              boolean useCustom, SnoozePolicy alarmPolicy,
                                              SnoozePolicy currentGlobal, OnSnoozeConfigListener listener) {
        return new SnoozeConfigDialog(context, true, alarmHour, alarmMinute,
                useCustom, alarmPolicy, currentGlobal, listener);
    }

    private SnoozeConfigDialog(Context context, boolean isPerAlarm, int alarmHour, int alarmMinute,
                               boolean useCustom, SnoozePolicy initialPolicy,
                               SnoozePolicy globalPolicy, OnSnoozeConfigListener listener) {
        super(context, R.style.AppTheme_Dialog);
        this.isPerAlarm = isPerAlarm;
        this.alarmHour = SnoozePolicy.clampHour(alarmHour);
        this.alarmMinute = SnoozePolicy.clampMinute(alarmMinute);
        this.globalPolicy = (globalPolicy != null) ? globalPolicy.copy() : SnoozePolicy.createDefault();
        this.listener = listener;
        this.useCustom = isPerAlarm && useCustom;

        if (initialPolicy != null) {
            this.workingPolicy = initialPolicy.copy();
        } else {
            this.workingPolicy = this.globalPolicy.copy();
            int[] suggested = SnoozePolicy.suggestDeadlineAfter(this.alarmHour, this.alarmMinute, 30);
            this.workingPolicy.deadlineHour = suggested[0];
            this.workingPolicy.deadlineMinute = suggested[1];
        }
        if (!this.isPerAlarm) {
            this.workingPolicy.limitMode = SnoozePolicy.LIMIT_BY_COUNT;
        }
        this.isCustomMinuteSelected = !isPresetMinute(this.workingPolicy.baseMinutes);

        initDialog();
    }

    private boolean isPresetMinute(int mins) {
        for (int preset : PRESET_MINUTES) {
            if (preset == mins) return true;
        }
        return false;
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
        root.setPadding(dp(18), dp(16), dp(18), dp(18));

        GradientDrawable rootBg = new GradientDrawable();
        rootBg.setShape(GradientDrawable.RECTANGLE);
        rootBg.setCornerRadius(dp(24));
        rootBg.setColor(color(R.color.surface_light));
        root.setBackground(rootBg);

        // 1. 顶部标题栏
        LinearLayout header = new LinearLayout(getContext());
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = new TextView(getContext());
        tvTitle.setText(isPerAlarm ? "此闹钟的延后规则" : "默认延后规则");
        tvTitle.setTextSize(18);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(color(R.color.text_main_light));
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        TextView btnClose = new TextView(getContext());
        btnClose.setText("✕");
        btnClose.setTextSize(17);
        btnClose.setTextColor(color(R.color.text_tertiary_light));
        btnClose.setPadding(dp(8), dp(4), dp(4), dp(4));
        btnClose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismiss();
            }
        });
        header.addView(btnClose);
        root.addView(header);

        TextView tvSub = new TextView(getContext());
        tvSub.setText(isPerAlarm
                ? "可跟随全局策略，或单独为该闹钟设定次数 / 最晚截止时间"
                : "作为所有闹钟的默认延后策略，单个闹钟也可在编辑页单独覆盖");
        tvSub.setTextSize(12);
        tvSub.setTextColor(color(R.color.text_sub_light));
        tvSub.setPadding(0, dp(3), 0, dp(12));
        root.addView(tvSub);

        // 2. 单闹钟模式：跟随全局 / 单独自定义 切换胶囊
        if (isPerAlarm) {
            LinearLayout scopeRow = new LinearLayout(getContext());
            scopeRow.setOrientation(LinearLayout.HORIZONTAL);
            scopeRow.setPadding(0, 0, 0, dp(12));

            tabFollowGlobal = createTabChip("跟随全局默认");
            LinearLayout.LayoutParams fgLp = new LinearLayout.LayoutParams(0, dp(36), 1.0f);
            fgLp.setMargins(0, 0, dp(8), 0);
            tabFollowGlobal.setLayoutParams(fgLp);
            tabFollowGlobal.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!useCustom) return;
                    HapticUtil.lightClick(v);
                    useCustom = false;
                    refreshAllViews();
                }
            });
            scopeRow.addView(tabFollowGlobal);

            tabCustom = createTabChip("单独自定义");
            tabCustom.setLayoutParams(new LinearLayout.LayoutParams(0, dp(36), 1.0f));
            tabCustom.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (useCustom) return;
                    HapticUtil.lightClick(v);
                    useCustom = true;
                    refreshAllViews();
                }
            });
            scopeRow.addView(tabCustom);
            root.addView(scopeRow);

            // 跟随全局时的只读摘要卡
            globalSummaryCard = createRoundedContainer(R.color.surface_container_light, R.color.divider_light, 16, 14);
            LinearLayout.LayoutParams gsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            gsLp.setMargins(0, 0, 0, dp(14));
            globalSummaryCard.setLayoutParams(gsLp);

            TextView tvGlobalHead = new TextView(getContext());
            tvGlobalHead.setText("当前全局默认：" + globalPolicy.formatCompactSummary());
            tvGlobalHead.setTextSize(14);
            tvGlobalHead.setTypeface(Typeface.DEFAULT_BOLD);
            tvGlobalHead.setTextColor(color(R.color.text_main_light));
            globalSummaryCard.addView(tvGlobalHead);

            tvGlobalSummary = new TextView(getContext());
            tvGlobalSummary.setText(globalPolicy.formatPreviewDescription(alarmHour, alarmMinute));
            tvGlobalSummary.setTextSize(12);
            tvGlobalSummary.setTextColor(color(R.color.text_sub_light));
            tvGlobalSummary.setPadding(0, dp(4), 0, 0);
            globalSummaryCard.addView(tvGlobalSummary);

            root.addView(globalSummaryCard);
        }

        // 3. 自定义配置主体容器
        customContainer = new LinearLayout(getContext());
        customContainer.setOrientation(LinearLayout.VERTICAL);

        // 3.1 每次延后时长
        customContainer.addView(createSectionLabel("每次延后时长"));
        LinearLayout minsRow = new LinearLayout(getContext());
        minsRow.setOrientation(LinearLayout.HORIZONTAL);
        minsRow.setPadding(0, dp(6), 0, dp(8));

        for (int i = 0; i < PRESET_MINUTES.length; i++) {
            final int mins = PRESET_MINUTES[i];
            TextView chip = createTabChip(mins + "分");
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(34), 1.0f);
            clp.setMargins(0, 0, dp(6), 0);
            chip.setLayoutParams(clp);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    HapticUtil.lightClick(v);
                    isCustomMinuteSelected = false;
                    workingPolicy.baseMinutes = mins;
                    refreshAllViews();
                }
            });
            minuteChips[i] = chip;
            minsRow.addView(chip);
        }

        TextView customChip = createTabChip("自定义");
        customChip.setLayoutParams(new LinearLayout.LayoutParams(0, dp(34), 1.15f));
        customChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                HapticUtil.lightClick(v);
                isCustomMinuteSelected = true;
                suppressTextWatcher = true;
                etCustomMinutes.setText(String.valueOf(workingPolicy.baseMinutes));
                etCustomMinutes.setSelection(etCustomMinutes.getText().length());
                suppressTextWatcher = false;
                refreshAllViews();
                etCustomMinutes.requestFocus();
            }
        });
        minuteChips[PRESET_MINUTES.length] = customChip;
        minsRow.addView(customChip);
        customContainer.addView(minsRow);

        // 自定义分钟输入框
        customMinuteInputRow = new LinearLayout(getContext());
        customMinuteInputRow.setOrientation(LinearLayout.HORIZONTAL);
        customMinuteInputRow.setGravity(Gravity.CENTER_VERTICAL);
        customMinuteInputRow.setBackgroundResource(R.drawable.bg_input_field);
        customMinuteInputRow.setPadding(dp(14), dp(4), dp(14), dp(4));
        LinearLayout.LayoutParams cmiLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        cmiLp.setMargins(0, 0, 0, dp(10));
        customMinuteInputRow.setLayoutParams(cmiLp);

        etCustomMinutes = new EditText(getContext());
        etCustomMinutes.setBackgroundColor(Color.TRANSPARENT);
        etCustomMinutes.setHint("输入 1 ~ 60");
        etCustomMinutes.setHintTextColor(color(R.color.text_tertiary_light));
        etCustomMinutes.setTextSize(16);
        etCustomMinutes.setTypeface(Typeface.DEFAULT_BOLD);
        etCustomMinutes.setTextColor(color(R.color.text_main_light));
        etCustomMinutes.setInputType(InputType.TYPE_CLASS_NUMBER);
        etCustomMinutes.setKeyListener(DigitsKeyListener.getInstance("0123456789"));
        etCustomMinutes.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2)});
        etCustomMinutes.setSingleLine(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            etCustomMinutes.setFontFeatureSettings("tnum");
        }
        etCustomMinutes.setText(String.valueOf(workingPolicy.baseMinutes));
        etCustomMinutes.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                if (suppressTextWatcher) return;
                int val = parseCustomMinutes();
                if (val >= SnoozePolicy.MIN_BASE_MINUTES && val <= SnoozePolicy.MAX_BASE_MINUTES) {
                    workingPolicy.baseMinutes = val;
                }
                refreshPreviewAndSaveState();
            }
        });
        customMinuteInputRow.addView(etCustomMinutes, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        TextView tvMinUnit = new TextView(getContext());
        tvMinUnit.setText("分钟");
        tvMinUnit.setTextSize(13);
        tvMinUnit.setTypeface(Typeface.DEFAULT_BOLD);
        tvMinUnit.setTextColor(color(R.color.text_sub_light));
        customMinuteInputRow.addView(tvMinUnit);
        customContainer.addView(customMinuteInputRow);

        // 3.2 每次时间自动减半开关
        LinearLayout halvingCard = createRoundedContainer(R.color.surface_container_light, R.color.divider_light, 14, 12);
        halvingCard.setOrientation(LinearLayout.HORIZONTAL);
        halvingCard.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hcLp.setMargins(0, dp(2), 0, dp(12));
        halvingCard.setLayoutParams(hcLp);

        LinearLayout halvingTextCol = new LinearLayout(getContext());
        halvingTextCol.setOrientation(LinearLayout.VERTICAL);

        TextView tvHalvingTitle = new TextView(getContext());
        tvHalvingTitle.setText("每次延后时间自动减半");
        tvHalvingTitle.setTextSize(14);
        tvHalvingTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvHalvingTitle.setTextColor(color(R.color.text_main_light));
        halvingTextCol.addView(tvHalvingTitle);

        TextView tvHalvingDesc = new TextView(getContext());
        tvHalvingDesc.setText("如 10分 → 5分 → 3分 → 2分（最低 1 分钟）");
        tvHalvingDesc.setTextSize(11);
        tvHalvingDesc.setTextColor(color(R.color.text_sub_light));
        tvHalvingDesc.setPadding(0, dp(2), 0, 0);
        halvingTextCol.addView(tvHalvingDesc);

        halvingCard.addView(halvingTextCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        swHalving = new Switch(getContext());
        swHalving.setChecked(workingPolicy.halving);
        swHalving.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                HapticUtil.toggleSwitch(getContext());
                workingPolicy.halving = isChecked;
                refreshPreviewAndSaveState();
            }
        });
        halvingCard.addView(swHalving);
        halvingCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                swHalving.toggle();
            }
        });
        customContainer.addView(halvingCard);

        // 3.3 尺度限制（单闹钟：最多次数 / 最晚到几点 二选一互斥；全局：最多次数）
        customContainer.addView(createSectionLabel(isPerAlarm ? "延后尺度限制（二选一）" : "延后尺度限制（最多次数）"));

        if (isPerAlarm) {
            LinearLayout modeRow = new LinearLayout(getContext());
            modeRow.setOrientation(LinearLayout.HORIZONTAL);
            modeRow.setPadding(0, dp(6), 0, dp(8));

            tabLimitCount = createTabChip("限制最多次数");
            LinearLayout.LayoutParams lcLp = new LinearLayout.LayoutParams(0, dp(34), 1.0f);
            lcLp.setMargins(0, 0, dp(8), 0);
            tabLimitCount.setLayoutParams(lcLp);
            tabLimitCount.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (workingPolicy.limitMode == SnoozePolicy.LIMIT_BY_COUNT) return;
                    HapticUtil.lightClick(v);
                    workingPolicy.limitMode = SnoozePolicy.LIMIT_BY_COUNT;
                    refreshAllViews();
                }
            });
            modeRow.addView(tabLimitCount);

            tabLimitDeadline = createTabChip("最晚到几点");
            tabLimitDeadline.setLayoutParams(new LinearLayout.LayoutParams(0, dp(34), 1.0f));
            tabLimitDeadline.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (workingPolicy.limitMode == SnoozePolicy.LIMIT_BY_DEADLINE) return;
                    HapticUtil.lightClick(v);
                    workingPolicy.limitMode = SnoozePolicy.LIMIT_BY_DEADLINE;
                    refreshAllViews();
                }
            });
            modeRow.addView(tabLimitDeadline);
            customContainer.addView(modeRow);
        }

        // 次数上限配置卡
        countLimitBox = createRoundedContainer(R.color.surface_container_light, R.color.divider_light, 14, 12);
        countLimitBox.setOrientation(LinearLayout.HORIZONTAL);
        countLimitBox.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams clbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clbLp.setMargins(0, dp(isPerAlarm ? 0 : 6), 0, dp(12));
        countLimitBox.setLayoutParams(clbLp);

        LinearLayout countTextCol = new LinearLayout(getContext());
        countTextCol.setOrientation(LinearLayout.VERTICAL);

        TextView tvCountTitle = new TextView(getContext());
        tvCountTitle.setText("最多延后次数");
        tvCountTitle.setTextSize(14);
        tvCountTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvCountTitle.setTextColor(color(R.color.text_main_light));
        countTextCol.addView(tvCountTitle);

        TextView tvCountSub = new TextView(getContext());
        tvCountSub.setText("达上限后禁止推迟，仅可关闭");
        tvCountSub.setTextSize(11);
        tvCountSub.setTextColor(color(R.color.text_sub_light));
        tvCountSub.setPadding(0, dp(2), 0, 0);
        countTextCol.addView(tvCountSub);

        countLimitBox.addView(countTextCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        btnCountMinus = createStepperButton("−");
        btnCountMinus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (workingPolicy.maxCount > SnoozePolicy.MIN_MAX_COUNT) {
                    HapticUtil.lightClick(v);
                    workingPolicy.maxCount--;
                    refreshAllViews();
                }
            }
        });
        countLimitBox.addView(btnCountMinus);

        tvCountValue = new TextView(getContext());
        tvCountValue.setTextSize(15);
        tvCountValue.setTypeface(Typeface.DEFAULT_BOLD);
        tvCountValue.setTextColor(color(R.color.text_main_light));
        tvCountValue.setGravity(Gravity.CENTER);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            tvCountValue.setFontFeatureSettings("tnum");
        }
        tvCountValue.setLayoutParams(new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT));
        countLimitBox.addView(tvCountValue);

        btnCountPlus = createStepperButton("+");
        btnCountPlus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (workingPolicy.maxCount < SnoozePolicy.MAX_MAX_COUNT) {
                    HapticUtil.lightClick(v);
                    workingPolicy.maxCount++;
                    refreshAllViews();
                }
            }
        });
        countLimitBox.addView(btnCountPlus);
        customContainer.addView(countLimitBox);

        // 最晚到几点配置卡（单闹钟模式）
        if (isPerAlarm) {
            deadlineLimitBox = createRoundedContainer(R.color.surface_container_light, R.color.divider_light, 14, 12);
            LinearLayout.LayoutParams dlbLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlbLp.setMargins(0, 0, 0, dp(12));
            deadlineLimitBox.setLayoutParams(dlbLp);

            LinearLayout dlTop = new LinearLayout(getContext());
            dlTop.setOrientation(LinearLayout.HORIZONTAL);
            dlTop.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout dlTextCol = new LinearLayout(getContext());
            dlTextCol.setOrientation(LinearLayout.VERTICAL);

            TextView tvDlTitle = new TextView(getContext());
            tvDlTitle.setText("最晚截止时刻");
            tvDlTitle.setTextSize(14);
            tvDlTitle.setTypeface(Typeface.DEFAULT_BOLD);
            tvDlTitle.setTextColor(color(R.color.text_main_light));
            dlTextCol.addView(tvDlTitle);

            TextView tvDlSub = new TextView(getContext());
            tvDlSub.setText("临近不足时自动缩至该时刻响最后一次");
            tvDlSub.setTextSize(11);
            tvDlSub.setTextColor(color(R.color.text_sub_light));
            tvDlSub.setPadding(0, dp(2), 0, 0);
            dlTextCol.addView(tvDlSub);

            dlTop.addView(dlTextCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

            tvDeadlineTime = new TextView(getContext());
            tvDeadlineTime.setTextSize(17);
            tvDeadlineTime.setTypeface(Typeface.DEFAULT_BOLD);
            tvDeadlineTime.setTextColor(color(R.color.primary_light));
            tvDeadlineTime.setBackgroundResource(R.drawable.bg_chip_pill_accent);
            tvDeadlineTime.setGravity(Gravity.CENTER);
            tvDeadlineTime.setPadding(dp(14), dp(6), dp(14), dp(6));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                tvDeadlineTime.setFontFeatureSettings("tnum");
            }
            tvDeadlineTime.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    HapticUtil.lightClick(v);
                    openDeadlineTimePicker();
                }
            });
            dlTop.addView(tvDeadlineTime);
            deadlineLimitBox.addView(dlTop);

            // 快捷偏移胶囊（相对于原闹钟时间 +15分 / +30分 / +45分 / +1小时）
            LinearLayout offsetRow = new LinearLayout(getContext());
            offsetRow.setOrientation(LinearLayout.HORIZONTAL);
            offsetRow.setPadding(0, dp(10), 0, 0);

            for (int i = 0; i < DEADLINE_OFFSETS.length; i++) {
                final int offset = DEADLINE_OFFSETS[i];
                String text = (offset == 60) ? "+1小时" : ("+" + offset + "分");
                TextView chip = createTabChip(text);
                chip.setTextSize(11);
                LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, dp(28), 1.0f);
                if (i > 0) olp.setMargins(dp(6), 0, 0, 0);
                chip.setLayoutParams(olp);
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        HapticUtil.lightClick(v);
                        int[] target = SnoozePolicy.suggestDeadlineAfter(alarmHour, alarmMinute, offset);
                        workingPolicy.deadlineHour = target[0];
                        workingPolicy.deadlineMinute = target[1];
                        refreshAllViews();
                    }
                });
                deadlineOffsetChips[i] = chip;
                offsetRow.addView(chip);
            }
            deadlineLimitBox.addView(offsetRow);
            customContainer.addView(deadlineLimitBox);
        }

        // 3.4 实时节奏预览卡
        previewCard = createRoundedContainer(R.color.primary_container_light, 0, 14, 12);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pLp.setMargins(0, 0, 0, dp(14));
        previewCard.setLayoutParams(pLp);

        tvPreview = new TextView(getContext());
        tvPreview.setTextSize(12);
        tvPreview.setTypeface(Typeface.DEFAULT_BOLD);
        tvPreview.setLineSpacing(dp(2), 1.0f);
        previewCard.addView(tvPreview);
        customContainer.addView(previewCard);

        root.addView(customContainer);

        // 4. 底部取消/保存按钮
        LinearLayout actions = new LinearLayout(getContext());
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        Button btnCancel = new Button(getContext());
        btnCancel.setText("取消");
        btnCancel.setTextSize(14);
        btnCancel.setTextColor(color(R.color.text_sub_light));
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
        actions.addView(btnCancel);

        btnSave = new Button(getContext());
        btnSave.setText("保存规则");
        btnSave.setTextSize(14);
        btnSave.setTypeface(Typeface.DEFAULT_BOLD);
        btnSave.setTextColor(Color.WHITE);
        btnSave.setBackgroundResource(R.drawable.bg_button_primary);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            btnSave.setStateListAnimator(null);
            btnSave.setElevation(0);
        }
        btnSave.setLayoutParams(new LinearLayout.LayoutParams(0, dp(44), 1.2f));
        btnSave.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!validateInputs()) return;
                HapticUtil.heavyConfirm(getContext());
                if (listener != null) {
                    listener.onSave(useCustom, workingPolicy.copy());
                }
                dismiss();
            }
        });
        actions.addView(btnSave);
        root.addView(actions);

        scrollView.addView(root);
        setContentView(scrollView);

        refreshAllViews();
    }

    private void openDeadlineTimePicker() {
        TimePickerDialog picker = new TimePickerDialog(
                getContext(),
                new TimePickerDialog.OnTimeSetListener() {
                    @Override
                    public void onTimeSet(TimePicker view, int hourOfDay, int minute) {
                        workingPolicy.deadlineHour = hourOfDay;
                        workingPolicy.deadlineMinute = minute;
                        refreshAllViews();
                    }
                },
                workingPolicy.deadlineHour,
                workingPolicy.deadlineMinute,
                true
        );
        picker.show();
    }

    private void refreshAllViews() {
        if (isPerAlarm) {
            styleTabChip(tabFollowGlobal, !useCustom);
            styleTabChip(tabCustom, useCustom);
            globalSummaryCard.setVisibility(useCustom ? View.GONE : View.VISIBLE);
            customContainer.setVisibility(useCustom ? View.VISIBLE : View.GONE);
        } else {
            customContainer.setVisibility(View.VISIBLE);
        }

        // 时长胶囊状态
        for (int i = 0; i < PRESET_MINUTES.length; i++) {
            boolean selected = !isCustomMinuteSelected && workingPolicy.baseMinutes == PRESET_MINUTES[i];
            styleTabChip(minuteChips[i], selected);
        }
        styleTabChip(minuteChips[PRESET_MINUTES.length], isCustomMinuteSelected);
        customMinuteInputRow.setVisibility(isCustomMinuteSelected ? View.VISIBLE : View.GONE);

        // 减半开关
        swHalving.setChecked(workingPolicy.halving);

        // 尺度切换状态
        if (isPerAlarm) {
            boolean isDeadline = workingPolicy.limitMode == SnoozePolicy.LIMIT_BY_DEADLINE;
            styleTabChip(tabLimitCount, !isDeadline);
            styleTabChip(tabLimitDeadline, isDeadline);
            countLimitBox.setVisibility(isDeadline ? View.GONE : View.VISIBLE);
            deadlineLimitBox.setVisibility(isDeadline ? View.VISIBLE : View.GONE);
        } else {
            countLimitBox.setVisibility(View.VISIBLE);
        }

        // 次数步进器
        tvCountValue.setText(workingPolicy.maxCount + " 次");
        btnCountMinus.setAlpha(workingPolicy.maxCount > SnoozePolicy.MIN_MAX_COUNT ? 1.0f : 0.35f);
        btnCountPlus.setAlpha(workingPolicy.maxCount < SnoozePolicy.MAX_MAX_COUNT ? 1.0f : 0.35f);

        // 截止时刻显示与快捷偏移高亮
        if (isPerAlarm && tvDeadlineTime != null) {
            tvDeadlineTime.setText(SnoozePolicy.formatTime(workingPolicy.deadlineHour, workingPolicy.deadlineMinute));
            for (int i = 0; i < DEADLINE_OFFSETS.length; i++) {
                int[] suggested = SnoozePolicy.suggestDeadlineAfter(alarmHour, alarmMinute, DEADLINE_OFFSETS[i]);
                boolean match = suggested[0] == workingPolicy.deadlineHour
                        && suggested[1] == workingPolicy.deadlineMinute;
                styleTabChip(deadlineOffsetChips[i], match);
            }
        }

        refreshPreviewAndSaveState();
    }

    private void refreshPreviewAndSaveState() {
        if (isPerAlarm && !useCustom) {
            btnSave.setEnabled(true);
            btnSave.setAlpha(1.0f);
            return;
        }

        String errorMsg = getValidationError();
        if (errorMsg != null) {
            setRoundedContainerColors(previewCard, R.color.accent_danger_container, 0, 14);
            tvPreview.setTextColor(color(R.color.accent_danger));
            tvPreview.setText(errorMsg);
            btnSave.setEnabled(false);
            btnSave.setAlpha(0.45f);
        } else {
            setRoundedContainerColors(previewCard, R.color.primary_container_light, 0, 14);
            tvPreview.setTextColor(color(R.color.on_primary_container_light));
            tvPreview.setText(workingPolicy.formatPreviewDescription(alarmHour, alarmMinute));
            btnSave.setEnabled(true);
            btnSave.setAlpha(1.0f);
        }
    }

    private boolean validateInputs() {
        if (isPerAlarm && !useCustom) {
            return true;
        }
        return getValidationError() == null;
    }

    private String getValidationError() {
        if (isCustomMinuteSelected) {
            int customVal = parseCustomMinutes();
            if (customVal < SnoozePolicy.MIN_BASE_MINUTES || customVal > SnoozePolicy.MAX_BASE_MINUTES) {
                return "请输入 1 ~ 60 之间的延后分钟数";
            }
            workingPolicy.baseMinutes = customVal;
        }
        if (isPerAlarm && workingPolicy.limitMode == SnoozePolicy.LIMIT_BY_DEADLINE) {
            if (workingPolicy.deadlineHour == alarmHour && workingPolicy.deadlineMinute == alarmMinute) {
                return "最晚截止时刻不能与闹钟响铃时间相同";
            }
        }
        return null;
    }

    private int parseCustomMinutes() {
        if (etCustomMinutes == null) return -1;
        String raw = etCustomMinutes.getText().toString().trim();
        if (raw.isEmpty()) return -1;
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private TextView createSectionLabel(String text) {
        TextView tv = new TextView(getContext());
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(color(R.color.text_main_light));
        return tv;
    }

    private TextView createTabChip(String text) {
        TextView chip = new TextView(getContext());
        chip.setText(text);
        chip.setTextSize(12);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setMaxLines(1);
        chip.setPadding(dp(6), 0, dp(6), 0);
        return chip;
    }

    private void styleTabChip(TextView chip, boolean selected) {
        if (chip == null) return;
        if (selected) {
            chip.setBackgroundResource(R.drawable.bg_chip_pill_selected);
            chip.setTextColor(Color.WHITE);
        } else {
            chip.setBackgroundResource(R.drawable.bg_chip_pill);
            chip.setTextColor(color(R.color.text_sub_light));
        }
    }

    private TextView createStepperButton(String symbol) {
        TextView btn = new TextView(getContext());
        btn.setText(symbol);
        btn.setTextSize(17);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextColor(color(R.color.primary_light));
        btn.setGravity(Gravity.CENTER);
        btn.setBackgroundResource(R.drawable.bg_chip_pill);
        btn.setLayoutParams(new LinearLayout.LayoutParams(dp(34), dp(34)));
        return btn;
    }

    private LinearLayout createRoundedContainer(int bgColorRes, int strokeColorRes, int radiusDp, int paddingDp) {
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(paddingDp), dp(paddingDp), dp(paddingDp), dp(paddingDp));
        setRoundedContainerColors(box, bgColorRes, strokeColorRes, radiusDp);
        return box;
    }

    private void setRoundedContainerColors(View view, int bgColorRes, int strokeColorRes, int radiusDp) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(radiusDp));
        bg.setColor(color(bgColorRes));
        if (strokeColorRes != 0) {
            bg.setStroke(dp(1), color(strokeColorRes));
        }
        view.setBackground(bg);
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

    private int color(int resId) {
        return getContext().getResources().getColor(resId);
    }

    private int dp(int value) {
        return (int) (value * getContext().getResources().getDisplayMetrics().density + 0.5f);
    }
}
