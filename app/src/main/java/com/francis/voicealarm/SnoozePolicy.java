package com.francis.voicealarm;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.Locale;

/**
 * 延后提醒（贪睡）策略模型与尺度计算引擎
 * 支持：初始延后时长、每次自动减半、次数上限 / 最晚截止时刻二选一互斥尺度、临近截止自动截断
 */
public class SnoozePolicy {

    public static final int LIMIT_BY_COUNT = 0;
    public static final int LIMIT_BY_DEADLINE = 1;

    public static final int MIN_BASE_MINUTES = 1;
    public static final int MAX_BASE_MINUTES = 60;
    public static final int MIN_MAX_COUNT = 1;
    public static final int MAX_MAX_COUNT = 20;

    public static final int DEFAULT_BASE_MINUTES = 5;
    public static final int DEFAULT_MAX_COUNT = 3;
    public static final int DEFAULT_DEADLINE_HOUR = 8;
    public static final int DEFAULT_DEADLINE_MINUTE = 0;

    /** 若距最晚截止时刻不足 15 秒，不再安排无效的极短延后 */
    private static final long MIN_DEADLINE_REMAINING_MS = 15_000L;

    public int baseMinutes = DEFAULT_BASE_MINUTES;
    public boolean halving = false;
    public int limitMode = LIMIT_BY_COUNT;
    public int maxCount = DEFAULT_MAX_COUNT;
    public int deadlineHour = DEFAULT_DEADLINE_HOUR;
    public int deadlineMinute = DEFAULT_DEADLINE_MINUTE;

    public SnoozePolicy() {
    }

    public static SnoozePolicy createDefault() {
        return new SnoozePolicy();
    }

    public SnoozePolicy copy() {
        SnoozePolicy p = new SnoozePolicy();
        p.baseMinutes = clampBaseMinutes(this.baseMinutes);
        p.halving = this.halving;
        p.limitMode = (this.limitMode == LIMIT_BY_DEADLINE) ? LIMIT_BY_DEADLINE : LIMIT_BY_COUNT;
        p.maxCount = clampMaxCount(this.maxCount);
        p.deadlineHour = clampHour(this.deadlineHour);
        p.deadlineMinute = clampMinute(this.deadlineMinute);
        return p;
    }

    public static int clampBaseMinutes(int minutes) {
        return Math.max(MIN_BASE_MINUTES, Math.min(MAX_BASE_MINUTES, minutes));
    }

    public static int clampMaxCount(int count) {
        return Math.max(MIN_MAX_COUNT, Math.min(MAX_MAX_COUNT, count));
    }

    public static int clampHour(int hour) {
        return Math.max(0, Math.min(23, hour));
    }

    public static int clampMinute(int minute) {
        return Math.max(0, Math.min(59, minute));
    }

    /**
     * 计算第 (snoozeCountUsed + 1) 次延后时的理论间隔（分钟）
     * 启用减半时按整数向上取整（如 10 -> 5 -> 3 -> 2 -> 1），最低保底 1 分钟
     */
    public static int computeIntervalMinutes(int baseMinutes, boolean halving, int snoozeCountUsed) {
        int d = clampBaseMinutes(baseMinutes);
        if (!halving || snoozeCountUsed <= 0) {
            return d;
        }
        for (int i = 0; i < snoozeCountUsed; i++) {
            d = Math.max(1, (d + 1) / 2);
        }
        return d;
    }

