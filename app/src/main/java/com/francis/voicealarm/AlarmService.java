package com.francis.voicealarm;

import android.app.ActivityOptions;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.Vibrator;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 核心闹钟前台服务
 * 混合唤醒引擎：复用手机本地闹钟铃声（32秒非线性由轻入重渐强）+ 定时穿插实时真人普通话报时
 */
public class AlarmService extends Service {

    private static final String TAG = "AlarmService";

    public static final String ACTION_STOP_ALARM = BuildConfig.APPLICATION_ID + ".ACTION_STOP_ALARM";
    public static final String ACTION_SNOOZE_ALARM = BuildConfig.APPLICATION_ID + ".ACTION_SNOOZE_ALARM";

    public static final String ACTION_AUDIO_STATE = BuildConfig.APPLICATION_ID + ".ACTION_AUDIO_STATE";
    public static final String EXTRA_AUDIO_PHASE = "extra_audio_phase";
    public static final String EXTRA_CRESCENDO_PROGRESS = "extra_crescendo_progress";
    public static final String EXTRA_SPOKEN_REMARK = "extra_spoken_remark";
    public static final String PHASE_NAME_RINGTONE = "ringtone";
    public static final String PHASE_NAME_VOICE = "voice";
    public static final String PHASE_NAME_FALLBACK = "fallback";

    private static final String CHANNEL_ID = "voice_alarm_alert_channel_v2";
    private static final int NOTIFICATION_ID = 2026;
    private static final long AUTO_STOP_DELAY_MS = 10 * 60 * 1000L; // 响铃持续 10 分钟若无人操作则自动停止

    // 渐强与穿插播报节奏参数
    private static final long CRESCENDO_DURATION_MS = 32_000L;
    private static final float MIN_VOLUME_GAIN = 0.08f;
    private static final float MAX_VOLUME_GAIN = 1.00f;
    private static final float MIN_VOICE_GAIN = 0.38f;
    private static final long FIRST_RINGTONE_SEGMENT_MS = 7_500L;
    private static final long RINGTONE_SEGMENT_MS = 10_000L;
    private static final long FADE_OUT_MS = 450L;
    private static final long POST_VOICE_GAP_MS = 350L;
    private static final long FADE_IN_MS = 550L;
    private static final long TICK_INTERVAL_MS = 150L;

    private enum EnginePhase {
        IDLE,
        RINGTONE,
        FADING_OUT_FOR_VOICE,
        VOICE,
        FALLBACK_VOICE
    }

    private PowerManager.WakeLock wakeLock;
    private PowerManager.WakeLock screenWakeLock;
    private BuiltinVoiceSpeaker voiceSpeaker;
    private Vibrator vibrator;
    private Handler handler;
    private Runnable autoStopRunnable;
    private boolean isDestroyed = false;

    private MediaPlayer ringtonePlayer;
    private boolean hasRingtone = false;
    private EnginePhase currentPhase = EnginePhase.IDLE;
    private long alertStartElapsedMs = 0L;
    private long fadeInStartElapsedMs = 0L;
    private long fadeOutStartElapsedMs = 0L;
    private int tickCounter = 0;

