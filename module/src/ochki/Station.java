package ochki;

import android.app.Application;
import android.os.SystemClock;
import android.util.Log;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** A trial: whether the glasses come into the home network when their own app asks them to. Once for each
 * «setprop log.tag.OchkiStation VERBOSE», and the link is let go of soon after. Nothing is asked for otherwise. */
final class Station {
    private static final String TAG = "OchkiStation";
    private static final String DEVICE = "com.meta.connectivity.internal.device.shared.WearableDevice";
    private static final String KIND = "STATION_AP";
    /** The app itself gives up after 35 s. */
    private static final long WAIT_MS = 45_000, HOLD_MS = 600_000;

    private static volatile boolean lost;

    static void install() {
        Thread t = new Thread(() -> {
            boolean asked = false;
            while (true) {
                SystemClock.sleep(3000);
                boolean now = Log.isLoggable(TAG, Log.VERBOSE);
                if (now && !asked) try { ask(); } catch (Throwable e) { Log.w(TAG, "not asked", e instanceof InvocationTargetException ? e.getCause() : e); }
                asked = now;
            }
        }, "ochki-station");
        t.setDaemon(true);
        t.start();
    }

    private static void ask() throws Exception {
        Application app = (Application) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
        ClassLoader loader = app.getClassLoader();
        Class<?> type = Class.forName(DEVICE, false, loader);
        Phrase.Walk walk = new Phrase.Walk(type::isInstance);
        walk.start(loader, app);
        Log.i(TAG, "devices: " + walk.found.size());
        // With several of them it is not known which one is worn.
        if (walk.found.size() != 1) return;
        Object device = walk.found.get(0);
        Method order = null;
        Object kind = null;
        for (Method m : type.getMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (p.length != 3 || !p[0].isEnum() || !p[1].isInterface() || p[2] != String.class || m.getReturnType() == void.class) continue;
            for (Object c : p[0].getEnumConstants()) if (((Enum<?>) c).name().equals(KIND)) { order = m; kind = c; }
        }
        if (order == null) { Log.i(TAG, "no such order"); return; }
        long began = SystemClock.elapsedRealtime();
        lost = false;
        CountDownLatch told = new CountDownLatch(1);
        Class<?> listener = order.getParameterTypes()[1];
        Object ear = Proxy.newProxyInstance(loader, new Class<?>[]{listener}, (self, method, args) -> {
            if (method.getDeclaringClass() == Object.class) switch (method.getName()) {
                case "equals": return self == args[0];
                case "hashCode": return System.identityHashCode(self);
                default: return TAG;
            }
            boolean failed = args.length > 0 && args[args.length - 1] instanceof Throwable;
            Log.i(TAG, (failed ? "refused or lost" : "connected") + " after " + (SystemClock.elapsedRealtime() - began) + " ms", failed ? (Throwable) args[args.length - 1] : null);
            if (failed) lost = true;
            told.countDown();
            return null;
        });
        order.setAccessible(true);
        Object lease = order.invoke(device, kind, ear, TAG);
        Log.i(TAG, "asked");
        try {
            if (!told.await(WAIT_MS, TimeUnit.MILLISECONDS)) Log.i(TAG, "no answer");
            // Held until the property is taken back, so that a photo can come over it.
            else while (Log.isLoggable(TAG, Log.VERBOSE) && !lost && SystemClock.elapsedRealtime() - began < HOLD_MS) SystemClock.sleep(500);
        } finally { release(order.getReturnType(), lease); }
    }

    private static void release(Class<?> type, Object lease) throws Exception {
        if (lease == null) return;
        for (Method m : type.getMethods()) if (m.getParameterCount() == 0 && m.getReturnType() == void.class && Modifier.isAbstract(m.getModifiers())) {
            m.setAccessible(true);
            m.invoke(lease);
            Log.i(TAG, "let go");
            return;
        }
        Log.w(TAG, "cannot let go");
    }
}
