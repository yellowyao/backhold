package com.superyao.backhold;

import org.json.JSONException;
import org.json.JSONObject;

/** 页面和手势共用同一份参数定义；构造完成的配置可直接作为一次手势的快照。 */
final class Config {
    static final boolean DRY_RUN = false;
    static final Config DEFAULTS = new Config();

    enum Param {
        HOLD_MS("holdMs", 150, 1500, 10, 500),
        ACTIVATE_DP("activateDp", 20, 200, 1, 100),
        RETREAT_DP("retreatDp", 4, 48, 1, 16),
        LOWER_PERCENT("lowerPercent", 0, 75, 1, 45),
        EDGE_DP("edgeDp", 4, 48, 1, 24),
        BOTTOM_DP("bottomDp", 0, 120, 1, 80),
        DRIFT_DP("driftDp", 8, 64, 1, 24),
        RETURN_SLOP("returnSlop", 1, 5, 1, 2);

        final String key;
        final int min, max, step, initial;

        Param(String key, int min, int max, int step, int initial) {
            this.key = key;
            this.min = min;
            this.max = max;
            this.step = step;
            this.initial = initial;
        }
    }

    private final int[] values = new int[Param.values().length];
    final boolean haptic;

    private Config() {
        for (Param p : Param.values()) values[p.ordinal()] = p.initial;
        haptic = true;
    }

    Config(String json) throws JSONException {
        JSONObject object = new JSONObject(json);
        for (Param p : Param.values()) {
            Object raw = object.get(p.key);
            if (!(raw instanceof Number)) throw new JSONException(p.key);
            double number = ((Number) raw).doubleValue();
            int value = (int) number;
            if (value != number || value < p.min || value > p.max || (value - p.min) % p.step != 0) {
                throw new JSONException(p.key);
            }
            values[p.ordinal()] = value;
        }
        Object raw = object.get("haptic");
        if (!(raw instanceof Boolean)) throw new JSONException("haptic");
        haptic = (boolean) raw;
    }

    int get(Param p) { return values[p.ordinal()]; }

    JSONObject toJson() throws JSONException {
        JSONObject result = new JSONObject();
        for (Param p : Param.values()) result.put(p.key, get(p));
        return result.put("haptic", haptic);
    }

    static JSONObject limits() throws JSONException {
        JSONObject result = new JSONObject();
        for (Param p : Param.values()) {
            result.put(p.key, new JSONObject().put("min", p.min).put("max", p.max).put("step", p.step));
        }
        return result;
    }
}
