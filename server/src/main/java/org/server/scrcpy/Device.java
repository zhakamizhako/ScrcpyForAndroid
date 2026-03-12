package org.server.scrcpy;

import org.server.scrcpy.device.Point;
import android.os.Build;
import android.os.RemoteException;
import android.view.IRotationWatcher;
import android.view.InputEvent;

import org.server.scrcpy.wrappers.InputManager;
import org.server.scrcpy.wrappers.ServiceManager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

public final class Device {

    // private final ServiceManager serviceManager = new ServiceManager();
    private ScreenInfo screenInfo;
    private RotationListener rotationListener;
    private int displayId;

    public Device(Options options) {
        this.displayId = options.getDisplayId();
        screenInfo = computeScreenInfo(options.getMaxSize(), options.getDisplayId());
        registerRotationWatcher(new IRotationWatcher.Stub() {
            @Override
            public void onRotationChanged(int rotation) throws RemoteException {
                synchronized (Device.this) {
                    screenInfo = screenInfo.withRotation(rotation);

                    // notify
                    if (rotationListener != null) {
                        rotationListener.onRotationChanged(rotation);
                    }
                }
            }
        });
    }

    public static String getDeviceName() {
        return Build.MODEL;
    }

    public synchronized ScreenInfo getScreenInfo() {
        return screenInfo;
    }

    public int getDisplayId() {
        return displayId;
    }

    @SuppressWarnings("checkstyle:MagicNumber")
    private ScreenInfo computeScreenInfo(int maxSize, int displayId) {
        // Compute the video size and the padding of the content inside this video.
        // Principle:
        // - scale down the great side of the screen to maxSize (if necessary);
        // - scale down the other side so that the aspect ratio is preserved;
        // - round this value to the nearest multiple of 8 (H.264 only accepts multiples of 8)
        DisplayInfo displayInfo = displayId == 0
                ? ServiceManager.getDisplayManager().getDisplayInfo()
                : ServiceManager.getDisplayManager().getDisplayInfo(displayId);
        boolean rotated = (displayInfo.getRotation() & 1) != 0;
        Size deviceSize = displayInfo.getSize();
        int w = deviceSize.getWidth() & ~7; // in case it's not a multiple of 8
        int h = deviceSize.getHeight() & ~7;
        if (maxSize > 0) {
            if (BuildConfig.DEBUG && maxSize % 8 != 0) {
                throw new AssertionError("Max size must be a multiple of 8");
            }
            boolean portrait = h > w;
            int major = portrait ? h : w;
            int minor = portrait ? w : h;
            if (major > maxSize) {
                int minorExact = minor * maxSize / major;
                // +4 to round the value to the nearest multiple of 8
                minor = (minorExact + 4) & ~7;
                major = maxSize;
            }
            w = portrait ? minor : major;
            h = portrait ? major : minor;
        }
        Size videoSize = new Size(w, h);
        return new ScreenInfo(deviceSize, videoSize, rotated);
    }

    public Point getPhysicalPoint(Position position) {
        @SuppressWarnings("checkstyle:HiddenField") // it hides the field on purpose, to read it with a lock
                ScreenInfo screenInfo = getScreenInfo(); // read with synchronization
        Size videoSize = screenInfo.getVideoSize();
        Size clientVideoSize = position.getScreenSize();
        if (!videoSize.equals(clientVideoSize)) {
            // The client sends a click relative to a video with wrong dimensions,
            // the device may have been rotated since the event was generated, so ignore the event
            return null;
        }
        Size deviceSize = screenInfo.getDeviceSize();
        Point point = position.getPoint();
        int scaledX = point.getX() * deviceSize.getWidth() / videoSize.getWidth();
        int scaledY = point.getY() * deviceSize.getHeight() / videoSize.getHeight();
        return new Point(scaledX, scaledY);
    }

    public boolean injectInputEvent(InputEvent inputEvent, int mode) {
        return injectInputEvent(inputEvent, mode, displayId);
    }

    public boolean injectInputEvent(InputEvent inputEvent, int mode, int targetDisplayId) {
        if (targetDisplayId == 0) {
            // For default display, use the original simple injection path
            return ServiceManager.getInputManager().injectInputEvent(inputEvent, mode);
        }
        // For non-default displays, set displayId and use display-aware injection
        setInputEventDisplayId(inputEvent, targetDisplayId);
        return ServiceManager.getInputManager().injectInputEvent(inputEvent, targetDisplayId, mode);
    }

    private static void setInputEventDisplayId(InputEvent event, int displayId) {
        // Try the @hide setDisplayId() method first (same as what `input -d` uses)
        try {
            Method m = InputEvent.class.getDeclaredMethod("setDisplayId", int.class);
            m.setAccessible(true);
            m.invoke(event, displayId);
            return;
        } catch (Exception ignored) {
        }
        // Fall back to direct field access
        try {
            Field field = InputEvent.class.getDeclaredField("mDisplayId");
            field.setAccessible(true);
            field.setInt(event, displayId);
        } catch (Exception e) {
            Ln.w("Could not set displayId on input event: " + e);
        }
    }

    public boolean isScreenOn() {
        return ServiceManager.getPowerManager().isScreenOn();
    }

    public void registerRotationWatcher(IRotationWatcher rotationWatcher) {
        ServiceManager.getWindowManager().registerRotationWatcher(rotationWatcher);
    }

    public synchronized void setRotationListener(RotationListener rotationListener) {
        this.rotationListener = rotationListener;
    }

    public Point NewgetPhysicalPoint(Point point) {
        @SuppressWarnings("checkstyle:HiddenField") // it hides the field on purpose, to read it with a lock
                ScreenInfo screenInfo = getScreenInfo(); // read with synchronization
        Size videoSize = screenInfo.getVideoSize();
//        Size clientVideoSize = position.getScreenSize();

        Size deviceSize = screenInfo.getDeviceSize();
//        Point point = position.getPoint();
        int scaledX = point.getX() * deviceSize.getWidth() / videoSize.getWidth();
        int scaledY = point.getY() * deviceSize.getHeight() / videoSize.getHeight();
        return new Point(scaledX, scaledY);
    }


    public interface RotationListener {
        void onRotationChanged(int rotation);
    }

}
