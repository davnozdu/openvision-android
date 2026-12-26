package ochki;

import android.app.Application;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.ref.Reference;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/** «Hey Meta» without Meta. Its app has an empty place for somebody who decides whether a talk that the glasses ask for may begin;
 * a talk that may not begin never reaches the server. We sit in that place. Nothing of the app is changed on the disk.
 * Any doubt: the talk begins as usual. */
final class Phrase {
    private static final String TAG = "OchkiPhrase";
    private static final String CHANNEL = "com.facebook.wearable.companion.deviceassistant.featureclient.DeviceAssistantMessageChannel";
    private static final String PAIRING = "com.facebook.wearable.companion.deviceassistant.service.AssistantDevicePairingScopeService";
    private static final String MANAGER = "com.facebook.assistant.stella.platform.AssistantManager$Companion";
    /** So many things are told to the one who decides; the last is how to let the talk begin. */
    private static final int TOLD = 10;
    private final ParcelFileDescriptor root;

    private Phrase(ParcelFileDescriptor root) { this.root = root; }

    static void install(ParcelFileDescriptor root) {
        Phrase phrase = new Phrase(root);
        Captures.install(() -> phrase.allowed('i'));
        Band.install();
        Station.install();
        Thread t = new Thread(phrase::watch, "ochki-phrase");
        t.setDaemon(true);
        t.start();
    }

    /** The place outlives the connections to the glasses, but not a new pairing. */
    private void watch() {
        List<WeakReference<Object>> seats = new ArrayList<>();
        long pause = 15_000;
        int failed = 0;
        while (true) {
            try {
                Thread.sleep(seats.isEmpty() ? pause : 300_000);
                // The search is not free: rarer and rarer while there is nothing to find.
                pause = Math.min(pause * 2, 300_000);
                boolean kept = !seats.isEmpty();
                for (WeakReference<Object> s : seats) kept &= s.get() != null;
                if (kept) continue;
                if (!seats.isEmpty()) pause = 15_000;
                seats.clear();
                Application app = (Application) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
                if (app != null) sit(app.getClassLoader(), seats);
            } catch (InterruptedException e) { return;
            } catch (Throwable t) { Log.w(TAG, "not found", t); if (++failed == 5) return; }
        }
    }

    private void sit(ClassLoader loader, List<WeakReference<Object>> seats) throws Exception {
        Class<?> channel = Class.forName(CHANNEL, false, loader), pairing = Class.forName(PAIRING, false, loader);
        // The names of the fields change with every version, their kinds do not.
        Field place = null;
        for (Field f : channel.getDeclaredFields()) if (decides(f.getType()) != null) {
            if (place != null) throw new NoSuchFieldException("two places");
            place = f;
        }
        if (place == null) throw new NoSuchFieldException("no place");
        place.setAccessible(true);
        Class<?> face = place.getType();
        long began = SystemClock.elapsedRealtime();
        Walk walk = new Walk(o -> channel.isInstance(o) || pairing.isInstance(o));
        walk.start(loader, null);
        Log.i(TAG, "looked at " + walk.seen.size() + " in " + (SystemClock.elapsedRealtime() - began) + " ms, found " + walk.found.size());
        for (Object o : walk.found) {
            if (channel.isInstance(o)) {
                Object now = place.get(o);
                if (!ours(now)) { place.set(o, judge(face, now)); Log.i(TAG, "sat down"); }
                continue;
            }
            // For the connections to come.
            for (Field f : pairing.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                f.setAccessible(true);
                Object holder = f.get(o);
                if (holder == null) continue;
                for (Field r : holder.getClass().getDeclaredFields()) {
                    if (r.getType() != AtomicReference.class || !r.getGenericType().getTypeName().contains(face.getName() + "<")) continue;
                    r.setAccessible(true);
                    @SuppressWarnings("unchecked") AtomicReference<Object> ref = (AtomicReference<Object>) r.get(holder);
                    Object now = ref.get();
                    if (ours(now) || ref.compareAndSet(now, judge(face, now))) { seats.add(new WeakReference<>(holder)); Log.i(TAG, "sat down for later"); }
                }
            }
        }
    }

    /** From one thing in the memory to the next: Android 17 no longer lists the things of a kind. It only reads. */
    static final class Walk {
        private static final int ENOUGH = 400_000;
        final Map<Object, Boolean> seen = new IdentityHashMap<>();
        final List<Object> found = new ArrayList<>();
        private final ArrayDeque<Object> queue = new ArrayDeque<>();
        private final Map<Class<?>, Field[]> fields = new HashMap<>();
        private final Predicate<Object> wanted;

