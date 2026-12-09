package com.francis.voicealarm;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 内置高保真广播级真人普通话语音播放引擎
 * 1. 时间播报及高频预设标签采用微软晓晓（Xiaoxiao）本地切片，0ms 延迟、100% 必响
 * 2. 自定义备注采用「内置语音报时 + 系统 TTS 预合成接力播报」，并在不可用时自动无缝降级至内置提示音
 */
public class BuiltinVoiceSpeaker {

    private static final String TAG = "BuiltinVoiceSpeaker";
    private static final int SAMPLE_RATE = 16000;
    private static final long REMARK_PREPARE_TIMEOUT_MS = 3800L;
    private static final long REMARK_WAIT_AFTER_TIME_MS = 1800L;
    private static final long REMARK_PAUSE_MS = 110L;

    private static BuiltinVoiceSpeaker sInstance;

    private final Context appContext;
    private final Handler mainHandler;
    private final CustomRemarkTtsHelper remarkTtsHelper;
    private final ExecutorService prepExecutor = Executors.newFixedThreadPool(2);
    private final Object trackLock = new Object();
    private final AtomicLong playSeq = new AtomicLong(0);

    private AudioTrack activeAudioTrack;
    private MediaPlayer activeMediaPlayer;
    private Thread playThread;
    private volatile boolean isPlaying = false;
    private volatile boolean lastCustomRemarkFallback = false;

    public interface PlayCallback {
        void onStart();
        void onDone();
        void onError(String error);
    }

    public static synchronized BuiltinVoiceSpeaker getInstance(Context context) {
        if (sInstance == null) {
            sInstance = new BuiltinVoiceSpeaker(context.getApplicationContext());
        }
        return sInstance;
    }

    private BuiltinVoiceSpeaker(Context context) {
        this.appContext = context.getApplicationContext();
        this.mainHandler = new Handler(Looper.getMainLooper());
        this.remarkTtsHelper = CustomRemarkTtsHelper.getInstance(appContext);
    }

    /**
     * 预热自定义备注合成引擎
     */
    public void warmupTts() {
        remarkTtsHelper.warmup();
    }

    /**
     * 异步预合成自定义备注音频并缓存，用于闹钟保存或响铃前提前就绪
     */
    public void prepareCustomRemarkAsync(final String label) {
        if (CustomRemarkTtsHelper.matchExactBuiltinTag(label) != null) {
            remarkTtsHelper.warmup();
            return;
        }
        final String trimmed = label.trim();
        prepExecutor.execute(new Runnable() {
            @Override
            public void run() {
                remarkTtsHelper.getOrSynthesizeWav(trimmed, REMARK_PREPARE_TIMEOUT_MS);
            }
        });
    }

    public boolean wasLastCustomRemarkFallback() {
        return lastCustomRemarkFallback;
    }

    /**
     * 仅构建报时前缀与时分切片序列（不含结尾备注标签）
     */
    public static List<String> buildTimeClipList(int hour24, int minute, boolean withChime) {
        List<String> clips = new ArrayList<>();
        if (withChime) {
            clips.add("chime");
        }
        clips.add("prefix");

        // 1. 时段
        if (hour24 >= 0 && hour24 < 6) {
            clips.add("p_0"); // 凌晨
        } else if (hour24 < 9) {
            clips.add("p_1"); // 早上
        } else if (hour24 < 12) {
            clips.add("p_2"); // 上午
        } else if (hour24 == 12) {
            clips.add("p_3"); // 中午
        } else if (hour24 < 18) {
            clips.add("p_4"); // 下午
        } else {
            clips.add("p_5"); // 晚上
        }

        // 2. 小时（12小时制表达，中文习惯）
        int h;
        if (hour24 == 0) {
            h = 0; // 对应 h_0.wav "12点"
        } else if (hour24 == 12) {
            h = 12; // 对应 h_12.wav "12点"
        } else if (hour24 > 12) {
            h = hour24 - 12;
        } else {
            h = hour24;
        }
        clips.add("h_" + h);

        // 3. 分钟
        int m = Math.max(0, Math.min(59, minute));
        clips.add("m_" + m);

        return clips;
    }

