package ochki;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import android.util.Size;
import android.view.Surface;
import java.io.DataInputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Video of the glasses: from the app «Рая» through a local connection, decoded and drawn on the app's surfaces. */
final class Feed {
    private static final int PORT = 38917;
    private static final int ROTATE_90 = 4;
    private final FutureTask<Socket> connection = new FutureTask<>(Feed::connect);
    private final HandlerThread thread = new HandlerThread("ochki-gl");
    private final Handler gl;
    private final Map<Surface, Target> targets = new HashMap<>();
    private volatile boolean closed;
    private boolean started;

    private static final class Target { EGLSurface egl; Size size; }

    // Everything below lives on the GL thread.
    private EGLDisplay display;
    private EGLContext context;
    private EGLConfig config;
    private EGLSurface idle;
    private int program, texture, stillProgram, stillTexture;
    /** A photo shown in place of the video; 0 when there is none. */
    private int stillWidth, stillHeight;
    private SurfaceTexture picture;
    private Surface decoded;
    private int width = 720, height = 1280;
    private int drawn;
    private final float[] turn = new float[16];
    private volatile Easy easy;
    /** What «Рая» asks for: 1, or 2 for the middle of the picture alone. */
    private volatile int zoom = 1;

    Feed() {
        thread.start();
        gl = new Handler(thread.getLooper());
        new Thread(connection, "ochki-connect").start();
    }

