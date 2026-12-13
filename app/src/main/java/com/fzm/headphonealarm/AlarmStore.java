package com.fzm.headphonealarm;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 用 SharedPreferences + JSON 保存闹钟列表，不引入任何第三方库。 */
public class AlarmStore {

    private static final String PREF_NAME = "alarms";
    private static final String KEY_LIST = "list";

    private final SharedPreferences sp;

    public AlarmStore(Context context) {
        sp = context.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    /** 读出全部闹钟，按时间先后排序。 */
    public List<Alarm> load() {
        List<Alarm> result = new ArrayList<>();
        String raw = sp.getString(KEY_LIST, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                result.add(Alarm.fromJson(arr.getJSONObject(i)));
            }
        } catch (JSONException e) {
            // 数据损坏时按空列表处理，避免启动崩溃
        }
        Collections.sort(result, (a, b) -> {
            if (a.hour != b.hour) {
                return Integer.compare(a.hour, b.hour);
            }
            return Integer.compare(a.minute, b.minute);
        });
        return result;
    }

    public void save(List<Alarm> alarms) {
        JSONArray arr = new JSONArray();
        for (Alarm a : alarms) {
            try {
                arr.put(a.toJson());
            } catch (JSONException ignored) {
            }
        }
        sp.edit().putString(KEY_LIST, arr.toString()).apply();
    }

    public Alarm find(long id) {
        for (Alarm a : load()) {
            if (a.id == id) {
                return a;
            }
        }
        return null;
    }

    /** 新增或覆盖一个闹钟。 */
    public void upsert(Alarm alarm) {
        List<Alarm> list = load();
        boolean replaced = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == alarm.id) {
                list.set(i, alarm);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            list.add(alarm);
        }
        save(list);
    }

    public void delete(long id) {
        List<Alarm> list = load();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).id == id) {
                list.remove(i);
            }
        }
        save(list);
    }

    /** 生成新 id，范围 1~899999；"稍后提醒"用 id+1000000 做请求码，不能撞车。 */
    public static long newId() {
        return (System.currentTimeMillis() % 899999L) + 1L;
    }
}