    /**
     * 构建完整内置报时语音的切片序列（含兜底后缀）
     */
    public static List<String> buildClipList(int hour24, int minute, String label, boolean withChime) {
        List<String> clips = buildTimeClipList(hour24, minute, withChime);
        clips.add(matchTagClip(label));
        return clips;
    }

    private static String matchTagClip(String label) {
        if (label == null || label.trim().isEmpty()) {
            return "tag_wakeup"; // 默认起床啦
        }
        String l = label.trim();
        if (l.contains("起") || l.contains("早") || l.contains("醒") || l.contains("床")) {
            return "tag_wakeup";
        } else if (l.contains("药")) {
            return "tag_medicine";
        } else if (l.contains("水")) {
            return "tag_water";
        } else if (l.contains("睡") || l.contains("休") || l.contains("晚安")) {
            return "tag_sleep";
        } else if (l.contains("会") || l.contains("议")) {
            return "tag_meeting";
        } else {
            return "tag_default"; // "，时间到啦"
        }
    }

    /**
     * 读取 asset 下的 wav 文件并剥离 44 字节头部提取纯 PCM 数据
     */
    private byte[] loadPcmClip(String clipName) {
        String path = "builtin_voice/" + clipName + ".wav";
        try (InputStream is = appContext.getAssets().open(path)) {
            byte[] header = new byte[44];
            int read = is.read(header);
            if (read < 44) {
                return null;
            }

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buffer = new byte[2048];
            int len;
            while ((len = is.read(buffer)) != -1) {
                baos.write(buffer, 0, len);
            }
            return baos.toByteArray();
        } catch (Throwable t) {
            Log.e(TAG, "Failed to load audio clip: " + path, t);
            return null;
        }
    }

