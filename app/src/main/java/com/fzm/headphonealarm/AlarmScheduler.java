package com.fzm.headphonealarm;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.Calendar;
import java.util.List;

/** 负责把闹钟注册到系统 AlarmManager，以及计算下一次响铃时间。 */
public class AlarmScheduler {

    public static final String ACTION_ALARM_FIRED = "com.fzm.headphonealarm.ALARM_FIRED";
    public static final String EXTRA_ID = "alarm_id";
    public static final String EXTRA_SNOOZE = "snooze";

    private static final int SNOOZE_OFFSET = 1_000_000;

    /** 重新注册所有已启用的闹钟（开机、换时区、改系统时间后调用）。 */
    public static void rescheduleAll(Context context) {
        List<Alarm> alarms = new AlarmStore(context).load();
        for (Alarm a : alarms) {
            if (a.enabled) {
                schedule(context, a);
            }
        }
    }

    /** 按闹钟的开关状态注册或取消。返回是否注册成功（没拿到精确闹钟权限时为 false）。 */
    public static boolean schedule(Context context, Alarm alarm) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return false;
        }
        PendingIntent pi = firePendingIntent(context, alarm.id, false);
        if (!alarm.enabled) {
            am.cancel(pi);
            return true;
        }
        long triggerAt = nextTriggerTime(alarm, System.currentTimeMillis());
        if (triggerAt <= 0 || !canScheduleExact(am)) {
            return false;
        }
        try {
            // setAlarmClock 是最可靠的方式：不受 Doze 休眠影响，状态栏会显示闹钟图标
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(triggerAt, showPendingIntent(context)), pi);
            return true;
        } catch (SecurityException e) {
            return false;
        }
    }

    public static void cancel(Context context, long id) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am != null) {
            am.cancel(firePendingIntent(context, id, false));
        }
    }

    /** 稍后提醒：注册一个一次性的定时广播，请求码与正常闹钟错开。 */
    public static void scheduleSnooze(Context context, long id, int minutes) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null || !canScheduleExact(am)) {
            return;
        }
        long triggerAt = System.currentTimeMillis() + minutes * 60_000L;
        PendingIntent pi = firePendingIntent(context, id, true);
        try {
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(triggerAt, showPendingIntent(context)), pi);
        } catch (SecurityException ignored) {
        }
    }

    /** Android 12 起需要精确闹钟权限；13 起声明 USE_EXACT_ALARM 后安装即授予。 */
    private static boolean canScheduleExact(AlarmManager am) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms();
    }

    /** 计算从 now 起的下一次响铃时间戳；找不到返回 -1。 */
    public static long nextTriggerTime(Alarm alarm, long now) {
        Calendar c = Calendar.getInstance();
        for (int offset = 0; offset <= 7; offset++) {
            c.setTimeInMillis(now);
            c.add(Calendar.DAY_OF_YEAR, offset);
            c.set(Calendar.HOUR_OF_DAY, alarm.hour);
            c.set(Calendar.MINUTE, alarm.minute);
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            long t = c.getTimeInMillis();
            if (t <= now) {
                continue;                       // 今天这个点已经过了
            }
            if (alarm.isRepeating()) {
                if (!alarm.days[mondayIndex(c.get(Calendar.DAY_OF_WEEK))]) {
                    continue;                   // 这一天不在重复日里
                }
            } else if (offset > 1) {
                break;                          // 不重复：只看今天和明天
            }
            return t;
        }
        return -1;
    }

    /** Calendar.DAY_OF_WEEK（周日=1）转成"周一=0 ... 周日=6"。 */
    public static int mondayIndex(int dayOfWeek) {
        return (dayOfWeek + 5) % 7;
    }

    private static PendingIntent firePendingIntent(Context context, long id, boolean snooze) {
        Intent intent = new Intent(context, AlarmReceiver.class);
        intent.setAction(ACTION_ALARM_FIRED);
        intent.putExtra(EXTRA_ID, id);
        intent.putExtra(EXTRA_SNOOZE, snooze);
        int requestCode = (int) (snooze ? id + SNOOZE_OFFSET : id);
        return PendingIntent.getBroadcast(context, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 点击状态栏闹钟图标时打开的界面。 */
    private static PendingIntent showPendingIntent(Context context) {
        Intent intent = new Intent(context, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
