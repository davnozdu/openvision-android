package ochki;

import android.app.Application;
import android.net.wifi.WifiManager;
import android.net.wifi.p2p.WifiP2pConfig;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Bundle;
import android.os.Message;
import android.os.Messenger;
import android.os.SystemClock;
import android.util.Log;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

/** Wi-Fi Direct with the glasses on 2.4 GHz where 5 GHz cannot be had. The app of the glasses raises its network on the channel the phone
 * already uses; on the channels that belong to radars, and at 6 GHz, no network comes up, and it tries for two minutes in vain. The request
 * is put right on its way to Android, which is the same in every version of the app. On all other channels it goes as it is. */
final class Band {
    private static final String TAG = "OchkiBand";
    private static final int CHANNEL = 2437;

    private Band() { }

    static void install() {
        Thread t = new Thread(() -> {
            try {
                Application app = null;
                for (int i = 0; i < 300 && app == null; i++) {
                    app = (Application) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
                    if (app == null) SystemClock.sleep(100);
                }
                if (app != null) stand(app);
            } catch (Throwable e) { Log.w(TAG, "left alone", e); }
        }, "ochki-band");
        t.setDaemon(true);
        t.start();
    }

    /** Between the app's Wi-Fi Direct and the service: every channel to it is opened through «getMessenger». */
    private static void stand(Application app) throws Exception {
        WifiP2pManager direct = (WifiP2pManager) app.getSystemService("wifip2p");
        WifiManager wifi = (WifiManager) app.getSystemService("wifi");
        if (direct == null || wifi == null) return;
        Field service = WifiP2pManager.class.getDeclaredField("mService");
        service.setAccessible(true);
        Object before = service.get(direct);
        service.set(direct, between(service.getType(), before, (self, method, args) -> {
            Object result = method.invoke(before, args);
            if (result instanceof Messenger && "getMessenger".equals(method.getName())) try { listen((Messenger) result, wifi); } catch (Throwable e) { Log.w(TAG, "left alone", e); }
            return result;
        }));
        Log.i(TAG, "in place");
    }

    private static void listen(Messenger messenger, WifiManager wifi) throws Exception {
        Field target = Messenger.class.getDeclaredField("mTarget");
        target.setAccessible(true);
        Object before = target.get(messenger);
        target.set(messenger, between(target.getType(), before, (self, method, args) -> {
            if ("send".equals(method.getName()) && args != null && args[0] instanceof Message) try { correct(((Message) args[0]).peekData(), wifi); } catch (Throwable e) { Log.w(TAG, "sent as it was", e); }
            return method.invoke(before, args);
        }));
    }

    /** Only a request that names a channel, and only one that cannot be had. */
    private static void correct(Bundle data, WifiManager wifi) throws Exception {
        if (data == null) return;
        for (String key : data.keySet()) {
            Object value = data.get(key);
            // Since Android 14 it lies in a bundle within the bundle.
            if (value instanceof Bundle) correct((Bundle) value, wifi);
            if (!(value instanceof WifiP2pConfig)) continue;
            Field band = WifiP2pConfig.class.getDeclaredField("groupOwnerBand");
            band.setAccessible(true);
            int asked = band.getInt(value), home = wifi.getConnectionInfo().getFrequency();
            // «log.tag.OchkiBand» VERBOSE: always, for trying.
            boolean change = asked > 4900 && (forbidden(asked) || forbidden(home) || Log.isLoggable(TAG, Log.VERBOSE));
            if (change) band.setInt(value, CHANNEL);
            Station.look();
            Log.i(TAG, "asked " + asked + ", the phone is on " + home + (change ? ": " + CHANNEL : ": as it is"));
        }
    }

    /** MHz; -1 without a network. */
    static boolean forbidden(int frequency) { return frequency >= 5250 && frequency <= 5730 || frequency >= 5925; }

    private static Object between(Class<?> face, Object before, InvocationHandler handler) {
        return Proxy.newProxyInstance(face.getClassLoader(), new Class<?>[]{face}, (self, method, args) -> {
            try {
                return method.getDeclaringClass() == Object.class ? method.invoke(before, args) : handler.invoke(self, method, args);
            } catch (InvocationTargetException e) { throw e.getCause(); }
        });
    }
}
