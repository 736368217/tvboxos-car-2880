package com.github.tvbox.osc.diag;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;
import com.github.tvbox.osc.util.HawkConfig;
import com.orhanobut.hawk.Hawk;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Locale;

/**
 * Read-only Android Automotive {@code CarPropertyManager} speed & powertrain probe (U1).
 *
 * <p>Uses reflection against platform {@code android.car} so the APK compiles cleanly without
 * an external {@code android.car.jar} and degrades gracefully on non-automotive devices.
 * Strictly distinguishes permission denied / unsupported / stale / static stub from a valid
 * live {@code 0.0} speed.</p>
 */
public final class VehicleSpeedMonitor {

    public static final String TAG = "VehicleSpeed";
    public static final String PERM_CAR_SPEED = "android.car.permission.CAR_SPEED";
    public static final String PERM_CAR_POWERTRAIN = "android.car.permission.CAR_POWERTRAIN";

    public static final int PROP_PERF_VEHICLE_SPEED = 291504647;
    public static final int PROP_PERF_VEHICLE_SPEED_DISPLAY = 291504648;
    public static final int PROP_CURRENT_GEAR = 289408001;
    private static final int STATUS_AVAILABLE = 0;
    private static final float SAMPLE_RATE_HZ = 10.0f;
    private static final long STALE_TIMEOUT_MS = 15_000L;
    private static final long LOG_INTERVAL_MS = 10_000L;
    private static final long POLL_INTERVAL_MS = 2_000L;
    private static final long CALLBACK_QUIET_MS = 5_000L;
    private static final long STATIC_POLL_LOG_MS = 30_000L;

    public enum State {
        INIT,
        NO_PERMISSION,
        SERVICE_UNAVAILABLE,
        UNSUPPORTED,
        SUBSCRIBED,
        ACTIVE,
        STALE,
        STATIC_STUB,
        ERROR
    }

    private static final VehicleSpeedMonitor INSTANCE = new VehicleSpeedMonitor();

    private volatile State state = State.INIT;
    private volatile String lastDetail = "";
    private volatile float rawSpeed = Float.NaN;
    private volatile float displaySpeed = Float.NaN;
    private volatile int currentGear = Integer.MIN_VALUE;
    private volatile int rawUpdates;
    private volatile int dispUpdates;
    private volatile long lastSampleMs;
    private volatile long lastCallbackMs;
    private volatile long lastLogMs;
    private volatile long lastStaticPollLogMs;
    private volatile long lastRawTimestampNs = Long.MIN_VALUE;
    private volatile long lastDispTimestampNs = Long.MIN_VALUE;
    private volatile float lastLoggedSpeed = Float.NaN;

    private Object carObj;
    private Object propertyManager;
    private Object callbackProxy;
    private boolean hasRawProp;
    private boolean hasDispProp;
    private int rawAreaId;
    private int dispAreaId;
    private Thread pollThread;
    private volatile int pollGeneration;
    private boolean started;

    private VehicleSpeedMonitor() {
    }

    public static VehicleSpeedMonitor get() {
        return INSTANCE;
    }

    /** Idempotent start; safe to call when playback starts or from Settings. */
    public synchronized void ensureStarted(Context context) {
        if (context == null) return;
        if (!Hawk.get(HawkConfig.VEHICLE_SPEED_DIAG, true)) {
            stopInternal(State.INIT, "disabled");
            return;
        }
        Context app = context.getApplicationContext();
        if (!hasPermission(app, PERM_CAR_SPEED)) {
            stopInternal(State.NO_PERMISSION, "missing CAR_SPEED");
            return;
        }
        if (started && (state == State.SUBSCRIBED || state == State.ACTIVE
                || state == State.STALE || state == State.STATIC_STUB)) {
            return;
        }
        startInternal(app);
    }

    /** Force reconnect after permission grant or user tap in Settings. */
    public synchronized void reconnect(Context context) {
        stop();
        ensureStarted(context);
    }

    public synchronized void stop() {
        stopInternal(State.INIT, "");
    }

