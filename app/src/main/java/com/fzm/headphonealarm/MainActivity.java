package com.fzm.headphonealarm;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.TimePicker;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/** 主界面：耳机状态、闹钟列表、设置。 */
public class MainActivity extends Activity {

    private static final int REQ_NOTIFICATIONS = 1;

    private AudioManager audioManager;
    private AudioDeviceCallback deviceCallback;

    private View statusPill;
    private ImageView ivStatusIcon;
    private TextView tvHeadphoneState;
    private LinearLayout llAlarms;
    private View llEmpty;
    private View tvListHint;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        statusPill = findViewById(R.id.statusPill);
        ivStatusIcon = findViewById(R.id.ivStatusIcon);
        tvHeadphoneState = findViewById(R.id.tvHeadphoneState);
        llAlarms = findViewById(R.id.llAlarms);
        llEmpty = findViewById(R.id.llEmpty);
        tvListHint = findViewById(R.id.tvListHint);

        setupSettings();

        findViewById(R.id.btnAdd).setOnClickListener(v -> showTimePicker(null));

        // 耳机插拔时刷新顶部状态
        deviceCallback = new AudioDeviceCallback() {
            @Override
            public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
                updateHeadphoneState();
            }

            @Override
            public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
                updateHeadphoneState();
            }
        };
        audioManager.registerAudioDeviceCallback(deviceCallback, new Handler(Looper.getMainLooper()));

        checkPermissionsOnce();
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
        updateHeadphoneState();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (deviceCallback != null) {
            audioManager.unregisterAudioDeviceCallback(deviceCallback);
        }
    }

    // ------------------------------------------------------------------ 列表

    private void reload() {
        llAlarms.removeAllViews();
        List<Alarm> list = new AlarmStore(this).load();
        for (Alarm alarm : list) {
            View item = LayoutInflater.from(this).inflate(R.layout.item_alarm, llAlarms, true);
            bindAlarmItem(item, alarm);
        }
        llEmpty.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
        tvListHint.setVisibility(list.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void bindAlarmItem(View item, final Alarm alarm) {
        final TextView tvTime = item.findViewById(R.id.tvTime);
        TextView tvPeriod = item.findViewById(R.id.tvPeriod);
        TextView tvDays = item.findViewById(R.id.tvDays);
        Switch sw = item.findViewById(R.id.swEnabled);

        tvTime.setText(formatHourMinute(alarm.hour, alarm.minute));
        String period = periodOf(alarm.hour);
        tvPeriod.setText(period);
        tvPeriod.setVisibility(period.isEmpty() ? View.GONE : View.VISIBLE);
        tvDays.setText(describeDays(alarm));
        applyEnabledStyle(tvTime, alarm.enabled);

        sw.setChecked(alarm.enabled);
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            alarm.enabled = isChecked;
            applyEnabledStyle(tvTime, isChecked);
            new AlarmStore(MainActivity.this).upsert(alarm);
            if (isChecked && !AlarmScheduler.schedule(MainActivity.this, alarm)) {
                Toast.makeText(MainActivity.this, R.string.need_exact_alarm, Toast.LENGTH_LONG).show();
            } else if (!isChecked) {
                AlarmScheduler.cancel(MainActivity.this, alarm.id);
            }
        });

        // 点按：修改时间；长按：删除
        item.setOnClickListener(v -> showTimePicker(alarm));
        item.setOnLongClickListener(v -> {
            confirmDelete(alarm);
            return true;
        });
    }

    /** 停用的闹钟时间变灰。 */
    private void applyEnabledStyle(TextView tvTime, boolean enabled) {
        tvTime.setTextColor(getColor(enabled ? R.color.text_primary : R.color.text_tertiary));
    }

    private String describeDays(Alarm alarm) {
        if (!alarm.isRepeating()) {
            return getString(R.string.once);
        }
        String[] names = getResources().getStringArray(R.array.day_short);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 7; i++) {
            if (alarm.days[i]) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(names[i]);
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ 添加 / 修改 / 删除

    private void showTimePicker(final Alarm existing) {
        final Prefs prefs = new Prefs(this);
        int hour = existing != null ? existing.hour : 7;
        int minute = existing != null ? existing.minute : 0;

        final Dialog dialog = new Dialog(this, R.style.TimePickerDialog);
        dialog.setContentView(R.layout.dialog_time_picker);

        final TimePicker picker = dialog.findViewById(R.id.timePicker);
        Switch sw24 = dialog.findViewById(R.id.sw24Hour);

        boolean use24 = prefs.isUse24Hour(this);
        picker.setIs24HourView(use24);     // false 时会多出一个"上午/下午"滚轮
        picker.setHour(hour);
        picker.setMinute(minute);
        sw24.setChecked(use24);
        sw24.setOnCheckedChangeListener((buttonView, isChecked) -> {
            picker.setIs24HourView(isChecked);
            prefs.setUse24Hour(isChecked);
        });

        dialog.findViewById(R.id.btnCancel).setOnClickListener(v -> dialog.dismiss());
        dialog.findViewById(R.id.btnOk).setOnClickListener(v -> {
            dialog.dismiss();
            showDayPicker(existing, picker.getHour(), picker.getMinute());
        });
        dialog.show();

        // 弹窗宽度：手机上是"屏宽减 24dp"，大屏上最多 360dp，始终和屏幕边缘留出空隙
        Window window = dialog.getWindow();
        if (window != null) {
            int width = Math.min(getResources().getDisplayMetrics().widthPixels - dp(24), dp(360));
            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        }
        fitPickerToWidth(picker);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /**
     * 系统滚轮控件的字号是写死的，12 小时制多一列"上午/下午"后在窄屏上可能比弹窗还宽。
     * 量一下它"想要"的宽度，放不下就等比缩小，保证不会被裁掉。
     */
    private void fitPickerToWidth(final TimePicker picker) {
        picker.post(() -> {
            View parent = (View) picker.getParent();
            int available = parent.getWidth() - parent.getPaddingStart() - parent.getPaddingEnd();
            picker.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int desired = picker.getMeasuredWidth();
            if (available <= 0 || desired <= available) {
                return;
            }
            // 先按想要的宽度居中摆好，再绕中心缩小，左右两边对称
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) picker.getLayoutParams();
            lp.width = desired;
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            picker.setLayoutParams(lp);
            float scale = (float) available / desired;
            picker.setPivotX(desired / 2f);
            picker.setPivotY(picker.getMeasuredHeight() / 2f);
            picker.setScaleX(scale);
            picker.setScaleY(scale);
        });
    }

    /** 按 12/24 小时制的设置拼出"7:30"或"07:30"。 */
    private String formatHourMinute(int hour, int minute) {
        if (new Prefs(this).isUse24Hour(this)) {
            return String.format(Locale.getDefault(), "%02d:%02d", hour, minute);
        }
        int h12 = hour % 12;
        if (h12 == 0) {
            h12 = 12;
        }
        return String.format(Locale.getDefault(), "%d:%02d", h12, minute);
    }

    /** 12 小时制返回"上午/下午"，24 小时制返回空串。 */
    private String periodOf(int hour) {
        if (new Prefs(this).isUse24Hour(this)) {
            return "";
        }
        return hour < 12 ? getString(R.string.am) : getString(R.string.pm);
    }

    private void showDayPicker(final Alarm existing, final int hour, final int minute) {
        final boolean[] days = new boolean[7];
        if (existing != null) {
            System.arraycopy(existing.days, 0, days, 0, 7);
        }
        new AlertDialog.Builder(this, R.style.AppDialog)
                .setTitle(R.string.pick_days)
                .setMultiChoiceItems(R.array.day_names, days,
                        (dialog, which, isChecked) -> days[which] = isChecked)
                .setPositiveButton(R.string.ok, (dialog, which) -> saveAlarm(existing, hour, minute, days))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void saveAlarm(Alarm existing, int hour, int minute, boolean[] days) {
        Alarm alarm = existing != null ? existing : new Alarm(AlarmStore.newId(), hour, minute);
        alarm.hour = hour;
        alarm.minute = minute;
        alarm.days = days.clone();
        alarm.enabled = true;

        new AlarmStore(this).upsert(alarm);
        boolean scheduled = AlarmScheduler.schedule(this, alarm);
        reload();
        Toast.makeText(this,
                scheduled ? R.string.saved : R.string.need_exact_alarm,
                scheduled ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
    }

    private void confirmDelete(final Alarm alarm) {
        new AlertDialog.Builder(this, R.style.AppDialog)
                .setMessage(R.string.confirm_delete)
                .setPositiveButton(R.string.delete, (dialog, which) -> {
                    AlarmScheduler.cancel(this, alarm.id);
                    new AlarmStore(this).delete(alarm.id);
                    reload();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ------------------------------------------------------------------ 设置与状态

    /** 选中某一项后的回调。 */
    private interface OnPick {
        void onPick(int index);
    }

    private void setupSettings() {
        final Prefs prefs = new Prefs(this);
        final TextView tvChannelValue = findViewById(R.id.tvChannelValue);
        final TextView tvNoHeadphoneValue = findViewById(R.id.tvNoHeadphoneValue);
        final Switch swVibrate = findViewById(R.id.swVibrate);

        final String[] channelShort = getResources().getStringArray(R.array.channel_short);
        final String[] noHpShort = getResources().getStringArray(R.array.no_headphone_short);
        tvChannelValue.setText(channelShort[prefs.getChannel()]);
        tvNoHeadphoneValue.setText(noHpShort[prefs.getNoHeadphoneAction()]);

        findViewById(R.id.rowChannel).setOnClickListener(v -> showChoiceDialog(
                R.string.setting_channel, R.array.channel_options, prefs.getChannel(), which -> {
                    prefs.setChannel(which);
                    tvChannelValue.setText(channelShort[which]);
                }));

        findViewById(R.id.rowNoHeadphone).setOnClickListener(v -> showChoiceDialog(
                R.string.setting_no_headphone, R.array.no_headphone_options, prefs.getNoHeadphoneAction(), which -> {
                    prefs.setNoHeadphoneAction(which);
                    tvNoHeadphoneValue.setText(noHpShort[which]);
                }));

        // 震动开关：整行可点，关掉后就是"只通过耳机放声音，不震动"
        swVibrate.setChecked(prefs.isVibrate());
        swVibrate.setOnCheckedChangeListener((buttonView, isChecked) -> prefs.setVibrate(isChecked));
        findViewById(R.id.rowVibrate).setOnClickListener(v -> swVibrate.toggle());
    }

    /** 单选列表对话框：点哪一项就立刻生效并关闭。 */
    private void showChoiceDialog(int titleRes, int optionsRes, int current, final OnPick onPick) {
        new AlertDialog.Builder(this, R.style.AppDialog)
                .setTitle(titleRes)
                .setSingleChoiceItems(optionsRes, current, (dialog, which) -> {
                    onPick.onPick(which);
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void updateHeadphoneState() {
        AudioDeviceInfo hp = HeadphoneRouter.findHeadphones(audioManager);
        boolean connected = hp != null;

        statusPill.setBackgroundResource(connected ? R.drawable.bg_pill_on : R.drawable.bg_pill_off);
        int color = getColor(connected ? R.color.brand_deep : R.color.text_secondary);
        ivStatusIcon.setImageTintList(ColorStateList.valueOf(color));
        tvHeadphoneState.setTextColor(color);
        tvHeadphoneState.setText(connected
                ? getString(R.string.headphone_connected, hp.getProductName())
                : getString(R.string.headphone_none));
    }

    // ------------------------------------------------------------------ 权限

    /** 第一次打开时把需要的权限和特殊权限引导一遍。 */
    private void checkPermissionsOnce() {
        // 通知权限（Android 13+）：没有它前台通知和全屏通知都发不出来
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
            return;
        }

        // 精确闹钟（只有 Android 12 / 12L 需要手动开；13 起 USE_EXACT_ALARM 安装即授予）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            if (am != null && !am.canScheduleExactAlarms()) {
                showSettingsDialog(R.string.need_exact_alarm, new Intent(
                        Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:" + getPackageName())));
                return;
            }
        }

        // 全屏通知（Android 14+）：没开的话锁屏时只会显示普通通知
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && !nm.canUseFullScreenIntent()) {
                showSettingsDialog(R.string.need_full_screen, new Intent(
                        Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                        Uri.parse("package:" + getPackageName())));
            }
        }
    }

    private void showSettingsDialog(int messageRes, final Intent settingsIntent) {
        new AlertDialog.Builder(this, R.style.AppDialog)
                .setMessage(messageRes)
                .setPositiveButton(R.string.go_settings, (dialog, which) -> {
                    try {
                        startActivity(settingsIntent);
                    } catch (Exception ignored) {
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
