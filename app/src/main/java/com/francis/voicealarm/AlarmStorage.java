package com.francis.voicealarm;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.media.MediaPlayer;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class AlarmStorage {
    private static final String PREF_NAME = "voice_alarm_prefs";
    private static final String KEY_ALARMS = "alarms_list";
    private static final String KEY_RINGTONE_URI = "alarm_ringtone_uri";
    private static final String KEY_RINGTONE_TITLE = "alarm_ringtone_title";
    private static final String KEY_RINGTONE_IS_CUSTOM = "alarm_ringtone_is_custom";
    private static final String KEY_QUICK_MINUTES = "quick_minutes_list";
    private static final String KEY_GLOBAL_SNOOZE_POLICY = "global_snooze_policy";
    private static final String CUSTOM_RINGTONE_DIR = "custom_ringtones";
    private static final long MAX_CUSTOM_AUDIO_BYTES = 100L * 1024L * 1024L;

    public static final class AudioImportResult {
        public final boolean success;
        public final String title;
        public final String error;

        public AudioImportResult(boolean success, String title, String error) {
            this.success = success;
            this.title = title;
            this.error = error;
        }
    }

    public static List<AlarmItem> loadAlarms(Context context) {
        SharedPreferences sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY_ALARMS, null);
        List<AlarmItem> list = new ArrayList<>();
        if (raw == null || raw.isEmpty()) {
            return list;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                AlarmItem item = AlarmItem.fromJson(arr.getJSONObject(i));
                if (item != null) {
                    list.add(item);
                }
            }
        } catch (JSONException e) {
            e.printStackTrace();
        }
        return list;
    }

    public static void saveAlarms(Context context, List<AlarmItem> list) {
        JSONArray arr = new JSONArray();
        for (AlarmItem item : list) {
            arr.put(item.toJson());
        }
        SharedPreferences sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        sp.edit().putString(KEY_ALARMS, arr.toString()).apply();
    }

    public static AlarmItem findAlarm(Context context, long id) {
        List<AlarmItem> list = loadAlarms(context);
        for (AlarmItem item : list) {
            if (item.id == id) {
                return item;
            }
        }
        return null;
    }

    public static void updateAlarm(Context context, AlarmItem target) {
        List<AlarmItem> list = loadAlarms(context);
        boolean found = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == target.id) {
                list.set(i, target);
                found = true;
                break;
            }
        }
        if (!found) {
            list.add(target);
        }
        saveAlarms(context, list);
    }

    public static void deleteAlarm(Context context, long id) {
        List<AlarmItem> list = loadAlarms(context);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == id) {
                list.remove(i);
                break;
            }
        }
        saveAlarms(context, list);
    }

    public static Uri getAlarmRingtoneUri(Context context) {
        SharedPreferences sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY_RINGTONE_URI, null);
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return Uri.parse(raw);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static String getAlarmRingtoneTitle(Context context) {
        SharedPreferences sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String title = sp.getString(KEY_RINGTONE_TITLE, null);
        if (title == null || title.trim().isEmpty()) {
            return "系统默认闹钟";
        }
        return title.trim();
    }

    public static boolean isAlarmRingtoneCustom(Context context) {
        SharedPreferences sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        if (sp.getBoolean(KEY_RINGTONE_IS_CUSTOM, false)) {
            Uri uri = getAlarmRingtoneUri(context);
            return uri != null && "file".equals(uri.getScheme()) && uri.getPath() != null && new File(uri.getPath()).exists();
        }
        return false;
    }

    public static void saveAlarmRingtone(Context context, Uri uri, String title) {
        saveAlarmRingtoneInternal(context, uri, title, false);
        clearCustomRingtoneFiles(context, null);
    }

    public static void resetAlarmRingtoneToDefault(Context context) {
        saveAlarmRingtoneInternal(context, null, null, false);
        clearCustomRingtoneFiles(context, null);
    }

    private static void saveAlarmRingtoneInternal(Context context, Uri uri, String title, boolean isCustom) {
        SharedPreferences sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sp.edit();
        if (uri == null) {
            editor.remove(KEY_RINGTONE_URI);
        } else {
            editor.putString(KEY_RINGTONE_URI, uri.toString());
        }
        if (title == null || title.trim().isEmpty()) {
            editor.remove(KEY_RINGTONE_TITLE);
        } else {
            editor.putString(KEY_RINGTONE_TITLE, title.trim());
        }
        editor.putBoolean(KEY_RINGTONE_IS_CUSTOM, isCustom);
        editor.apply();
    }

    /**
     * 将用户挑选的本地音乐或第三方 App 音频复制至应用私有目录，彻底避免 URI 权限过期导致闹钟哑火
     */
    public static AudioImportResult importCustomAudioFromUri(Context context, Uri sourceUri) {
        if (context == null || sourceUri == null) {
            return new AudioImportResult(false, null, "无效的音频文件");
        }
        File dir = new File(context.getFilesDir(), CUSTOM_RINGTONE_DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            return new AudioImportResult(false, null, "无法创建音频缓存目录");
        }

        String displayName = queryDisplayName(context, sourceUri);
        String ext = extractAudioExtension(context, sourceUri, displayName);
        String cleanTitle = stripExtension(displayName);
        if (cleanTitle.isEmpty()) {
            cleanTitle = "自定义音乐";
        }

        File tmpFile = new File(dir, "tmp_" + System.nanoTime() + ext);
        try {
            ContentResolver resolver = context.getContentResolver();
            try (InputStream in = resolver.openInputStream(sourceUri);
                 FileOutputStream out = new FileOutputStream(tmpFile)) {
                if (in == null) {
                    return new AudioImportResult(false, null, "无法读取所选音频");
                }
                byte[] buf = new byte[16384];
                long total = 0L;
                int len;
                while ((len = in.read(buf)) != -1) {
                    total += len;
                    if (total > MAX_CUSTOM_AUDIO_BYTES) {
                        deleteFileQuietly(tmpFile);
                        return new AudioImportResult(false, null, "音频文件过大（需小于 100MB）");
                    }
                    out.write(buf, 0, len);
                }
                out.flush();
            }

            if (!tmpFile.exists() || tmpFile.length() == 0) {
                deleteFileQuietly(tmpFile);
                return new AudioImportResult(false, null, "音频文件为空");
            }

            if (!validatePlayableAudio(tmpFile)) {
                deleteFileQuietly(tmpFile);
                return new AudioImportResult(false, null, "该文件格式不受支持或已损坏");
            }

            File destFile = new File(dir, "custom_" + System.currentTimeMillis() + ext);
            if (!tmpFile.renameTo(destFile)) {
                deleteFileQuietly(tmpFile);
                return new AudioImportResult(false, null, "保存音频文件失败");
            }

            saveAlarmRingtoneInternal(context, Uri.fromFile(destFile), cleanTitle, true);
            clearCustomRingtoneFiles(context, destFile);
            return new AudioImportResult(true, cleanTitle, null);
        } catch (Throwable t) {
            deleteFileQuietly(tmpFile);
            return new AudioImportResult(false, null, "读取音频失败，请换一首尝试");
        }
    }

    private static boolean validatePlayableAudio(File file) {
        MediaPlayer mp = null;
        try {
            mp = new MediaPlayer();
            mp.setDataSource(file.getAbsolutePath());
            mp.prepare();
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            if (mp != null) {
                try { mp.release(); } catch (Throwable ignored) {}
            }
        }
    }

    private static String queryDisplayName(Context context, Uri uri) {
        Cursor cursor = null;
        try {
            cursor = context.getContentResolver().query(
                    uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String name = cursor.getString(idx);
                    if (name != null && !name.trim().isEmpty()) {
                        return name.trim();
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (cursor != null) {
                try { cursor.close(); } catch (Throwable ignored) {}
            }
        }
        String last = uri.getLastPathSegment();
        if (last != null && !last.trim().isEmpty()) {
            int slash = last.lastIndexOf('/');
            return (slash >= 0 && slash < last.length() - 1) ? last.substring(slash + 1) : last;
        }
        return "自定义音乐";
    }

    private static String extractAudioExtension(Context context, Uri uri, String displayName) {
        if (displayName != null) {
            int dot = displayName.lastIndexOf('.');
            if (dot > 0 && dot < displayName.length() - 1) {
                String ext = displayName.substring(dot).toLowerCase();
                if (ext.length() <= 6) {
                    return ext;
                }
            }
        }
        try {
            String mime = context.getContentResolver().getType(uri);
            if (mime != null) {
                String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
                if (ext != null && !ext.isEmpty()) {
                    return "." + ext;
                }
            }
        } catch (Throwable ignored) {}
        return ".audio";
    }

    private static String stripExtension(String name) {
        if (name == null) return "";
        String trimmed = name.trim();
        int dot = trimmed.lastIndexOf('.');
        if (dot > 0 && dot >= trimmed.length() - 6) {
            return trimmed.substring(0, dot).trim();
        }
        return trimmed;
    }

    private static void clearCustomRingtoneFiles(Context context, File keepFile) {
        File dir = new File(context.getFilesDir(), CUSTOM_RINGTONE_DIR);
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (keepFile == null || !f.getAbsolutePath().equals(keepFile.getAbsolutePath())) {
                deleteFileQuietly(f);
            }
        }
    }

    private static void deleteFileQuietly(File file) {
        if (file != null && file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    public static List<Integer> loadQuickMinutes(Context context) {
        SharedPreferences sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY_QUICK_MINUTES, null);
        List<Integer> list = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) {
            return list;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            Set<Integer> seen = new LinkedHashSet<>();
            for (int i = 0; i < arr.length(); i++) {
                int m = arr.optInt(i, -1);
                if (m >= QuickMinuteHelper.MIN_CUSTOM_MINUTES && m <= QuickMinuteHelper.MAX_CUSTOM_MINUTES) {
                    seen.add(m);
                }
            }
            list.addAll(seen);
            Collections.sort(list);
        } catch (JSONException ignored) {}
        return list;
    }

    public static void saveQuickMinutes(Context context, List<Integer> minutesList) {
        Set<Integer> unique = new LinkedHashSet<>();
        if (minutesList != null) {
            for (Integer m : minutesList) {
                if (m != null && m >= QuickMinuteHelper.MIN_CUSTOM_MINUTES
                        && m <= QuickMinuteHelper.MAX_CUSTOM_MINUTES) {
                    unique.add(m);
                }
            }
        }
        List<Integer> sorted = new ArrayList<>(unique);
        Collections.sort(sorted);

        JSONArray arr = new JSONArray();
        for (Integer m : sorted) {
            arr.put(m);
        }
        SharedPreferences sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        sp.edit().putString(KEY_QUICK_MINUTES, arr.toString()).apply();
    }

    public static boolean addQuickMinute(Context context, int minutes) {
        if (minutes < QuickMinuteHelper.MIN_CUSTOM_MINUTES || minutes > QuickMinuteHelper.MAX_CUSTOM_MINUTES) {
            return false;
        }
        List<Integer> list = loadQuickMinutes(context);
        if (list.contains(minutes)) {
            return false;
        }
        list.add(minutes);
        saveQuickMinutes(context, list);
        return true;
    }

    public static void removeQuickMinute(Context context, int minutes) {
        List<Integer> list = loadQuickMinutes(context);
        list.remove(Integer.valueOf(minutes));
        saveQuickMinutes(context, list);
    }

    public static SnoozePolicy loadGlobalSnoozePolicy(Context context) {
        if (context == null) {
            return SnoozePolicy.createDefault();
        }
        SharedPreferences sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY_GLOBAL_SNOOZE_POLICY, null);
        if (raw == null || raw.trim().isEmpty()) {
            return SnoozePolicy.createDefault();
        }
        try {
            SnoozePolicy p = SnoozePolicy.fromJson(new JSONObject(raw));
            // 全局默认策略统一使用次数上限（绝对截止时刻仅在单个闹钟配置）
            p.limitMode = SnoozePolicy.LIMIT_BY_COUNT;
            return p;
        } catch (JSONException ignored) {
            return SnoozePolicy.createDefault();
        }
    }

    public static void saveGlobalSnoozePolicy(Context context, SnoozePolicy policy) {
        if (context == null) return;
        SnoozePolicy safe = (policy != null) ? policy.copy() : SnoozePolicy.createDefault();
        safe.limitMode = SnoozePolicy.LIMIT_BY_COUNT;
        SharedPreferences sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        sp.edit().putString(KEY_GLOBAL_SNOOZE_POLICY, safe.toJson().toString()).apply();
    }
}