    private byte[] assembleClipsPcm(List<String> clips) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        for (String clip : clips) {
            if (clip != null && clip.startsWith("gf_")) {
                // 女友版俏皮话切片前加入约 130ms 自然停顿，衔接报时更温柔
                byte[] pause = new byte[(SAMPLE_RATE * 2 * 130) / 1000];
                baos.write(pause, 0, pause.length);
            }
            byte[] pcm = loadPcmClip(clip);
            if (pcm != null && pcm.length > 0) {
                baos.write(pcm, 0, pcm.length);
            }
        }
        return baos.toByteArray();
    }

    /**
     * 拼接指定时间与文案的完整 PCM 数据流
     */
    public byte[] synthesizePcm(int hour24, int minute, String label, boolean withChime) {
        return assembleClipsPcm(buildClipList(hour24, minute, label, withChime));
    }

    /**
     * 仅播放指定的内置音频切片（如女友版俏皮话试听），默认使用指定音频流
     */
    public synchronized void playClipOnly(final String clipName, final int streamType, final float volume, final PlayCallback callback) {
        stopInternal();
        final long mySeq = playSeq.get();
        final float clampedVolume = Math.max(0.05f, Math.min(1.0f, volume));
        lastCustomRemarkFallback = false;
        isPlaying = true;

        playThread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    byte[] pcm = loadPcmClip(clipName);
                    if (pcm == null || pcm.length == 0 || isCancelled(mySeq)) {
                        finish(callback, mySeq, false, "音频数据为空或已取消");
                        return;
                    }
                    boolean ok = playPcmViaAudioTrack(pcm, SAMPLE_RATE, 1, streamType, clampedVolume, mySeq, true, callback);
                    finish(callback, mySeq, ok && !isCancelled(mySeq), isCancelled(mySeq) ? "中断" : (ok ? null : "音频播放失败"));
                } catch (InterruptedException ignored) {
                    finish(callback, mySeq, false, "中断");
                } catch (Throwable t) {
                    finish(callback, mySeq, false, t.getMessage());
                } finally {
                    if (playSeq.get() == mySeq) {
                        isPlaying = false;
                    }
                }
            }
        }, "BuiltinClipPlayThread");
        playThread.start();
    }

    /**
     * 播放语音（支持 STREAM_ALARM 闹钟声音通道）
     */
    public synchronized void play(final int hour24, final int minute, final String label,
                                  final boolean withChime, final int streamType, final PlayCallback callback) {
        play(hour24, minute, label, withChime, streamType, 1.0f, callback);
    }

    /**
     * 播放语音并支持精确的软件音量增益控制（0.05f ~ 1.0f）
     */
    public synchronized void play(final int hour24, final int minute, final String label,
                                  final boolean withChime, final int streamType, final float volume, final PlayCallback callback) {
        stopInternal();

        final long mySeq = playSeq.get();
        final float clampedVolume = Math.max(0.05f, Math.min(1.0f, volume));
        final String exactTag = CustomRemarkTtsHelper.matchExactBuiltinTag(label);
        final boolean hasCustomRemark = (exactTag == null);
        final String trimmedLabel = (label != null) ? label.trim() : "";

        lastCustomRemarkFallback = false;
        isPlaying = true;

        playThread = new Thread(new Runnable() {
            @Override
            public void run() {
                Future<File> customWavFuture = null;
                try {
                    if (hasCustomRemark) {
                        // 在播报内置时间期间并行准备/合成自定义备注 WAV，消除接力等待感
                        customWavFuture = prepExecutor.submit(new java.util.concurrent.Callable<File>() {
                            @Override
                            public File call() {
                                return remarkTtsHelper.getOrSynthesizeWav(trimmedLabel, REMARK_PREPARE_TIMEOUT_MS);
                            }
                        });
                    }

                    List<String> initialClips = buildTimeClipList(hour24, minute, withChime);
                    if (!hasCustomRemark) {
                        initialClips.add(exactTag);
                    }

                    final byte[] mainPcm = assembleClipsPcm(initialClips);
                    if (mainPcm == null || mainPcm.length == 0 || isCancelled(mySeq)) {
                        finish(callback, mySeq, false, "音频数据为空或已取消");
                        return;
                    }

                    boolean mainOk = playPcmViaAudioTrack(
                            mainPcm, SAMPLE_RATE, 1, streamType, clampedVolume, mySeq,
                            true, callback);
                    if (!mainOk || isCancelled(mySeq)) {
                        finish(callback, mySeq, !isCancelled(mySeq), isCancelled(mySeq) ? "中断" : "音频播放失败");
                        return;
                    }

                    if (hasCustomRemark) {
                        File wavFile = awaitCustomWav(customWavFuture, mySeq);
                        if (isCancelled(mySeq)) {
                            finish(callback, mySeq, false, "中断");
                            return;
                        }

                        if (wavFile != null) {
                            Thread.sleep(REMARK_PAUSE_MS);
                            if (isCancelled(mySeq)) {
                                finish(callback, mySeq, false, "中断");
                                return;
                            }

                            boolean playedRemark = false;
                            CustomRemarkTtsHelper.WavPcmData pcm = CustomRemarkTtsHelper.parseWavPcm(wavFile);
                            if (pcm != null && pcm.pcmBytes.length > 0) {
                                playedRemark = playPcmViaAudioTrack(
                                        pcm.pcmBytes, pcm.sampleRate, pcm.channels,
                                        streamType, clampedVolume, mySeq, false, null);
                            }
                            if (!playedRemark && !isCancelled(mySeq)) {
                                playedRemark = playFileViaMediaPlayer(wavFile, streamType, clampedVolume, mySeq);
                            }
                            if (!playedRemark && !isCancelled(mySeq)) {
                                playFallbackSuffix(trimmedLabel, streamType, clampedVolume, mySeq);
                            }
                        } else {
                            playFallbackSuffix(trimmedLabel, streamType, clampedVolume, mySeq);
                        }
                    }

                    finish(callback, mySeq, !isCancelled(mySeq), isCancelled(mySeq) ? "中断" : null);

                } catch (InterruptedException ignored) {
                    finish(callback, mySeq, false, "中断");
                } catch (Throwable t) {
                    Log.e(TAG, "AudioTrack play exception", t);
                    finish(callback, mySeq, false, t.getMessage());
                } finally {
                    if (customWavFuture != null && !customWavFuture.isDone()) {
                        customWavFuture.cancel(true);
                    }
                    if (playSeq.get() == mySeq) {
                        isPlaying = false;
                    }
                }
            }
        }, "BuiltinVoicePlayThread");

        playThread.start();
    }

    private File awaitCustomWav(Future<File> future, long mySeq) {
        if (future == null || isCancelled(mySeq)) return null;
        try {
            return future.get(REMARK_WAIT_AFTER_TIME_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Throwable t) {
            future.cancel(true);
            return null;
        }
    }

    private void playFallbackSuffix(String label, int streamType, float volume, long mySeq) throws InterruptedException {
        if (isCancelled(mySeq)) return;
        lastCustomRemarkFallback = true;
        byte[] fallbackPcm = loadPcmClip(matchTagClip(label));
        if (fallbackPcm != null && fallbackPcm.length > 0) {
            playPcmViaAudioTrack(fallbackPcm, SAMPLE_RATE, 1, streamType, volume, mySeq, false, null);
        }
    }

    private boolean playPcmViaAudioTrack(byte[] pcmData, int sampleRate, int channels,
                                         int streamType, float volume, long mySeq,
                                         boolean sendStartCallback, PlayCallback callback) throws InterruptedException {
        if (pcmData == null || pcmData.length == 0 || isCancelled(mySeq)) {
            return false;
        }

        int channelConfig = (channels == 2) ? AudioFormat.CHANNEL_OUT_STEREO : AudioFormat.CHANNEL_OUT_MONO;
        int audioFormat = AudioFormat.ENCODING_PCM_16BIT;
        int minBufferSize = AudioTrack.getMinBufferSize(sampleRate, channelConfig, audioFormat);
        if (minBufferSize <= 0) {
            return false;
        }
        int twoSecBytes = sampleRate * channels * 2 * 2;
        int bufferSize = Math.max(minBufferSize * 2, Math.min(pcmData.length, twoSecBytes));

        AudioTrack track = null;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                AudioAttributes attributes = buildSpeechAttributes(streamType);
                AudioFormat format = new AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(audioFormat)
                        .setChannelMask(channelConfig)
                        .build();
                track = new AudioTrack(attributes, format, bufferSize,
                        AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
            } else {
                track = new AudioTrack(streamType, sampleRate, channelConfig, audioFormat,
                        bufferSize, AudioTrack.MODE_STREAM);
            }

            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                releaseTrackSafe(track);
                return false;
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                track.setVolume(volume);
            } else {
                track.setStereoVolume(volume, volume);
            }

            synchronized (trackLock) {
                if (isCancelled(mySeq)) {
                    releaseTrackSafe(track);
                    return false;
                }
                activeAudioTrack = track;
            }

            if (sendStartCallback) {
                notifyStart(callback, mySeq);
            }
            track.play();

            int offset = 0;
            int chunkSize = 4096;
            while (!isCancelled(mySeq) && offset < pcmData.length) {
                int toWrite = Math.min(chunkSize, pcmData.length - offset);
                int written = track.write(pcmData, offset, toWrite);
                if (written <= 0) break;
                offset += written;
            }

            long bytesPerFrame = 2L * channels;
            long totalFrames = pcmData.length / bytesPerFrame;
            long expectedMs = (totalFrames * 1000L) / Math.max(1, sampleRate);
            long waitStart = SystemClock.elapsedRealtime();

            while (!isCancelled(mySeq) && track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                long head = track.getPlaybackHeadPosition() & 0xFFFFFFFFL;
                if (head >= totalFrames) {
                    break;
                }
                if (SystemClock.elapsedRealtime() - waitStart > expectedMs + 1500L) {
                    break;
                }
                Thread.sleep(25);
            }

            if (!isCancelled(mySeq)) {
                Thread.sleep(50);
            }
            return !isCancelled(mySeq);
        } finally {
            synchronized (trackLock) {
                if (activeAudioTrack == track) {
                    activeAudioTrack = null;
                }
            }
            releaseTrackSafe(track);
        }
    }

    private boolean playFileViaMediaPlayer(File file, int streamType, float volume, long mySeq) {
        if (file == null || !file.exists() || isCancelled(mySeq)) {
            return false;
        }
        MediaPlayer mp = null;
        final CountDownLatch doneLatch = new CountDownLatch(1);
        final AtomicBoolean playSuccess = new AtomicBoolean(false);
        try {
            mp = new MediaPlayer();
            mp.setDataSource(file.getAbsolutePath());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                mp.setAudioAttributes(buildSpeechAttributes(streamType));
            } else {
                mp.setAudioStreamType(streamType);
            }
            mp.setVolume(volume, volume);
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer player) {
                    playSuccess.set(true);
                    doneLatch.countDown();
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer player, int what, int extra) {
                    playSuccess.set(false);
                    doneLatch.countDown();
                    return true;
                }
            });
            mp.prepare();

            synchronized (trackLock) {
                if (isCancelled(mySeq)) {
                    releaseMediaPlayerSafe(mp);
                    return false;
                }
                activeMediaPlayer = mp;
            }

            long durationMs = Math.max(1500L, mp.getDuration() + 1500L);
            mp.start();
            doneLatch.await(durationMs, TimeUnit.MILLISECONDS);
            return playSuccess.get() && !isCancelled(mySeq);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Throwable t) {
            Log.w(TAG, "MediaPlayer fallback failed for custom remark", t);
            return false;
        } finally {
            synchronized (trackLock) {
                if (activeMediaPlayer == mp) {
                    activeMediaPlayer = null;
                }
            }
            releaseMediaPlayerSafe(mp);
        }
    }

    private static AudioAttributes buildSpeechAttributes(int streamType) {
        boolean isAlarm = (streamType == AudioManager.STREAM_ALARM);
        return new AudioAttributes.Builder()
                .setUsage(isAlarm ? AudioAttributes.USAGE_ALARM : AudioAttributes.USAGE_MEDIA)
                .setContentType(isAlarm ? AudioAttributes.CONTENT_TYPE_SONIFICATION : AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
    }

    private boolean isCancelled(long mySeq) {
        return playSeq.get() != mySeq || Thread.currentThread().isInterrupted();
    }

    private static void releaseTrackSafe(AudioTrack track) {
        if (track == null) return;
        try {
            if (track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                track.stop();
            }
            track.flush();
        } catch (Throwable ignored) {}
        try {
            track.release();
        } catch (Throwable ignored) {}
    }

    private static void releaseMediaPlayerSafe(MediaPlayer mp) {
        if (mp == null) return;
        try {
            if (mp.isPlaying()) {
                mp.stop();
            }
        } catch (Throwable ignored) {}
        try {
            mp.release();
        } catch (Throwable ignored) {}
    }

    private void stopInternal() {
        playSeq.incrementAndGet();
        isPlaying = false;
        AudioTrack trackToStop;
        MediaPlayer mpToStop;
        synchronized (trackLock) {
            trackToStop = activeAudioTrack;
            activeAudioTrack = null;
            mpToStop = activeMediaPlayer;
            activeMediaPlayer = null;
        }
        releaseTrackSafe(trackToStop);
        releaseMediaPlayerSafe(mpToStop);
        if (playThread != null && playThread.isAlive()) {
            playThread.interrupt();
            playThread = null;
        }
    }

    public synchronized void stop() {
        stopInternal();
    }

    public boolean isPlaying() {
        return isPlaying;
    }

    private void notifyStart(final PlayCallback callback, final long mySeq) {
        if (callback != null && playSeq.get() == mySeq) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (playSeq.get() == mySeq) {
                        callback.onStart();
                    }
                }
            });
        }
    }

    private void finish(final PlayCallback callback, final long mySeq, final boolean success, final String err) {
        if (playSeq.get() == mySeq) {
            isPlaying = false;
        }
        if (callback != null && playSeq.get() == mySeq) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (playSeq.get() != mySeq) {
                        return;
                    }
                    if (success) {
                        callback.onDone();
                    } else if (err != null && !err.equals("已停止") && !err.equals("中断")) {
                        callback.onError(err);
                    } else {
                        callback.onDone();
                    }
                }
            });
        }
    }
}