    private void startInternal(Context app) {
        try {
            Class<?> carClass = Class.forName("android.car.Car");
            Method createCar = carClass.getMethod("createCar", Context.class);
            Object car = createCar.invoke(null, app);
            if (car == null) {
                stopInternal(State.SERVICE_UNAVAILABLE, "Car.createCar returned null");
                return;
            }
            Method getCarManager = carClass.getMethod("getCarManager", String.class);
            Object propMgr = getCarManager.invoke(car, "property");
            if (propMgr == null) {
                invokeQuietly(car, "disconnect");
                stopInternal(State.SERVICE_UNAVAILABLE, "CarPropertyManager unavailable");
                return;
            }

            Class<?> pmClass = propMgr.getClass();
            Method getConfig = pmClass.getMethod("getCarPropertyConfig", int.class);
            Object rawCfg = getConfig.invoke(propMgr, PROP_PERF_VEHICLE_SPEED);
            Object dispCfg = getConfig.invoke(propMgr, PROP_PERF_VEHICLE_SPEED_DISPLAY);
            if (rawCfg == null && dispCfg == null) {
                invokeQuietly(car, "disconnect");
                stopInternal(State.UNSUPPORTED, "speed properties not in VHAL config");
                DiagLog.event("vehicle_speed_unsupported");
                return;
            }

            Class<?> cbInterface = Class.forName("android.car.hardware.property.CarPropertyManager$CarPropertyEventCallback");
            Object proxy = Proxy.newProxyInstance(
                    cbInterface.getClassLoader(),
                    new Class<?>[]{cbInterface},
                    new CallbackHandler());

            Method registerCb = pmClass.getMethod("registerCallback", cbInterface, int.class, float.class);
            boolean anyRegistered = false;
            boolean rawOk = false;
            boolean dispOk = false;
            int rArea = 0;
            int dArea = 0;
            if (rawCfg != null) {
                rArea = extractPrimaryAreaId(rawCfg);
                float rate = clampRate(rawCfg, SAMPLE_RATE_HZ);
                rawOk = Boolean.TRUE.equals(registerCb.invoke(propMgr, proxy, PROP_PERF_VEHICLE_SPEED, rate));
                anyRegistered |= rawOk;
                DiagLog.event("vehicle_speed_cfg prop=raw rate=" + rate + " reg=" + rawOk + " cfg=" + rawCfg);
                seedInitialFloatProperty(propMgr, rArea, PROP_PERF_VEHICLE_SPEED, "raw");
            }
            if (dispCfg != null) {
                dArea = extractPrimaryAreaId(dispCfg);
                float rate = clampRate(dispCfg, SAMPLE_RATE_HZ);
                dispOk = Boolean.TRUE.equals(registerCb.invoke(propMgr, proxy, PROP_PERF_VEHICLE_SPEED_DISPLAY, rate));
                anyRegistered |= dispOk;
                DiagLog.event("vehicle_speed_cfg prop=display rate=" + rate + " reg=" + dispOk + " cfg=" + dispCfg);
                seedInitialFloatProperty(propMgr, dArea, PROP_PERF_VEHICLE_SPEED_DISPLAY, "display");
            }
            if (hasPermission(app, PERM_CAR_POWERTRAIN)) {
                Object gearCfg = getConfig.invoke(propMgr, PROP_CURRENT_GEAR);
                if (gearCfg != null) {
                    registerCb.invoke(propMgr, proxy, PROP_CURRENT_GEAR, 0f);
                }
            }

            if (!anyRegistered) {
                invokeQuietly(car, "disconnect");
                stopInternal(State.ERROR, "registerCallback returned false");
                return;
            }

            this.carObj = car;
            this.propertyManager = propMgr;
            this.callbackProxy = proxy;
            this.hasRawProp = rawCfg != null;
            this.hasDispProp = dispCfg != null;
            this.rawAreaId = rArea;
            this.dispAreaId = dArea;
            this.started = true;
            if (this.state != State.ACTIVE) {
                this.state = State.SUBSCRIBED;
            }
            this.lastDetail = "subscribed 10Hz";
            startFallbackPollerLocked();
            DiagLog.event("vehicle_speed_subscribed raw=" + rawOk + " display=" + dispOk + " rate=" + SAMPLE_RATE_HZ);
        } catch (ClassNotFoundException noCarLib) {
            stopInternal(State.SERVICE_UNAVAILABLE, "android.car not present");
        } catch (SecurityException denied) {
            stopInternal(State.NO_PERMISSION, "SecurityException: " + denied.getMessage());
            DiagLog.event("vehicle_speed_denied");
        } catch (Throwable error) {
            Throwable cause = error.getCause() != null ? error.getCause() : error;
            if (cause instanceof SecurityException) {
                stopInternal(State.NO_PERMISSION, "SecurityException");
                DiagLog.event("vehicle_speed_denied");
            } else {
                stopInternal(State.ERROR, cause.getClass().getSimpleName());
                Log.w(TAG, "vehicle speed init failed: " + cause);
                DiagLog.event("vehicle_speed_error type=" + cause.getClass().getSimpleName());
            }
        }
    }