    /**
     * 根据原闹钟时刻与触发时刻，计算当次响铃链的绝对截止时间戳（支持跨午夜，如 23:50 -> 次日 00:20）
     */
    public static long computeInitialDeadlineMillis(int origHour, int origMinute,
                                                    int deadlineHour, int deadlineMinute,
                                                    long triggerNowMillis) {
        Calendar origCal = Calendar.getInstance();
        origCal.setTimeInMillis(triggerNowMillis);
        origCal.set(Calendar.HOUR_OF_DAY, clampHour(origHour));
        origCal.set(Calendar.MINUTE, clampMinute(origMinute));
        origCal.set(Calendar.SECOND, 0);
        origCal.set(Calendar.MILLISECOND, 0);

        long diff = origCal.getTimeInMillis() - triggerNowMillis;
        long twelveHoursMs = 12L * 3600_000L;
        if (diff > twelveHoursMs) {
            origCal.add(Calendar.DAY_OF_YEAR, -1);
        } else if (diff < -twelveHoursMs) {
            origCal.add(Calendar.DAY_OF_YEAR, 1);
        }

        Calendar deadlineCal = (Calendar) origCal.clone();
        deadlineCal.set(Calendar.HOUR_OF_DAY, clampHour(deadlineHour));
        deadlineCal.set(Calendar.MINUTE, clampMinute(deadlineMinute));
        deadlineCal.set(Calendar.SECOND, 0);
        deadlineCal.set(Calendar.MILLISECOND, 0);

        if (deadlineCal.getTimeInMillis() <= origCal.getTimeInMillis()) {
            deadlineCal.add(Calendar.DAY_OF_YEAR, 1);
        }
        return deadlineCal.getTimeInMillis();
    }