    private static Socket connect() throws Exception {
        byte[] token = new byte[32];
        synchronized (Hook.class) {
            ParcelFileDescriptor root = Hook.root;
            new FileOutputStream(root.getFileDescriptor()).write(1);
            new DataInputStream(new FileInputStream(root.getFileDescriptor())).readFully(token);
        }
        IOException last = null;
        for (int i = 0; i < 25; i++) {
            Socket socket = new Socket();
            try {
                socket.connect(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT), 500);
                socket.setTcpNoDelay(true);
                socket.setSoTimeout(4000); // «Рая» finds out whether the glasses are worn
                socket.getOutputStream().write(token);
                int answer = socket.getInputStream().read();
                if (answer == 1) { socket.setSoTimeout(0); return socket; }
                socket.close();
                if (answer == 0) { Log.i(Hook.TAG, "glasses not worn, the phone's camera stays"); return null; }
                last = new IOException("refused");
            } catch (IOException e) { last = e; socket.close(); }
            Thread.sleep(100);
        }
        throw last;
    }

    boolean ready() {
        try { return !closed && connection.get(6, TimeUnit.SECONDS) != null; }
        catch (Exception e) { Log.w(Hook.TAG, "no feed, the phone's camera stays", e); return false; }
    }

    void add(Surface surface, Size size) {
        run(() -> {
            if (display == null) open();
            Target t = new Target();
            t.size = size;
            t.egl = EGL14.eglCreateWindowSurface(display, config, surface, new int[] {EGL14.EGL_NONE}, 0);
            if (t.egl == null || t.egl == EGL14.EGL_NO_SURFACE) throw new IllegalStateException("surface refused: 0x" + Integer.toHexString(EGL14.eglGetError()));
            targets.put(surface, t);
            if (easy == null) easy = new Easy(Math.max(size.getWidth(), size.getHeight()));
            if (!started) { started = true; new Thread(this::read, "ochki-read").start(); }
        });
    }

    void remove(Surface surface) {
        run(() -> {
            Target t = targets.remove(surface);
            if (t == null) return;
            EGL14.eglMakeCurrent(display, idle, idle, context);
            EGL14.eglDestroySurface(display, t.egl);
        });
    }

    void close() {
        closed = true;
        Easy e0 = easy;
        if (e0 != null) e0.close();
        new Thread(() -> { try { Socket s = connection.get(5, TimeUnit.SECONDS); if (s != null) s.close(); } catch (Exception ignored) { } }).start();
        run(() -> {
            if (display == null) return;
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            for (Target t : targets.values()) EGL14.eglDestroySurface(display, t.egl);
            targets.clear();
            EGL14.eglDestroySurface(display, idle);
            EGL14.eglDestroyContext(display, context);
            decoded.release();
            picture.release();
            // The display is shared with the rest of the app, so it is not terminated.
            display = null;
        });
        thread.quitSafely();
    }

    /** The app may take its surface back as soon as the call returns, so wait. */
    private void run(Runnable work) {
        CountDownLatch done = new CountDownLatch(1);
        if (!gl.post(() -> { try { work.run(); } catch (RuntimeException e) { Log.e(Hook.TAG, "drawing", e); } finally { done.countDown(); } })) return;
        try { if (!done.await(2, TimeUnit.SECONDS)) Log.w(Hook.TAG, "drawing is late"); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private void open() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2];
        EGL14.eglInitialize(display, v, 0, v, 1);
        EGLConfig[] found = new EGLConfig[1];
        EGL14.eglChooseConfig(display, new int[] {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT | EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE}, 0, found, 0, 1, v, 0);
        config = found[0];
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        idle = EGL14.eglCreatePbufferSurface(display, config, new int[] {EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
        EGL14.eglMakeCurrent(display, idle, idle, context);
        program = GLES20.glCreateProgram();
        String corners = "attribute vec2 p; uniform vec2 s; uniform mat4 m; varying vec2 t; void main() {"
            + " vec2 q = p * s; gl_Position = vec4(-q.y, q.x, 0.0, 1.0); t = (m * vec4(p * 0.5 + 0.5, 0.0, 1.0)).xy; }";
        shader(program, GLES20.GL_VERTEX_SHADER, corners);
        shader(program, GLES20.GL_FRAGMENT_SHADER, "#extension GL_OES_EGL_image_external : require\nprecision mediump float; varying vec2 t; uniform samplerExternalOES i; uniform float b;"
            + " void main() { if (b == 0.0) { gl_FragColor = vec4(texture2D(i, t).rgb, 1.0); return; } vec3 c = vec3(0.0);"
            + " for (int y = -2; y <= 2; y++) for (int x = -2; x <= 2; x++) c += texture2D(i, t + b * vec2(float(x), float(y) * 0.5625)).rgb;"
            + " gl_FragColor = vec4(c / 25.0, 1.0); }");
        GLES20.glBindAttribLocation(program, 0, "p");
        GLES20.glLinkProgram(program);
        stillProgram = GLES20.glCreateProgram();
        shader(stillProgram, GLES20.GL_VERTEX_SHADER, corners);
        shader(stillProgram, GLES20.GL_FRAGMENT_SHADER, "precision highp float; varying vec2 t; uniform sampler2D i; void main() { gl_FragColor = vec4(texture2D(i, t).rgb, 1.0); }");
        GLES20.glBindAttribLocation(stillProgram, 0, "p");
        GLES20.glLinkProgram(stillProgram);
        int[] id = new int[1];
        GLES20.glGenTextures(1, id, 0);
        texture = id[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        picture = new SurfaceTexture(texture);
        picture.setOnFrameAvailableListener(p -> draw(), gl);
        decoded = new Surface(picture);
    }

    private static void shader(int program, int type, String source) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, source);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException(GLES20.glGetShaderInfoLog(s));
        GLES20.glAttachShader(program, s);
        // It goes together with the program.
        GLES20.glDeleteShader(s);
    }

    private static final FloatBuffer CORNERS = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().put(new float[] {-1, -1, 1, -1, -1, 1, 1, 1});

    /** A photo's first row is its top, a video's coordinates count from the bottom. */
    private static final float[] TOP_DOWN = {1, 0, 0, 0, 0, -1, 0, 0, 0, 0, 1, 0, 0, 1, 0, 1};
    private final Runnable again = this::repeat;

    private void still(byte[] jpeg) {
        Bitmap b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        if (b == null) { Log.w(Hook.TAG, "photo not understood"); return; }
        run(() -> {
            if (display == null) return;
            EGL14.eglMakeCurrent(display, idle, idle, context);
            if (stillTexture == 0) { int[] id = new int[1]; GLES20.glGenTextures(1, id, 0); stillTexture = id[0]; }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, stillTexture);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0);
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
            int error = GLES20.glGetError();
            if (error != 0) { Log.w(Hook.TAG, "photo refused: 0x" + Integer.toHexString(error)); return; }
            stillWidth = b.getWidth(); stillHeight = b.getHeight();
            Log.i(Hook.TAG, "photo shown, " + stillWidth + "x" + stillHeight);
            gl.removeCallbacks(again);
            again.run();
        });
        b.recycle();
    }

    /** Between the photo and the new video nothing comes from the glasses, and the app still wants frames. */
    private void repeat() {
        if (stillWidth == 0 || closed) return;
        show();
        gl.postDelayed(again, 66);
    }

    private void draw() {
        if (closed || display == null) return;
        EGL14.eglMakeCurrent(display, idle, idle, context);
        picture.updateTexImage();
        picture.getTransformMatrix(turn);
        if (stillWidth == 0) show();
    }

    private void show() {
        if (closed || display == null) return;
        boolean photo = stillWidth > 0;
        boolean soft = !photo && easy != null && easy.wanted();
        int program = photo ? stillProgram : this.program;
        for (Map.Entry<Surface, Target> e : targets.entrySet()) {
            Target t = e.getValue();
            if (!EGL14.eglMakeCurrent(display, t.egl, t.egl, context)) continue;
            // The buffer lies on its side, as from the sensor of the back camera: what is upright here is height x width.
            float wanted = (float) t.size.getHeight() / t.size.getWidth(), have = photo ? (float) stillWidth / stillHeight : (float) width / height;
            GLES20.glViewport(0, 0, t.size.getWidth(), t.size.getHeight());
            GLES20.glUseProgram(program);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "s"), zoom * Math.max(1, have / wanted), zoom * Math.max(1, wanted / have));
            if (!photo) GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "b"), soft ? 0.007f : 0f);
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "m"), 1, false, photo ? TOP_DOWN : turn, 0);
            if (photo) GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, stillTexture);
            else GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture);
            CORNERS.position(0);
            GLES20.glEnableVertexAttribArray(0);
            GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, CORNERS);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            Hook.setTransform(e.getKey(), ROTATE_90);
            EGL14.eglSwapBuffers(display, t.egl);
        }
        if (drawn++ % 300 == 0) Log.i(Hook.TAG, "frames of the glasses drawn: " + drawn);
    }

    /** Record: length, flags (bit 0: decoder settings, bit 1: a JPEG photo to show instead of the video, bit 2: the video again, from bit 8: zoom less one), width, height, time, HEVC data. */
    private void read() {
        MediaCodec codec = null;
        try {
            DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(connection.get().getInputStream(), 1 << 16));
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (!closed) {
                int length = in.readInt();
                int flags = in.readInt(), w = in.readInt(), h = in.readInt();
                long time = in.readLong();
                if (length < 0 || length > 16_000_000) throw new IOException("bad record");
                byte[] data = new byte[length];
                in.readFully(data);
                boolean settings = (flags & 1) != 0;
                zoom = 1 + (flags >> 8 & 3);
                if ((flags & 2) != 0) { still(data); continue; }
                if ((flags & 4) != 0) { gl.post(() -> stillWidth = 0); continue; }
                // From Bluetooth to Wi-Fi the picture grows, and the decoder was made for the small one.
                if (codec != null && settings && (w != width || h != height)) { codec.stop(); codec.release(); codec = null; }
                if (codec == null) {
                    width = w; height = h;
                    MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, w, h);
                    format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
                    format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 << 20); // the picture may be larger than announced
                    codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC);
                    codec.configure(format, decoded, null, 0);
                    codec.start();
                }
                int input = codec.dequeueInputBuffer(20_000);
                if (input >= 0) {
                    ByteBuffer b = codec.getInputBuffer(input);
                    b.clear();
                    b.put(data);
                    codec.queueInputBuffer(input, 0, length, time, settings ? MediaCodec.BUFFER_FLAG_CODEC_CONFIG : 0);
                }
                long wait = settings ? 0 : 25_000;
                while (true) {
                    int output = codec.dequeueOutputBuffer(info, wait);
                    if (output >= 0) {
                        codec.releaseOutputBuffer(output, true);
                        wait = 0;
                    }
                    else if (output != MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) break;
                }
            }
        } catch (Exception e) { if (!closed) Log.e(Hook.TAG, "the feed broke off", e); }
        finally { if (codec != null) { try { codec.stop(); } catch (IllegalStateException ignored) { } codec.release(); } }
    }
}
