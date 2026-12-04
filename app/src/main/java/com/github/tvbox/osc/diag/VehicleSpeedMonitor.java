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
 * Strictly distinguishes permission denied / unsupported / stale from a valid {@code 0.0} speed.</p>
 */
public final class VehicleSpeedMonitor {

    public static final String TAG = "VehicleSpeed";
    public static final String PERM_CAR_SPEED = "android.car.permission.CAR_SPEED";
    public static final String PERM_CAR_POWERTRAIN = "android.car.permission.CAR_POWERTRAIN";

    public static final int PROP_PERF_VEHICLE_SPEED = 291504647;
    public static final int PROP_PERF_VEHICLE_SPEED_DISPLAY = 291504648;
    public static final int PROP_CURRENT_GEAR = 289408001;
    private static final int STATUS_AVAILABLE = 0;
    private static final float SAMPLE_RATE_HZ = 5.0f;
    private static final long STALE_TIMEOUT_MS = 15_000L;
    private static final long LOG_INTERVAL_MS = 10_000L;

    public enum State {
        INIT,
        NO_PERMISSION,
        SERVICE_UNAVAILABLE,
        UNSUPPORTED,
        SUBSCRIBED,
        ACTIVE,
        STALE,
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
    private volatile long lastLogMs;
    private volatile float lastLoggedSpeed = Float.NaN;

    private Object carObj;
    private Object propertyManager;
    private Object callbackProxy;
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
        if (started && (state == State.SUBSCRIBED || state == State.ACTIVE || state == State.STALE)) {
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
            if (rawCfg != null) {
                anyRegistered |= Boolean.TRUE.equals(registerCb.invoke(propMgr, proxy, PROP_PERF_VEHICLE_SPEED, SAMPLE_RATE_HZ));
                DiagLog.event("vehicle_speed_cfg prop=raw cfg=" + rawCfg);
                seedInitialFloatProperty(propMgr, rawCfg, PROP_PERF_VEHICLE_SPEED);
            }
            if (dispCfg != null) {
                anyRegistered |= Boolean.TRUE.equals(registerCb.invoke(propMgr, proxy, PROP_PERF_VEHICLE_SPEED_DISPLAY, SAMPLE_RATE_HZ));
                DiagLog.event("vehicle_speed_cfg prop=display cfg=" + dispCfg);
                seedInitialFloatProperty(propMgr, dispCfg, PROP_PERF_VEHICLE_SPEED_DISPLAY);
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
            this.started = true;
            this.state = State.SUBSCRIBED;
            this.lastDetail = "subscribed 5Hz";
            DiagLog.event("vehicle_speed_subscribed raw=" + (rawCfg != null) + " display=" + (dispCfg != null));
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

    private void stopInternal(State nextState, String detail) {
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
        started = false;
        rawSpeed = Float.NaN;
        displaySpeed = Float.NaN;
        currentGear = Integer.MIN_VALUE;
        rawUpdates = 0;
        dispUpdates = 0;
        state = nextState;
        lastDetail = detail == null ? "" : detail;
    }

    private final class CallbackHandler implements InvocationHandler {
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            String name = method.getName();
            if ("onChangeEvent".equals(name) && args != null && args.length == 1 && args[0] != null) {
                handlePropertyValue(args[0]);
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

    private void handlePropertyValue(Object cpv) {
        try {
            int propStatus = ((Number) cpv.getClass().getMethod("getStatus").invoke(cpv)).intValue();
            if (propStatus != STATUS_AVAILABLE) return;
            int propId = ((Number) cpv.getClass().getMethod("getPropertyId").invoke(cpv)).intValue();
            Object val = cpv.getClass().getMethod("getValue").invoke(cpv);
            long now = System.currentTimeMillis();
            if (propId == PROP_PERF_VEHICLE_SPEED && val instanceof Number) {
                rawSpeed = ((Number) val).floatValue();
                rawUpdates++;
                lastSampleMs = now;
                state = State.ACTIVE;
                maybeLogSample(now);
            } else if (propId == PROP_PERF_VEHICLE_SPEED_DISPLAY && val instanceof Number) {
                displaySpeed = ((Number) val).floatValue();
                dispUpdates++;
                lastSampleMs = now;
                state = State.ACTIVE;
                maybeLogSample(now);
            } else if (propId == PROP_CURRENT_GEAR && val instanceof Number) {
                currentGear = ((Number) val).intValue();
            }
        } catch (Throwable error) {
            Log.w(TAG, "parse CarPropertyValue failed: " + error.getClass().getSimpleName());
        }
    }

    private void maybeLogSample(long now) {
        float primary = !Float.isNaN(rawSpeed) ? rawSpeed : displaySpeed;
        if (Float.isNaN(primary)) return;
        boolean deltaBig = Float.isNaN(lastLoggedSpeed) || Math.abs(primary - lastLoggedSpeed) >= 3.0f;
        if (deltaBig || now - lastLogMs >= LOG_INTERVAL_MS) {
            lastLogMs = now;
            lastLoggedSpeed = primary;
            DiagLog.event(String.format(Locale.US,
                    "vehicle_speed raw=%s disp=%s gear=%s",
                    Float.isNaN(rawSpeed) ? "-" : String.format(Locale.US, "%.2f", rawSpeed),
                    Float.isNaN(displaySpeed) ? "-" : String.format(Locale.US, "%.2f", displaySpeed),
                    currentGear == Integer.MIN_VALUE ? "-" : String.valueOf(currentGear)));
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
            case STALE:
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

    /** 订阅后立即主动读一次静态初值，避免停车未触发变化回调时一直显示「等待数据」。 */
    private void seedInitialFloatProperty(Object propMgr, Object cfg, int propId) {
        try {
            int areaId = 0;
            try {
                int[] areas = (int[]) cfg.getClass().getMethod("getAreaIds").invoke(cfg);
                if (areas != null && areas.length > 0) areaId = areas[0];
            } catch (Throwable ignored) {
            }
            Method getProp = propMgr.getClass().getMethod("getProperty", Class.class, int.class, int.class);
            Object cpv = getProp.invoke(propMgr, Float.class, propId, areaId);
            if (cpv != null) handlePropertyValue(cpv);
        } catch (Throwable ignored) {
        }
    }

    private static void invokeQuietly(Object target, String methodName) {
        try {
            target.getClass().getMethod(methodName).invoke(target);
        } catch (Throwable ignored) {
        }
    }
}
