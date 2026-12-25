package ochki;

import android.app.Application;
import android.os.SystemClock;
import android.util.Log;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** What the button of the glasses takes stays in the glasses until their own app fetches it, which may be never. Here the same
 * order that its «Import» button gives is given soon after each capture. Fetching, Wi-Fi and saving are its own work. */
final class Captures {
    private static final String TAG = "OchkiCaptures";
    private static final String SOURCE = "com.facebook.wearable.companion.mediaexchange.sessiontracker.source.ImportSource";
    private static final String GLASSES = "SupernovaDeviceMediaSource:";
    /** One more picture may follow; Wi-Fi is raised once for all of them. */
    private static final long QUIET_MS = 5000;
    /** The app does not always tell that a hindrance is over; its import checks for itself anyway. */
    private static final long BUSY_MS = 60_000;
    private final BooleanSupplier wanted;
    private final LinkedBlockingQueue<String> lines = new LinkedBlockingQueue<>(1000);
    private final List<WeakReference<Object>> importers = new ArrayList<>();

    private Captures(BooleanSupplier wanted) { this.wanted = wanted; }

    static void install(BooleanSupplier wanted) {
        Captures c = new Captures(wanted);
        for (Runnable r : new Runnable[]{c::read, c::work}) {
            Thread t = new Thread(r, "ochki-captures");
            t.setDaemon(true);
            t.start();
        }
    }

    /** The app tells its own log about every capture; of the log an app sees only its own lines. */
    private void read() {
        while (true) {
            Process log = null;
            try {
                log = new ProcessBuilder("logcat", "-v", "raw", "-T", "1", "-s", "Supernova_IMPORT:I", "SUPERNOVA_IMPORT:I").redirectErrorStream(true).start();
                BufferedReader in = new BufferedReader(new InputStreamReader(log.getInputStream()));
                for (String line; (line = in.readLine()) != null; )
                    if (line.startsWith("MediaCaptureType:") || line.contains("In Progress Condition ")) lines.offer(line);
            } catch (IOException e) { Log.w(TAG, "log", e);
            } finally { if (log != null) log.destroy(); }
            SystemClock.sleep(60_000);
        }
    }

    private void work() {
        boolean fresh = false, capturing = false, streaming = false;
        while (true) try {
            String line = fresh ? lines.poll(capturing || streaming ? BUSY_MS : QUIET_MS, TimeUnit.MILLISECONDS) : lines.take();
            if (line == null) { fresh = capturing = streaming = false; if (wanted.getAsBoolean()) fetch(); }
            else if (line.startsWith("MediaCaptureType:")) {
                // What was said about streaming before, at the start of the app for one, may be long out of date.
                if (!fresh) streaming = false;
                fresh = true;
                Log.i(TAG, "taken: " + line);
            }
            else if (line.startsWith("Capture In Progress Condition Failed")) capturing = true;
            else if (line.startsWith("Capture In Progress Condition Passed")) capturing = false;
            // While the camera is sent to the phone live, the link is busy: the pictures come right after.
            else if (line.startsWith("Streaming In Progress Condition Failed")) streaming = true;
            else if (line.startsWith("Streaming In Progress Condition Passed")) streaming = false;
        } catch (InterruptedException e) { return;
        } catch (Throwable t) { Log.w(TAG, "not fetched", t); }
    }

    private void fetch() throws Exception {
        Application app = (Application) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
        if (app == null) return;
        ClassLoader loader = app.getClassLoader();
        Class<?> source = Class.forName(SOURCE, false, loader);
        importers.removeIf(r -> r.get() == null);
        if (importers.isEmpty()) {
            long began = SystemClock.elapsedRealtime();
            Phrase.Walk walk = new Phrase.Walk(o -> orders(o.getClass(), source) != null && ofGlasses(o));
            walk.start(loader, app);
            Log.i(TAG, "looked at " + walk.seen.size() + " in " + (SystemClock.elapsedRealtime() - began) + " ms, found " + walk.found.size());
            for (Object o : walk.found) importers.add(new WeakReference<>(o));
        }
        Object button = Class.forName(SOURCE + "$ImportCards", true, loader).getConstructor().newInstance();
        for (WeakReference<Object> r : importers) {
            Object importer = r.get();
            if (importer == null) continue;
            Method order = orders(importer.getClass(), source);
            order.setAccessible(true);
            order.invoke(importer, button);
            Log.i(TAG, "asked to import");
        }
    }

    /** The names change with every version; the only order with a source alone is «import everything new». */
    private static Method orders(Class<?> type, Class<?> source) {
        for (Class<?> face : type.getInterfaces()) for (Method m : face.getMethods())
            if (m.getReturnType() == void.class && m.getParameterCount() == 1 && m.getParameterTypes()[0] == source && Modifier.isAbstract(m.getModifiers())) return m;
        return null;
    }

    private static boolean ofGlasses(Object o) {
        for (Field f : o.getClass().getDeclaredFields()) if (f.getType() == String.class && !Modifier.isStatic(f.getModifiers())) try {
            f.setAccessible(true);
            String s = (String) f.get(o);
            if (s != null && s.startsWith(GLASSES)) return true;
        } catch (IllegalAccessException ignored) { }
        return false;
    }
}
