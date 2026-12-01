package android.hardware.input;

import android.view.InputDevice;
import android.view.InputEvent;

interface IInputManager {
    InputDevice getInputDevice(int deviceId);
    int[] getInputDeviceIds();
    boolean hasKeys(int deviceId, int sourceMask, in int[] keyCodes, out boolean[] keyExists);
    void tryPointerSpeed(int speed);
    boolean injectInputEvent(in InputEvent ev, int mode);
}
