package com.hwb.aianswerer.capture.root;

import android.annotation.SuppressLint;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.IBinder;
import android.os.Looper;
import android.view.Display;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Small app_process endpoint used by the optional Root capture backend.
 *
 * <p>Display-capture reflection across Android 12-16 is adapted from AnsIt
 * (https://github.com/AntiOblivionis/AnsIt, Copyright (c) 2026 AntiOblivionis, MIT License).
 * See THIRD_PARTY_NOTICES.md and LICENSES/LICENSE-AnsIt.txt for details.
 */
public final class RootCaptureMain {
    private static final long ACCEPT_TIMEOUT_MS = 10_000L;
    private static final int MAX_ERROR_MESSAGE_LEN = 160;
    private static final String SERVICES_JAR = "/system/framework/services.jar";

    private static volatile Class<?> cachedDisplayControlClass;
    private static volatile Class<?> cachedCaptureClass;

    private RootCaptureMain() { }

    @SuppressLint("PrivateApi")
    public static void main(String[] args) {
        try {
            if (android.os.Process.myUid() != 0) throw new SecurityException("Root is required");
            if (args.length != 3 || !"serve".equals(args[0])) throw new IllegalArgumentException("Invalid arguments");
            Looper.prepareMainLooper();
            try { call(Class.forName("android.app.ActivityThread"), "systemMain", new Class<?>[0]); }
            catch (Throwable ignored) { }
            serve(args[1], Integer.parseInt(args[2]));
            System.exit(0);
        } catch (Throwable error) {
            error.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private static void serve(String socketName, int clientUid) throws Exception {
        AtomicBoolean accepted = new AtomicBoolean(false);
        LocalSocket acceptedClient;
        try (LocalServerSocket server = new LocalServerSocket(socketName)) {
            Thread watchdog = new Thread(() -> {
                try {
                    Thread.sleep(ACCEPT_TIMEOUT_MS);
                    if (accepted.compareAndSet(false, true)) {
                        try { server.close(); } catch (Throwable ignored) { }
                        System.exit(1);
                    }
                } catch (InterruptedException ignored) { }
            }, "root-accept-watchdog");
            watchdog.setDaemon(true);
            watchdog.start();

            acceptedClient = acceptAuthorizedClient(server, clientUid);
            if (!accepted.compareAndSet(false, true)) {
                try { acceptedClient.close(); } catch (Throwable ignored) { }
                throw new IllegalStateException("Accept timed out");
            }
            watchdog.interrupt();
        }

        try (LocalSocket client = acceptedClient) {
            client.setSoTimeout(0);
            DataInputStream input = new DataInputStream(client.getInputStream());
            DataOutputStream output = new DataOutputStream(client.getOutputStream());
            output.writeUTF("READY");
            output.flush();
            while (true) {
                String command = input.readUTF();
                if ("STOP".equals(command)) {
                    output.writeUTF("STOPPED");
                    output.flush();
                    return;
                }
                boolean includeSystemOverlays;
                if ("CAPTURE".equals(command)) {
                    includeSystemOverlays = false;
                } else if ("CAPTURE_WITH_OVERLAYS".equals(command)) {
                    includeSystemOverlays = true;
                } else {
                    output.writeUTF("ERROR:Unknown command");
                    output.flush();
                    continue;
                }
                Bitmap bitmap = null;
                try {
                    bitmap = captureDisplay(includeSystemOverlays);
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream(512 * 1024);
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)) {
                        throw new IllegalStateException("PNG encoding failed");
                    }
                    byte[] png = bytes.toByteArray();
                    output.writeUTF("OK");
                    output.writeInt(png.length);
                    output.write(png);
                    output.flush();
                } catch (Throwable error) {
                    output.writeUTF("ERROR:" + formatError(error));
                    output.flush();
                } finally {
                    if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
                }
            }
        }
    }

    private static LocalSocket acceptAuthorizedClient(LocalServerSocket server, int expectedUid) throws Exception {
        LocalSocket client = server.accept();
        int peerUid = client.getPeerCredentials().getUid();
        if (peerUid != expectedUid) {
            try { client.close(); } catch (Throwable ignored) { }
            throw new SecurityException("Unexpected client UID: " + peerUid);
        }
        return client;
    }

    /** Unwraps reflection exceptions and formats a single-line diagnostic summary. */
    static String formatError(Throwable error) {
        Throwable root = error;
        int depth = 0;
        while (root instanceof InvocationTargetException && root.getCause() != null && depth < 8) {
            root = root.getCause();
            depth++;
        }
        String type = root.getClass().getSimpleName();
        String message = root.getMessage();
        if (message == null) return type;
        String clean = message.replace('\r', ' ').replace('\n', ' ').trim();
        if (clean.isEmpty()) return type;
        if (clean.length() > MAX_ERROR_MESSAGE_LEN) {
            clean = clean.substring(0, MAX_ERROR_MESSAGE_LEN);
        }
        return type + ": " + clean;
    }

    private static Bitmap captureDisplay(boolean includeSystemOverlays) throws Exception {
        ensureDisplayCaptureAllowed();
        Class<?> displayControl = displayControlClass();
        long[] displayIds = (long[]) call(displayControl, "getPhysicalDisplayIds", new Class<?>[0]);
        if (displayIds == null || displayIds.length == 0) {
            throw new IllegalStateException("No physical display");
        }
        long displayId = defaultPhysicalDisplayId(displayIds);
        IBinder token = (IBinder) call(displayControl, "getPhysicalDisplayToken", new Class<?>[]{long.class}, displayId);
        if (token == null) throw new IllegalStateException("Display token unavailable");

        Class<?> capture = captureClass();
        String prefix = capture.getName();
        Class<?> argsType = Class.forName(prefix + "$DisplayCaptureArgs");
        Object builder = Class.forName(prefix + "$DisplayCaptureArgs$Builder")
                .getConstructor(IBinder.class).newInstance(token);
        try { call(builder, "setIncludeSystemOverlays", new Class<?>[]{boolean.class}, includeSystemOverlays); }
        catch (NoSuchMethodException ignored) { }
        // Keep the platform's secure-content exclusion policy. Root capture is used to omit
        // this app's own overlay, and must not bypass FLAG_SECURE on the app being captured.
        Object captureArgs = call(builder, "build", new Class<?>[0]);
        Object result = invokeCaptureDisplay(capture, argsType, captureArgs);
        if (result == null) throw new IllegalStateException("Display capture returned no buffer");

        Bitmap captured = null;
        try {
            captured = (Bitmap) call(result, "asBitmap", new Class<?>[0]);
            if (captured == null) throw new IllegalStateException("Display capture returned no bitmap");
            Bitmap copy = captured.copy(Bitmap.Config.ARGB_8888, false);
            if (copy == null) throw new IllegalStateException("Bitmap copy failed");
            try {
                ensureDisplayCaptureAllowed();
            } catch (Exception changed) {
                copy.recycle();
                throw changed;
            }
            return copy;
        } finally {
            if (captured != null && !captured.isRecycled()) captured.recycle();
            try {
                HardwareBuffer hardwareBuffer = (HardwareBuffer) call(result, "getHardwareBuffer", new Class<?>[0]);
                if (hardwareBuffer != null) hardwareBuffer.close();
            } catch (Throwable ignored) { }
        }
    }

    /**
     * Supports both synchronous captureDisplay(DisplayCaptureArgs) (Android 12-15+)
     * and listener-based captureDisplay(DisplayCaptureArgs, ScreenCaptureListener) fallback.
     */
    private static Object invokeCaptureDisplay(Class<?> capture, Class<?> argsType, Object captureArgs) throws Exception {
        try {
            return call(capture, "captureDisplay", new Class<?>[]{argsType}, captureArgs);
        } catch (NoSuchMethodException ignored) {
            Class<?> listenerType = Class.forName(capture.getName() + "$ScreenCaptureListener");
            Object syncListener = call(capture, "createSyncCaptureListener", new Class<?>[0]);
            int status = (int) call(
                    capture,
                    "captureDisplay",
                    new Class<?>[]{argsType, listenerType},
                    captureArgs,
                    syncListener
            );
            if (status != 0) {
                throw new IllegalStateException("captureDisplay listener failed with status " + status);
            }
            return call(syncListener, "getBuffer", new Class<?>[0]);
        }
    }

    @SuppressLint("PrivateApi")
    private static long defaultPhysicalDisplayId(long[] displayIds) {
        try {
            Class<?> serviceManager = Class.forName("android.os.ServiceManager");
            IBinder binder = (IBinder) call(serviceManager, "getService", new Class<?>[]{String.class}, "display");
            Object manager = call(Class.forName("android.hardware.display.IDisplayManager$Stub"), "asInterface",
                    new Class<?>[]{IBinder.class}, binder);
            Object info = call(manager, "getDisplayInfo", new Class<?>[]{int.class}, Display.DEFAULT_DISPLAY);
            String uniqueId = (String) info.getClass().getField("uniqueId").get(info);
            if (uniqueId != null && uniqueId.startsWith("local:")) {
                long id = Long.parseLong(uniqueId.substring("local:".length()));
                for (long candidate : displayIds) if (candidate == id) return id;
            }
        } catch (Throwable ignored) { }
        return displayIds[0];
    }

    @SuppressLint("PrivateApi")
    private static void ensureDisplayCaptureAllowed() throws Exception {
        Class<?> serviceManager = Class.forName("android.os.ServiceManager");
        IBinder windowBinder = (IBinder) call(serviceManager, "getService", new Class<?>[]{String.class}, "window");
        Object windowManager = call(Class.forName("android.view.IWindowManager$Stub"), "asInterface",
                new Class<?>[]{IBinder.class}, windowBinder);
        if ((boolean) call(windowManager, "isKeyguardLocked", new Class<?>[0])) {
            throw new SecurityException("Unlock the screen before Root capture");
        }
        IBinder displayBinder = (IBinder) call(serviceManager, "getService", new Class<?>[]{String.class}, "display");
        Object displayManager = call(Class.forName("android.hardware.display.IDisplayManager$Stub"), "asInterface",
                new Class<?>[]{IBinder.class}, displayBinder);
        Object info = call(displayManager, "getDisplayInfo", new Class<?>[]{int.class}, Display.DEFAULT_DISPLAY);
        int state = info == null ? Display.STATE_OFF : info.getClass().getField("state").getInt(info);
        if (state != Display.STATE_ON && state != Display.STATE_ON_SUSPEND) {
            throw new IllegalStateException("Display is not active (state=" + state + ")");
        }
    }

    /**
     * Resolves physical display APIs across Android 12-16:
     * - Android 12-13: android.view.SurfaceControl
     * - Android 14-16: com.android.server.display.DisplayControl inside /system/framework/services.jar
     *   paired with native libandroid_servers.so.
     */
    @SuppressLint("PrivateApi")
    private static Class<?> displayControlClass() throws Exception {
        Class<?> cached = cachedDisplayControlClass;
        if (cached != null) return cached;

        for (String name : new String[]{"android.view.SurfaceControl", "android.view.DisplayControl"}) {
            try {
                Class<?> type = Class.forName(name);
                if (hasPhysicalDisplayMethods(type)) {
                    cachedDisplayControlClass = type;
                    return type;
                }
            } catch (ClassNotFoundException ignored) { }
        }

        Class<?> serverDisplayControl = loadServicesDisplayControl();
        if (serverDisplayControl != null && hasPhysicalDisplayMethods(serverDisplayControl)) {
            cachedDisplayControlClass = serverDisplayControl;
            return serverDisplayControl;
        }
        throw new ClassNotFoundException("Physical display API unavailable");
    }

    private static boolean hasPhysicalDisplayMethods(Class<?> type) {
        try {
            type.getMethod("getPhysicalDisplayIds");
            type.getMethod("getPhysicalDisplayToken", long.class);
            return true;
        } catch (NoSuchMethodException ignored) {
            return false;
        }
    }

    @SuppressLint("PrivateApi")
    private static Class<?> loadServicesDisplayControl() {
        try {
            ClassLoader servicesLoader = createServicesClassLoader();
            if (servicesLoader == null) return null;
            Class<?> displayControl = servicesLoader.loadClass("com.android.server.display.DisplayControl");
            loadAndroidServersLibrary(displayControl);
            return displayControl;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @SuppressLint({"PrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi", "DiscouragedPrivateApi"})
    private static ClassLoader createServicesClassLoader() {
        try {
            Class<?> factory = Class.forName("com.android.internal.os.ClassLoaderFactory");
            Method create = factory.getDeclaredMethod(
                    "createClassLoader",
                    String.class,
                    String.class,
                    String.class,
                    ClassLoader.class,
                    int.class,
                    boolean.class,
                    String.class
            );
            create.setAccessible(true);
            return (ClassLoader) create.invoke(
                    null,
                    SERVICES_JAR,
                    null,
                    null,
                    ClassLoader.getSystemClassLoader(),
                    0,
                    true,
                    null
            );
        } catch (Throwable ignored) {
            try {
                return new dalvik.system.PathClassLoader(SERVICES_JAR, ClassLoader.getSystemClassLoader());
            } catch (Throwable ignoredFallback) {
                return null;
            }
        }
    }

    @SuppressLint({"PrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi", "DiscouragedPrivateApi"})
    private static void loadAndroidServersLibrary(Class<?> callerClass) {
        try {
            Method loadLibrary0 = Runtime.class.getDeclaredMethod("loadLibrary0", Class.class, String.class);
            loadLibrary0.setAccessible(true);
            loadLibrary0.invoke(Runtime.getRuntime(), callerClass, "android_servers");
        } catch (Throwable ignored) {
            try {
                System.loadLibrary("android_servers");
            } catch (Throwable ignoredFallback) { }
        }
    }

    @SuppressLint("PrivateApi")
    private static Class<?> captureClass() throws ClassNotFoundException {
        Class<?> cached = cachedCaptureClass;
        if (cached != null) return cached;

        for (String name : new String[]{
                "android.window.ScreenCaptureInternal",
                "android.window.ScreenCapture",
                "android.view.SurfaceControl"
        }) {
            try {
                Class<?> type = Class.forName(name);
                Class.forName(name + "$DisplayCaptureArgs$Builder");
                cachedCaptureClass = type;
                return type;
            } catch (ClassNotFoundException ignored) { }
        }
        throw new ClassNotFoundException("Platform display capture API unavailable");
    }

    private static Object call(Object receiver, String name, Class<?>[] signature, Object... args) throws Exception {
        Class<?> type = receiver instanceof Class<?> ? (Class<?>) receiver : receiver.getClass();
        Method method = type.getMethod(name, signature);
        method.setAccessible(true);
        return method.invoke(receiver instanceof Class<?> ? null : receiver, args);
    }
}
