package com.francis.voicealarm;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 自定义备注语音合成与 WAV 解析助手
 * 配合 BuiltinVoiceSpeaker 实现「内置真人语音报时 + 自定义备注接力播报」，
 * 通过本地缓存预合成与静音修剪确保低延迟、音量一致性，并在系统 TTS 不可用时安全降级。
 */
public class CustomRemarkTtsHelper {

    private static final String TAG = "CustomRemarkTtsHelper";
    private static final String CACHE_DIR_NAME = "custom_voice_remarks";
    private static final int MAX_CACHE_FILES = 30;
    private static final int MAX_WAV_BYTES = 5 * 1024 * 1024;
    private static final long REINIT_COOLDOWN_MS = 15_000L;

    public static class WavPcmData {
        public final byte[] pcmBytes;
        public final int sampleRate;
        public final int channels;

        public WavPcmData(byte[] pcmBytes, int sampleRate, int channels) {
            this.pcmBytes = pcmBytes;
            this.sampleRate = sampleRate;
            this.channels = channels;
        }
    }

    private static final class SynthWaiter {
        private final CountDownLatch latch = new CountDownLatch(1);
        private volatile boolean success = false;

        void complete(boolean ok) {
            this.success = ok;
            latch.countDown();
        }

        boolean await(long timeoutMs) throws InterruptedException {
            if (timeoutMs <= 0) {
                return latch.getCount() == 0 && success;
            }
            return latch.await(timeoutMs, TimeUnit.MILLISECONDS) && success;
        }
    }

    private static CustomRemarkTtsHelper sInstance;

    private final Context appContext;
    private final Handler mainHandler;
    private final File cacheDir;
    private final Object initLock = new Object();
    private final Object synthLock = new Object();
    private final ConcurrentHashMap<String, SynthWaiter> pendingSynths = new ConcurrentHashMap<>();
    private final AtomicLong utteranceCounter = new AtomicLong(0);

    private TextToSpeech tts;
    private volatile CountDownLatch initLatch;
    private volatile boolean initStarted = false;
    private volatile boolean initFailed = false;
    private volatile boolean chineseSupported = false;
    private volatile boolean defaultSupported = false;
    private volatile long lastInitAttemptMs = 0L;

    public static synchronized CustomRemarkTtsHelper getInstance(Context context) {
        if (sInstance == null) {
            sInstance = new CustomRemarkTtsHelper(context.getApplicationContext());
        }
        return sInstance;
    }

    private CustomRemarkTtsHelper(Context context) {
        this.appContext = context.getApplicationContext();
        this.mainHandler = new Handler(Looper.getMainLooper());
        this.cacheDir = new File(appContext.getCacheDir(), CACHE_DIR_NAME);
    }

    /**
     * 精确匹配内置高频短标签（含女友版俏皮话切片）；非空且不匹配时返回 null，表示需作为自定义备注播报
     */
    public static String matchExactBuiltinTag(String label) {
        if (label == null || label.trim().isEmpty()) {
            return GirlfriendPhrases.isGirlfriendEdition()
                    ? GirlfriendPhrases.pickRandomEntry().clipName
                    : "tag_wakeup";
        }
        String gfClip = GirlfriendPhrases.matchExactClipName(label);
        if (gfClip != null) {
            return gfClip;
        }
        String t = label.trim();
        if ("起床".equals(t) || "早起".equals(t) || "起床啦".equals(t)) {
            return "tag_wakeup";
        }
        if ("吃药".equals(t) || "该吃药啦".equals(t)) {
            return "tag_medicine";
        }
        if ("喝水".equals(t) || "喝杯温水".equals(t) || "喝杯温水吧".equals(t)) {
            return "tag_water";
        }
        if ("睡觉".equals(t) || "休息".equals(t) || "晚安".equals(t)
                || "准备休息".equals(t) || "准备休息啦".equals(t)) {
            return "tag_sleep";
        }
        if ("开会".equals(t) || "会议".equals(t) || "开会时间到啦".equals(t)) {
            return "tag_meeting";
        }
        return null;
    }

    /**
     * 提前异步预热系统 TTS 引擎，避免首次播报等待绑定延迟
     */
    public void warmup() {
        ensureInitStarted();
    }

