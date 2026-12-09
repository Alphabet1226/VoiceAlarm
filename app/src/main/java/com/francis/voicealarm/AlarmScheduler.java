package com.francis.voicealarm;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import org.json.JSONObject;

import java.util.List;

public class AlarmScheduler {

    public static final String ACTION_TRIGGER = BuildConfig.APPLICATION_ID + ".ACTION_ALARM_TRIGGER";
    public static final String EXTRA_ALARM_ID = "extra_alarm_id";
    public static final String EXTRA_ALARM_LABEL = "extra_alarm_label";
    public static final String EXTRA_ALARM_HOUR = "extra_alarm_hour";
    public static final String EXTRA_ALARM_MINUTE = "extra_alarm_minute";
    public static final String EXTRA_ALARM_REPEAT = "extra_alarm_repeat";
    public static final String EXTRA_ALARM_JSON = "extra_alarm_json";

    public static void writeAlarmExtras(Intent intent, AlarmItem item) {
        if (intent == null || item == null) return;
        intent.putExtra(EXTRA_ALARM_ID, item.id);
        intent.putExtra(EXTRA_ALARM_LABEL, item.label);
        intent.putExtra(EXTRA_ALARM_HOUR, item.hour);
        intent.putExtra(EXTRA_ALARM_MINUTE, item.minute);
        intent.putExtra(EXTRA_ALARM_REPEAT, item.repeatDays);
        intent.putExtra(EXTRA_ALARM_JSON, item.toJson().toString());
    }

    public static AlarmItem readAlarmFromExtras(Intent intent) {
        if (intent == null) return null;
        String rawJson = intent.getStringExtra(EXTRA_ALARM_JSON);
        if (rawJson != null && !rawJson.isEmpty()) {
            try {
                AlarmItem parsed = AlarmItem.fromJson(new JSONObject(rawJson));
                if (parsed != null) {
                    return parsed;
                }
            } catch (Throwable ignored) {}
        }
        long id = intent.getLongExtra(EXTRA_ALARM_ID, -1L);
        int hour = intent.getIntExtra(EXTRA_ALARM_HOUR, -1);
        if (id == -1L && hour == -1) {
            return null;
        }
        int minute = intent.getIntExtra(EXTRA_ALARM_MINUTE, 0);
        String label = intent.getStringExtra(EXTRA_ALARM_LABEL);
        int repeat = intent.getIntExtra(EXTRA_ALARM_REPEAT, 0);
        return new AlarmItem(id, hour != -1 ? hour : 7, minute, true, label, repeat);
    }

    public static void scheduleAlarm(Context context, AlarmItem item) {
        if (!item.enabled) {
            cancelAlarm(context, item);
            return;
        }

        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        long triggerAt = item.getNextTriggerTimeMillis();

        Intent intent = new Intent(context, AlarmReceiver.class);
        intent.setAction(ACTION_TRIGGER);
        writeAlarmExtras(intent, item);

        PendingIntent pi = PendingIntent.getBroadcast(
                context,
                (int) item.id,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        // 使用 setAlarmClock：系统最高优先级闹钟机制，状态栏显示闹钟图标，并能穿透各种省电优化与勿扰限制
        Intent showIntent = new Intent(context, MainActivity.class);
        PendingIntent showPi = PendingIntent.getActivity(
                context,
                (int) item.id,
                showIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        AlarmManager.AlarmClockInfo clockInfo = new AlarmManager.AlarmClockInfo(triggerAt, showPi);
        am.setAlarmClock(clockInfo, pi);
    }

    public static void cancelAlarm(Context context, AlarmItem item) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        Intent intent = new Intent(context, AlarmReceiver.class);
        intent.setAction(ACTION_TRIGGER);
        PendingIntent pi = PendingIntent.getBroadcast(
                context,
                (int) item.id,
                intent,
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE
        );

        if (pi != null) {
            am.cancel(pi);
            pi.cancel();
        }
    }

    public static void rescheduleAll(Context context) {
        List<AlarmItem> list = AlarmStorage.loadAlarms(context);
        for (AlarmItem item : list) {
            if (item.enabled) {
                scheduleAlarm(context, item);
            }
        }
    }
}
