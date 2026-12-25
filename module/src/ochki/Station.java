package ochki;

import android.app.Application;
import android.os.SystemClock;
import android.util.Log;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** The glasses come into the home network instead of raising one of their own, when an app such as «Рая» asks for Wi-Fi.
 * The app of the glasses can do that, but for other apps it always asks for Wi-Fi Direct. We stand between its part that
 * serves them and the connection. The link is kept for a while: the first join takes up to 10 s, the next photo waits for nothing.
 * Refused, or another network: the request goes on as it was, for Wi-Fi Direct.
 * A trial, on while «log.tag.OchkiStation» is VERBOSE. */
final class Station {
    private static final String TAG = "OchkiStation";
    private static final String DEVICE = "com.meta.connectivity.internal.device.shared.WearableDevice";
    private static final String CLIENT = "com.facebook.wearable.companion.connectivity.core.featureclient.FeatureClient";
    private static final String SERVES = "ACDC: ACDCLeaseFeatureClient";
    private static final String HOME = "STATION_AP", USUAL = "WIFI_DIRECT";
    private static final long KEEP_MS = 60_000;

    private final Class<?> device;
    private WeakReference<Object> client = new WeakReference<>(null);
    private Field place;

    private Station(ClassLoader loader) throws ClassNotFoundException { device = Class.forName(DEVICE, false, loader); }

    static void install() {
        Thread t = new Thread(() -> {
            Station station = null;
            long next = 0, pause = 5_000;
            while (true) {
                SystemClock.sleep(1000);
                boolean on = Log.isLoggable(TAG, Log.VERBOSE);
                if (station == null && !on) continue;
                try {
                    Application app = (Application) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
                    if (app == null) continue;
                    if (station == null) station = new Station(app.getClassLoader());
                    if (station.client.get() == null && on && SystemClock.elapsedRealtime() >= next) {
                        station.find(app);
                        next = SystemClock.elapsedRealtime() + pause;
                        pause = Math.min(pause * 2, 300_000);
                    }
                    station.sit(on);
                    station.rest(on);
                } catch (Throwable e) { Log.w(TAG, "left alone", e); SystemClock.sleep(30_000); }
            }
        }, "ochki-station");
        t.setDaemon(true);
        t.start();
    }

    private void find(Application app) throws Exception {
        Class<?> type = Class.forName(CLIENT, false, app.getClassLoader());
        List<Field> names = new ArrayList<>();
        for (Field f : type.getDeclaredFields()) if (f.getType() == String.class && !Modifier.isStatic(f.getModifiers())) { f.setAccessible(true); names.add(f); }
        Phrase.Walk walk = new Phrase.Walk(o -> {
            if (type.isInstance(o)) for (Field f : names) try { if (SERVES.equals(f.get(o))) return true; } catch (IllegalAccessException ignored) { }
            return false;
        });
        walk.start(app.getClassLoader(), app);
        Log.i(TAG, "clients: " + walk.found.size());
        if (walk.found.size() == 1) client = new WeakReference<>(walk.found.get(0));
        for (Field f : type.getDeclaredFields()) if (f.getType() == Object.class && !Modifier.isStatic(f.getModifiers())) { f.setAccessible(true); if (client.get() != null && (device.isInstance(f.get(client.get())) || ours(f.get(client.get())) != null)) place = f; }
        if (place == null) client = new WeakReference<>(null);
    }

    /** The place is filled anew with every connection to the glasses. */
    private void sit(boolean on) throws IllegalAccessException {
        Object at = client.get();
        if (at == null) return;
        Object now = place.get(at);
        Between between = ours(now);
        if (on && device.isInstance(now)) {
            Set<Class<?>> faces = new LinkedHashSet<>();
            for (Class<?> c = now.getClass(); c != null; c = c.getSuperclass()) for (Class<?> f : c.getInterfaces()) faces.add(f);
            place.set(at, Proxy.newProxyInstance(device.getClassLoader(), faces.toArray(new Class<?>[0]), new Between(now)));
            Log.i(TAG, "sat down");
        } else if (!on && between != null) { place.set(at, between.real); Log.i(TAG, "stood up"); }
    }

