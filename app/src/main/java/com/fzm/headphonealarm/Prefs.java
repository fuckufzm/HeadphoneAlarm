package com.fzm.headphonealarm;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.format.DateFormat;

/** 用户设置：输出通道、没有耳机时怎么办。 */
public class Prefs {

    /** 媒体通道 + 指定耳机：系统不会把媒体流同时送到扬声器，绝不外放。 */
    public static final int CHANNEL_STRICT = 0;
    /** 系统闹钟通道：受闹钟音量和免打扰控制，个别机型可能仍会外放。 */
    public static final int CHANNEL_ALARM = 1;

    /** 没有耳机：等待接入后再响。 */
    public static final int NO_HP_WAIT = 0;
    /** 没有耳机：只震动。 */
    public static final int NO_HP_SILENT = 1;
    /** 没有耳机：外放兜底。 */
    public static final int NO_HP_SPEAKER = 2;

    private static final String NAME = "settings";
    private static final String KEY_CHANNEL = "channel";
    private static final String KEY_NO_HP = "no_headphone_action";
    private static final String KEY_WAIT_MIN = "wait_minutes";
    private static final String KEY_SNOOZE_MIN = "snooze_minutes";
    private static final String KEY_VIBRATE = "vibrate";
    private static final String KEY_24H = "use_24_hour";

    private final SharedPreferences sp;

    public Prefs(Context context) {
        sp = context.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public int getChannel() {
        return sp.getInt(KEY_CHANNEL, CHANNEL_STRICT);
    }

    public void setChannel(int value) {
        sp.edit().putInt(KEY_CHANNEL, value).apply();
    }

    public int getNoHeadphoneAction() {
        return sp.getInt(KEY_NO_HP, NO_HP_WAIT);
    }

    public void setNoHeadphoneAction(int value) {
        sp.edit().putInt(KEY_NO_HP, value).apply();
    }

    /** 没有耳机时最多等多久（分钟）。 */
    public int getWaitMinutes() {
        return sp.getInt(KEY_WAIT_MIN, 5);
    }

    public int getSnoozeMinutes() {
        return sp.getInt(KEY_SNOOZE_MIN, 9);
    }

    public boolean isVibrate() {
        return sp.getBoolean(KEY_VIBRATE, true);
    }

    /** 关掉后响铃只通过耳机放声音，不震动。 */
    public void setVibrate(boolean value) {
        sp.edit().putBoolean(KEY_VIBRATE, value).apply();
    }

    /** 用 24 小时制显示和选择时间；从没设置过时跟随系统。 */
    public boolean isUse24Hour(Context context) {
        return sp.getBoolean(KEY_24H, DateFormat.is24HourFormat(context));
    }

    public void setUse24Hour(boolean value) {
        sp.edit().putBoolean(KEY_24H, value).apply();
    }
}
