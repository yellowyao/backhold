package com.superyao.backhold;

import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.app.TaskInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;

import java.util.ArrayList;
import java.util.List;

/** 一次手势的前台任务及最近使用的其他应用。通过最近任务切回，保留原页面。 */
final class TaskSwitcher {
    private static final int FULLSCREEN = 1;
    private static final int STANDARD_ACTIVITY = 1;
    private static final ColorOs.Call WINDOW_MODE = new ColorOs.Call("getWindowingMode");
    private static final ColorOs.Call ACTIVITY_TYPE = new ColorOs.Call("getActivityType");
    private static final ColorOs.Call INSTANCE = new ColorOs.Call("getInstance");
    private static final ColorOs.Call START_RECENT = new ColorOs.Call("startActivityFromRecents", ActivityOptions.class, int.class);
    // 输入线程提交切换，后台线程读取。只记录最近一次成功切换。
    private static volatile LastSwitch lastSwitch;
    private final ActivityManager manager;
    private final Object wrapper;
    private final TaskInfo source;
    final TaskInfo target;
    final Drawable icon;
    final boolean returning;

    private TaskSwitcher(ActivityManager manager, Object wrapper, TaskInfo source, TaskInfo target, Drawable icon, boolean returning) {
        this.manager = manager;
        this.wrapper = wrapper;
        this.source = source;
        this.target = target;
        this.icon = icon;
        this.returning = returning;
    }

    static boolean hasLastSwitch() {
        return lastSwitch != null;
    }

    static TaskSwitcher prepare(Context context, ClassLoader loader) throws ClassNotFoundException {
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        TaskInfo current = foreground(manager);
        if (current == null || !fullscreenApp(current)) return null;
        String ime = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        ComponentName service = ime == null ? null : ComponentName.unflattenFromString(ime);
        String imePackage = service == null ? null : service.getPackageName();
        String currentPackage = appPackage(current, imePackage);
        if (currentPackage == null) return null;

        int userId = (int) ColorOs.field(current, "userId");
        List<ActivityManager.RecentTaskInfo> candidates = new ArrayList<>();
        LastSwitch last = lastSwitch;
        boolean reverse = last != null && current.taskId == last.toId && currentPackage.equals(last.toPackage);
        ActivityManager.RecentTaskInfo origin = null;
        for (ActivityManager.RecentTaskInfo task : manager.getRecentTasks(20, ActivityManager.RECENT_IGNORE_UNAVAILABLE)) {
            if (task.taskId < 0 || task.taskId == current.taskId || !task.isRunning || !fullscreenApp(task)
                    || (int) ColorOs.field(task, "userId") != userId) continue;
            String pkg = appPackage(task, imePackage);
            if (pkg == null || currentPackage.equals(pkg)) continue;
            candidates.add(task);
            if (!reverse) continue;
            if (task.taskId == last.fromId && pkg.equals(last.fromPackage)) {
                origin = task;
            } else if ((long) ColorOs.field(task, "lastActiveTime") > last.elapsedTime) {
                // 用户中途打开过第三个应用，即使又回到原目标页，也要按新的使用顺序选择。
                reverse = false;
            }
        }
        if (reverse && origin != null) {
            candidates.remove(origin);
            candidates.add(0, origin);
        }
        for (ActivityManager.RecentTaskInfo task : candidates) {
            try {
                // 同一份目标记录同时决定预览图标和松手时使用的 taskId。
                Drawable icon = context.getPackageManager().getApplicationIcon(task.topActivity.getPackageName());
                Class<?> type = loader.loadClass("com.android.systemui.shared.system.ActivityManagerWrapper");
                Object wrapper = INSTANCE.on(type);
                return new TaskSwitcher(manager, wrapper, current, task, icon, reverse && task == origin);
            } catch (PackageManager.NameNotFoundException ignored) {
                // 最近任务还可能短暂保留已卸载的应用。
            }
        }
        return null;
    }

    void switchIfCurrent() {
        // 停顿期间前台任务可能被替换或进入分屏；在松手时再次核对。
        TaskInfo current = foreground(manager);
        if (current == null || current.taskId != source.taskId || current.topActivity == null || !fullscreenApp(current)
                || !source.topActivity.getPackageName().equals(current.topActivity.getPackageName())) {
            Log.i("BackHold", "foreground changed before release");
            return;
        }
        ActivityOptions options = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY);
        long requestedAt = SystemClock.elapsedRealtime();
        boolean switched = Boolean.TRUE.equals(START_RECENT.on(wrapper, options, target.taskId));
        if (switched) {
            lastSwitch = new LastSwitch(source, target, requestedAt);
            Log.i("BackHold", "switched task " + source.taskId + " -> " + target.taskId);
        } else {
            Log.i("BackHold", "task switch rejected " + source.taskId + " -> " + target.taskId);
        }
    }

    private static final class LastSwitch {
        final int fromId, toId;
        final String fromPackage, toPackage;
        final long elapsedTime;

        LastSwitch(TaskInfo from, TaskInfo to, long elapsedTime) {
            fromId = from.taskId;
            fromPackage = from.topActivity.getPackageName();
            toId = to.taskId;
            toPackage = to.topActivity.getPackageName();
            this.elapsedTime = elapsedTime;
        }
    }

    private static TaskInfo foreground(ActivityManager manager) {
        List<ActivityManager.RunningTaskInfo> running = manager.getRunningTasks(1);
        return running.isEmpty() ? null : running.get(0);
    }

    private static boolean fullscreenApp(TaskInfo task) {
        return (int) ColorOs.field(task, "displayId") == Display.DEFAULT_DISPLAY
                && (int) WINDOW_MODE.on(task) == FULLSCREEN && (int) ACTIVITY_TYPE.on(task) == STANDARD_ACTIVITY;
    }

    private static String appPackage(TaskInfo task, String imePackage) {
        if (task.topActivity == null || task.baseIntent == null || task.baseIntent.hasCategory(Intent.CATEGORY_HOME)
                || (task.baseIntent.getFlags() & Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS) != 0) return null;
        String pkg = task.topActivity.getPackageName();
        return "com.android.systemui".equals(pkg) || "android".equals(pkg) || pkg.equals(imePackage) ? null : pkg;
    }
}
