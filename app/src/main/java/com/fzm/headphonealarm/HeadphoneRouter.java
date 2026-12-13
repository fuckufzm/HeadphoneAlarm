package com.fzm.headphonealarm;

import android.media.AudioDeviceInfo;
import android.media.AudioManager;

/** 找出当前连接的耳机，并判断某个输出设备是不是耳机。 */
public class HeadphoneRouter {

    /** 返回当前最合适的耳机设备；没有耳机返回 null。 */
    public static AudioDeviceInfo findHeadphones(AudioManager am) {
        AudioDeviceInfo[] devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
        AudioDeviceInfo best = null;
        int bestRank = Integer.MAX_VALUE;
        for (AudioDeviceInfo d : devices) {
            int rank = rank(d.getType());
            if (rank >= 0 && rank < bestRank) {
                best = d;
                bestRank = rank;
            }
        }
        return best;
    }

    public static boolean isHeadphone(AudioDeviceInfo d) {
        return d != null && rank(d.getType()) >= 0;
    }

    /** 数值越小优先级越高：有线 > USB 耳机 > BLE 耳机 > 蓝牙 A2DP > 蓝牙 SCO > USB 声卡。 */
    private static int rank(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                return 0;
            case AudioDeviceInfo.TYPE_USB_HEADSET:        // API 26
                return 1;
            case AudioDeviceInfo.TYPE_BLE_HEADSET:        // API 31
                return 2;
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
                return 3;
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
                return 4;
            case AudioDeviceInfo.TYPE_USB_DEVICE:         // API 26，USB 小尾巴/声卡
                return 5;
            default:
                return -1;
        }
    }
}