    private void startFallbackPollerLocked() {
        final int gen = ++pollGeneration;
        if (pollThread != null) {
            pollThread.interrupt();
            pollThread = null;
        }
        pollThread = new Thread(() -> pollLoop(gen), "vehicle-speed-poll");
        pollThread.setDaemon(true);
        pollThread.start();
    }

    /**
     * When {@code onChangeEvent} is silent (e.g. OEM VHAL does not push continuous updates),
     * periodically polls {@code getProperty} to either recover live speed or confirm whether
     * the VHAL value and timestamp remain static.
     */
    private void pollLoop(int generation) {
        int staticZeroTsStreak = 0;
        while (generation == pollGeneration) {
            try {
                Thread.sleep(POLL_INTERVAL_MS);
            } catch (InterruptedException ignored) {
                if (generation != pollGeneration) return;
            }
            if (generation != pollGeneration) return;
            Object pm;
            boolean wantRaw;
            boolean wantDisp;
            int rArea;
            int dArea;
            synchronized (this) {
                if (!started || propertyManager == null || generation != pollGeneration) return;
                pm = propertyManager;
                wantRaw = hasRawProp;
                wantDisp = hasDispProp;
                rArea = rawAreaId;
                dArea = dispAreaId;
            }
            long now = System.currentTimeMillis();
            if (lastCallbackMs > 0 && now - lastCallbackMs < CALLBACK_QUIET_MS) {
                staticZeroTsStreak = 0;
                continue;
            }
            boolean anyChanged = false;
            boolean anyPolled = false;
            boolean allValid = true;
            boolean allZeroTs = true;
            String rawInfo = "-";
            String dispInfo = "-";
            if (wantRaw) {
                anyPolled = true;
                PollResult r = pollFloatProperty(pm, PROP_PERF_VEHICLE_SPEED, rArea, true);
                anyChanged |= r.changed;
                allValid &= r.valid;
                allZeroTs &= r.valid && r.timestampNs == 0L;
                rawInfo = r.desc;
            }
            if (wantDisp) {
                anyPolled = true;
                PollResult d = pollFloatProperty(pm, PROP_PERF_VEHICLE_SPEED_DISPLAY, dArea, false);
                anyChanged |= d.changed;
                allValid &= d.valid;
                allZeroTs &= d.valid && d.timestampNs == 0L;
                dispInfo = d.desc;
            }
            if (anyChanged) {
                staticZeroTsStreak = 0;
            } else if (anyPolled && allValid && allZeroTs && lastCallbackMs == 0L) {
                staticZeroTsStreak++;
                // Confirmed uninitialized VHAL stub (valid values, ts=0 across 3 polls, zero callbacks).
                if (staticZeroTsStreak >= 3) {
                    state = State.STATIC_STUB;
                    lastDetail = "VHAL ts=0 static stub";
                    DiagLog.event("vehicle_speed_static_stub raw=" + rawInfo + " disp=" + dispInfo + " poller=stopped");
                    return;
                }
            } else if (now - lastStaticPollLogMs >= STATIC_POLL_LOG_MS) {
                lastStaticPollLogMs = now;
                DiagLog.event("vehicle_speed_poll_static raw=" + rawInfo + " disp=" + dispInfo
                        + " cbUpdates=" + (rawUpdates + dispUpdates));
            }
        }
    }

