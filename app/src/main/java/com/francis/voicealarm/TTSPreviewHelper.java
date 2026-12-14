package com.francis.voicealarm;

import android.content.Context;
import android.media.AudioManager;
import android.widget.Toast;

/**
 * 统一时间播报文案生成与即时试听助手
 * 默认直接接入内置广播级高清真人普通话语音引擎，0ms 延迟，开箱即用，100% 确保在小米等各类机型上即刻响亮发声
 */
public class TTSPreviewHelper {

    /** 旧版本延后实例写入的占位备注：仅用于识别并静默，不再作为播报内容 */
    public static final String LEGACY_SNOOZE_LABEL = "稍后提醒";

    private static TTSPreviewHelper sInstance;
    private final Context appContext;
    private final BuiltinVoiceSpeaker voiceSpeaker;
    private OnPlayStateListener currentListener;

    public interface OnPlayStateListener {
        void onStart();
        void onDone();
    }

    public static synchronized TTSPreviewHelper getInstance(Context context) {
        if (sInstance == null) {
            sInstance = new TTSPreviewHelper(context.getApplicationContext());
        }
        return sInstance;
    }

    private TTSPreviewHelper(final Context context) {
        this.appContext = context.getApplicationContext();
        this.voiceSpeaker = BuiltinVoiceSpeaker.getInstance(appContext);
        this.voiceSpeaker.warmupTts();
    }

