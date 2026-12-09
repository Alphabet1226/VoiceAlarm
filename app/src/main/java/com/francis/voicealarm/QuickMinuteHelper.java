package com.francis.voicealarm;

import android.app.Dialog;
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
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.DecimalFormat;
import java.util.Calendar;
import java.util.Locale;

/**
 * 相对时长（分钟 / 小时）快捷设定与自定义输入共享助手
 */
public class QuickMinuteHelper {

    public static final int MIN_CUSTOM_MINUTES = 1;
    public static final int MAX_CUSTOM_MINUTES = 1439;

    public interface OnQuickMinuteActionListener {
        void onSetAlarmOnce(int minutes);
        void onSaveShortcut(int minutes);
    }

    /**
     * 格式化首页快捷按钮文案（如：25分钟后、35分钟后、1.5小时后、1小时15分后）
     */
    public static String formatChipLabel(int minutes) {
        if (minutes < 60) {
            return minutes + "分钟后";
        }
        if (minutes % 60 == 0) {
            return (minutes / 60) + "小时后";
        }
        if (minutes % 6 == 0) {
            DecimalFormat df = new DecimalFormat("0.#");
            return df.format(minutes / 60.0) + "小时后";
        }
        int h = minutes / 60;
        int m = minutes % 60;
        return h + "小时" + m + "分后";
    }

    /**
     * 格式化编辑弹窗内的紧凑时长文案（如：+25分、+35分、+1.5h）
     */
    public static String formatShortChipLabel(int minutes) {
        if (minutes < 60) {
            return "+" + minutes + "分";
        }
        if (minutes % 60 == 0) {
            return "+" + (minutes / 60) + "h";
        }
        if (minutes % 6 == 0) {
            DecimalFormat df = new DecimalFormat("0.#");
            return "+" + df.format(minutes / 60.0) + "h";
        }
        int h = minutes / 60;
        int m = minutes % 60;
        return "+" + h + "h" + m + "m";
    }

    /**
     * 弹出支持「分钟 / 小时（含小数如 1.5h）」的自定义时长弹窗
     * @param allowSaveShortcut true=首页添加快捷模式（提供「仅设本次」和「存为快捷」）；false=编辑弹窗应用模式
     */
    public static void showCustomMinutesDialog(final Context context, final boolean allowSaveShortcut,
                                               final OnQuickMinuteActionListener listener) {
        final Dialog dialog = new Dialog(context, R.style.AppTheme_Dialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        final boolean[] isHourMode = {false};

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(context, 18), dp(context, 16), dp(context, 18), dp(context, 18));

        GradientDrawable rootBg = new GradientDrawable();
        rootBg.setShape(GradientDrawable.RECTANGLE);
        rootBg.setCornerRadius(dp(context, 24));
        rootBg.setColor(context.getResources().getColor(R.color.surface_light));
        root.setBackground(rootBg);

        // 1. 顶部标题与关闭按钮
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(context, 2), 0, dp(context, 2), dp(context, 12));

        TextView tvTitle = new TextView(context);
        tvTitle.setText(allowSaveShortcut ? "添加或设定时长" : "几分钟后响铃");
        tvTitle.setTextSize(18);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(context.getResources().getColor(R.color.text_main_light));
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        TextView btnClose = new TextView(context);
        btnClose.setText("✕");
        btnClose.setTextSize(17);
        btnClose.setTextColor(context.getResources().getColor(R.color.text_tertiary_light));
        btnClose.setPadding(dp(context, 8), dp(context, 4), dp(context, 4), dp(context, 4));
        btnClose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        header.addView(btnClose);
        root.addView(header);

        // 2. 单位切换胶囊（分钟 / 小时）
        LinearLayout unitRow = new LinearLayout(context);
        unitRow.setOrientation(LinearLayout.HORIZONTAL);
        unitRow.setPadding(0, 0, 0, dp(context, 10));

        final TextView tabMinute = new TextView(context);
        tabMinute.setText("按分钟");
        tabMinute.setTextSize(12);
        tabMinute.setTypeface(Typeface.DEFAULT_BOLD);
        tabMinute.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tabMinLp = new LinearLayout.LayoutParams(0, dp(context, 32), 1.0f);
        tabMinLp.setMargins(0, 0, dp(context, 8), 0);
        tabMinute.setLayoutParams(tabMinLp);
        unitRow.addView(tabMinute);

        final TextView tabHour = new TextView(context);
        tabHour.setText("按小时（支持如 1.5）");
        tabHour.setTextSize(12);
        tabHour.setTypeface(Typeface.DEFAULT_BOLD);
        tabHour.setGravity(Gravity.CENTER);
        tabHour.setLayoutParams(new LinearLayout.LayoutParams(0, dp(context, 32), 1.0f));
        unitRow.addView(tabHour);

        root.addView(unitRow);

