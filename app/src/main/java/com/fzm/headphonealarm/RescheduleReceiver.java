package com.fzm.headphonealarm;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机、应用升级、改系统时间/时区后，AlarmManager 里登记的闹钟会丢，需要重新注册。 */
public class RescheduleReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        // 只认系统发来的这几种广播
        String action = intent == null ? null : intent.getAction();
        if (action == null) {
            return;
        }
        switch (action) {
            case Intent.ACTION_BOOT_COMPLETED:
            case Intent.ACTION_MY_PACKAGE_REPLACED:
            case Intent.ACTION_TIME_CHANGED:
            case Intent.ACTION_TIMEZONE_CHANGED:
                AlarmScheduler.rescheduleAll(context);
                break;
            default:
                break;
        }
    }
}