    private void ensureInitStarted() {
        synchronized (initLock) {
            long now = SystemClock.elapsedRealtime();
            if (initStarted) {
                // 若先前初始化失败且已过冷却时间，允许自愈重试（例如用户刚启用系统语音包）
                if (initFailed && (now - lastInitAttemptMs) >= REINIT_COOLDOWN_MS) {
                    shutdownTtsLocked();
                    initStarted = false;
                } else {
                    return;
                }
            }
            initStarted = true;
            initFailed = false;
            chineseSupported = false;
            defaultSupported = false;
            lastInitAttemptMs = now;
            final CountDownLatch latch = new CountDownLatch(1);
            initLatch = latch;

            Runnable createTask = new Runnable() {
                @Override
                public void run() {
                    try {
                        tts = new TextToSpeech(appContext, new TextToSpeech.OnInitListener() {
                            @Override
                            public void onInit(int status) {
                                handleTtsInit(status, latch);
                            }
                        });
                    } catch (Throwable t) {
                        Log.w(TAG, "Failed to create TextToSpeech instance", t);
                        initFailed = true;
                        latch.countDown();
                    }
                }
            };

            if (Looper.myLooper() == Looper.getMainLooper()) {
                createTask.run();
            } else {
                mainHandler.post(createTask);
            }
        }
    }

    private void handleTtsInit(int status, CountDownLatch latch) {
        try {
            if (status != TextToSpeech.SUCCESS || tts == null) {
                initFailed = true;
                return;
            }

            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {}

                @Override
                public void onDone(String utteranceId) {
                    SynthWaiter waiter = (utteranceId != null) ? pendingSynths.remove(utteranceId) : null;
                    if (waiter != null) {
                        waiter.complete(true);
                    }
                }

                @Override
                public void onError(String utteranceId) {
                    SynthWaiter waiter = (utteranceId != null) ? pendingSynths.remove(utteranceId) : null;
                    if (waiter != null) {
                        waiter.complete(false);
                    }
                }

                @Override
                public void onError(String utteranceId, int errorCode) {
                    onError(utteranceId);
                }
            });

            Locale[] zhCandidates = { Locale.CHINA, Locale.SIMPLIFIED_CHINESE, Locale.CHINESE };
            for (Locale loc : zhCandidates) {
                int res = tts.setLanguage(loc);
                if (res >= TextToSpeech.LANG_AVAILABLE) {
                    chineseSupported = true;
                    defaultSupported = true;
                    break;
                }
            }

            if (!chineseSupported) {
                int res = tts.setLanguage(Locale.getDefault());
                defaultSupported = (res >= TextToSpeech.LANG_AVAILABLE);
                if (!defaultSupported) {
                    initFailed = true;
                }
            }

