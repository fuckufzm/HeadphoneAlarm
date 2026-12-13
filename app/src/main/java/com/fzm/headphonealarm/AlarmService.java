package com.fzm.headphonealarm;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.AudioRouting;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.Log;

/**
 * 闹钟响铃服务（前台服务）。
 *
 * 核心思路：
 * 1. 播放器用 setPreferredDevice() 钉死在耳机上，声音只会从耳机出来；
 * 2. 耳机一拔出，或系统把声音改道到非耳机设备，立刻停声，绝不外放；
 * 3. 没有耳机时按用户设置处理：等待耳机 / 只震动 / 外放兜底。
 */
public class AlarmService extends Service {

    public static final String ACTION_START = "com.fzm.headphonealarm.START";
    public static final String ACTION_STOP = "com.fzm.headphonealarm.STOP";
    public static final String ACTION_SNOOZE = "com.fzm.headphonealarm.SNOOZE";

    /** 状态广播：响铃界面靠它刷新提示文字。 */
    public static final String ACTION_STATE = "com.fzm.headphonealarm.STATE";
    public static final String EXTRA_STATE = "state";

    public static final int STATE_WAITING = 0;   // 等待耳机接入
    public static final int STATE_PLAYING = 1;   // 正在通过耳机播放
    public static final int STATE_SILENT = 2;    // 只震动
    public static final int STATE_SPEAKER = 3;   // 外放兜底

    /** 响铃界面创建时直接读这个值，避免错过广播。 */
    public static volatile int currentState = STATE_WAITING;

    private static final String TAG = "HeadphoneAlarm";
    private static final String CHANNEL_ID = "alarm_channel";
    private static final int NOTIFICATION_ID = 1001;
    private static final int RING_MINUTES = 10;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable autoStop = this::stopEverything;

    private AudioManager audioManager;
    private Vibrator vibrator;
    private MediaPlayer player;
    private AudioDeviceInfo currentDevice;
    private AudioDeviceCallback deviceCallback;

    private boolean started;
    private boolean waitingForHeadphones;
    private int state = STATE_WAITING;
    private long alarmId = -1;

    private int savedStream = -1;
    private int savedVolume = -1;

    private AudioFocusRequest focusRequest;       // Android 8.0+
    // 闹钟不因焦点被抢而停，所以监听器留空
    private final AudioManager.OnAudioFocusChangeListener focusListener = change -> {
    };

    // ------------------------------------------------------------------ 生命周期

