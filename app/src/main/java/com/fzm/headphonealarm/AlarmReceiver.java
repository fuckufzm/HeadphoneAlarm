package com.fzm.headphonealarm;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** 闹钟到点时由系统发来广播，这里负责启动响铃服务。 */
public class AlarmReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        long id = intent.getLongExtra(AlarmScheduler.EXTRA_ID, -1);
        boolean snooze = intent.getBooleanExtra(AlarmScheduler.EXTRA_SNOOZE, false);

        if (!snooze) {
            // 正常闹钟：先把下一次排上，避免响铃期间进程被杀导致闹钟丢失
            AlarmStore store = new AlarmStore(context);
            Alarm alarm = store.find(id);
            if (alarm != null) {
                if (alarm.isRepeating()) {
                    AlarmScheduler.schedule(context, alarm);
                } else {
                    alarm.enabled = false;      // 只响一次：响完即关闭
                    store.upsert(alarm);
                }
            }
        }

        Intent service = new Intent(context, AlarmService.class);
        service.setAction(AlarmService.ACTION_START);
        service.putExtra(AlarmScheduler.EXTRA_ID, id);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(service);
        } else {
            context.startService(service);
        }
    }
}