            tts.setPitch(1.0f);
            tts.setSpeechRate(0.98f);
        } catch (Throwable t) {
            Log.w(TAG, "Exception during TTS initialization", t);
            initFailed = true;
        } finally {
            latch.countDown();
        }
    }

    private void shutdownTtsLocked() {
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Throwable ignored) {}
            tts = null;
        }
    }

    /**
     * 获取已缓存的自定义备注 WAV，或在超时范围内调用系统 TTS 合成并落盘缓存
     */
    public File getOrSynthesizeWav(String label, long timeoutMs) {
        if (label == null) return null;
        String text = label.trim();
        if (text.isEmpty() || !hasSpeakableContent(text)) {
            return null;
        }

        ensureInitStarted();

        long startMs = SystemClock.elapsedRealtime();
        CountDownLatch latch = initLatch;
        if (latch != null) {
            long waitInitMs = Math.min(timeoutMs, 1800L);
            try {
                if (!latch.await(waitInitMs, TimeUnit.MILLISECONDS)) {
                    return null;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }

        if (!isLanguageReadyForText(text) || tts == null) {
            return null;
        }

        String engineName = "";
        try {
            String defEngine = tts.getDefaultEngine();
            if (defEngine != null) engineName = defEngine;
        } catch (Throwable ignored) {}

        File cacheFile = getCacheFile(engineName, text);
        if (isValidCachedFile(cacheFile)) {
            cacheFile.setLastModified(System.currentTimeMillis());
            return cacheFile;
        }

        synchronized (synthLock) {
            if (isValidCachedFile(cacheFile)) {
                cacheFile.setLastModified(System.currentTimeMillis());
                return cacheFile;
            }

            long elapsed = SystemClock.elapsedRealtime() - startMs;
            long remainingMs = timeoutMs - elapsed;
            if (remainingMs <= 150L) {
                return null;
            }

            if (!cacheDir.exists() && !cacheDir.mkdirs()) {
                return null;
            }

            String utteranceId = "remark_" + utteranceCounter.incrementAndGet();
            File tmpFile = new File(cacheDir, cacheFile.getName() + ".tmp." + System.nanoTime());
            SynthWaiter waiter = new SynthWaiter();
            pendingSynths.put(utteranceId, waiter);

            try {
                int rc = tts.synthesizeToFile(text, null, tmpFile, utteranceId);
                if (rc != TextToSpeech.SUCCESS) {
                    pendingSynths.remove(utteranceId);
                    deleteQuietly(tmpFile);
                    return null;
                }

                boolean ok = waiter.await(remainingMs);
                pendingSynths.remove(utteranceId);
                if (!ok || !tmpFile.exists() || tmpFile.length() <= 44L) {
                    deleteQuietly(tmpFile);
                    return null;
                }

                // 若为标准 PCM WAV 且全静音，则视为无效合成
                WavPcmData parsed = parseWavPcm(tmpFile);
                if (parsed == null && hasRiffWaveHeader(tmpFile) && tmpFile.length() <= 64L) {
                    deleteQuietly(tmpFile);
                    return null;
                }
                if (parsed != null && parsed.pcmBytes.length == 0) {
                    deleteQuietly(tmpFile);
                    return null;
                }

                if (!moveFile(tmpFile, cacheFile)) {
                    deleteQuietly(tmpFile);
                    return null;
                }

                pruneCacheIfNeeded();
                return cacheFile;
            } catch (InterruptedException e) {
                pendingSynths.remove(utteranceId);
                deleteQuietly(tmpFile);
                Thread.currentThread().interrupt();
                return null;
            } catch (Throwable t) {
                Log.w(TAG, "synthesizeToFile failed for remark", t);
                pendingSynths.remove(utteranceId);
                deleteQuietly(tmpFile);
                return null;
            }
        }
    }

    private boolean isLanguageReadyForText(String text) {
        if (initFailed) return false;
        if (containsCjk(text)) {
            return chineseSupported;
        }
        return chineseSupported || defaultSupported;
    }

    private static boolean containsCjk(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= '\u4e00' && c <= '\u9fff')
                    || (c >= '\u3400' && c <= '\u4dbf')) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasSpeakableContent(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                return true;
            }
        }
        return false;
    }

    private boolean isValidCachedFile(File file) {
        return file != null && file.exists() && file.length() > 44L;
    }

    private File getCacheFile(String engineName, String text) {
        String keyInput = "v1|" + engineName + "|" + text;
        String hash = sha256Hex(keyInput);
        return new File(cacheDir, hash + ".wav");
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Throwable t) {
            return Integer.toHexString(input.hashCode());
        }
    }

    private void pruneCacheIfNeeded() {
        File[] files = cacheDir.listFiles();
        if (files == null || files.length <= MAX_CACHE_FILES) return;
        Arrays.sort(files, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(a.lastModified(), b.lastModified());
            }
        });
        int toDelete = files.length - MAX_CACHE_FILES;
        for (int i = 0; i < toDelete; i++) {
            deleteQuietly(files[i]);
        }
    }

    private static boolean moveFile(File src, File dst) {
        if (dst.exists()) {
            deleteQuietly(dst);
        }
        if (src.renameTo(dst)) {
            return true;
        }
        try (InputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[4096];
            int len;
            while ((len = in.read(buf)) != -1) {
                out.write(buf, 0, len);
            }
            out.flush();
            deleteQuietly(src);
            return true;
        } catch (Throwable t) {
            deleteQuietly(dst);
            return false;
        }
    }

    private static void deleteQuietly(File file) {
        if (file != null && file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private static boolean hasRiffWaveHeader(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] hdr = new byte[12];
            if (fis.read(hdr) < 12) return false;
            return hdr[0] == 'R' && hdr[1] == 'I' && hdr[2] == 'F' && hdr[3] == 'F'
                    && hdr[8] == 'W' && hdr[9] == 'A' && hdr[10] == 'V' && hdr[11] == 'E';
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 解析标准 16-bit PCM WAV 文件并修剪首尾静音，若为非标准格式则返回 null 交由 MediaPlayer 兜底播放
     */
    public static WavPcmData parseWavPcm(File wavFile) {
        if (wavFile == null || !wavFile.exists() || wavFile.length() <= 44L || wavFile.length() > MAX_WAV_BYTES) {
            return null;
        }
        byte[] bytes;
        try (FileInputStream fis = new FileInputStream(wavFile);
             ByteArrayOutputStream baos = new ByteArrayOutputStream((int) wavFile.length())) {
            byte[] buf = new byte[4096];
            int len;
            while ((len = fis.read(buf)) != -1) {
                baos.write(buf, 0, len);
            }
            bytes = baos.toByteArray();
        } catch (Throwable t) {
            return null;
        }

        if (bytes.length < 44
                || bytes[0] != 'R' || bytes[1] != 'I' || bytes[2] != 'F' || bytes[3] != 'F'
                || bytes[8] != 'W' || bytes[9] != 'A' || bytes[10] != 'V' || bytes[11] != 'E') {
            return null;
        }

        int audioFormat = -1;
        int channels = -1;
        int sampleRate = -1;
        int bitsPerSample = -1;
        int dataOffset = -1;
        int dataSize = -1;

        int pos = 12;
        while (pos + 8 <= bytes.length) {
            String chunkId = new String(bytes, pos, 4, StandardCharsets.US_ASCII);
            long rawSize = readU32LE(bytes, pos + 4);
            int bodyOffset = pos + 8;
            if (rawSize < 0 || bodyOffset > bytes.length) {
                break;
            }
            int chunkSize = (int) Math.min(rawSize, bytes.length - bodyOffset);

            if ("fmt ".equals(chunkId) && chunkSize >= 16) {
                audioFormat = readU16LE(bytes, bodyOffset);
                channels = readU16LE(bytes, bodyOffset + 2);
                sampleRate = (int) readU32LE(bytes, bodyOffset + 4);
                bitsPerSample = readU16LE(bytes, bodyOffset + 14);
            } else if ("data".equals(chunkId)) {
                dataOffset = bodyOffset;
                dataSize = chunkSize;
            }

            long nextPos = (long) bodyOffset + rawSize + (rawSize & 1L);
            if (nextPos <= pos || nextPos > bytes.length) {
                break;
            }
            pos = (int) nextPos;
        }

        if (audioFormat != 1 || bitsPerSample != 16
                || (channels != 1 && channels != 2)
                || sampleRate < 8000 || sampleRate > 96000
                || dataOffset < 0 || dataSize <= 0) {
            return null;
        }

        byte[] trimmed = trimPcm16Silence(bytes, dataOffset, dataSize, sampleRate, channels);
        return new WavPcmData(trimmed, sampleRate, channels);
    }

    private static byte[] trimPcm16Silence(byte[] src, int offset, int length, int sampleRate, int channels) {
        int frameBytes = channels * 2;
        int totalFrames = length / frameBytes;
        if (totalFrames <= 0) {
            return new byte[0];
        }

        final int threshold = 280;
        int firstNonSilent = -1;
        int lastNonSilent = -1;

        for (int f = 0; f < totalFrames; f++) {
            int base = offset + f * frameBytes;
            if (isFrameAudible(src, base, channels, threshold)) {
                firstNonSilent = f;
                break;
            }
        }
        if (firstNonSilent == -1) {
            return new byte[0];
        }

        for (int f = totalFrames - 1; f >= firstNonSilent; f--) {
            int base = offset + f * frameBytes;
            if (isFrameAudible(src, base, channels, threshold)) {
                lastNonSilent = f + 1;
                break;
            }
        }

        int padFrames = Math.max(0, (int) (sampleRate * 0.03f));
        int startFrame = Math.max(0, firstNonSilent - padFrames);
        int endFrame = Math.min(totalFrames, lastNonSilent + padFrames);
        int outLen = (endFrame - startFrame) * frameBytes;
        byte[] out = new byte[outLen];
        System.arraycopy(src, offset + startFrame * frameBytes, out, 0, outLen);
        return out;
    }

    private static boolean isFrameAudible(byte[] src, int base, int channels, int threshold) {
        for (int c = 0; c < channels; c++) {
            int idx = base + c * 2;
            short sample = (short) ((src[idx] & 0xFF) | ((src[idx + 1] & 0xFF) << 8));
            if (Math.abs((int) sample) > threshold) {
                return true;
            }
        }
        return false;
    }

    private static int readU16LE(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static long readU32LE(byte[] b, int off) {
        return (b[off] & 0xFFL)
                | ((b[off + 1] & 0xFFL) << 8)
                | ((b[off + 2] & 0xFFL) << 16)
                | ((b[off + 3] & 0xFFL) << 24);
    }
}
