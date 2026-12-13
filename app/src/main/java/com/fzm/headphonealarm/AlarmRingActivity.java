package com.fzm.headphonealarm;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextClock;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.util.Calendar;

/** 响铃界面：锁屏时直接盖在上面，提供"关闭"和"稍后提醒"。 */
public class AlarmRingActivity extends Activity {

    private TextView tvState;
    private long alarmId = -1;
    private OnBackInvokedCallback backCallback;     // Android 13 才有，用版本判断保护

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            showState(intent.getIntExtra(AlarmService.EXTRA_STATE, AlarmService.STATE_WAITING));
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 锁屏时显示，并点亮屏幕
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                    | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        setContentView(R.layout.activity_alarm_ring);
        tvState = findViewById(R.id.tvRingState);
        // 响铃界面的时间也跟随 12/24 小时制设置：两个格式设成一样，就不受系统设置影响
        TextClock clock = findViewById(R.id.tvRingTime);
        TextView period = findViewById(R.id.tvRingPeriod);
        boolean use24 = new Prefs(this).isUse24Hour(this);
        String pattern = use24 ? "HH:mm" : "h:mm";
        clock.setFormat24Hour(pattern);
        clock.setFormat12Hour(pattern);
        if (use24) {
            period.setVisibility(View.GONE);
        } else {
            period.setText(Calendar.getInstance().get(Calendar.HOUR_OF_DAY) < 12
                    ? R.string.am : R.string.pm);
        }
        alarmId = getIntent().getLongExtra(AlarmScheduler.EXTRA_ID, -1);

        findViewById(R.id.btnDismiss).setOnClickListener(v -> {
            sendToService(AlarmService.ACTION_STOP);
            finish();
        });
        findViewById(R.id.btnSnooze).setOnClickListener(v -> {
            sendToService(AlarmService.ACTION_SNOOZE);
            finish();
        });

        showState(AlarmService.currentState);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        alarmId = intent.getLongExtra(AlarmScheduler.EXTRA_ID, alarmId);
        showState(AlarmService.currentState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        registerStateReceiver();
        // Android 13 起返回手势走 OnBackInvokedDispatcher，这里把返回手势吞掉
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (backCallback == null) {
                backCallback = () -> {
                    // 故意留空：必须选"关闭"或"稍后提醒"
                };
            }
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
        }
        showState(AlarmService.currentState);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && backCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
        }
        try {
            unregisterReceiver(stateReceiver);
        } catch (IllegalArgumentException ignored) {
        }
    }

    /** Android 12 及以下没有 OnBackInvokedDispatcher，仍然靠重写 onBackPressed 吞掉返回键。 */
    @SuppressLint("GestureBackNavigation")
    @Override
    public void onBackPressed() {
        // 故意留空：必须选"关闭"或"稍后提醒"
    }

    private void sendToService(String action) {
        Intent i = new Intent(this, AlarmService.class);
        i.setAction(action);
        i.putExtra(AlarmScheduler.EXTRA_ID, alarmId);
        startService(i);
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerStateReceiver() {
        IntentFilter filter = new IntentFilter(AlarmService.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            // 旧系统没有"是否导出"这个参数；广播本身已用 setPackage 限定只发给本应用
            registerReceiver(stateReceiver, filter);
        }
    }

    private void showState(int state) {
        int resId;
        switch (state) {
            case AlarmService.STATE_PLAYING:
                resId = R.string.state_playing;
                break;
            case AlarmService.STATE_SPEAKER:
                resId = R.string.state_speaker;
                break;
            case AlarmService.STATE_SILENT:
                resId = new Prefs(this).isVibrate()
                        ? R.string.state_silent
                        : R.string.state_silent_no_vibrate;
                break;
            default:
                resId = R.string.state_waiting;
                break;
        }
        tvState.setText(resId);
    }
}
