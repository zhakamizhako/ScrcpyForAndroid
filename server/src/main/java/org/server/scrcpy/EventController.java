package org.server.scrcpy;

import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.util.Pair;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;

import org.server.scrcpy.model.ControlPacket;
import org.server.scrcpy.model.MediaPacket;
import org.server.scrcpy.wrappers.InputManager;
import org.server.scrcpy.control.PointersState;
import org.server.scrcpy.control.Pointer;
import org.server.scrcpy.device.Point;

import java.io.IOException;


public class EventController {

    private final Device device;
    private final DroidConnection connection;
    private final MotionEvent.PointerProperties[] pointerProperties = new MotionEvent.PointerProperties[PointersState.MAX_POINTERS];
    private final MotionEvent.PointerCoords[] pointerCoords = new MotionEvent.PointerCoords[PointersState.MAX_POINTERS];
    private long lastMouseDown;

    private final PointersState pointersState = new PointersState();

    private float then;
    private boolean hit = false;
    private boolean proximity = false;

    public EventController(Device device, DroidConnection connection) {
        this.device = device;
        this.connection = connection;
        initPointers();
    }

    private void setPointerCoords(Point point) {
        MotionEvent.PointerCoords coords = pointerCoords[0];
        coords.x = point.getX();
        coords.y = point.getY();
    }

    private void setScroll(int hScroll, int vScroll) {
        MotionEvent.PointerCoords coords = pointerCoords[0];
        coords.setAxisValue(MotionEvent.AXIS_HSCROLL, hScroll);
        coords.setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll);
    }

    private void initPointers() {
        for (int i = 0; i < PointersState.MAX_POINTERS; ++i) {
            MotionEvent.PointerProperties props = new MotionEvent.PointerProperties();
            props.toolType = MotionEvent.TOOL_TYPE_FINGER;

            MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
            coords.orientation = 0;
            coords.size = 0;

            pointerProperties[i] = props;
            pointerCoords[i] = coords;
        }
    }

    private int[] controlByteToIntArray(byte[] buf) {
        final int[] array = new int[buf.length / 4];
        for (int i = 0; i < array.length; i++)
            array[i] = (((int) (buf[i * 4]) << 24) & 0xFF000000) |
                    (((int) (buf[i * 4 + 1]) << 16) & 0xFF0000) |
                    (((int) (buf[i * 4 + 2]) << 8) & 0xFF00) |
                    ((int) (buf[i * 4 + 3]) & 0xFF);
        return array;
    }

    private void injectControlEvenv(byte[] buf) {
        int[] buffer = controlByteToIntArray(buf);

        long now = SystemClock.uptimeMillis();
        if (buffer[2] == 0 && buffer[3] == 0) {
            if (buffer[0] == 28) {
                proximity = true;
            } else if (buffer[0] == 29) {
                proximity = false;
            } else {
                injectKeycode(buffer[0]);
            }
        } else {
            int action = buffer[0];
            if (action == MotionEvent.ACTION_UP && (!device.isScreenOn() || proximity)) {
                if (hit) {
                    if (now - then < 250) {
                        then = 0;
                        hit = false;
                        injectKeycode(KeyEvent.KEYCODE_POWER);
                    } else {
                        then = now;
                    }
                } else {
                    hit = true;
                    then = now;
                }

            } else {
                Point point = new Point(buffer[2], buffer[3]);
                Point newpoint = device.NewgetPhysicalPoint(point);
                injectTouch(action, buffer[4], newpoint, buffer[1]);
            }
        }
    }

    public void control() throws IOException {
        // on start, turn screen on
        turnScreenOn();

        while (true) {
            //           handleEvent();
            MediaPacket mediaPacket = connection.NewReceiveEvent();
            if (mediaPacket != null) {
                switch (mediaPacket.type) {
                    case CONTROL:
                        injectControlEvenv(((ControlPacket) mediaPacket).data);
                        break;
                    case COMMAND:
                        // TODO 实现额外的命令或方法
                        break;
                }
            }
        }
    }


    /**
     * 为尽快支持多点触控，暂时去除原版 scrcpy 中的鼠标按下功能，可能导致鼠标控制出现问题
     * TODO： 后续需要参照原版 scrcpy 实现鼠标操作
     * 详情参考：scrcpy/server/src/main/java/com/genymobile/scrcpy/control/Controller.java
     */
    private boolean injectTouch(int action, long pointerId, Point point, int button) {
        long now = SystemClock.uptimeMillis();

        int pointerIndex = pointersState.getPointerIndex(pointerId);
        if (pointerIndex == -1) {
            Ln.w("Too many pointers for touch event");
            return false;
        }
        Pointer pointer = pointersState.get(pointerIndex);
        pointer.setPoint(point);
        pointer.setPressure(1.0f);

        pointerProperties[pointerIndex].toolType = MotionEvent.TOOL_TYPE_FINGER;
        int source = InputDevice.SOURCE_TOUCHSCREEN;

        boolean pointerUp = action == MotionEvent.ACTION_UP;
        int actionType = action & MotionEvent.ACTION_MASK;
        if (actionType == MotionEvent.ACTION_POINTER_UP) {
            pointerUp = true;
        }
        pointer.setUp(pointerUp);

        int pointerCount = pointersState.update(pointerProperties, pointerCoords);
        if (pointerCount == 1) {
            if (action == MotionEvent.ACTION_DOWN) {
                lastMouseDown = now;
            }
        } else {
            // secondary pointers must use ACTION_POINTER_* ORed with the pointerIndex
            if (action == MotionEvent.ACTION_UP || actionType == MotionEvent.ACTION_POINTER_UP) {
                action = MotionEvent.ACTION_POINTER_UP | (pointerIndex << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
            } else if (action == MotionEvent.ACTION_DOWN || actionType == MotionEvent.ACTION_POINTER_DOWN) {
                action = MotionEvent.ACTION_POINTER_DOWN | (pointerIndex << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
            }
        }

        MotionEvent event = MotionEvent.obtain(lastMouseDown, now, action, pointerCount, pointerProperties, pointerCoords, 0, button, 1f, 1f,
                0, 0, source, 0);

        return injectEvent(event);
    }

    private boolean injectKeyEvent(int action, int keyCode, int repeat, int metaState) {
        long now = SystemClock.uptimeMillis();
        KeyEvent event = new KeyEvent(now, now, action, keyCode, repeat, metaState, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0,
                InputDevice.SOURCE_KEYBOARD);
        return injectEvent(event);
    }

    private boolean injectKeycode(int keyCode) {
        return injectKeyEvent(KeyEvent.ACTION_DOWN, keyCode, 0, 0)
                && injectKeyEvent(KeyEvent.ACTION_UP, keyCode, 0, 0);
    }

    private boolean injectEvent(InputEvent event) {
        return device.injectInputEvent(event, InputManager.INJECT_INPUT_EVENT_MODE_ASYNC);
    }

    private boolean turnScreenOn() {
        return device.isScreenOn() || injectKeycode(KeyEvent.KEYCODE_POWER);
    }

}