    /**
     * 生成优雅自然的中文时间播报文案（供通知栏或系统展示使用）
     */
    public static String buildSpokenText(int hour, int minute, String label) {
        String period;
        int displayHour = hour;
        if (hour >= 0 && hour < 6) {
            period = "凌晨";
        } else if (hour < 9) {
            period = "早上";
        } else if (hour < 12) {
            period = "上午";
        } else if (hour == 12) {
            period = "中午";
        } else if (hour < 18) {
            period = "下午";
            displayHour = hour > 12 ? hour - 12 : hour;
        } else {
            period = "晚上";
            displayHour = hour > 12 ? hour - 12 : hour;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("现在时间，").append(period).append(displayHour).append("点");
        if (minute == 0) {
            sb.append("整");
        } else if (minute < 10) {
            sb.append("零").append(minute).append("分");
        } else {
            sb.append(minute).append("分");
        }

        if (label != null && !label.trim().isEmpty()) {
            sb.append("。").append(label.trim());
        } else {
            sb.append("，起床啦");
        }

        return sb.toString();
    }

    /**
     * 解析本次响铃的语音收尾文案（唯一事实来源，通知栏与服务播报共用）
     * 1. 延后实例：收尾改为「第二次」「最后一次」这类序号，替代过去永远重复的「稍后提醒」；
     * 2. 普通闹钟：沿用用户备注，无备注时回落到女友版俏皮话或空文案（由内置切片兜底）。
     */
    public static String resolveSpokenLabel(Context context, AlarmItem item, long nowMillis) {
        String base = (item != null && item.label != null) ? item.label.trim() : "";
        if (LEGACY_SNOOZE_LABEL.equals(base)) {
            // 旧版延后实例的占位备注不再重复播报，避免与序号收尾撞车
            base = "";
        }
        String ordinal = buildSnoozeOrdinal(context, item, nowMillis);
        if (ordinal != null) {
            return base.isEmpty() ? ordinal : base + "，" + ordinal;
        }
        if (!base.isEmpty()) {
            return base;
        }
        return GirlfriendPhrases.isGirlfriendEdition() ? GirlfriendPhrases.pickRandomEntry().text : "";
    }

    /**
     * 延后实例的序号收尾：第 N 次（含首次响铃计数）；已无延后机会时播报「最后一次」。
     * 非延后实例返回 null，交由普通备注逻辑处理。
     */
    public static String buildSnoozeOrdinal(Context context, AlarmItem item, long nowMillis) {
        if (item == null || !item.isSnoozeInstance) {
            return null;
        }
        SnoozePolicy.SnoozeDecision decision = SnoozePolicy.evaluate(context, item, nowMillis);
        if (decision == null || !decision.allowed) {
            return "最后一次";
        }
        return "第" + chineseNumber(Math.max(1, item.snoozeCountUsed) + 1) + "次";
    }

    /**
     * 阿拉伯数字转中文读法（覆盖延后次数上限 20 次以内的全部取值），保证语音合成念得自然
     */
    private static String chineseNumber(int n) {
        final String[] digits = {"零", "一", "二", "三", "四", "五", "六", "七", "八", "九"};
        if (n >= 0 && n < 10) {
            return digits[n];
        }
        if (n == 10) {
            return "十";
        }
        if (n < 20) {
            return "十" + digits[n - 10];
        }
        if (n < 100) {
            int tens = n / 10;
            int ones = n % 10;
            return digits[tens] + "十" + (ones == 0 ? "" : digits[ones]);
        }
        return String.valueOf(n);
    }

    /**
     * 播放试听（统一走 STREAM_ALARM 闹钟声音通道，绝不占用媒体声音通道）
     */
    public void speakPreview(Context context, int hour, int minute, String label, final OnPlayStateListener listener) {
        stopPreview();

        this.currentListener = listener;
        ensureAlarmPreviewVolume(context);

        Toast.makeText(context, "正在试听闹钟报时...", Toast.LENGTH_SHORT).show();

        final boolean isCustomRemark = (label != null && CustomRemarkTtsHelper.matchExactBuiltinTag(label) == null);

        voiceSpeaker.play(hour, minute, label, true, AudioManager.STREAM_ALARM, new BuiltinVoiceSpeaker.PlayCallback() {
            @Override
            public void onStart() {
                if (currentListener != null) {
                    currentListener.onStart();
                }
            }

            @Override
            public void onDone() {
                if (isCustomRemark && voiceSpeaker.wasLastCustomRemarkFallback()) {
                    Toast.makeText(appContext, "系统语音引擎未就绪，已用默认提示音替代备注", Toast.LENGTH_SHORT).show();
                }
                if (currentListener != null) {
                    currentListener.onDone();
                }
            }

            @Override
            public void onError(String error) {
                if (currentListener != null) {
                    currentListener.onDone();
                }
            }
        });
    }

    /**
     * 试听指定内置语音切片（走 STREAM_ALARM 闹钟通道）
     */
    public void speakClipPreview(Context context, String clipName, final OnPlayStateListener listener) {
        stopPreview();
        this.currentListener = listener;
        ensureAlarmPreviewVolume(context);

        voiceSpeaker.playClipOnly(clipName, AudioManager.STREAM_ALARM, 1.0f, new BuiltinVoiceSpeaker.PlayCallback() {
            @Override
            public void onStart() {
                if (currentListener != null) {
                    currentListener.onStart();
                }
            }

            @Override
            public void onDone() {
                if (currentListener != null) {
                    currentListener.onDone();
                }
            }

            @Override
            public void onError(String error) {
                if (currentListener != null) {
                    currentListener.onDone();
                }
            }
        });
    }

    private void ensureAlarmPreviewVolume(Context context) {
        try {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                int curVol = am.getStreamVolume(AudioManager.STREAM_ALARM);
                int maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM);
                if (curVol == 0) {
                    am.setStreamVolume(AudioManager.STREAM_ALARM, Math.max(1, (int) (maxVol * 0.5f)), AudioManager.FLAG_SHOW_UI);
                    Toast.makeText(context, "已为您调大闹钟音量", Toast.LENGTH_SHORT).show();
                }
            }
        } catch (Throwable ignored) {}
    }

    public void stopPreview() {
        voiceSpeaker.stop();
        if (currentListener != null) {
            currentListener.onDone();
        }
    }

    public boolean isPlaying() {
        return voiceSpeaker.isPlaying();
    }
}