    private PollResult pollFloatProperty(Object pm, int propId, int areaId, boolean isRaw) {
        try {
            Method getProp = pm.getClass().getMethod("getProperty", Class.class, int.class, int.class);
            Object cpv = getProp.invoke(pm, Float.class, propId, areaId);
            if (cpv == null) return new PollResult(false, false, 0L, "null");
            int status = ((Number) cpv.getClass().getMethod("getStatus").invoke(cpv)).intValue();
            long ts = extractTimestampNs(cpv);
            Object valObj = cpv.getClass().getMethod("getValue").invoke(cpv);
            if (status != STATUS_AVAILABLE || !(valObj instanceof Number)) {
                return new PollResult(false, false, ts, "status=" + status);
            }
            float val = ((Number) valObj).floatValue();
            float prevVal = isRaw ? rawSpeed : displaySpeed;
            long prevTs = isRaw ? lastRawTimestampNs : lastDispTimestampNs;
            boolean changed = Float.isNaN(prevVal)
                    || Math.abs(val - prevVal) >= 0.05f
                    || (ts > 0 && prevTs > 0 && ts != prevTs);
            if (changed) {
                handlePropertyValue(cpv, false);
            }
            return new PollResult(changed, true, ts, String.format(Locale.US, "%.2f@%d", val, ts));
        } catch (Throwable error) {
            Throwable cause = error.getCause() != null ? error.getCause() : error;
            return new PollResult(false, false, -1L, "err:" + cause.getClass().getSimpleName());
        }
    }

    private static final class PollResult {
        final boolean changed;
        final boolean valid;
        final long timestampNs;
        final String desc;

        PollResult(boolean changed, boolean valid, long timestampNs, String desc) {
            this.changed = changed;
            this.valid = valid;
            this.timestampNs = timestampNs;
            this.desc = desc;
        }
    }

    private void stopInternal(State nextState, String detail) {
        pollGeneration++;
        if (pollThread != null) {
            pollThread.interrupt();
            pollThread = null;
        }
        if (propertyManager != null && callbackProxy != null) {
            try {
                Class<?> cbInterface = Class.forName("android.car.hardware.property.CarPropertyManager$CarPropertyEventCallback");
                Method unregister = propertyManager.getClass().getMethod("unregisterCallback", cbInterface);
                unregister.invoke(propertyManager, callbackProxy);
            } catch (Throwable ignored) {
            }
        }
        if (carObj != null) invokeQuietly(carObj, "disconnect");
        propertyManager = null;
        callbackProxy = null;
        carObj = null;
        hasRawProp = false;
        hasDispProp = false;
        started = false;
        rawSpeed = Float.NaN;
        displaySpeed = Float.NaN;
        currentGear = Integer.MIN_VALUE;
        rawUpdates = 0;
        dispUpdates = 0;
        lastCallbackMs = 0L;
        lastRawTimestampNs = Long.MIN_VALUE;
        lastDispTimestampNs = Long.MIN_VALUE;
        lastStaticPollLogMs = 0L;
        state = nextState;
        lastDetail = detail == null ? "" : detail;
    }