        Walk(Predicate<Object> wanted) { this.wanted = wanted; }

        /** From the things that the app keeps for good, and [first]. */
        void start(ClassLoader loader, Object first) throws ClassNotFoundException {
            add(first);
            for (Method m : Class.forName(MANAGER, false, loader).getDeclaredMethods())
                if (Modifier.isStatic(m.getModifiers()) && m.getParameterCount() == 0 && !m.getReturnType().isPrimitive()) roots(m.getReturnType());
            go();
        }

        void roots(Class<?> type) {
            for (Field f : type.getDeclaredFields()) if (Modifier.isStatic(f.getModifiers()) && !f.getType().isPrimitive())
                try { f.setAccessible(true); add(f.get(null)); } catch (ReflectiveOperationException | RuntimeException ignored) { }
        }

        private void add(Object o) {
            if (o == null || o instanceof String || o instanceof Number || o instanceof Class || o instanceof ClassLoader || o instanceof Enum || o instanceof View) return;
            if (seen.size() < ENOUGH && seen.put(o, true) == null) queue.add(o);
        }

        void go() {
            for (Object o; (o = queue.poll()) != null; ) {
                if (wanted.test(o)) found.add(o);
                // Some of the system's own references refuse to say what they hold.
                if (o instanceof Reference) { try { add(((Reference<?>) o).get()); } catch (RuntimeException ignored) { } continue; }
                if (o instanceof Object[]) { for (Object e : (Object[]) o) add(e); continue; }
                for (Field f : of(o.getClass())) try { add(f.get(o)); } catch (IllegalAccessException | RuntimeException ignored) { }
            }
        }

        private Field[] of(Class<?> type) {
            Field[] known = fields.get(type);
            if (known != null) return known;
            List<Field> all = new ArrayList<>();
            for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) try {
                for (Field f : c.getDeclaredFields()) if (!Modifier.isStatic(f.getModifiers()) && !f.getType().isPrimitive()) { f.setAccessible(true); all.add(f); }
            } catch (LinkageError | RuntimeException ignored) { }
            fields.put(type, known = all.toArray(new Field[0]));
            return known;
        }
    }

    private static Method decides(Class<?> type) {
        if (!type.isInterface()) return null;
        Method one = null;
        for (Method m : type.getMethods()) if (Modifier.isAbstract(m.getModifiers())) { if (one != null) return null; one = m; }
        return one != null && one.getParameterCount() == TOLD ? one : null;
    }

    private static boolean ours(Object o) { return o != null && Proxy.isProxyClass(o.getClass()) && Proxy.getInvocationHandler(o) instanceof Judge; }

    private Object judge(Class<?> face, Object before) { return Proxy.newProxyInstance(face.getClassLoader(), new Class<?>[]{face}, new Judge(before)); }

    private final class Judge implements java.lang.reflect.InvocationHandler {
        private final Object before;
        Judge(Object before) { this.before = before; }

        @Override public Object invoke(Object self, Method method, Object[] args) throws Throwable {
            if (method.getDeclaringClass() == Object.class) switch (method.getName()) {
                case "equals": return self == args[0];
                case "hashCode": return System.identityHashCode(self);
                default: return TAG;
            }
            if (method.getParameterCount() != TOLD) return null;
            if (allowed('p')) { Log.i(TAG, "kept from Meta"); return null; }
            if (before != null) return method.invoke(before, args);
            Object go = args[TOLD - 1];
            for (Class<?> c : go.getClass().getInterfaces()) for (Method m : c.getMethods())
                if (m.getParameterCount() == 0 && Modifier.isAbstract(m.getModifiers())) { m.setAccessible(true); m.invoke(go); return null; }
            // Kotlin's own lambdas have the interface further up.
            Method m = go.getClass().getMethod("invoke");
            m.setAccessible(true);
            m.invoke(go);
            return null;
        }
    }

    /** 'p': whether «Рая» gives the phrase to somebody else; 'i': whether captures are fetched at once. Asked each time, so that a change in the settings acts at once. */
    private synchronized boolean allowed(char what) {
        try {
            new FileOutputStream(root.getFileDescriptor()).write(what);
            return new FileInputStream(root.getFileDescriptor()).read() == 'y';
        } catch (IOException e) { Log.w(TAG, "no answer", e); return false; }
    }
}
