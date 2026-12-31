import android.content.AttributionSource;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;
import android.view.Surface;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Root/shell app_process host for an isolated, always-awake, always-unlocked offscreen
 * VirtualDisplay backed by an ImageReader. Uses IVirtualDevice (Android 14+) when available
 * so the virtual display gets its own display group and renders frames while Display 0 sleeps.
 */
public final class VdexVirtualDisplay {
    private static final String ASSOC_MAC = "02:56:44:45:58:01";
    private static final String PROFILE_APP_STREAMING = "android.app.role.COMPANION_DEVICE_APP_STREAMING";
    private static final int LOCK_STATE_ALWAYS_UNLOCKED = 1;

    private static final int FLAG_PUBLIC = 1 << 0;
    private static final int FLAG_PRESENTATION = 1 << 1;
    private static final int FLAG_OWN_CONTENT_ONLY = 1 << 3;
    private static final int FLAG_SUPPORTS_TOUCH = 1 << 6;
    private static final int FLAG_ROTATES_WITH_CONTENT = 1 << 7;
    private static final int FLAG_DESTROY_ON_REMOVAL = 1 << 8;
    private static final int FLAG_SHOW_SYS_DECO = 1 << 9;
    private static final int FLAG_TRUSTED = 1 << 10;
    private static final int FLAG_OWN_DISPLAY_GROUP = 1 << 11;
    private static final int FLAG_ALWAYS_UNLOCKED = 1 << 12;

    private static final Object FRAME_LOCK = new Object();
    private static Bitmap latestFrame;
    private static final AtomicInteger FRAME_COUNT = new AtomicInteger(0);

    private static volatile VirtualDisplay fallbackDisplay;
    private static volatile Object virtualDevice;
    private static volatile Object displayService;
    private static volatile Method releaseDisplayMethod;
    private static volatile Object displayCallback;
    private static volatile ImageReader activeReader;

    public static void main(String[] args) throws Exception {
        if (args.length < 4) {
            System.err.println("usage: VdexVirtualDisplay <width> <height> <dpi> <ctrlDir>");
            System.exit(2);
        }
        int width = Integer.parseInt(args[0]);
        int height = Integer.parseInt(args[1]);
        int dpi = Integer.parseInt(args[2]);
        File ctrlDir = new File(args[3]);
        ctrlDir.mkdirs();

        Looper.prepareMainLooper();

        HandlerThread captureThread = new HandlerThread("VdexVdispCapture");
        captureThread.start();
        Handler captureHandler = new Handler(captureThread.getLooper());

        ImageReader reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3);
        activeReader = reader;
        reader.setOnImageAvailableListener(ir -> {
            Image image = null;
            try {
                image = ir.acquireLatestImage();
                if (image == null) {
                    return;
                }
                Bitmap bmp = imageToBitmap(image, width, height);
                synchronized (FRAME_LOCK) {
                    if (latestFrame != null && !latestFrame.isRecycled()) {
                        latestFrame.recycle();
                    }
                    latestFrame = bmp;
                    FRAME_COUNT.incrementAndGet();
                    FRAME_LOCK.notifyAll();
                }
            } catch (Throwable t) {
                System.err.println("WARN: frame copy failed: " + t);
            } finally {
                if (image != null) {
                    image.close();
                }
            }
        }, captureHandler);

        int displayId = createDisplay(width, height, dpi, reader.getSurface());
        Runtime.getRuntime().addShutdownHook(new Thread(VdexVirtualDisplay::cleanup));

        writeFileAtomic(new File(ctrlDir, "ready.txt"), "VIRTUAL_DISPLAY_ID=" + displayId + "\n");

        Thread cmdThread = new Thread(() -> runControlLoop(ctrlDir, displayId), "VdexVdispCtrl");
        cmdThread.setDaemon(false);
        cmdThread.start();

