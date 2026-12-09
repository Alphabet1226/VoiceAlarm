package com.francis.voicealarm;

import android.app.ActivityOptions;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;

public class AlarmReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (action == null) return;

        if (Intent.ACTION_BOOT_COMPLETED.equals(action) ||
            Intent.ACTION_TIME_CHANGED.equals(action) ||
            Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
            // 系统重启或时区变更时，重新编排所有活跃闹钟
            AlarmScheduler.rescheduleAll(context);
            return;
        }

        if (AlarmScheduler.ACTION_TRIGGER.equals(action)) {
            long alarmId = intent.getLongExtra(AlarmScheduler.EXTRA_ALARM_ID, -1);
            if (alarmId == -1) return;

            AlarmItem item = AlarmStorage.findAlarm(context, alarmId);
            // 兼容容错：若存储中已提前清理，通过 Intent 附带字段恢复基础信息
            if (item == null) {
                item = AlarmScheduler.readAlarmFromExtras(intent);
            }

            if (item == null || !item.enabled) return;

            AlarmItem dispatchItem = prepareDispatchSnapshot(context, item);

            // 1. 物理唤醒点亮屏幕 (解除睡眠黑屏)
            wakeUpScreen(context);

            // 2. 直接全屏拉起闹钟提醒界面 (置于锁屏之上，供用户直接关闭无需解锁)
            startAlertActivity(context, dispatchItem);

            // 3. 启动前台语音报时服务 (负责 TTS 循环报时、震动以及全屏通知兜底)
            startAlarmService(context, dispatchItem);

            // 4. 处理闹钟生命周期：
            // 一次性闹钟 (repeatDays == 0)：响完触发后直接从存储中彻底删除，不再保留未启用项
            if (item.repeatDays == 0) {
                AlarmStorage.deleteAlarm(context, item.id);
            } else {
                // 周期闹钟：自动计算并编排下一次响铃时间
                AlarmScheduler.scheduleAlarm(context, item);
            }
        }
    }

    /**
     * 为本次响铃生成不可变策略快照：即使原一次性闹钟随后被删除或全局策略被改，
     * 正在进行中的延后链路依然严格遵守触发瞬间的尺度限制
     */
    private AlarmItem prepareDispatchSnapshot(Context context, AlarmItem source) {
        AlarmItem dispatch = source.copy();
        SnoozePolicy effective = SnoozePolicy.resolveEffectivePolicy(context, dispatch);
        dispatch.customSnoozePolicy = effective.copy();
        if (!dispatch.isSnoozeInstance) {
            dispatch.snoozeOrigHour = dispatch.hour;
            dispatch.snoozeOrigMinute = dispatch.minute;
            if (effective.limitMode == SnoozePolicy.LIMIT_BY_DEADLINE && dispatch.snoozeDeadlineMillis <= 0L) {
                dispatch.snoozeDeadlineMillis = SnoozePolicy.computeInitialDeadlineMillis(
                        dispatch.hour,
                        dispatch.minute,
                        effective.deadlineHour,
                        effective.deadlineMinute,
                        System.currentTimeMillis()
                );
            }
        }
        return dispatch;
    }

    /**
     * 强力点亮物理屏幕，从锁屏或黑屏深度休眠中直接唤醒
     */
    private void wakeUpScreen(Context context) {
        try {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                @SuppressWarnings("deprecation")
                PowerManager.WakeLock wakeLock = pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                | PowerManager.ACQUIRE_CAUSES_WAKEUP
                                | PowerManager.ON_AFTER_RELEASE,
                        "VoiceAlarm:ReceiverScreenWakeLock"
                );
                // 持有 10 秒唤醒锁，确保屏幕点亮并等待 Activity 渲染完毕
                wakeLock.acquire(10 * 1000L);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * 启动锁屏全屏提醒页面
     */
    private void startAlertActivity(Context context, AlarmItem item) {
        try {
            Intent alertIntent = new Intent(context, AlarmAlertActivity.class);
            AlarmScheduler.writeAlarmExtras(alertIntent, item);
            alertIntent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP
            );

            Bundle options = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                try {
                    ActivityOptions actOptions = ActivityOptions.makeBasic();
                    actOptions.setPendingIntentCreatorBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                    actOptions.setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                    options = actOptions.toBundle();
                } catch (Throwable ignored) {}
            }

            if (options != null) {
                context.startActivity(alertIntent, options);
            } else {
                context.startActivity(alertIntent);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * 启动前台服务
     */
    private void startAlarmService(Context context, AlarmItem item) {
        Intent serviceIntent = new Intent(context, AlarmService.class);
        AlarmScheduler.writeAlarmExtras(serviceIntent, item);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(serviceIntent);
        } else {
            context.startService(serviceIntent);
        }
    }
}