    private static Between ours(Object o) {
        return o != null && Proxy.isProxyClass(o.getClass()) && Proxy.getInvocationHandler(o) instanceof Between ? (Between) Proxy.getInvocationHandler(o) : null;
    }

    private static Object call(Object target, Method method, Object... args) throws Throwable {
        method.setAccessible(true);
        try { return method.invoke(target, args); } catch (InvocationTargetException e) { throw e.getCause(); }
    }

    private static Object plain(Object self, Method method, Object[] args) {
        switch (method.getName()) {
            case "equals": return self == args[0];
            case "hashCode": return System.identityHashCode(self);
            default: return TAG;
        }
    }

    private static void dispose(Object lease) {
        if (lease != null) for (Class<?> f : lease.getClass().getInterfaces()) for (Method m : f.getMethods())
            if (m.getParameterCount() == 0 && m.getReturnType() == void.class) { try { call(lease, m); } catch (Throwable e) { Log.w(TAG, "not let go", e); } return; }
    }

    // The one link that all the requests share; everything below is under LOCK.
    private static final Object LOCK = new Object();
    private static Object held;
    private static Object[] up;
    private static long since, asked;
    private static boolean joining;
    private static final List<Request> waiting = new ArrayList<>(), using = new ArrayList<>();

    private void rest(boolean on) {
        Object old = null;
        synchronized (LOCK) {
            if (held != null && !joining && using.isEmpty() && (!on || SystemClock.elapsedRealtime() - since > KEEP_MS)) { old = held; held = null; up = null; }
        }
        if (old != null) { dispose(old); Log.i(TAG, "let go"); }
    }

    /** Stands in the place of the connection; everything but a request for Wi-Fi Direct goes through unchanged. */
    private static final class Between implements java.lang.reflect.InvocationHandler {
        final Object real;
        Between(Object real) { this.real = real; }

        @Override public Object invoke(Object self, Method method, Object[] args) throws Throwable {
            if (method.getDeclaringClass() == Object.class) return method.getName().equals("equals") ? self == args[0] || real == args[0] : call(real, method, args);
            int kind = -1, listener = -1, id = -1;
            boolean theirs = false;
            Class<?>[] types = method.getParameterTypes();
            if (types.length == 6) for (int i = 0; i < types.length; i++) {
                if (args[i] instanceof Enum && ((Enum<?>) args[i]).name().equals(USUAL)) kind = i;
                else if (types[i].isInterface() && types[i] != CharSequence.class) listener = i;
                else if (types[i] == java.util.UUID.class) id = i;
                else if (SERVES.equals(args[i])) theirs = true;
            }
            if (!theirs || kind < 0 || listener < 0 || id < 0 || !Log.isLoggable(TAG, Log.VERBOSE)) return call(real, method, args);
            return new Request(real, method, args, kind, listener, id).begin();
        }
    }

    private static final class Request {
        final Object real; final Method method; final Object[] args; final int kind, listener, id;
        Object direct;
        boolean closed;

        Request(Object real, Method method, Object[] args, int kind, int listener, int id) { this.real = real; this.method = method; this.args = args; this.kind = kind; this.listener = listener; this.id = id; }