        Looper.loop();
    }

    private static Context createSystemContext() throws Exception {
        Class<?> atClass = Class.forName("android.app.ActivityThread");
        Object at = atClass.getMethod("systemMain").invoke(null);
        return (Context) atClass.getMethod("getSystemContext").invoke(at);
    }

    private static int createDisplay(int width, int height, int dpi, Surface surface) throws Exception {
        // Android 14+: prefer IVirtualDevice so the display lives in its own always-awake display group.
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                int id = createViaVirtualDevice(width, height, dpi, surface);
                if (id >= 0) {
                    System.err.println("INFO: created VirtualDevice offscreen display id=" + id);
                    return id;
                }
            } catch (Throwable t) {
                System.err.println("WARN: VirtualDevice creation failed, falling back to DisplayManager: " + t);
            }
        }

        Context ctx = createSystemContext();
        DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
        if (dm == null) {
            throw new IllegalStateException("DisplayManager unavailable");
        }
        int base = FLAG_PUBLIC | FLAG_OWN_CONTENT_ONLY;
        int[] candidates = new int[] {
                base | FLAG_SUPPORTS_TOUCH | FLAG_ROTATES_WITH_CONTENT | FLAG_DESTROY_ON_REMOVAL
                        | FLAG_SHOW_SYS_DECO | FLAG_TRUSTED | FLAG_OWN_DISPLAY_GROUP | FLAG_ALWAYS_UNLOCKED,
                base | FLAG_SUPPORTS_TOUCH | FLAG_DESTROY_ON_REMOVAL | FLAG_TRUSTED,
                base
        };
        Throwable lastErr = null;
        for (int flags : candidates) {
            try {
                VirtualDisplay vd = dm.createVirtualDisplay("VdexOffscreen", width, height, dpi, surface, flags);
                if (vd != null) {
                    fallbackDisplay = vd;
                    int id = vd.getDisplay().getDisplayId();
                    System.err.println("INFO: created DisplayManager offscreen display id=" + id
                            + " flags=0x" + Integer.toHexString(flags));
                    return id;
                }
            } catch (Throwable t) {
                lastErr = t;
            }
        }
        throw new IllegalStateException("Failed to create virtual display", lastErr);
    }

    private static int createViaVirtualDevice(int width, int height, int dpi, Surface surface) throws Exception {
        int myUid = Process.myUid();
        String pkg = (myUid == 2000) ? "com.android.shell" : "android";
        int assocId = ensureCompanionAssociation(pkg);

        Class<?> smClass = Class.forName("android.os.ServiceManager");
        Method getService = smClass.getMethod("getService", String.class);

        IBinder vdmBinder = (IBinder) getService.invoke(null, "virtualdevice");
        if (vdmBinder == null) {
            throw new IllegalStateException("virtualdevice service unavailable");
        }
        Class<?> vdmStub = Class.forName("android.companion.virtual.IVirtualDeviceManager$Stub");
        Object vdm = vdmStub.getMethod("asInterface", IBinder.class).invoke(null, vdmBinder);

        Class<?> paramsBuilderCls = Class.forName("android.companion.virtual.VirtualDeviceParams$Builder");
        Object paramsBuilder = paramsBuilderCls.getConstructor().newInstance();
        paramsBuilderCls.getMethod("setName", String.class).invoke(paramsBuilder, "VdexOffscreen");
        paramsBuilderCls.getMethod("setLockState", int.class).invoke(paramsBuilder, LOCK_STATE_ALWAYS_UNLOCKED);
        Object params = paramsBuilderCls.getMethod("build").invoke(paramsBuilder);

        AttributionSource attribution = new AttributionSource.Builder(myUid).setPackageName(pkg).build();
        Binder token = new Binder();

        Method createVdev = null;
        for (Method m : vdm.getClass().getMethods()) {
            if (m.getName().equals("createVirtualDevice")) {
                createVdev = m;
                break;
            }
        }
        if (createVdev == null) {
            throw new IllegalStateException("createVirtualDevice method missing");
        }

        Class<?>[] pTypes = createVdev.getParameterTypes();
        Object[] args = new Object[pTypes.length];
        for (int i = 0; i < pTypes.length; i++) {
            Class<?> t = pTypes[i];
            if (t == IBinder.class) {
                args[i] = token;
            } else if (t == AttributionSource.class) {
                args[i] = attribution;
            } else if (t == int.class) {
                args[i] = assocId;
            } else if (t.getName().equals("android.companion.virtual.VirtualDeviceParams")) {
                args[i] = params;
            } else if (t.isInterface()) {
                args[i] = makeSilentBinderProxy(t);
            } else {
                args[i] = null;
            }
        }

        Object vdev = createVdev.invoke(vdm, args);
        if (vdev == null) {
            throw new IllegalStateException("createVirtualDevice returned null");
        }
        virtualDevice = vdev;

        // Build VirtualDisplayConfig
        Class<?> cfgBuilderCls = Class.forName("android.hardware.display.VirtualDisplayConfig$Builder");
        Constructor<?> cfgCtor = cfgBuilderCls.getConstructor(String.class, int.class, int.class, int.class);
        Object cfgBuilder = cfgCtor.newInstance("VdexOffscreen", width, height, dpi);
        cfgBuilderCls.getMethod("setSurface", Surface.class).invoke(cfgBuilder, surface);

        Class<?> cbCls = Class.forName("android.hardware.display.IVirtualDisplayCallback");
        Object cb = makeSilentBinderProxy(cbCls);
        displayCallback = cb;

        // Keep IDisplayManager handle for clean release on teardown.
        IBinder dmBinder = (IBinder) getService.invoke(null, Context.DISPLAY_SERVICE);
        if (dmBinder != null) {
            Class<?> dmStub = Class.forName("android.hardware.display.IDisplayManager$Stub");
            displayService = dmStub.getMethod("asInterface", IBinder.class).invoke(null, dmBinder);
            for (Method m : displayService.getClass().getMethods()) {
                if (m.getName().equals("releaseVirtualDisplay") && m.getParameterTypes().length == 1) {
                    releaseDisplayMethod = m;
                    break;
                }
            }
        }

        Method createDisp = null;
        for (Method m : vdev.getClass().getMethods()) {
            if (m.getName().equals("createVirtualDisplay") && m.getParameterTypes().length == 2) {
                createDisp = m;
                break;
            }
        }
        if (createDisp == null) {
            throw new IllegalStateException("IVirtualDevice.createVirtualDisplay(2) missing");
        }

        int[] flagLadder = new int[] {
                FLAG_PUBLIC | FLAG_PRESENTATION | FLAG_OWN_CONTENT_ONLY | FLAG_SUPPORTS_TOUCH
                        | FLAG_SHOW_SYS_DECO | FLAG_TRUSTED | FLAG_ALWAYS_UNLOCKED,
                FLAG_PUBLIC | FLAG_PRESENTATION | FLAG_OWN_CONTENT_ONLY | FLAG_SUPPORTS_TOUCH
                        | FLAG_TRUSTED | FLAG_ALWAYS_UNLOCKED,
                FLAG_PUBLIC | FLAG_PRESENTATION | FLAG_OWN_CONTENT_ONLY | FLAG_TRUSTED,
                FLAG_PUBLIC | FLAG_OWN_CONTENT_ONLY
        };

        Throwable lastErr = null;
        for (int flags : flagLadder) {
            try {
                cfgBuilderCls.getMethod("setFlags", int.class).invoke(cfgBuilder, flags);
                Object cfg = cfgBuilderCls.getMethod("build").invoke(cfgBuilder);
                Object ret = createDisp.invoke(vdev, cfg, cb);
                int id = (ret instanceof Number) ? ((Number) ret).intValue() : -1;
                if (id >= 0) {
                    System.err.println("INFO: VirtualDevice display flags=0x" + Integer.toHexString(flags));
                    return id;
                }
            } catch (Throwable t) {
                lastErr = t;
                System.err.println("WARN: VirtualDevice display flags 0x"
                        + Integer.toHexString(flags) + " rejected: " + t);
            }
        }
        throw new IllegalStateException("All VirtualDevice display flag sets rejected", lastErr);
    }

    private static int ensureCompanionAssociation(String pkg) throws Exception {
        int existing = findAssociation(pkg);
        if (existing >= 0) {
            return existing;
        }
        execCmd("cmd", "companiondevice", "associate", "0", pkg, ASSOC_MAC, PROFILE_APP_STREAMING, "true");
        int created = findAssociation(pkg);
        if (created < 0) {
            throw new IllegalStateException("companiondevice associate failed for " + pkg);
        }
        return created;
    }

    private static int findAssociation(String pkg) throws Exception {
        String out = execCmd("cmd", "companiondevice", "list", "0");
        // Android 16 table format: "427 | com.android.shell | 02:56:44:45:58:01"
        Pattern tableFmt = Pattern.compile("(?m)^\\s*(\\d+)\\s*\\|\\s*"
                + Pattern.quote(pkg) + "\\s*\\|\\s*" + Pattern.quote(ASSOC_MAC) + "\\s*$");
        Matcher tm = tableFmt.matcher(out);
        if (tm.find()) {
            return Integer.parseInt(tm.group(1));
        }
        // Android 14-15 format: "mId=..., mUserId=0, mPackageName='...', mDeviceMacAddress=..."
        Pattern legacyFmt = Pattern.compile("mId=(\\d+),\\s*mUserId=0,\\s*mPackageName='"
                + Pattern.quote(pkg) + "',\\s*mDeviceMacAddress=" + Pattern.quote(ASSOC_MAC));
        Matcher lm = legacyFmt.matcher(out);
        if (lm.find()) {
            return Integer.parseInt(lm.group(1));
        }
        return -1;
    }

    private static String execCmd(String... cmd) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        java.lang.Process p = pb.start();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        p.waitFor();
        return sb.toString();
    }

    private static Object makeSilentBinderProxy(Class<?> iface) {
        Binder binder = new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                return true;
            }
        };
        return Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[] { iface }, (proxy, method, args) -> {
            String name = method.getName();
            if (name.equals("asBinder")) return binder;
            if (name.equals("hashCode")) return System.identityHashCode(proxy);
            if (name.equals("equals")) return proxy == (args != null && args.length > 0 ? args[0] : null);
            if (name.equals("toString")) return "VdexSilentProxy(" + iface.getSimpleName() + ")";
            Class<?> rt = method.getReturnType();
            if (rt == boolean.class) return false;
            if (rt == int.class) return 0;
            if (rt == long.class) return 0L;
            return null;
        });
    }

    private static Bitmap imageToBitmap(Image image, int width, int height) {
        Image.Plane plane = image.getPlanes()[0];
        ByteBuffer buf = plane.getBuffer();
        int pixelStride = plane.getPixelStride();
        int rowStride = plane.getRowStride();
        int rowPadding = rowStride - pixelStride * width;

        Bitmap padded = Bitmap.createBitmap(
                width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888);
        padded.copyPixelsFromBuffer(buf);
        if (rowPadding == 0) {
            return padded;
        }
        Bitmap cropped = Bitmap.createBitmap(padded, 0, 0, width, height);
        padded.recycle();
        return cropped;
    }

    private static void runControlLoop(File ctrlDir, int displayId) {
        File reqFile = new File(ctrlDir, "cmd.req");
        File resFile = new File(ctrlDir, "cmd.res");
        try {
            while (true) {
                if (!reqFile.exists()) {
                    Thread.sleep(50);
                    continue;
                }
                String line = readFirstLine(reqFile);
                reqFile.delete();
                if (line == null || line.isEmpty()) {
                    continue;
                }
                if (line.equals("QUIT")) {
                    writeFileAtomic(resFile, "BYE\n");
                    break;
                }
                if (line.equals("STATUS")) {
                    writeFileAtomic(resFile, "STATUS display_id=" + displayId + " frames=" + FRAME_COUNT.get() + "\n");
                    continue;
                }
                if (line.startsWith("CAPTURE ")) {
                    String outPath = line.substring("CAPTURE ".length()).trim();
                    String result = handleCapture(outPath);
                    writeFileAtomic(resFile, result + "\n");
                    continue;
                }
                writeFileAtomic(resFile, "UNKNOWN " + line + "\n");
            }
        } catch (Throwable t) {
            System.err.println("ERROR: control loop failed: " + t);
        } finally {
            cleanup();
            Looper main = Looper.getMainLooper();
            if (main != null) {
                main.quitSafely();
            }
            System.exit(0);
        }
    }

    private static String handleCapture(String outPath) {
        Bitmap snapshot = null;
        int frames;
        synchronized (FRAME_LOCK) {
            if (latestFrame == null) {
                try {
                    FRAME_LOCK.wait(3000);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            frames = FRAME_COUNT.get();
            if (latestFrame != null && !latestFrame.isRecycled()) {
                snapshot = latestFrame.copy(Bitmap.Config.ARGB_8888, false);
            }
        }
        if (snapshot == null) {
            return "CAPTURE_EMPTY frames=" + frames;
        }
        try (FileOutputStream fos = new FileOutputStream(outPath)) {
            snapshot.compress(Bitmap.CompressFormat.PNG, 100, fos);
            fos.flush();
            int nonBlack = countNonBlackSampled(snapshot);
            return "CAPTURED path=" + outPath
                    + " frames=" + frames
                    + " size=" + snapshot.getWidth() + "x" + snapshot.getHeight()
                    + " non_black_samples=" + nonBlack;
        } catch (Throwable t) {
            return "CAPTURE_ERROR " + t.getMessage();
        } finally {
            snapshot.recycle();
        }
    }

    private static int countNonBlackSampled(Bitmap bmp) {
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int count = 0;
        for (int y = 0; y < h; y += 8) {
            for (int x = 0; x < w; x += 8) {
                int p = bmp.getPixel(x, y);
                int r = (p >> 16) & 0xff;
                int g = (p >> 8) & 0xff;
                int b = p & 0xff;
                if (r > 8 || g > 8 || b > 8) {
                    count++;
                }
            }
        }
        return count;
    }

    private static String readFirstLine(File f) {
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String line = br.readLine();
            return line == null ? "" : line.trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static void writeFileAtomic(File dest, String content) {
        File tmp = new File(dest.getParentFile(), dest.getName() + ".tmp");
        try (FileWriter fw = new FileWriter(tmp)) {
            fw.write(content);
            fw.flush();
        } catch (Throwable t) {
            System.err.println("WARN: write failed: " + t);
            return;
        }
        tmp.renameTo(dest);
    }

    private static synchronized void cleanup() {
        if (displayService != null && releaseDisplayMethod != null && displayCallback != null) {
            try {
                releaseDisplayMethod.invoke(displayService, displayCallback);
            } catch (Throwable ignored) {
            }
            displayCallback = null;
        }
        if (virtualDevice != null) {
            try {
                virtualDevice.getClass().getMethod("close").invoke(virtualDevice);
            } catch (Throwable ignored) {
            }
            virtualDevice = null;
        }
        if (fallbackDisplay != null) {
            try {
                fallbackDisplay.release();
            } catch (Throwable ignored) {
            }
            fallbackDisplay = null;
        }
        if (activeReader != null) {
            try {
                activeReader.close();
            } catch (Throwable ignored) {
            }
            activeReader = null;
        }
    }
}
