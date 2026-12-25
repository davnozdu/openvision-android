package ochki;

import android.graphics.ImageFormat;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import android.util.Size;
import android.view.Surface;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Stands between the app and the system's camera service. The phone's camera runs as usual, but into a bin;
 * the surface that the app gave for its picture is drawn on by {@link Feed}. Any doubt: the call goes through unchanged. */
public final class Hook {
    static final String TAG = "OchkiCamera";
    private static final String SERVICE = "media.camera";
    private static final String FRONT = "1";
    static ParcelFileDescriptor root;

    static native void setTransform(Surface surface, int transform);

    @SuppressWarnings("unchecked")
    public static void install(int fd, boolean phrase) throws Exception {
        root = ParcelFileDescriptor.adoptFd(fd);
        // The process has no name yet at this moment, so it is told what it is.
        if (phrase) { Phrase.install(root); return; }
        Class<?> manager = Class.forName("android.os.ServiceManager");
        Field field = manager.getDeclaredField("sCache");
        field.setAccessible(true);
        // Android fills this list while the app starts and insists that it is empty before that, so nothing may be put in it.
        Cache cache = new Cache((IBinder) proxy(new CameraBinder(manager), IBinder.class));
        cache.putAll((Map<String, IBinder>) field.get(null));
        field.set(null, cache);
        Log.i(TAG, "ready");
    }

    /** The system's list of services, with ours in the place of the camera. */
    private static final class Cache extends HashMap<String, IBinder> {
        private final IBinder camera;
        Cache(IBinder camera) { this.camera = camera; }
        @Override public IBinder get(Object name) { return SERVICE.equals(name) && ASKING.get() == null ? camera : super.get(name); }
    }

    /** Set while we ask for the real service ourselves. */
    private static final ThreadLocal<Boolean> ASKING = new ThreadLocal<>();

    private static Object proxy(InvocationHandler handler, Class<?>... faces) {
        return Proxy.newProxyInstance(Hook.class.getClassLoader(), faces, handler);
    }

    private static Object call(Object target, Method method, Object[] args) throws Throwable {
        try { return method.invoke(target, args); } catch (InvocationTargetException e) { throw e.getCause(); }
    }

    /** The service itself is asked for only when the app first needs a camera. */
    private static final class CameraBinder implements InvocationHandler {
        private final Class<?> manager;
        private IBinder real;
        private Object service;

        CameraBinder(Class<?> manager) { this.manager = manager; }

        @Override public synchronized Object invoke(Object self, Method method, Object[] args) throws Throwable {
            if (real == null || !real.isBinderAlive()) {
                ASKING.set(true);
                try { real = (IBinder) manager.getMethod("getService", String.class).invoke(null, SERVICE); }
                finally { ASKING.remove(); }
                service = null;
                if (real == null) throw new IllegalStateException("no camera service");
            }
            if (!method.getName().equals("queryLocalInterface")) return call(real, method, args);
            if (service == null) {
                Object plain = Class.forName("android.hardware.ICameraService$Stub").getMethod("asInterface", IBinder.class).invoke(null, real);
                service = proxy(new Service(plain), Class.forName("android.hardware.ICameraService"));
            }
            return service;
        }
    }

    private static final class Service implements InvocationHandler {
        private final Object real;
        Service(Object real) { this.real = real; }

        @Override public Object invoke(Object self, Method method, Object[] args) throws Throwable {
            Object result = call(real, method, args);
            if (!method.getName().startsWith("connectDevice") || result == null) return result;
            try {
                String id = "";
                // The callback comes first, then the camera's number.
                for (Object a : args) if (a instanceof String) { id = (String) a; break; }
                Class<?> user = Class.forName("android.hardware.camera2.ICameraDeviceUser");
                Log.i(TAG, "camera " + id + " opened");
                if (id.equals(FRONT) || !user.isInstance(result)) return result;
                return proxy(new Device(result), user);
            } catch (Exception e) { Log.e(TAG, "left alone", e); return result; }
        }
    }

    private static final class Device implements InvocationHandler {
        private final Object real;
        private final Feed feed = new Feed();
        private final Map<Integer, Bin> bins = new HashMap<>();
        Device(Object real) { this.real = real; }