    /**
     * 计算基于指定闹钟时刻（如编辑页预设）的建议默认截止时刻（原时间 + 30 分钟）
     */
    public static int[] suggestDeadlineAfter(int alarmHour, int alarmMinute, int offsetMinutes) {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, clampHour(alarmHour));
        c.set(Calendar.MINUTE, clampMinute(alarmMinute));
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        c.add(Calendar.MINUTE, Math.max(1, offsetMinutes));
        return new int[]{c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)};
    }

    /**
     * 解析当前闹钟应生效的延后策略：
     * 1. 正在流转的延后实例优先使用携带的策略快照；
     * 2. 开启了单闹钟自定义的闹钟使用其专属策略；
     * 3. 其余跟随全局默认策略。
     */
    public static SnoozePolicy resolveEffectivePolicy(Context context, AlarmItem item) {
        if (item != null && item.isSnoozeInstance && item.customSnoozePolicy != null) {
            return item.customSnoozePolicy.copy();
        }
        if (item != null && item.useCustomSnooze && item.customSnoozePolicy != null) {
            return item.customSnoozePolicy.copy();
        }
        if (context != null) {
            return AlarmStorage.loadGlobalSnoozePolicy(context);
        }
        return createDefault();
    }

    public static final class SnoozeDecision {
        public final boolean allowed;
        public final int intervalMinutes;
        public final int nextScheduledHour;
        public final int nextScheduledMinute;
        public final long targetMillis;
        public final long deadlineMillis;
        public final boolean clampedByDeadline;
        public final int remainingCount;
        public final boolean nextWillBeHalved;
        public final String denyReason;

        private SnoozeDecision(boolean allowed, int intervalMinutes,
                               int nextScheduledHour, int nextScheduledMinute,
                               long targetMillis, long deadlineMillis,
                               boolean clampedByDeadline, int remainingCount,
                               boolean nextWillBeHalved, String denyReason) {
            this.allowed = allowed;
            this.intervalMinutes = intervalMinutes;
            this.nextScheduledHour = nextScheduledHour;
            this.nextScheduledMinute = nextScheduledMinute;
            this.targetMillis = targetMillis;
            this.deadlineMillis = deadlineMillis;
            this.clampedByDeadline = clampedByDeadline;
            this.remainingCount = remainingCount;
            this.nextWillBeHalved = nextWillBeHalved;
            this.denyReason = denyReason;
        }
    }

    /**
     * 统一评估当前时刻是否允许继续延后，并计算下一次精准响铃时刻与剩余尺度信息
     */
    public static SnoozeDecision evaluate(Context context, AlarmItem item, long nowMillis) {
        SnoozePolicy policy = resolveEffectivePolicy(context, item);
        int used = (item != null) ? Math.max(0, item.snoozeCountUsed) : 0;
        int rawInterval = computeIntervalMinutes(policy.baseMinutes, policy.halving, used);
        int followingInterval = computeIntervalMinutes(policy.baseMinutes, policy.halving, used + 1);
        boolean nextWillBeHalved = policy.halving && followingInterval < rawInterval;

        if (policy.limitMode == LIMIT_BY_DEADLINE) {
            long deadlineMs;
            if (item != null && item.snoozeDeadlineMillis > 0L) {
                deadlineMs = item.snoozeDeadlineMillis;
            } else if (item != null) {
                int origH = (item.snoozeOrigHour >= 0) ? item.snoozeOrigHour : item.hour;
                int origM = (item.snoozeOrigMinute >= 0) ? item.snoozeOrigMinute : item.minute;
                deadlineMs = computeInitialDeadlineMillis(
                        origH, origM, policy.deadlineHour, policy.deadlineMinute, nowMillis);
            } else {
                Calendar fallback = computeTargetCalendar(nowMillis, rawInterval);
                deadlineMs = fallback.getTimeInMillis();
            }

            if (nowMillis >= deadlineMs - MIN_DEADLINE_REMAINING_MS) {
                String deny = "已到达最晚时间 " + formatTime(policy.deadlineHour, policy.deadlineMinute) + "，请关闭闹钟";
                return new SnoozeDecision(false, 0, 0, 0, 0L, deadlineMs, false, 0, false, deny);
            }

            Calendar target = computeTargetCalendar(nowMillis, rawInterval);
            long targetMs = target.getTimeInMillis();
            boolean clamped = false;
            int effectiveInterval = rawInterval;

            if (targetMs > deadlineMs) {
                targetMs = deadlineMs;
                clamped = true;
                target = Calendar.getInstance();
                target.setTimeInMillis(deadlineMs);
                effectiveInterval = Math.max(1, (int) Math.round((deadlineMs - nowMillis) / 60_000.0));
            }

            return new SnoozeDecision(
                    true,
                    effectiveInterval,
                    target.get(Calendar.HOUR_OF_DAY),
                    target.get(Calendar.MINUTE),
                    targetMs,
                    deadlineMs,
                    clamped,
                    -1,
                    nextWillBeHalved,
                    null
            );
        }

        int maxC = clampMaxCount(policy.maxCount);
        int remaining = maxC - used;
        if (remaining <= 0) {
            String deny = "已达到最多延后 " + maxC + " 次上限，请关闭闹钟";
            return new SnoozeDecision(false, 0, 0, 0, 0L, 0L, false, 0, false, deny);
        }

        Calendar target = computeTargetCalendar(nowMillis, rawInterval);
        return new SnoozeDecision(
                true,
                rawInterval,
                target.get(Calendar.HOUR_OF_DAY),
                target.get(Calendar.MINUTE),
                target.getTimeInMillis(),
                0L,
                false,
                remaining,
                nextWillBeHalved,
                null
        );
    }

    private static Calendar computeTargetCalendar(long nowMillis, int intervalMinutes) {
        int clamped = clampBaseMinutes(intervalMinutes);
        Calendar target = Calendar.getInstance();
        target.setTimeInMillis(nowMillis);
        target.add(Calendar.MINUTE, clamped);
        target.set(Calendar.SECOND, 0);
        target.set(Calendar.MILLISECOND, 0);
        // 避免在某分钟第 46~59 秒设置 +1 分钟时实际仅剩几秒便立刻响铃
        if (clamped == 1 && (target.getTimeInMillis() - nowMillis) < 30_000L) {
            target.add(Calendar.MINUTE, 1);
        }
        return target;
    }

    public static String formatTime(int hour, int minute) {
        return String.format(Locale.getDefault(), "%02d:%02d", clampHour(hour), clampMinute(minute));
    }

    /**
     * 生成紧凑单行摘要，用于首页胶囊和编辑弹窗入口
     */
    public String formatCompactSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append(clampBaseMinutes(baseMinutes)).append("分钟");
        if (halving) {
            sb.append(" · 减半");
        }
        if (limitMode == LIMIT_BY_DEADLINE) {
            sb.append(" · 最晚 ").append(formatTime(deadlineHour, deadlineMinute));
        } else {
            sb.append(" · 最多 ").append(clampMaxCount(maxCount)).append(" 次");
        }
        return sb.toString();
    }

    /**
     * 生成配置弹窗内的实时序列预览文案
     */
    public String formatPreviewDescription(int alarmHour, int alarmMinute) {
        int base = clampBaseMinutes(baseMinutes);
        if (limitMode == LIMIT_BY_DEADLINE) {
            int alarmTotal = clampHour(alarmHour) * 60 + clampMinute(alarmMinute);
            int deadTotal = clampHour(deadlineHour) * 60 + clampMinute(deadlineMinute);
            int spanMinutes = deadTotal - alarmTotal;
            boolean isNextDay = false;
            if (spanMinutes <= 0) {
                spanMinutes += 24 * 60;
                isNextDay = true;
            }
            String dayTag = isNextDay ? "次日 " : "当日 ";
            StringBuilder seq = new StringBuilder();
            int used = 0;
            int acc = 0;
            int previewSteps = 0;
            while (acc < spanMinutes && previewSteps < 5) {
                int step = computeIntervalMinutes(base, halving, used);
                int remain = spanMinutes - acc;
                if (step >= remain) {
                    if (seq.length() > 0) seq.append(" → ");
                    seq.append(remain).append("分(截断)");
                    acc += remain;
                    previewSteps++;
                    break;
                } else {
                    if (seq.length() > 0) seq.append(" → ");
                    seq.append(step).append("分");
                    acc += step;
                    used++;
                    previewSteps++;
                }
            }
            if (acc < spanMinutes) {
                seq.append(" → …");
            }
            return String.format(Locale.getDefault(),
                    "最晚至%s%s（共 %s）：%s",
                    dayTag,
                    formatTime(deadlineHour, deadlineMinute),
                    formatDurationText(spanMinutes),
                    seq.toString());
        }

        int count = clampMaxCount(maxCount);
        StringBuilder seq = new StringBuilder();
        int total = 0;
        int showLimit = Math.min(count, 6);
        for (int i = 0; i < showLimit; i++) {
            int step = computeIntervalMinutes(base, halving, i);
            if (i > 0) seq.append(" → ");
            seq.append(step).append("分");
        }
        for (int i = 0; i < count; i++) {
            total += computeIntervalMinutes(base, halving, i);
        }
        if (count > showLimit) {
            seq.append(" → …");
        }
        return String.format(Locale.getDefault(),
                "节奏：%s（最多 %d 次，累计最多 %s）",
                seq.toString(), count, formatDurationText(total));
    }

    private static String formatDurationText(int totalMinutes) {
        if (totalMinutes < 60) {
            return totalMinutes + " 分钟";
        }
        int h = totalMinutes / 60;
        int m = totalMinutes % 60;
        if (m == 0) {
            return h + " 小时";
        }
        return h + " 小时 " + m + " 分";
    }

    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("baseMinutes", clampBaseMinutes(baseMinutes));
            obj.put("halving", halving);
            obj.put("limitMode", limitMode);
            obj.put("maxCount", clampMaxCount(maxCount));
            obj.put("deadlineHour", clampHour(deadlineHour));
            obj.put("deadlineMinute", clampMinute(deadlineMinute));
        } catch (JSONException ignored) {}
        return obj;
    }

    public static SnoozePolicy fromJson(JSONObject obj) {
        SnoozePolicy p = new SnoozePolicy();
        if (obj == null) return p;
        p.baseMinutes = clampBaseMinutes(obj.optInt("baseMinutes", DEFAULT_BASE_MINUTES));
        p.halving = obj.optBoolean("halving", false);
        int mode = obj.optInt("limitMode", LIMIT_BY_COUNT);
        p.limitMode = (mode == LIMIT_BY_DEADLINE) ? LIMIT_BY_DEADLINE : LIMIT_BY_COUNT;
        p.maxCount = clampMaxCount(obj.optInt("maxCount", DEFAULT_MAX_COUNT));
        p.deadlineHour = clampHour(obj.optInt("deadlineHour", DEFAULT_DEADLINE_HOUR));
        p.deadlineMinute = clampMinute(obj.optInt("deadlineMinute", DEFAULT_DEADLINE_MINUTE));
        return p;
    }
}
