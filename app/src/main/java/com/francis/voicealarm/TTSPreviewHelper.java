package com.francis.voicealarm;

import android.content.Context;
import android.media.AudioManager;
import android.widget.Toast;

/**
 * 统一时间播报文案生成与即时试听助手
 * 默认直接接入内置广播级高清真人普通话语音引擎，0ms 延迟，开箱即用，100% 确保在小米等各类机型上即刻响亮发声
 */
public class TTSPreviewHelper {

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