        // 3. 数值输入胶囊
        LinearLayout inputRow = new LinearLayout(context);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setBackgroundResource(R.drawable.bg_input_field);
        inputRow.setPadding(dp(context, 16), dp(context, 6), dp(context, 16), dp(context, 6));

        final EditText etValue = new EditText(context);
        etValue.setBackgroundColor(Color.TRANSPARENT);
        etValue.setFilters(new InputFilter[]{new InputFilter.LengthFilter(5)});
        etValue.setHintTextColor(context.getResources().getColor(R.color.text_tertiary_light));
        etValue.setTextSize(22);
        etValue.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        etValue.setTextColor(context.getResources().getColor(R.color.text_main_light));
        etValue.setSingleLine(true);
        etValue.setImeOptions(EditorInfo.IME_ACTION_DONE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            etValue.setFontFeatureSettings("tnum");
        }
        inputRow.addView(etValue, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        final TextView tvUnit = new TextView(context);
        tvUnit.setTextSize(14);
        tvUnit.setTypeface(Typeface.DEFAULT_BOLD);
        tvUnit.setTextColor(context.getResources().getColor(R.color.text_sub_light));
        tvUnit.setPadding(dp(context, 8), 0, 0, 0);
        inputRow.addView(tvUnit);

        root.addView(inputRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 52)));

        // 4. 实时响铃时间预览
        final TextView tvPreview = new TextView(context);
        tvPreview.setTextSize(13);
        tvPreview.setTypeface(Typeface.DEFAULT_BOLD);
        tvPreview.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prevLp.setMargins(0, dp(context, 10), 0, dp(context, 16));
        root.addView(tvPreview, prevLp);

        // 5. 底部操作按钮
        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        final Button btnSecondary = new Button(context);
        btnSecondary.setText(allowSaveShortcut ? "仅设本次" : "取消");
        btnSecondary.setTextSize(14);
        btnSecondary.setTextColor(context.getResources().getColor(R.color.text_sub_light));
        btnSecondary.setBackgroundResource(R.drawable.bg_button_secondary);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            btnSecondary.setStateListAnimator(null);
            btnSecondary.setElevation(0);
        }
        LinearLayout.LayoutParams secLp = new LinearLayout.LayoutParams(0, dp(context, 44), 1.0f);
        secLp.setMargins(0, 0, dp(context, 8), 0);
        btnSecondary.setLayoutParams(secLp);
        actions.addView(btnSecondary);

        final Button btnPrimary = new Button(context);
        btnPrimary.setText(allowSaveShortcut ? "存为快捷" : "应用时间");
        btnPrimary.setTextSize(14);
        btnPrimary.setTypeface(Typeface.DEFAULT_BOLD);
        btnPrimary.setTextColor(Color.WHITE);
        btnPrimary.setBackgroundResource(R.drawable.bg_button_primary);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            btnPrimary.setStateListAnimator(null);
            btnPrimary.setElevation(0);
        }
        btnPrimary.setLayoutParams(new LinearLayout.LayoutParams(0, dp(context, 44), 1.15f));
        actions.addView(btnPrimary);

        root.addView(actions);
        dialog.setContentView(root);

        final Runnable refreshState = new Runnable() {
            @Override
            public void run() {
                String raw = etValue.getText().toString().trim();
                if (raw.isEmpty()) {
                    tvPreview.setText(isHourMode[0]
                            ? "请输入 0.1 ~ 23.9 小时（如 1.5）"
                            : "请输入 1 ~ 1439 分钟（如 25、35）");
                    tvPreview.setTextColor(context.getResources().getColor(R.color.text_tertiary_light));
                    setActionButtonsEnabled(btnPrimary, btnSecondary, allowSaveShortcut, false);
                    return;
                }
                int mins = parseInputAsMinutes(raw, isHourMode[0]);
                if (mins < MIN_CUSTOM_MINUTES || mins > MAX_CUSTOM_MINUTES) {
                    tvPreview.setText("时长需在 1 分钟 ~ 23 小时 59 分之内");
                    tvPreview.setTextColor(context.getResources().getColor(R.color.accent_danger));
                    setActionButtonsEnabled(btnPrimary, btnSecondary, allowSaveShortcut, false);
                } else {
                    tvPreview.setText(formatTargetPreview(mins, isHourMode[0]));
                    tvPreview.setTextColor(context.getResources().getColor(R.color.primary_light));
                    setActionButtonsEnabled(btnPrimary, btnSecondary, allowSaveShortcut, true);
                }
            }
        };

        final Runnable applyUnitUi = new Runnable() {
            @Override
            public void run() {
                if (isHourMode[0]) {
                    tabHour.setBackgroundResource(R.drawable.bg_chip_pill_selected);
                    tabHour.setTextColor(Color.WHITE);
                    tabMinute.setBackgroundResource(R.drawable.bg_chip_pill);
                    tabMinute.setTextColor(context.getResources().getColor(R.color.text_sub_light));
                    etValue.setHint("如 1.5");
                    tvUnit.setText("小时后");
                    etValue.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
                    etValue.setKeyListener(DigitsKeyListener.getInstance("0123456789."));
                } else {
                    tabMinute.setBackgroundResource(R.drawable.bg_chip_pill_selected);
                    tabMinute.setTextColor(Color.WHITE);
                    tabHour.setBackgroundResource(R.drawable.bg_chip_pill);
                    tabHour.setTextColor(context.getResources().getColor(R.color.text_sub_light));
                    etValue.setHint("如 35");
                    tvUnit.setText("分钟后");
                    etValue.setInputType(InputType.TYPE_CLASS_NUMBER);
                    etValue.setKeyListener(DigitsKeyListener.getInstance("0123456789"));
                }
                etValue.setSelection(etValue.getText().length());
                refreshState.run();
            }
        };

        tabMinute.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!isHourMode[0]) return;
                HapticUtil.lightClick(v);
                isHourMode[0] = false;
                applyUnitUi.run();
            }
        });

        tabHour.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isHourMode[0]) return;
                HapticUtil.lightClick(v);
                isHourMode[0] = true;
                applyUnitUi.run();
            }
        });

        etValue.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                refreshState.run();
            }
        });

        btnSecondary.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!allowSaveShortcut) {
                    dialog.dismiss();
                    return;
                }
                int mins = parseInputAsMinutes(etValue.getText().toString().trim(), isHourMode[0]);
                if (mins >= MIN_CUSTOM_MINUTES && mins <= MAX_CUSTOM_MINUTES) {
                    HapticUtil.heavyConfirm(context);
                    dialog.dismiss();
                    if (listener != null) {
                        listener.onSetAlarmOnce(mins);
                    }
                }
            }
        });

        final Runnable primaryAction = new Runnable() {
            @Override
            public void run() {
                int mins = parseInputAsMinutes(etValue.getText().toString().trim(), isHourMode[0]);
                if (mins >= MIN_CUSTOM_MINUTES && mins <= MAX_CUSTOM_MINUTES) {
                    HapticUtil.heavyConfirm(context);
                    dialog.dismiss();
                    if (listener != null) {
                        if (allowSaveShortcut) {
                            listener.onSaveShortcut(mins);
                        } else {
                            listener.onSetAlarmOnce(mins);
                        }
                    }
                }
            }
        };

        btnPrimary.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                primaryAction.run();
            }
        });

        etValue.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    primaryAction.run();
                    return true;
                }
                return false;
            }
        });

        applyUnitUi.run();

        Window window = dialog.getWindow();
        if (window != null) {
            window.setVolumeControlStream(AudioManager.STREAM_ALARM);
            int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
            int dialogWidth = Math.min((int) (screenWidth * 0.90f), dp(context, 340));
            window.setLayout(dialogWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.CENTER);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }

        dialog.show();
        etValue.requestFocus();
    }

    private static void setActionButtonsEnabled(Button primary, Button secondary,
                                                boolean allowSaveShortcut, boolean valid) {
        primary.setEnabled(valid);
        primary.setAlpha(valid ? 1.0f : 0.45f);
        if (allowSaveShortcut) {
            secondary.setEnabled(valid);
            secondary.setAlpha(valid ? 1.0f : 0.45f);
        }
    }

    public static String formatTargetPreview(int minutes, boolean showMinutesCount) {
        Calendar now = Calendar.getInstance();
        Calendar target = AlarmItem.computeTargetAfterMinutes(minutes);
        boolean isTomorrow = target.get(Calendar.YEAR) != now.get(Calendar.YEAR)
                || target.get(Calendar.DAY_OF_YEAR) != now.get(Calendar.DAY_OF_YEAR);
        int hour = target.get(Calendar.HOUR_OF_DAY);
        int minute = target.get(Calendar.MINUTE);
        String dayPrefix = isTomorrow ? "明天" : "今天";
        if (showMinutesCount) {
            return String.format(Locale.getDefault(), "%d 分钟后 · 将于 %s %02d:%02d（%s）响铃",
                    minutes, dayPrefix, hour, minute, AlarmItem.getPeriodLabel(hour));
        }
        return String.format(Locale.getDefault(), "将于 %s %02d:%02d（%s）响铃 · 单次",
                dayPrefix, hour, minute, AlarmItem.getPeriodLabel(hour));
    }

    private static int parseInputAsMinutes(String raw, boolean isHourMode) {
        if (raw == null || raw.isEmpty() || ".".equals(raw)) {
            return -1;
        }
        try {
            if (isHourMode) {
                double hours = Double.parseDouble(raw);
                if (Double.isNaN(hours) || Double.isInfinite(hours) || hours <= 0) {
                    return -1;
                }
                long rounded = Math.round(hours * 60.0);
                if (rounded < MIN_CUSTOM_MINUTES || rounded > MAX_CUSTOM_MINUTES) {
                    return -1;
                }
                return (int) rounded;
            }
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static int dp(Context context, int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
    }
}
