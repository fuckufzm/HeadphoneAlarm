package com.fzm.headphonealarm;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/** 兜底铃声：如果手机里找不到系统闹钟铃声，就现生成一个"嘀嘀"声的 WAV 文件。 */
public class ToneMaker {

    private static final int SAMPLE_RATE = 44100;

    public static Uri ensureTone(Context context) {
        File file = new File(context.getCacheDir(), "fallback_alarm.wav");
        if (file.exists() && file.length() > 0) {
            return Uri.fromFile(file);
        }
        try {
            writeWav(file);
            return Uri.fromFile(file);
        } catch (IOException e) {
            return null;
        }
    }

    private static void writeWav(File file) throws IOException {
        final int totalMs = 1200;     // 整段 1.2 秒，播放器会循环
        final int beepMs = 350;       // 响 0.35 秒
        final int gapMs = 250;        // 停 0.25 秒
        int total = SAMPLE_RATE * totalMs / 1000;
        int beep = SAMPLE_RATE * beepMs / 1000;
        int period = SAMPLE_RATE * (beepMs + gapMs) / 1000;

        byte[] pcm = new byte[total * 2];     // 16 位单声道，每个采样 2 字节
        for (int i = 0; i < total; i++) {
            double v = 0;
            if (i % period < beep) {
                v = Math.sin(2 * Math.PI * 880 * i / SAMPLE_RATE) * 0.6;   // 880Hz 正弦波
            }
            short s = (short) (v * Short.MAX_VALUE);
            pcm[i * 2] = (byte) (s & 0xFF);
            pcm[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
        }

        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(wavHeader(pcm.length));
            out.write(pcm);
        }
    }

    /** 标准 44 字节 WAV 文件头。 */
    private static byte[] wavHeader(int dataLen) {
        byte[] h = new byte[44];
        putStr(h, 0, "RIFF");
        putInt(h, 4, 36 + dataLen);
        putStr(h, 8, "WAVE");
        putStr(h, 12, "fmt ");
        putInt(h, 16, 16);                   // fmt 块长度
        putShort(h, 20, 1);                  // 格式：PCM
        putShort(h, 22, 1);                  // 声道数：1
        putInt(h, 24, SAMPLE_RATE);
        putInt(h, 28, SAMPLE_RATE * 2);      // 每秒字节数
        putShort(h, 32, 2);                  // 块对齐
        putShort(h, 34, 16);                 // 位深
        putStr(h, 36, "data");
        putInt(h, 40, dataLen);
        return h;
    }

    private static void putStr(byte[] b, int off, String s) {
        for (int i = 0; i < s.length(); i++) {
            b[off + i] = (byte) s.charAt(i);
        }
    }

    private static void putInt(byte[] b, int off, int v) {
        b[off] = (byte) v;
        b[off + 1] = (byte) (v >> 8);
        b[off + 2] = (byte) (v >> 16);
        b[off + 3] = (byte) (v >> 24);
    }

    private static void putShort(byte[] b, int off, int v) {
        b[off] = (byte) v;
        b[off + 1] = (byte) (v >> 8);
    }
}