    @Override
    public void onCreate() {
        super.onCreate();
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vm = (VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            vibrator = vm == null ? null : vm.getDefaultVibrator();
        } else {
            vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        }
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (action == null) {
            action = ACTION_START;
        }

        if (ACTION_STOP.equals(action)) {
            stopEverything();
            return START_NOT_STICKY;
        }
        if (ACTION_SNOOZE.equals(action)) {
            long id = intent.getLongExtra(AlarmScheduler.EXTRA_ID, alarmId);
            AlarmScheduler.scheduleSnooze(this, id, new Prefs(this).getSnoozeMinutes());
            stopEverything();
            return START_NOT_STICKY;
        }

        // ACTION_START：必须先在 5 秒内进入前台
        startForegroundNow();
        if (!started) {
            started = true;
            alarmId = intent.getLongExtra(AlarmScheduler.EXTRA_ID, -1);
            registerDeviceCallback();
            beginRinging();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        stopSound();
        stopVibration();
        unregisterDeviceCallback();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;    // 这是启动型服务，不需要绑定
    }

    // ------------------------------------------------------------------ 响铃逻辑

    private void beginRinging() {
        Prefs prefs = new Prefs(this);
        AudioDeviceInfo hp = HeadphoneRouter.findHeadphones(audioManager);
        if (hp != null) {
            startSound(hp);
        } else {
            applyNoHeadphonePolicy();
        }
        if (prefs.isVibrate()) {
            startVibration();
        }
        launchRingActivity();
    }

    /** 没有耳机（或耳机中途被拔掉）时，按用户设置决定怎么办。 */
    private void applyNoHeadphonePolicy() {
        Prefs prefs = new Prefs(this);
        switch (prefs.getNoHeadphoneAction()) {
            case Prefs.NO_HP_SPEAKER:
                startSound(null);
                break;
            case Prefs.NO_HP_SILENT:
                waitingForHeadphones = false;
                updateState(STATE_SILENT);
                scheduleAutoStop(prefs.getWaitMinutes());
                break;
            case Prefs.NO_HP_WAIT:
            default:
                waitingForHeadphones = true;
                updateState(STATE_WAITING);
                scheduleAutoStop(prefs.getWaitMinutes());
                break;
        }
    }

    /**
     * 开始播放铃声。
     * @param device 目标耳机；传 null 表示走系统默认输出（外放兜底）
     */
    private void startSound(AudioDeviceInfo device) {
        stopSound();
        waitingForHeadphones = false;

        Uri uri = resolveAlarmUri();
        if (uri == null) {
            updateState(STATE_SILENT);
            return;
        }

        Prefs prefs = new Prefs(this);
        // Android 8.1 及以下没法把闹钟流钉到耳机上，为保证不外放，强制走媒体通道
        boolean alarmChannel = prefs.getChannel() == Prefs.CHANNEL_ALARM
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P;
        int stream = alarmChannel ? AudioManager.STREAM_ALARM : AudioManager.STREAM_MUSIC;

        try {
            // 用户可能把音量调得很低：先拉到最大，响完再还原
            savedStream = stream;
            savedVolume = audioManager.getStreamVolume(stream);
            audioManager.setStreamVolume(stream, audioManager.getStreamMaxVolume(stream), 0);

            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(alarmChannel ? AudioAttributes.USAGE_ALARM : AudioAttributes.USAGE_MEDIA)
                    .setContentType(alarmChannel
                            ? AudioAttributes.CONTENT_TYPE_SONIFICATION
                            : AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build();
            requestAudioFocus(attrs, stream);     // 让正在放的音乐先暂停

            MediaPlayer mp = new MediaPlayer();
            player = mp;
            if (device != null) {
                currentDevice = device;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    // 关键一步：把这个播放器钉死在耳机上（MediaPlayer.setPreferredDevice 需要 Android 9）
                    mp.setPreferredDevice(device);
                }
                // Android 8.1 及以下没有这个方法，只能靠系统默认路由：插着耳机时媒体默认就走耳机
            }
            mp.setAudioAttributes(attrs);
            mp.setDataSource(this, uri);
            mp.setLooping(true);
            mp.setOnErrorListener((p, what, extra) -> {
                Log.e(TAG, "铃声播放出错: " + what);
                stopSound();
                return true;
            });
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                mp.addOnRoutingChangedListener(routingListener, handler);
            }
            mp.prepare();
            mp.start();

            updateState(device == null ? STATE_SPEAKER : STATE_PLAYING);
            scheduleAutoStop(RING_MINUTES);
        } catch (Exception e) {
            Log.e(TAG, "启动铃声失败", e);
            stopSound();
            updateState(STATE_SILENT);
        }
    }