    private boolean isOneTimeAlarm = true;
    private long currentAlarmId = -1;
    private AlarmItem currentAlarmItem;
    private String alarmLabel = "";
    private String effectiveSpokenLabel = "";
    private int currentHour = 7;
    private int currentMinute = 0;
    private Object alarmFocusRequest;

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (isDestroyed || currentPhase == EnginePhase.IDLE) return;
            onAudioTick();
            handler.postDelayed(this, TICK_INTERVAL_MS);
        }
    };

    private final Runnable segmentSwitchRunnable = new Runnable() {
        @Override
        public void run() {
            if (isDestroyed || currentPhase != EnginePhase.RINGTONE) return;
            beginFadeOutForVoice();
        }
    };

    private final Runnable resumeRingtoneRunnable = new Runnable() {
        @Override
        public void run() {
            if (isDestroyed || currentPhase == EnginePhase.IDLE) return;
            resumeRingtoneAfterVoice();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        handler = new Handler(Looper.getMainLooper());

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VoiceAlarm::WakeLock");
            wakeLock.acquire(10 * 60 * 1000L);
        }

        vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        voiceSpeaker = BuiltinVoiceSpeaker.getInstance(this);
        voiceSpeaker.warmupTts();

        createNotificationChannel();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                try {
                    nm.deleteNotificationChannel("voice_alarm_channel");
                } catch (Exception ignored) {}

                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID,
                        "语音报时闹钟全屏提醒",
                        NotificationManager.IMPORTANCE_HIGH
                );
                channel.setDescription("用于闹钟响起时的渐强铃声、真人语音播报、锁屏全屏显示及震动唤醒");
                channel.setSound(null, null);
                channel.enableVibration(true);
                channel.setVibrationPattern(new long[]{0, 600, 400, 600, 1000});
                channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                channel.setBypassDnd(true);
                nm.createNotificationChannel(channel);
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String action = intent.getAction();
            if (ACTION_STOP_ALARM.equals(action)) {
                long alarmId = intent.getLongExtra(AlarmScheduler.EXTRA_ALARM_ID, currentAlarmId);
                if (alarmId != -1) {
                    AlarmItem item = AlarmStorage.findAlarm(this, alarmId);
                    if (item != null && item.repeatDays == 0) {
                        AlarmStorage.deleteAlarm(this, alarmId);
                    }
                }
                stopSelf();
                return START_NOT_STICKY;
            } else if (ACTION_SNOOZE_ALARM.equals(action)) {
                AlarmItem snoozeSource = AlarmScheduler.readAlarmFromExtras(intent);
                if (snoozeSource == null) {
                    snoozeSource = currentAlarmItem;
                }
                if (snoozeSource == null) {
                    long alarmId = intent.getLongExtra(AlarmScheduler.EXTRA_ALARM_ID, currentAlarmId);
                    snoozeSource = (alarmId != -1) ? AlarmStorage.findAlarm(this, alarmId) : null;
                }
                String snoozeLabel = intent.getStringExtra(AlarmScheduler.EXTRA_ALARM_LABEL);
                snooze(snoozeSource, snoozeLabel);
                stopSelf();
                return START_NOT_STICKY;
            }

            AlarmItem parsedItem = AlarmScheduler.readAlarmFromExtras(intent);
            currentAlarmId = intent.getLongExtra(AlarmScheduler.EXTRA_ALARM_ID,
                    parsedItem != null ? parsedItem.id : -1);
            if (parsedItem == null && currentAlarmId != -1) {
                parsedItem = AlarmStorage.findAlarm(this, currentAlarmId);
            }
            if (parsedItem != null) {
                currentAlarmItem = parsedItem.copy();
                alarmLabel = currentAlarmItem.label;
                currentHour = currentAlarmItem.hour;
                currentMinute = currentAlarmItem.minute;
                isOneTimeAlarm = (currentAlarmItem.repeatDays == 0);
            } else {
                Calendar c = Calendar.getInstance();
                currentHour = c.get(Calendar.HOUR_OF_DAY);
                currentMinute = c.get(Calendar.MINUTE);
                alarmLabel = "";
                currentAlarmItem = new AlarmItem(currentAlarmId, currentHour, currentMinute, true, "", 0);
            }
        }

        wakeUpScreen();
        launchAlertActivityDirectly();

        Intent fullScreenIntent = new Intent(this, AlarmAlertActivity.class);
        if (currentAlarmItem != null) {
            AlarmScheduler.writeAlarmExtras(fullScreenIntent, currentAlarmItem);
        } else {
            fullScreenIntent.putExtra(AlarmScheduler.EXTRA_ALARM_ID, currentAlarmId);
            fullScreenIntent.putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, alarmLabel);
            fullScreenIntent.putExtra(AlarmScheduler.EXTRA_ALARM_HOUR, currentHour);
            fullScreenIntent.putExtra(AlarmScheduler.EXTRA_ALARM_MINUTE, currentMinute);
            fullScreenIntent.putExtra(AlarmScheduler.EXTRA_ALARM_REPEAT, isOneTimeAlarm ? 0 : 1);
        }
        fullScreenIntent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP
        );

        PendingIntent fullScreenPendingIntent;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Bundle options = null;
            try {
                ActivityOptions actOptions = ActivityOptions.makeBasic();
                actOptions.setPendingIntentCreatorBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                actOptions.setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                options = actOptions.toBundle();
            } catch (Throwable ignored) {}

            fullScreenPendingIntent = PendingIntent.getActivity(
                    this,
                    (int) currentAlarmId,
                    fullScreenIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE,
                    options
            );
        } else {
            fullScreenPendingIntent = PendingIntent.getActivity(
                    this,
                    (int) currentAlarmId,
                    fullScreenIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
        }

        Intent stopIntent = new Intent(this, AlarmService.class);
        stopIntent.setAction(ACTION_STOP_ALARM);
        stopIntent.putExtra(AlarmScheduler.EXTRA_ALARM_ID, currentAlarmId);
        PendingIntent stopPendingIntent = PendingIntent.getService(
                this,
                1,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }

        String notifyLabel = (alarmLabel != null && !alarmLabel.trim().isEmpty())
                ? alarmLabel.trim()
                : (GirlfriendPhrases.isGirlfriendEdition() ? GirlfriendPhrases.pickRandomEntry().text : "");

        Notification notification = builder
                .setSmallIcon(R.drawable.ic_alarm_clock)
                .setContentTitle(GirlfriendPhrases.isGirlfriendEdition() ? "小葡萄专属闹钟正在响铃" : "语音报时闹钟正在响铃")
                .setContentText(TTSPreviewHelper.buildSpokenText(currentHour, currentMinute, notifyLabel))
                .setPriority(Notification.PRIORITY_MAX)
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setFullScreenIntent(fullScreenPendingIntent, true)
                .setContentIntent(fullScreenPendingIntent)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "关闭闹钟", stopPendingIntent)
                .setOngoing(true)
                .setAutoCancel(false)
                .build();

        startForeground(NOTIFICATION_ID, notification);

        startAlertRoutine();
        scheduleAutoStop();

        return START_STICKY;
    }

    private void wakeUpScreen() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                @SuppressWarnings("deprecation")
                PowerManager.WakeLock lock = pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                | PowerManager.ACQUIRE_CAUSES_WAKEUP
                                | PowerManager.ON_AFTER_RELEASE,
                        "VoiceAlarm:ServiceScreenWakeLock"
                );
                lock.acquire(10 * 1000L);
                this.screenWakeLock = lock;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void launchAlertActivityDirectly() {
        try {
            Intent alertIntent = new Intent(this, AlarmAlertActivity.class);
            if (currentAlarmItem != null) {
                AlarmScheduler.writeAlarmExtras(alertIntent, currentAlarmItem);
            } else {
                alertIntent.putExtra(AlarmScheduler.EXTRA_ALARM_ID, currentAlarmId);
                alertIntent.putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, alarmLabel);
                alertIntent.putExtra(AlarmScheduler.EXTRA_ALARM_HOUR, currentHour);
                alertIntent.putExtra(AlarmScheduler.EXTRA_ALARM_MINUTE, currentMinute);
                alertIntent.putExtra(AlarmScheduler.EXTRA_ALARM_REPEAT, isOneTimeAlarm ? 0 : 1);
            }
            alertIntent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP
            );
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                try {
                    ActivityOptions options = ActivityOptions.makeBasic();
                    options.setPendingIntentCreatorBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                    options.setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                    startActivity(alertIntent, options.toBundle());
                    return;
                } catch (Throwable ignored) {}
            }
            startActivity(alertIntent);
        } catch (Throwable t) {
            Log.w(TAG, "Failed to launch AlarmAlertActivity directly, relying on fullScreenIntent", t);
        }
    }

    private void snooze(AlarmItem source, String overrideLabel) {
        long now = System.currentTimeMillis();
        SnoozePolicy.SnoozeDecision decision = SnoozePolicy.evaluate(this, source, now);
        if (!decision.allowed) {
            Log.w(TAG, "Snooze rejected by policy: " + decision.denyReason);
            return;
        }

        SnoozePolicy policySnapshot = SnoozePolicy.resolveEffectivePolicy(this, source).copy();

        AlarmItem snoozeItem = new AlarmItem();
        if (source != null && source.isSnoozeInstance && source.id > 0) {
            snoozeItem.id = source.id;
        } else {
            snoozeItem.id = generateUniqueSnoozeId();
        }
        snoozeItem.hour = decision.nextScheduledHour;
        snoozeItem.minute = decision.nextScheduledMinute;
        snoozeItem.enabled = true;
        String resolvedLabel = (overrideLabel != null && !overrideLabel.trim().isEmpty())
                ? overrideLabel.trim()
                : (source != null && source.label != null && !source.label.trim().isEmpty()
                        ? source.label.trim()
                        : "稍后提醒");
        snoozeItem.label = resolvedLabel;
        snoozeItem.repeatDays = 0;

        snoozeItem.isSnoozeInstance = true;
        snoozeItem.snoozeCountUsed = (source != null ? source.snoozeCountUsed : 0) + 1;
        snoozeItem.snoozeDeadlineMillis = decision.deadlineMillis;
        snoozeItem.snoozeOrigHour = (source != null && source.snoozeOrigHour >= 0)
                ? source.snoozeOrigHour
                : (source != null ? source.hour : -1);
        snoozeItem.snoozeOrigMinute = (source != null && source.snoozeOrigMinute >= 0)
                ? source.snoozeOrigMinute
                : (source != null ? source.minute : -1);
        snoozeItem.useCustomSnooze = true;
        snoozeItem.customSnoozePolicy = policySnapshot;

        AlarmStorage.updateAlarm(this, snoozeItem);
        AlarmScheduler.scheduleAlarm(this, snoozeItem);
    }

    private long generateUniqueSnoozeId() {
        List<AlarmItem> existing = AlarmStorage.loadAlarms(this);
        Set<Long> usedIds = new HashSet<>();
        Set<Integer> usedReqCodes = new HashSet<>();
        for (AlarmItem item : existing) {
            usedIds.add(item.id);
            usedReqCodes.add((int) item.id);
        }
        long candidate = System.currentTimeMillis();
        while (usedIds.contains(candidate) || usedReqCodes.contains((int) candidate)) {
            candidate++;
        }
        return candidate;
    }

    private void scheduleAutoStop() {
        if (autoStopRunnable != null) {
            handler.removeCallbacks(autoStopRunnable);
        }
        autoStopRunnable = new Runnable() {
            @Override
            public void run() {
                if (!isDestroyed) {
                    stopSelf();
                }
            }
        };
        handler.postDelayed(autoStopRunnable, AUTO_STOP_DELAY_MS);
    }

    private void ensureAlarmVolume() {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                int maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM);
                int curVol = am.getStreamVolume(AudioManager.STREAM_ALARM);
                // 仅当系统闹钟音量过低（< 50%）时自动提升至安全响度，避免漏听；
                // 音量本身充足时尊重用户预设，由播放器内部从 8% 平滑渐强至 100%
                if (curVol < (int) (maxVol * 0.5f)) {
                    am.setStreamVolume(AudioManager.STREAM_ALARM, Math.max(1, (int) (maxVol * 0.8f)), 0);
                }
            }
        } catch (Throwable ignored) {}
    }

    private void requestAlarmAudioFocus() {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                AudioFocusRequest req = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                        .setAudioAttributes(attrs)
                        .setWillPauseWhenDucked(false)
                        .build();
                alarmFocusRequest = req;
                am.requestAudioFocus(req);
            } else {
                am.requestAudioFocus(null, AudioManager.STREAM_ALARM, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
            }
        } catch (Throwable ignored) {}
    }

    private void abandonAlarmAudioFocus() {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && alarmFocusRequest instanceof AudioFocusRequest) {
                am.abandonAudioFocusRequest((AudioFocusRequest) alarmFocusRequest);
                alarmFocusRequest = null;
            } else {
                am.abandonAudioFocus(null);
            }
        } catch (Throwable ignored) {}
    }

    private void startAlertRoutine() {
        stopAudioEngine();
        ensureAlarmVolume();
        requestAlarmAudioFocus();
        if (alarmLabel != null && !alarmLabel.trim().isEmpty()) {
            effectiveSpokenLabel = alarmLabel.trim();
        } else if (GirlfriendPhrases.isGirlfriendEdition()) {
            effectiveSpokenLabel = GirlfriendPhrases.pickRandomEntry().text;
        } else {
            effectiveSpokenLabel = "";
        }
        voiceSpeaker.prepareCustomRemarkAsync(effectiveSpokenLabel);

        if (vibrator != null) {
            long[] pattern = {0, 600, 400, 600, 1000};
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(android.os.VibrationEffect.createWaveform(pattern, 0));
            } else {
                vibrator.vibrate(pattern, 0);
            }
        }

        alertStartElapsedMs = SystemClock.elapsedRealtime();
        tickCounter = 0;
        hasRingtone = prepareRingtonePlayer();

        if (hasRingtone && ringtonePlayer != null) {
            currentPhase = EnginePhase.RINGTONE;
            fadeInStartElapsedMs = 0L; // 首次启动直接以 MIN_VOLUME_GAIN 起步，自然柔和
            float initGain = computeCrescendoGain();
            setRingtoneVolumeSafe(initGain);
            try {
                ringtonePlayer.start();
            } catch (Throwable t) {
                Log.e(TAG, "Failed to start ringtonePlayer, switching to voice fallback", t);
                releaseRingtonePlayer();
                hasRingtone = false;
            }
        }

        if (hasRingtone) {
            broadcastAudioState(PHASE_NAME_RINGTONE, computeCrescendoProgress());
            handler.postDelayed(tickRunnable, TICK_INTERVAL_MS);
            handler.postDelayed(segmentSwitchRunnable, FIRST_RINGTONE_SEGMENT_MS);
        } else {
            // 若系统无可用铃声，回退为纯语音+渐强模式，保证永不哑火
            currentPhase = EnginePhase.FALLBACK_VOICE;
            handler.postDelayed(tickRunnable, TICK_INTERVAL_MS);
            scheduleFallbackVoiceCycle();
        }
    }

    /**
     * 按优先级加载手机本地闹钟铃声：用户所选铃声 -> 系统默认闹钟 -> 系统默认铃声 -> 系统通知音
     */
    private boolean prepareRingtonePlayer() {
        List<Uri> candidates = new ArrayList<>();
        addCandidateUnique(candidates, AlarmStorage.getAlarmRingtoneUri(this));
        try {
            addCandidateUnique(candidates, RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM));
        } catch (Throwable ignored) {}
        addCandidateUnique(candidates, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM));
        addCandidateUnique(candidates, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE));
        addCandidateUnique(candidates, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION));

        for (Uri uri : candidates) {
            MediaPlayer mp = null;
            try {
                mp = new MediaPlayer();
                if ("file".equals(uri.getScheme())) {
                    String path = uri.getPath();
                    if (path == null || !new File(path).exists() || new File(path).length() <= 0) {
                        mp.release();
                        continue;
                    }
                    mp.setDataSource(path);
                } else {
                    mp.setDataSource(this, uri);
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    AudioAttributes attributes = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build();
                    mp.setAudioAttributes(attributes);
                } else {
                    mp.setAudioStreamType(AudioManager.STREAM_ALARM);
                }
                mp.setLooping(true);
                mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                    @Override
                    public boolean onError(MediaPlayer player, int what, int extra) {
                        Log.e(TAG, "Ringtone MediaPlayer error: what=" + what + ", extra=" + extra);
                        if (!isDestroyed) {
                            releaseRingtonePlayer();
                            hasRingtone = false;
                            if (currentPhase != EnginePhase.VOICE && currentPhase != EnginePhase.FALLBACK_VOICE) {
                                currentPhase = EnginePhase.FALLBACK_VOICE;
                                scheduleFallbackVoiceCycle();
                            }
                        }
                        return true;
                    }
                });
                mp.prepare();
                mp.setVolume(MIN_VOLUME_GAIN, MIN_VOLUME_GAIN);
                ringtonePlayer = mp;
                return true;
            } catch (Throwable t) {
                Log.w(TAG, "Unable to prepare ringtone URI: " + uri, t);
                if (mp != null) {
                    try { mp.release(); } catch (Throwable ignored) {}
                }
            }
        }
        return false;
    }

    private void addCandidateUnique(List<Uri> list, Uri uri) {
        if (uri != null && !list.contains(uri)) {
            list.add(uri);
        }
    }

    private float computeCrescendoProgress() {
        long elapsed = Math.max(0L, SystemClock.elapsedRealtime() - alertStartElapsedMs);
        return Math.max(0f, Math.min(1f, elapsed / (float) CRESCENDO_DURATION_MS));
    }

    private float computeCrescendoGain() {
        float progress = computeCrescendoProgress();
        // 1.5 次幂听觉渐强曲线：符合人耳对数响度感知，前段柔和不惊吓，后段稳步提振至满功率
        float curved = (float) Math.pow(progress, 1.5);
        return MIN_VOLUME_GAIN + (MAX_VOLUME_GAIN - MIN_VOLUME_GAIN) * curved;
    }

    private void onAudioTick() {
        long now = SystemClock.elapsedRealtime();
        float progress = computeCrescendoProgress();
        float crescendoGain = computeCrescendoGain();

        if (currentPhase == EnginePhase.RINGTONE) {
            float env = 1.0f;
            if (fadeInStartElapsedMs > 0L) {
                long fadeElapsed = Math.max(0L, now - fadeInStartElapsedMs);
                env = Math.min(1.0f, fadeElapsed / (float) FADE_IN_MS);
                if (env >= 1.0f) {
                    fadeInStartElapsedMs = 0L;
                }
            }
            setRingtoneVolumeSafe(crescendoGain * env);
            if (tickCounter % 2 == 0) {
                broadcastAudioState(PHASE_NAME_RINGTONE, progress);
            }
        } else if (currentPhase == EnginePhase.FADING_OUT_FOR_VOICE) {
            long fadeElapsed = Math.max(0L, now - fadeOutStartElapsedMs);
            float t = Math.min(1.0f, fadeElapsed / (float) FADE_OUT_MS);
            float env = 1.0f - t;
            setRingtoneVolumeSafe(crescendoGain * env);
            if (t >= 1.0f) {
                pauseRingtoneSafe();
                startVoiceInterleave();
            }
        } else if (currentPhase == EnginePhase.VOICE) {
            if (tickCounter % 2 == 0) {
                broadcastAudioState(PHASE_NAME_VOICE, progress);
            }
        } else if (currentPhase == EnginePhase.FALLBACK_VOICE) {
            if (tickCounter % 2 == 0) {
                broadcastAudioState(PHASE_NAME_FALLBACK, progress);
            }
        }
        tickCounter++;
    }

    private void beginFadeOutForVoice() {
        if (isDestroyed || !hasRingtone || ringtonePlayer == null) return;
        currentPhase = EnginePhase.FADING_OUT_FOR_VOICE;
        fadeOutStartElapsedMs = SystemClock.elapsedRealtime();
    }

    private void startVoiceInterleave() {
        if (isDestroyed) return;
        currentPhase = EnginePhase.VOICE;
        broadcastAudioState(PHASE_NAME_VOICE, computeCrescendoProgress());

        Calendar c = Calendar.getInstance();
        int nowH = c.get(Calendar.HOUR_OF_DAY);
        int nowM = c.get(Calendar.MINUTE);
        float voiceGain = Math.max(MIN_VOICE_GAIN, computeCrescendoGain());

        // 穿插语音播报时不带刺耳合成叮咚声 (withChime=false)，直接使用纯正女声报时
        voiceSpeaker.play(nowH, nowM, effectiveSpokenLabel, false, AudioManager.STREAM_ALARM, voiceGain, new BuiltinVoiceSpeaker.PlayCallback() {
            @Override
            public void onStart() {
                // 播报开始
            }

            @Override
            public void onDone() {
                if (isDestroyed || currentPhase == EnginePhase.IDLE) return;
                if (hasRingtone && ringtonePlayer != null) {
                    handler.postDelayed(resumeRingtoneRunnable, POST_VOICE_GAP_MS);
                } else {
                    currentPhase = EnginePhase.FALLBACK_VOICE;
                    handler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            scheduleFallbackVoiceCycle();
                        }
                    }, 2200L);
                }
            }

            @Override
            public void onError(String error) {
                Log.e(TAG, "Builtin voice error during interleave: " + error);
                if (isDestroyed || currentPhase == EnginePhase.IDLE) return;
                if (hasRingtone && ringtonePlayer != null) {
                    handler.postDelayed(resumeRingtoneRunnable, POST_VOICE_GAP_MS);
                }
            }
        });
    }

    private void resumeRingtoneAfterVoice() {
        if (isDestroyed || !hasRingtone || ringtonePlayer == null) return;
        try {
            fadeInStartElapsedMs = SystemClock.elapsedRealtime();
            setRingtoneVolumeSafe(0f);
            ringtonePlayer.start();
            currentPhase = EnginePhase.RINGTONE;
            broadcastAudioState(PHASE_NAME_RINGTONE, computeCrescendoProgress());
            handler.removeCallbacks(segmentSwitchRunnable);
            handler.postDelayed(segmentSwitchRunnable, RINGTONE_SEGMENT_MS);
        } catch (Throwable t) {
            Log.e(TAG, "Failed to resume ringtone after voice", t);
            releaseRingtonePlayer();
            hasRingtone = false;
            currentPhase = EnginePhase.FALLBACK_VOICE;
            scheduleFallbackVoiceCycle();
        }
    }

    private void scheduleFallbackVoiceCycle() {
        if (isDestroyed || currentPhase != EnginePhase.FALLBACK_VOICE) return;

        Calendar c = Calendar.getInstance();
        int nowH = c.get(Calendar.HOUR_OF_DAY);
        int nowM = c.get(Calendar.MINUTE);
        float voiceGain = Math.max(MIN_VOICE_GAIN, computeCrescendoGain());

        broadcastAudioState(PHASE_NAME_FALLBACK, computeCrescendoProgress());
        voiceSpeaker.play(nowH, nowM, effectiveSpokenLabel, true, AudioManager.STREAM_ALARM, voiceGain, new BuiltinVoiceSpeaker.PlayCallback() {
            @Override
            public void onStart() {}

            @Override
            public void onDone() {
                if (isDestroyed || currentPhase != EnginePhase.FALLBACK_VOICE) return;
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        scheduleFallbackVoiceCycle();
                    }
                }, 2500L);
            }

            @Override
            public void onError(String error) {
                Log.e(TAG, "Fallback voice error: " + error);
            }
        });
    }

    private void setRingtoneVolumeSafe(float vol) {
        if (ringtonePlayer == null) return;
        try {
            float clamped = Math.max(0f, Math.min(1f, vol));
            ringtonePlayer.setVolume(clamped, clamped);
        } catch (Throwable ignored) {}
    }

    private void pauseRingtoneSafe() {
        if (ringtonePlayer == null) return;
        try {
            if (ringtonePlayer.isPlaying()) {
                ringtonePlayer.pause();
            }
        } catch (Throwable ignored) {}
    }

    private void releaseRingtonePlayer() {
        if (ringtonePlayer != null) {
            try {
                if (ringtonePlayer.isPlaying()) {
                    ringtonePlayer.stop();
                }
            } catch (Throwable ignored) {}
            try {
                ringtonePlayer.release();
            } catch (Throwable ignored) {}
            ringtonePlayer = null;
        }
    }

    private void stopAudioEngine() {
        currentPhase = EnginePhase.IDLE;
        if (handler != null) {
            handler.removeCallbacks(tickRunnable);
            handler.removeCallbacks(segmentSwitchRunnable);
            handler.removeCallbacks(resumeRingtoneRunnable);
        }
        if (voiceSpeaker != null) {
            voiceSpeaker.stop();
        }
        releaseRingtonePlayer();
        hasRingtone = false;
        abandonAlarmAudioFocus();
    }

    private void broadcastAudioState(String phase, float progress) {
        try {
            Intent intent = new Intent(ACTION_AUDIO_STATE);
            intent.setPackage(getPackageName());
            intent.putExtra(EXTRA_AUDIO_PHASE, phase);
            intent.putExtra(EXTRA_CRESCENDO_PROGRESS, progress);
            if (effectiveSpokenLabel != null && !effectiveSpokenLabel.isEmpty()) {
                intent.putExtra(EXTRA_SPOKEN_REMARK, effectiveSpokenLabel);
            }
            sendBroadcast(intent);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onDestroy() {
        isDestroyed = true;
        if (handler != null) {
            handler.removeCallbacksAndMessages(null);
        }
        if (vibrator != null) {
            vibrator.cancel();
        }
        stopAudioEngine();
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        if (screenWakeLock != null && screenWakeLock.isHeld()) {
            try {
                screenWakeLock.release();
            } catch (Exception ignored) {}
            screenWakeLock = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
