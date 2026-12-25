package ochki;

import android.os.SystemClock;
import android.util.Log;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Gets the full size of the picture back. In a call WebRTC makes the video smaller in its first moment, while it does not know
 * the speed of the network yet, and enlarges it only when the picture has been easy to compress for a while. Moving video never is,
 * a picture that stands still for some seconds is. What size is sent stands in the app's own log. */
final class Still {
    private static final Pattern SIZE = Pattern.compile("HardwareVideoEncoder: initEncode .*width: (\\d+) height: (\\d+)");
    private static final long BEFORE = 8_000, LONGEST = 9_000, BETWEEN = 25_000;
    private static final int ATTEMPTS = 3;
    private final int full;
    private volatile int sent;
    private volatile Process log;
    private volatile boolean closed;
    private long next = SystemClock.elapsedRealtime() + BEFORE, until;
    private int attempts;

    Still(int full) {
        this.full = full;
        Thread t = new Thread(this::watch, "ochki-size");
        t.setDaemon(true);
        t.start();
    }

    /** Asked for every frame, by one thread. */
    boolean holding() {
        long now = SystemClock.elapsedRealtime();
        boolean small = sent > 0 && sent < full;
        if (until > 0) {
            if (small && now < until) return true;
            Log.i(Hook.TAG, "picture moves again, sent size " + sent + " of " + full);
            until = 0;
            next = now + BETWEEN;
        } else if (small && now >= next && attempts < ATTEMPTS) {
            attempts++;
            until = now + LONGEST;
            Log.i(Hook.TAG, "sent size " + sent + " of " + full + ", picture held");
            return true;
        }
        return false;
    }

    /** An app may read its own lines of the log without any permission. */
    private void watch() {
        try {
            Process p = new ProcessBuilder("logcat", "-v", "brief", "-T", "1", "-s", "Logging:I").redirectErrorStream(true).start();
            log = p;
            if (closed) p.destroy();
            BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            while (!closed && (line = in.readLine()) != null) {
                Matcher m = SIZE.matcher(line);
                if (m.find()) sent = Math.max(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
            }
        } catch (IOException e) { if (!closed) Log.w(Hook.TAG, "sent size unknown", e); }
    }

    void close() {
        closed = true;
        Process p = log;
        if (p != null) p.destroy();
    }
}