        Object begin() throws Throwable {
            boolean join = false, ready = false;
            synchronized (LOCK) {
                if (up != null) { using.add(this); ready = true; }
                else { waiting.add(this); if (!joining) { joining = join = true; asked = SystemClock.elapsedRealtime(); } }
            }
            Object ticket = Proxy.newProxyInstance(real.getClass().getClassLoader(), new Class<?>[]{method.getReturnType()}, (self, m, a) -> {
                if (m.getDeclaringClass() == Object.class) return plain(self, m, a);
                if (m.getReturnType() == void.class) { close(); return null; }
                return m.getReturnType() == boolean.class ? (Object) closed : null;
            });
            if (ready) { Log.i(TAG, "already there"); tell(); }
            if (join) try {
                Object[] mine = args.clone();
                for (Object c : args[kind].getClass().getEnumConstants()) if (((Enum<?>) c).name().equals(HOME)) mine[kind] = c;
                mine[listener] = Proxy.newProxyInstance(real.getClass().getClassLoader(), new Class<?>[]{method.getParameterTypes()[listener]}, (self, m, a) -> {
                    if (m.getDeclaringClass() == Object.class) return plain(self, m, a);
                    if (a[a.length - 1] instanceof Throwable) over(m, a); else came(m, a);
                    return null;
                });
                mine[id] = java.util.UUID.randomUUID();
                for (int i = 0; i < mine.length; i++) if (SERVES.equals(mine[i])) mine[i] = TAG;
                Object lease = call(real, method, mine);
                synchronized (LOCK) { if (joining || up != null) { held = lease; lease = null; } }
                dispose(lease);
            } catch (Throwable t) { over(null, new Object[]{"", t}); }
            return ticket;
        }

        void tell() {
            Method m; Object[] a;
            synchronized (LOCK) { if (closed || up == null) return; m = (Method) up[0]; a = (Object[]) up[1]; }
            try { call(args[listener], m, a); } catch (Throwable t) { Log.w(TAG, "not told", t); }
        }

        void usual() {
            synchronized (LOCK) { if (closed) return; }
            try {
                Object lease = call(real, method, args);
                synchronized (LOCK) { if (!closed) { direct = lease; lease = null; } }
                dispose(lease);
            } catch (Throwable t) { Log.w(TAG, "not asked for", t); }
        }

        void close() {
            Object lease;
            synchronized (LOCK) {
                if (closed) return;
                closed = true;
                if (using.remove(this)) since = SystemClock.elapsedRealtime();
                waiting.remove(this);
                lease = direct; direct = null;
            }
            dispose(lease);
        }
    }

    private static void came(Method method, Object[] args) {
        List<Request> all;
        // For this kind of link the app does not always tell the address, but it writes it into its own log.
        if (!address(args[args.length - 1])) { String found = logged(); if (found != null) { args = args.clone(); args[args.length - 1] = found; } }
        synchronized (LOCK) {
            joining = false;
            up = new Object[]{method, args};
            since = SystemClock.elapsedRealtime();
            all = new ArrayList<>(waiting); using.addAll(all); waiting.clear();
            Log.i(TAG, "in the home network after " + (since - asked) + " ms, address " + (address(args[args.length - 1]) ? "known" : "unknown"));
        }
        for (Request r : all) r.tell();
    }

    private static boolean address(Object o) { return o instanceof String && ((String) o).matches("\\d+(\\.\\d+){3}"); }

    private static String logged() {
        String found = null;
        try {
            Process log = new ProcessBuilder("logcat", "-d", "-v", "raw", "-t", "3000", "-e", "WifiSocketInfo").redirectErrorStream(true).start();
            try (java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(log.getInputStream()))) {
                java.util.regex.Pattern p = java.util.regex.Pattern.compile("WifiSocketInfo\\(address=[^/]*/(\\d+(?:\\.\\d+){3})");
                for (String line; (line = in.readLine()) != null; ) { java.util.regex.Matcher m = p.matcher(line); if (m.find()) found = m.group(1); }
            }
        } catch (java.io.IOException e) { Log.w(TAG, "log", e); }
        return found;
    }

    /** Refused: Wi-Fi Direct instead. Lost: whoever used it is told as usual. */
    private static void over(Method method, Object[] args) {
        List<Request> refused, lost;
        synchronized (LOCK) {
            refused = new ArrayList<>(waiting); lost = new ArrayList<>(using);
            waiting.clear(); using.clear();
            joining = false; up = null; held = null;
        }
        Log.i(TAG, lost.isEmpty() ? "not joined, " + refused.size() + " go on as usual" : "lost", (Throwable) args[args.length - 1]);
        for (Request r : refused) r.usual();
        if (method != null) for (Request r : lost) if (!r.closed) try { call(r.args[r.listener], method, args); } catch (Throwable t) { Log.w(TAG, "not told", t); }
    }
}