        @Override public Object invoke(Object self, Method method, Object[] args) throws Throwable {
            switch (method.getName()) {
                case "configureStreams": return configure(method, args);
                case "createStream": case "finalizeOutputConfigurations": case "updateOutputConfiguration": {
                    Bin bin = null;
                    Object[] changed = args;
                    int at = -1;
                    for (int i = 0; i < args.length; i++) if (args[i] instanceof OutputConfiguration) at = i;
                    try { if (at >= 0) bin = Bin.instead((OutputConfiguration) args[at], feed); }
                    catch (Exception e) { Log.e(TAG, "stream left alone", e); }
                    if (bin != null) { changed = args.clone(); changed[at] = bin.configuration; }
                    Object result;
                    try { result = call(real, method, changed); } catch (Throwable t) { if (bin != null) bin.close(); throw t; }
                    if (bin != null) {
                        int id = result instanceof Integer ? (Integer) result : (Integer) args[0];
                        keep(id, bin);
                    }
                    return result;
                }
                case "deleteStream": {
                    Bin bin; synchronized (bins) { bin = bins.remove((Integer) args[0]); }
                    if (bin != null) feed.remove(bin.original);
                    try { return call(real, method, args); } finally { if (bin != null) bin.close(); }
                }
                case "disconnect":
                    feed.close();
                    try { return call(real, method, args); }
                    finally { synchronized (bins) { for (Bin b : bins.values()) b.close(); bins.clear(); } }
                default: return call(real, method, args);
            }
        }

        private void keep(int id, Bin bin) {
            Bin old; synchronized (bins) { old = bins.put(id, bin); }
            if (old != null) { feed.remove(old.original); old.close(); }
            feed.add(bin.original, bin.size);
        }

        /** Android 17 sets up all the streams in one call. Its argument was made for this call only, so it may be changed. */
        private Object configure(Method method, Object[] args) throws Throwable {
            Object delta = args[0];
            List<Bin> made = new ArrayList<>();
            List<Bin> gone = new ArrayList<>();
            try {
                int[] deleted = (int[]) delta.getClass().getField("deletedStreamIds").get(delta);
                if (deleted != null) for (int id : deleted) {
                    Bin bin; synchronized (bins) { bin = bins.remove(id); }
                    if (bin != null) { feed.remove(bin.original); gone.add(bin); }
                }
                SessionConfiguration session = (SessionConfiguration) delta.getClass().getField("sessionConfigurationDelta").get(delta);
                List<OutputConfiguration> outputs = new ArrayList<>(session.getOutputConfigurations());
                for (int i = 0; i < outputs.size(); i++) {
                    Bin bin = Bin.instead(outputs.get(i), feed);
                    made.add(bin);
                    if (bin != null) outputs.set(i, bin.configuration);
                }
                Field field = SessionConfiguration.class.getDeclaredField("mOutputConfigurations");
                field.setAccessible(true);
                field.set(session, outputs);
            } catch (Exception e) {
                Log.e(TAG, "streams left alone", e);
                for (Bin b : made) if (b != null) b.close();
                made.clear();
            }
            Object result;
            try { result = call(real, method, args); }
            catch (Throwable t) { Log.e(TAG, "streams refused", t); for (Bin b : made) if (b != null) b.close(); throw t; }
            finally { for (Bin b : gone) b.close(); }
            int[] ids = (int[]) result.getClass().getField("outputStreamIds").get(result);
            for (int i = 0; i < made.size(); i++) if (made.get(i) != null) keep(ids[i], made.get(i));
            return result;
        }
    }

    /** Swallows what the phone's camera sees. */
    private static final class Bin {
        final Surface original;
        final Size size;
        final OutputConfiguration configuration;
        private final ImageReader reader;
        private final HandlerThread thread = new HandlerThread("ochki-bin");

        private Bin(Surface original, Size size, int group) {
            this.original = original;
            this.size = size;
            thread.start();
            reader = ImageReader.newInstance(size.getWidth(), size.getHeight(), ImageFormat.PRIVATE, 3);
            reader.setOnImageAvailableListener(r -> { Image i = r.acquireLatestImage(); if (i != null) i.close(); }, new Handler(thread.getLooper()));
            configuration = new OutputConfiguration(group, reader.getSurface());
        }

        /** null: this stream is not a live picture (a photo, an analysis), or the glasses are not to be used. */
        static Bin instead(OutputConfiguration asked, Feed feed) throws Exception {
            if (asked.getSurfaces().size() != 1) return null;
            Surface surface = asked.getSurface();
            Class<?> utils = Class.forName("android.hardware.camera2.utils.SurfaceUtils");
            int format = (Integer) utils.getMethod("getSurfaceFormat", Surface.class).invoke(null, surface);
            Size size = (Size) utils.getMethod("getSurfaceSize", Surface.class).invoke(null, surface);
            Log.i(TAG, "stream " + size + " format 0x" + Integer.toHexString(format));
            if (format != ImageFormat.PRIVATE && format != 1 /* RGBA_8888 */) return null;
            return feed.ready() ? new Bin(surface, size, asked.getSurfaceGroupId()) : null;
        }

        void close() { reader.close(); thread.quitSafely(); }
    }
}