    private void stopSound() {
        MediaPlayer mp = player;
        player = null;
        currentDevice = null;
        if (mp != null) {
            mp.setOnErrorListener(null);
            try {
                mp.stop();
            } catch (Exception ignored) {
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    mp.removeOnRoutingChangedListener(routingListener);
                } catch (Exception ignored) {
                }
            }
            try {
                mp.reset();
            } catch (Exception ignored) {
            }
            mp.release();
        }
        abandonAudioFocus();
        restoreVolume();
    }

    /** 申请临时音频焦点，让其他正在播放的音乐暂停一下。 */
    private void requestAudioFocus(AudioAttributes attrs, int stream) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                        .setAudioAttributes(attrs)
                        .build();
                audioManager.requestAudioFocus(focusRequest);
            } else {
                audioManager.requestAudioFocus(focusListener, stream, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
            }
        } catch (Exception ignored) {
        }
    }

    private void abandonAudioFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (focusRequest != null) {
                    audioManager.abandonAudioFocusRequest(focusRequest);
                    focusRequest = null;
                }
            } else {
                audioManager.abandonAudioFocus(focusListener);
            }
        } catch (Exception ignored) {
        }
    }

    private void restoreVolume() {
        if (savedStream >= 0 && savedVolume >= 0) {
            try {
                audioManager.setStreamVolume(savedStream, savedVolume, 0);
            } catch (Exception ignored) {
            }
        }
        savedStream = -1;
        savedVolume = -1;
    }

    private Uri resolveAlarmUri() {
        Uri uri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM);
        if (uri == null) {
            uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        }
        if (uri == null) {
            uri = ToneMaker.ensureTone(this);
        }
        return uri;
    }

    // ------------------------------------------------------------------ 耳机插拔监听

    private void registerDeviceCallback() {
        deviceCallback = new AudioDeviceCallback() {
            @Override
            public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
                // 正在等耳机：插上就立刻响
                if (!waitingForHeadphones) {
                    return;
                }
                AudioDeviceInfo hp = HeadphoneRouter.findHeadphones(audioManager);
                if (hp != null) {
                    startSound(hp);
                }
            }

            @Override
            public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
                if (player == null || currentDevice == null) {
                    return;
                }
                for (AudioDeviceInfo d : removed) {
                    if (d.getId() == currentDevice.getId()) {
                        Log.i(TAG, "耳机已断开，立即停止播放");
                        stopSound();
                        applyNoHeadphonePolicy();
                        return;
                    }
                }
            }
        };
        audioManager.registerAudioDeviceCallback(deviceCallback, handler);
    }

    private void unregisterDeviceCallback() {
        if (deviceCallback != null) {
            try {
                audioManager.unregisterAudioDeviceCallback(deviceCallback);
            } catch (Exception ignored) {
            }
            deviceCallback = null;
        }
    }

    /** 兜底：系统若把播放器改道到非耳机设备（扬声器），立刻停声。 */
    private final AudioRouting.OnRoutingChangedListener routingListener = new AudioRouting.OnRoutingChangedListener() {
        @Override
        public void onRoutingChanged(AudioRouting router) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                return;
            }
            if (router != player || currentDevice == null) {
                return;
            }
            AudioDeviceInfo routed = player.getRoutedDevice();
            if (routed != null && !HeadphoneRouter.isHeadphone(routed)) {
                Log.w(TAG, "声音被改道到非耳机设备，立即停止");
                stopSound();
                applyNoHeadphonePolicy();
            }
        }
    };

    // ------------------------------------------------------------------ 震动

    private void startVibration() {
        if (vibrator == null) {
            return;
        }
        long[] pattern = {0, 500, 500};     // 震 0.5 秒，停 0.5 秒，循环
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0));
            } else {
                vibrator.vibrate(pattern, 0);
            }
        } catch (Exception ignored) {
        }
    }

    private void stopVibration() {
        if (vibrator != null) {
            try {
                vibrator.cancel();
            } catch (Exception ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ 通知与界面

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null || nm.getNotificationChannel(CHANNEL_ID) != null) {
            return;
        }
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                getString(R.string.channel_name), NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription(getString(R.string.channel_desc));
        ch.setSound(null, null);        // 声音由我们自己控制（只走耳机）
        ch.enableVibration(false);      // 震动也由我们自己控制
        ch.setBypassDnd(true);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotification() {
        PendingIntent fullScreen = PendingIntent.getActivity(this, 1,
                new Intent(this, AlarmRingActivity.class).putExtra(AlarmScheduler.EXTRA_ID, alarmId),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent dismiss = PendingIntent.getService(this, 2,
                new Intent(this, AlarmService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent snooze = PendingIntent.getService(this, 3,
                new Intent(this, AlarmService.class)
                        .setAction(ACTION_SNOOZE)
                        .putExtra(AlarmScheduler.EXTRA_ID, alarmId),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String text;
        switch (state) {
            case STATE_PLAYING:
                text = getString(R.string.notif_playing);
                break;
            case STATE_SPEAKER:
                text = getString(R.string.notif_speaker);
                break;
            case STATE_SILENT:
                text = new Prefs(this).isVibrate()
                        ? getString(R.string.notif_silent)
                        : getString(R.string.notif_silent_no_vibrate);
                break;
            default:
                text = getString(R.string.notif_waiting);
                break;
        }

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
            b.setPriority(Notification.PRIORITY_MAX);
        }
        Icon icon = Icon.createWithResource(this, R.drawable.ic_stat_alarm);
        b.setSmallIcon(R.drawable.ic_stat_alarm)
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(text)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setFullScreenIntent(fullScreen, true)
                .setContentIntent(fullScreen)
                .addAction(new Notification.Action.Builder(icon, getString(R.string.dismiss), dismiss).build())
                .addAction(new Notification.Action.Builder(icon, getString(R.string.snooze), snooze).build());
        return b.build();
    }

    private void startForegroundNow() {
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, n);
        }
    }

    private void updateState(int newState) {
        state = newState;
        currentState = newState;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, buildNotification());
        }
        Intent i = new Intent(ACTION_STATE);
        i.setPackage(getPackageName());     // 只发给本应用
        i.putExtra(EXTRA_STATE, newState);
        sendBroadcast(i);
    }

    private void launchRingActivity() {
        try {
            Intent i = new Intent(this, AlarmRingActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            i.putExtra(AlarmScheduler.EXTRA_ID, alarmId);
            startActivity(i);
        } catch (Exception e) {
            // 后台拉起被系统拦截时，依赖全屏通知弹出界面
            Log.w(TAG, "直接拉起响铃界面失败，改由全屏通知弹出", e);
        }
    }

    // ------------------------------------------------------------------ 收尾

    private void scheduleAutoStop(int minutes) {
        handler.removeCallbacks(autoStop);
        handler.postDelayed(autoStop, minutes * 60_000L);
    }

    private void stopEverything() {
        handler.removeCallbacks(autoStop);
        stopSound();
        stopVibration();
        unregisterDeviceCallback();
        started = false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(Service.STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        stopSelf();
    }
}
