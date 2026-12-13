package com.fzm.headphonealarm;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** 一个闹钟的数据模型：时间 + 重复日 + 开关。 */
public class Alarm {

    public long id;
    public int hour;       // 0~23
    public int minute;     // 0~59
    public boolean enabled = true;
    /** 下标 0=周一 ... 6=周日；全为 false 表示"只响一次"。 */
    public boolean[] days = new boolean[7];

    public Alarm(long id, int hour, int minute) {
        this.id = id;
        this.hour = hour;
        this.minute = minute;
    }

    public boolean isRepeating() {
        for (boolean d : days) {
            if (d) {
                return true;
            }
        }
        return false;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("hour", hour);
        o.put("minute", minute);
        o.put("enabled", enabled);
        JSONArray arr = new JSONArray();
        for (boolean d : days) {
            arr.put(d);
        }
        o.put("days", arr);
        return o;
    }

    public static Alarm fromJson(JSONObject o) throws JSONException {
        Alarm a = new Alarm(o.getLong("id"), o.getInt("hour"), o.getInt("minute"));
        a.enabled = o.optBoolean("enabled", true);
        JSONArray arr = o.optJSONArray("days");
        if (arr != null) {
            for (int i = 0; i < 7 && i < arr.length(); i++) {
                a.days[i] = arr.getBoolean(i);
            }
        }
        return a;
    }
}