    private final class CallbackHandler implements InvocationHandler {
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            String name = method.getName();
            if ("onChangeEvent".equals(name) && args != null && args.length == 1 && args[0] != null) {
                handlePropertyValue(args[0], true);
            } else if ("onErrorEvent".equals(name) && args != null && args.length >= 2) {
                DiagLog.event("vehicle_speed_prop_error prop=" + args[0] + " area=" + args[1]);
            } else if ("toString".equals(name)) {
                return "VehicleSpeedMonitorCallback";
            } else if ("hashCode".equals(name)) {
                return System.identityHashCode(this);
            } else if ("equals".equals(name)) {
                return proxy == (args != null && args.length > 0 ? args[0] : null);
            }
            return null;
        }
    }

    /**
     * 判断一条车速样本是否代表真实实时信号（而非 VHAL 注册/初始化阶段吐出的 {@code ts=0} 静态占位值）。
     * 满足以下任一条件即视为实时更新：时间戳 {@code > 0}，或数值相对上一次已记录值发生 {@code >= 0.05} 的实际变化。
     */
    public static boolean isLiveSpeedUpdate(long timestampNs, float previousValue, float newValue) {
        if (timestampNs > 0L) return true;
        return !Float.isNaN(previousValue) && Math.abs(newValue - previousValue) >= 0.05f;
    }

    private void handlePropertyValue(Object cpv, boolean fromCallback) {
        try {
            int propStatus = ((Number) cpv.getClass().getMethod("getStatus").invoke(cpv)).intValue();
            if (propStatus != STATUS_AVAILABLE) return;
            int propId = ((Number) cpv.getClass().getMethod("getPropertyId").invoke(cpv)).intValue();
            Object val = cpv.getClass().getMethod("getValue").invoke(cpv);
            long tsNs = extractTimestampNs(cpv);
            long now = System.currentTimeMillis();
            if (propId == PROP_PERF_VEHICLE_SPEED && val instanceof Number) {
                float newVal = ((Number) val).floatValue();
                boolean liveUpdate = isLiveSpeedUpdate(tsNs, rawSpeed, newVal);
                if (state == State.STATIC_STUB && !liveUpdate) return;
                if (fromCallback && liveUpdate) lastCallbackMs = now;
                rawSpeed = newVal;
                if (tsNs > 0L) lastRawTimestampNs = tsNs;
                rawUpdates++;
                lastSampleMs = now;
                if (liveUpdate) state = State.ACTIVE;
                maybeLogSample(now, fromCallback ? "cb" : "poll");
            } else if (propId == PROP_PERF_VEHICLE_SPEED_DISPLAY && val instanceof Number) {
                float newVal = ((Number) val).floatValue();
                boolean liveUpdate = isLiveSpeedUpdate(tsNs, displaySpeed, newVal);
                if (state == State.STATIC_STUB && !liveUpdate) return;
                if (fromCallback && liveUpdate) lastCallbackMs = now;
                displaySpeed = newVal;
                if (tsNs > 0L) lastDispTimestampNs = tsNs;
                dispUpdates++;
                lastSampleMs = now;
                if (liveUpdate) state = State.ACTIVE;
                maybeLogSample(now, fromCallback ? "cb" : "poll");
            } else if (propId == PROP_CURRENT_GEAR && val instanceof Number) {
                currentGear = ((Number) val).intValue();
            }
        } catch (Throwable error) {
            Log.w(TAG, "parse CarPropertyValue failed: " + error.getClass().getSimpleName());
        }
    }

    private void maybeLogSample(long now, String src) {
        float primary = !Float.isNaN(rawSpeed) ? rawSpeed : displaySpeed;
        if (Float.isNaN(primary)) return;
        boolean deltaBig = Float.isNaN(lastLoggedSpeed) || Math.abs(primary - lastLoggedSpeed) >= 3.0f;
        if (deltaBig || now - lastLogMs >= LOG_INTERVAL_MS) {
            lastLogMs = now;
            lastLoggedSpeed = primary;
            DiagLog.event(String.format(Locale.US,
                    "vehicle_speed src=%s raw=%s disp=%s gear=%s n=%d",
                    src,
                    Float.isNaN(rawSpeed) ? "-" : String.format(Locale.US, "%.2f", rawSpeed),
                    Float.isNaN(displaySpeed) ? "-" : String.format(Locale.US, "%.2f", displaySpeed),
                    currentGear == Integer.MIN_VALUE ? "-" : String.valueOf(currentGear),
                    rawUpdates + dispUpdates));
        }
    }

    public State currentState() {
        State s = state;
        if (s == State.ACTIVE && lastSampleMs > 0 && System.currentTimeMillis() - lastSampleMs > STALE_TIMEOUT_MS) {
            return State.STALE;
        }
        return s;
    }

    /** Returns raw float from VHAL, or {@link Float#NaN} when not ACTIVE (never fakes 0). */
    public float latestSpeedRaw() {
        if (currentState() != State.ACTIVE) return Float.NaN;
        return !Float.isNaN(rawSpeed) ? rawSpeed : displaySpeed;
    }

    public float latestDisplaySpeedRaw() {
        return currentState() == State.ACTIVE ? displaySpeed : Float.NaN;
    }

    public int latestGear() {
        return currentGear;
    }

    public String statusSummary() {
        switch (currentState()) {
            case NO_PERMISSION:
                return "无权限（点此授权）";
            case SERVICE_UNAVAILABLE:
                return "CarService 不可用";
            case UNSUPPORTED:
                return "车型不支持";
            case SUBSCRIBED:
                return "已订阅 · 等待数据";
            case ACTIVE:
                String r = Float.isNaN(rawSpeed) ? "-" : String.format(Locale.US, "%.1f", rawSpeed);
                String d = Float.isNaN(displaySpeed) ? "-" : String.format(Locale.US, "%.1f", displaySpeed);
                return String.format(Locale.US, "raw=%s disp=%s (n=%d)", r, d, rawUpdates + dispUpdates);
            case STATIC_STUB:
                return "车型未提供实时车速（静态占位）";
            case STALE:
                if (!Float.isNaN(rawSpeed) || !Float.isNaN(displaySpeed)) {
                    String sr = Float.isNaN(rawSpeed) ? "-" : String.format(Locale.US, "%.1f", rawSpeed);
                    String sd = Float.isNaN(displaySpeed) ? "-" : String.format(Locale.US, "%.1f", displaySpeed);
                    return String.format(Locale.US, "静态值 raw=%s disp=%s (无更新)", sr, sd);
                }
                return "数据过期（等待刷新）";
            case ERROR:
                return "异常 · " + lastDetail;
            default:
                return "未启动";
        }
    }

    public static boolean hasPermission(Context context, String permission) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        try {
            return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int extractPrimaryAreaId(Object cfg) {
        try {
            int[] areas = (int[]) cfg.getClass().getMethod("getAreaIds").invoke(cfg);
            if (areas != null && areas.length > 0) return areas[0];
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private static float clampRate(Object cfg, float desired) {
        try {
            float minR = ((Number) cfg.getClass().getMethod("getMinSampleRate").invoke(cfg)).floatValue();
            float maxR = ((Number) cfg.getClass().getMethod("getMaxSampleRate").invoke(cfg)).floatValue();
            if (maxR > 0f && desired > maxR) desired = maxR;
            if (minR > 0f && desired < minR) desired = minR;
        } catch (Throwable ignored) {
        }
        return desired;
    }

    private static long extractTimestampNs(Object cpv) {
        try {
            Object ts = cpv.getClass().getMethod("getTimestamp").invoke(cpv);
            if (ts instanceof Number) return ((Number) ts).longValue();
        } catch (Throwable ignored) {
        }
        return -1L;
    }

    /** 订阅后立即主动读一次静态初值，并记录状态/时间戳/异常，便于区分无更新与真实值。 */
    private void seedInitialFloatProperty(Object propMgr, int areaId, int propId, String label) {
        try {
            Method getProp = propMgr.getClass().getMethod("getProperty", Class.class, int.class, int.class);
            Object cpv = getProp.invoke(propMgr, Float.class, propId, areaId);
            if (cpv == null) {
                DiagLog.event("vehicle_speed_seed prop=" + label + " result=null");
                return;
            }
            int st = ((Number) cpv.getClass().getMethod("getStatus").invoke(cpv)).intValue();
            long ts = extractTimestampNs(cpv);
            Object val = cpv.getClass().getMethod("getValue").invoke(cpv);
            DiagLog.event("vehicle_speed_seed prop=" + label + " status=" + st + " val=" + val + " ts=" + ts);
            handlePropertyValue(cpv, false);
        } catch (Throwable error) {
            Throwable cause = error.getCause() != null ? error.getCause() : error;
            DiagLog.event("vehicle_speed_seed prop=" + label + " err=" + cause.getClass().getSimpleName());
        }
    }

    private static void invokeQuietly(Object target, String methodName) {
        try {
            target.getClass().getMethod(methodName).invoke(target);
        } catch (Throwable ignored) {
        }
    }
}
