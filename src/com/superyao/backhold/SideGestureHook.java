package com.superyao.backhold;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import io.github.libxposed.api.XposedInterface;
import static com.superyao.backhold.Config.Param.*;

/** 在 ColorOS 已经接受的返回手势上识别侧滑停顿。 */
public final class SideGestureHook implements XposedInterface.Hooker {
    private static final String TAG = "BackHold";
    private static final String DETECTOR = "com.oplus.systemui.navigationbar.gesture.sidegesture.SideGestureDetector";
    // 本机 QuickStepContract 的通知面板、快捷设置、系统对话框、气泡和锁屏状态位。
    private static final long PANELS = 0x4L | 0x800L | 0x8000L | 0x4000L | (1L << 30);
    private static final long LOCKED = 0x1L | 0x8L | 0x40L | 0x200L | (1L << 42);
    private static final ExecutorService TASKS = Executors.newSingleThreadExecutor(r -> new Thread(r, "BackHold-Tasks"));
    // 只处理主屏的一根手指，新一轮 DOWN 同时结束旧 detector 遗留的手势。
    private Gesture active;
    private volatile Config settings = Config.DEFAULTS;
    // SharedPreferences 对监听器使用弱引用，手势 Hook 在整个进程生命周期内持有它。
    private final SharedPreferences.OnSharedPreferenceChangeListener changes = (prefs, key) -> {
        if (key == null || SettingsStore.KEY.equals(key)) TASKS.execute(() -> reload(prefs));
    };
    private static final ColorOs.Call SHOULD_RESPOND = new ColorOs.Call("shouldRespondToGesture");
    // 气泡需要足够的展开宽度，独立于用户设置的激活距离。
    private static final float PREVIEW_DEPTH_DP = 100f;

