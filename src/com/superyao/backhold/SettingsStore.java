package com.superyao.backhold;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONException;

import java.util.concurrent.CopyOnWriteArraySet;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/** 设置页通过框架服务读写整组参数，SystemUI 订阅同一组远程偏好。 */
public final class SettingsStore extends Application implements XposedServiceHelper.OnServiceListener {
    static final String GROUP = "gesture";
    static final String KEY = "values";
    private final CopyOnWriteArraySet<Runnable> listeners = new CopyOnWriteArraySet<>();
    private XposedService service;
    private SharedPreferences remote;

    @Override public void onCreate() {
        super.onCreate();
        XposedServiceHelper.registerListener(this);
    }

    @Override public synchronized void onServiceBind(XposedService connected) {
        service = connected;
        remote = null;
        try {
            SharedPreferences prefs = connected.getRemotePreferences(GROUP);
            // 只在远端尚无值时导入旧版快照。重复安装、重新连接都不会覆盖后来的修改。
            Context storage = createDeviceProtectedStorageContext();
            String old = storage.getSharedPreferences(GROUP, MODE_PRIVATE).getString(KEY, null);
            if (old != null) {
                if (!prefs.contains(KEY) && !write(prefs, decode(old))) throw new IllegalStateException("1.6 migration failed");
                storage.deleteSharedPreferences(GROUP);
            }
            remote = prefs;
        } catch (JSONException | RuntimeException e) {
            Log.e("BackHold", "remote preferences unavailable", e);
        }
        for (Runnable listener : listeners) listener.run();
    }

    @Override public synchronized void onServiceDied(XposedService disconnected) {
        if (service != disconnected) return;
        remote = null;
        service = null;
        for (Runnable listener : listeners) listener.run();
    }

    void observe(Runnable listener) { listeners.add(listener); listener.run(); }
    void removeObserver(Runnable listener) { listeners.remove(listener); }

    synchronized Config read() {
        return remote == null ? null : decode(remote.getString(KEY, null));
    }

    private static Config decode(String json) {
        if (json != null) {
            try { return new Config(json); }
            catch (JSONException e) { Log.w("BackHold", "invalid saved settings", e); }
        }
        return Config.DEFAULTS;
    }

    synchronized boolean save(Config config) throws JSONException {
        return remote != null && write(remote, config);
    }

    private static boolean write(SharedPreferences prefs, Config config) throws JSONException {
        return prefs.edit().putString(KEY, config.toJson().toString()).commit();
    }
}