    public static void install(XposedInterface framework, ClassLoader loader) {
        try {
            SideGestureHook hook = new SideGestureHook();
            Class<?> detector = loader.loadClass(DETECTOR);
            framework.hook(detector.getDeclaredMethod("onMotionEventImpl", MotionEvent.class, Map.class))
                    .setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH).intercept(hook);
            TASKS.execute(() -> hook.observe(framework));
            Log.i(TAG, "installed 1.7 (API 102)");
        } catch (Throwable error) {
            Log.e(TAG, "install failed", error);
        }
    }

    private void observe(XposedInterface framework) {
        // 先订阅框架远程偏好，再读取最新值。每次起手仍只访问内存快照。
        try {
            SharedPreferences remote = framework.getRemotePreferences(SettingsStore.GROUP);
            remote.registerOnSharedPreferenceChangeListener(changes);
            reload(remote);
        } catch (RuntimeException e) { Log.e(TAG, "settings observer failed", e); }
    }

    private void reload(SharedPreferences remote) {
        try {
            String json = remote.getString(SettingsStore.KEY, null);
            Config next = json == null ? Config.DEFAULTS : new Config(json);
            settings = next;
            Log.i(TAG, "settings applied " + next.toJson());
        } catch (Exception e) { Log.w(TAG, "settings read failed", e); }
    }

    @Override
    public Object intercept(XposedInterface.Chain chain) throws Throwable {
        Object detector = chain.getThisObject();
        MotionEvent original = (MotionEvent) chain.getArg(0);
        MotionEvent event = original;
        if (active != null && active.ready && active.preview != null && active.detector == detector) {
            try { event = active.handlePreview(original); }
            catch (Throwable error) { Log.e(TAG, "preview gesture failed", error); }
        }
        boolean delivered = false;
        try {
            Object result = event == original ? chain.proceed() : chain.proceed(new Object[]{event, chain.getArg(1)});
            delivered = true;
            return result;
        } finally {
            afterEvent(detector, event, delivered);
        }
    }

    private void afterEvent(Object detector, MotionEvent event, boolean delivered) {
        int action = event.getActionMasked();
        try {
            if (action == MotionEvent.ACTION_DOWN) {
                if ((int) ColorOs.field(detector, "mDisplayId") != Display.DEFAULT_DISPLAY) return;
                end();
                if (delivered && event.getPointerCount() == 1) begin(detector, event);
                return;
            }
            if (active == null || active.detector != detector) return;
            if (action != MotionEvent.ACTION_MOVE || event.getPointerCount() != 1
                    || !delivered || !flag(detector, "mAllowGesture")) {
                Gesture finished = active;
                end();
                // 原生返回先处理完 CANCEL 并收起预览，才改变前台任务。
                if (finished.commit && finished.cancelForSystem == event && delivered) {
                    finished.tasks.switchIfCurrent();
                }
            } else if (flag(detector, "mThresholdCrossed")) {
                if (active.preview != null) active.fitPreview(event.getX(), event.getY());
                else if (!active.ready) active.track(event);
            }
        } catch (Throwable error) {
            if (active != null && active.detector == detector) end();
            Log.e(TAG, "gesture observation failed", error);
        }
    }

    private void begin(Object detector, MotionEvent event) {
        // DOWN 返回以后，mAllowGesture 才包含本次起点、排除区和系统手势策略的判定。
        if (event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER || !flag(detector, "mAllowGesture")
                || (int) ColorOs.field(detector, "mRotation") != 0 || flag(detector, "mIsInPipMode")
                || flag(detector, "mIsSmallFold") || !systemAllows(detector)) return;

        Context context = (Context) ColorOs.field(detector, "mContext");
        float density = context.getResources().getDisplayMetrics().density;
        int width = (int) ColorOs.field(detector, "mScreenWidth");
        int height = (int) ColorOs.field(detector, "mScreenHeight");
        boolean left = flag(detector, "mIsOnLeftEdge");
        float edgeDistance = left ? event.getX() : width - event.getX();
        Config cfg = settings;
        if (edgeDistance > cfg.get(EDGE_DP) * density || event.getY() < height * (cfg.get(LOWER_PERCENT) / 100f)
                || event.getY() > height - cfg.get(BOTTOM_DP) * density) return;

        active = new Gesture(detector, context, event, density, width, left, cfg);
    }

    private void end() {
        Gesture gesture = active;
        active = null;
        if (gesture != null) gesture.close();
    }

    private static boolean flag(Object detector, String field) {
        return (boolean) ColorOs.field(detector, field);
    }

    private static boolean systemAllows(Object detector) {
        return flag(detector, "mIsBackGestureAllowed")
                && ((long) ColorOs.field(detector, "mSysUiFlags") & (PANELS | LOCKED)) == 0
                && Boolean.TRUE.equals(SHOULD_RESPOND.on(detector));
    }

    private final class Gesture implements Runnable {
        final Object detector;
        final Context context;
        final Config cfg;
        // 定时器与输入事件在同一条消息队列上，旧手势结束后不会再发反馈。
        final Handler input = new Handler(Looper.myLooper());
        final MotionEvent.PointerCoords point = new MotionEvent.PointerCoords();
        final float downX, downY, density, slop;
        final int width;
        final boolean left;
        float anchorX, anchorY;
        float horizontalAnchorDistance, horizontalAnchorY;
        float edgeDistance, furthestDistance;
        long deadline;
        boolean fullSwipe, ready, commit;
        Future<?> query;
        TaskSwitcher tasks;
        EdgePreview preview;
        MotionEvent cancelForSystem;

        Gesture(Object detector, Context context, MotionEvent event, float density, int width, boolean left, Config cfg) {
            this.detector = detector;
            this.context = context;
            this.cfg = cfg;
            this.density = density;
            this.width = width;
            this.left = left;
            downX = event.getX();
            downY = event.getY();
            horizontalAnchorDistance = left ? downX : width - downX;
            horizontalAnchorY = downY;
            slop = ViewConfiguration.get(context).getScaledTouchSlop();
        }

        boolean track(MotionEvent event) {
            int history = event.getHistorySize();
            for (int i = 0; i <= history; i++) {
                long time;
                if (i == history) {
                    event.getPointerCoords(0, point);
                    time = event.getEventTime();
                } else {
                    event.getHistoricalPointerCoords(0, i, point);
                    time = event.getHistoricalEventTime(i);
                }
                // 绘制帧的预测坐标可能越过真实停顿点几十像素，不能作为反滑的起点。
                if (Build.VERSION.SDK_INT >= 35 && point.isResampled()) continue;
                if (ready) {
                    if (retreated(point.x, point.y)) return false;
                } else if (!sample(point.x, point.y, time)) {
                    return false;
                }
            }
            return true;
        }

        boolean sample(float x, float y, long time) {
            edgeDistance = left ? x : width - x;
            float drift = verticalDrift(edgeDistance, y);
            if (drift > cfg.get(DRIFT_DP) * 2 * density) {
                end();
                return false;
            }
            boolean wasFullSwipe = fullSwipe;
            fullSwipe = edgeDistance > cfg.get(ACTIVATE_DP) * density - (wasFullSwipe ? slop : 0)
                    && (wasFullSwipe || drift <= cfg.get(DRIFT_DP) * density);
            // 回切只需系统已经接受的一段向内横滑，实际前台和回切目标在停顿达标时核对。
            float travel = left ? x - downX : downX - x;
            boolean shortSwipe = TaskSwitcher.hasLastSwitch() && travel >= cfg.get(RETURN_SLOP) * slop && travel >= Math.abs(y - downY);
            if (!fullSwipe && !shortSwipe) {
                input.removeCallbacks(this);
                deadline = 0;
                return true;
            }

            // 以固定停顿点为基准；连续的小步慢滑也会累积到系统触摸容差。
            if (deadline == 0 || (fullSwipe && !wasFullSwipe) || Math.hypot(x - anchorX, y - anchorY) > slop) {
                anchorX = x;
                anchorY = y;
                deadline = time + cfg.get(HOLD_MS);
                input.removeCallbacks(this);
                input.postAtTime(this, deadline);
            }
            return true;
        }

        private void findTasks() {
            try {
                TaskSwitcher result = TaskSwitcher.prepare(context, detector.getClass().getClassLoader());
                input.post(() -> {
                    if (active != this) return;
                    if (result == null) {
                        end();
                        return;
                    }
                    tasks = result;
                    run();
                });
            } catch (Throwable error) {
                Log.e(TAG, "task lookup failed", error);
            }
        }

        @Override
        public void run() {
            if (ready || deadline == 0 || SystemClock.uptimeMillis() < deadline) return;
            try {
                if (!eligible()) return;
                // 在停顿时查询，避免紧接着的第二次滑动在前一个应用转场期间选到旧前台。
                if (query == null) query = TASKS.submit(this::findTasks);
                if (tasks == null || (!fullSwipe && !tasks.returning)) return;
                if (!Config.DRY_RUN) {
                    preview = EdgePreview.show(detector, left, tasks.icon);
                    if (preview == null) return;
                    fitPreview(left ? edgeDistance : width - edgeDistance, anchorY);
                }
                furthestDistance = edgeDistance;
                horizontalAnchorDistance = edgeDistance;
                horizontalAnchorY = anchorY;
                ready = true;
                Log.i(TAG, "ready " + (left ? "left" : "right") + " target=" + tasks.target.taskId + " return=" + tasks.returning);
                if (!Config.DRY_RUN && cfg.haptic) vibrate(context);
            } catch (Throwable error) {
                if (!ready) end();
                Log.e(TAG, "hold feedback failed", error);
            }
        }

        private boolean eligible() {
            return flag(detector, "mAllowGesture") && flag(detector, "mThresholdCrossed")
                    && (int) ColorOs.field(detector, "mRotation") == 0 && !flag(detector, "mIsInPipMode")
                    && systemAllows(detector);
        }

        private void fitPreview(float x, float y) {
            float fullDepth = PREVIEW_DEPTH_DP * density;
            if ((left ? x : width - x) < fullDepth) preview.expandTo(left ? fullDepth : width - fullDepth, y);
        }

        MotionEvent handlePreview(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_CANCEL) return event;
            boolean canceled = event.getPointerCount() != 1 || !eligible() || !track(event);
            if (!canceled && action != MotionEvent.ACTION_UP) return event;

            // 预览出现后，松手只提交画出来的目标。反滑当帧即结束原生返回并收起气泡。
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            cancelForSystem = cancel;
            if (canceled) {
                Log.i(TAG, "preview canceled");
            } else if (event.getEventTime() >= deadline) {
                commit = true;
            }
            return cancel;
        }

        private boolean retreated(float x, float y) {
            float distance = left ? x : width - x;
            furthestDistance = Math.max(furthestDistance, distance);
            return furthestDistance - distance >= cfg.get(RETREAT_DP) * density || verticalDrift(distance, y) > cfg.get(DRIFT_DP) * 2 * density;
        }

        private float verticalDrift(float distance, float y) {
            float inward = distance - horizontalAnchorDistance;
            float vertical = Math.abs(y - horizontalAnchorY);
            // 手指沿弧线继续向内时，纵移从最近一段横滑算起；转为上下滑时保留该参照点。
            if (inward >= slop && inward >= vertical) {
                horizontalAnchorDistance = distance;
                horizontalAnchorY = y;
                return 0;
            }
            return vertical;
        }

        void close() {
            input.removeCallbacks(this);
            if (query != null) query.cancel(false);
            if (preview != null) preview.close();
            if (cancelForSystem != null) {
                // 原方法会把事件交给 mMainHandler。等排在前面的系统回调读完，再回收副本。
                Handler main = (Handler) ColorOs.field(detector, "mMainHandler");
                main.post(cancelForSystem::recycle);
            }
        }
    }

    private static void vibrate(Context context) {
        if (Settings.System.getInt(context.getContentResolver(), Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) return;
        Vibrator vibrator = context.getSystemService(Vibrator.class);
        if (vibrator != null) {
            vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK),
                    new VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_TOUCH).build());
        }
    }
}
