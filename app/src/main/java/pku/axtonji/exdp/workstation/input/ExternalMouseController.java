package pku.axtonji.exdp.workstation.input;

import android.hardware.input.IInputManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.DisplayInfo;
import android.view.InputDevice;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import pku.axtonji.exdp.workstation.State;
import pku.axtonji.exdp.workstation.TouchpadActivity;
import pku.axtonji.exdp.workstation.job.InputRouting;
import pku.axtonji.exdp.workstation.shizuku.ShizukuUtils;
import pku.axtonji.exdp.workstation.shizuku.VirtualHidMouse;
import pku.axtonji.exdp.workstation.shizuku.WorkstationServiceBridge;
import rikka.shizuku.Shizuku;

/**
 * Drives the external display with a genuine kernel-level USB HID mouse ({@link VirtualHidMouse})
 * bound to {@code displayId} so Android renders its authentic native system cursor (automatic
 * I-beam text cursor, link hand pointer, window resize arrows, and native Material styling).
 */
public final class ExternalMouseController {
  private static final String TAG = "ExternalMouseCtrl";

  public interface StateListener {
    void onNativeSystemCursorChanged(boolean active);
  }

  private final IInputManager inputManager;
  private final int displayId;
  private final ExecutorService executor;
  private final Handler mainHandler = new Handler(Looper.getMainLooper());
  private final VirtualHidMouse localHidMouse = new VirtualHidMouse();

  private StateListener listener;
  private volatile boolean active = false;
  private volatile boolean localHidActive = false;
  private volatile boolean destroyed = false;

  // Held buttons mask (protected via executor thread + volatile snapshot)
  private volatile int heldButtons = 0;

  // Sub-pixel remainders for butter-smooth low-speed tracking and scrolling
  private float remX = 0f;
  private float remY = 0f;
  private float remScrollV = 0f;
  private float remScrollH = 0f;

  public ExternalMouseController(
      IInputManager inputManager, int displayId, ExecutorService executor) {
    this.inputManager = inputManager;
    this.displayId = displayId;
    this.executor = executor;
  }

  public void setStateListener(StateListener listener) {
    this.listener = listener;
  }

  public boolean isActive() {
    return active && !destroyed;
  }

  /** Opens /dev/uhid virtual mouse, binds it to {@code displayId}, and wakes the system cursor. */
  public void startAsync() {
    if (destroyed || inputManager == null || displayId <= 0) {
      return;
    }
    executor.execute(
        () -> {
          if (destroyed) return;
          preBindPortToDisplaySync();

          if (State.userService == null && ShizukuUtils.hasPermission()) {
            try {
              Shizuku.peekUserService(State.userServiceArgs, State.userServiceConnection);
              Shizuku.bindUserService(State.userServiceArgs, State.userServiceConnection);
              for (int i = 0; i < 8 && State.userService == null && !destroyed; i++) {
                Thread.sleep(100L);
              }
            } catch (Throwable ignored) {
            }
          }

          boolean opened = false;
          boolean usingLocal = false;
          if (State.userService != null) {
            try {
              opened = State.userService.isVirtualMouseOpen();
              if (!opened) {
                opened = State.userService.openVirtualMouse();
              }
            } catch (Throwable e) {
              Log.w(TAG, "openVirtualMouse IPC failed: " + e.getMessage());
            }
          }
          if (!opened && !destroyed) {
            if (localHidMouse.isOpen() || localHidMouse.open()) {
              opened = true;
              usingLocal = true;
            }
          }
          if (!opened || destroyed) {
            notifyActive(false);
            return;
          }

          localHidActive = usingLocal;
          boolean bound = bindDeviceToDisplaySync();
          Log.i(TAG, "Virtual HID mouse opened (local=" + usingLocal + ", bound=" + bound + ")");
          if (destroyed) return;

          active = true;
          notifyActive(true);

          // Wake Android's native PointerController on the external display immediately
          TouchpadActivity.setFocus(inputManager, displayId);
          sendReportSync(0, 1, 0, 0, 0);
          sendReportSync(0, -1, 0, 0, 0);
        });
  }

  public void move(float dx, float dy) {
    if (!isActive()) return;
    remX += dx;
    remY += dy;
    int ix = (int) remX;
    int iy = (int) remY;
    if (ix == 0 && iy == 0) return;
    remX -= ix;
    remY -= iy;
    final int buttons = heldButtons;
    executor.execute(() -> sendReportSync(buttons, ix, iy, 0, 0));
  }

  public void leftClick() {
    if (!isActive()) return;
    clickButtonAsync(VirtualHidMouse.BUTTON_LEFT);
  }

  public void rightClick() {
    if (!isActive()) return;
    clickButtonAsync(VirtualHidMouse.BUTTON_RIGHT);
  }

  public void setLeftButtonDown(boolean down) {
    if (!isActive()) return;
    if (down) {
      heldButtons |= VirtualHidMouse.BUTTON_LEFT;
    } else {
      heldButtons &= ~VirtualHidMouse.BUTTON_LEFT;
    }
    final int buttons = heldButtons;
    executor.execute(() -> sendReportSync(buttons, 0, 0, 0, 0));
  }

  public void scroll(float hScroll, float vScroll) {
    if (!isActive()) return;
    remScrollV += vScroll;
    remScrollH += hScroll;
    int iv = (int) remScrollV;
    int ih = (int) remScrollH;
    if (iv == 0 && ih == 0) return;
    remScrollV -= iv;
    remScrollH -= ih;
    final int buttons = heldButtons;
    executor.execute(() -> sendReportSync(buttons, 0, 0, iv, ih));
  }

  public void destroy() {
    destroyed = true;
    boolean wasActive = active;
    active = false;
    heldButtons = 0;
    if (!wasActive && !localHidActive) return;

    Runnable cleanup =
        () -> {
          try {
            if (localHidActive) {
              localHidMouse.close();
            } else if (State.userService != null) {
              State.userService.sendVirtualMouseReport(0, 0, 0, 0, 0);
              State.userService.closeVirtualMouse();
            }
          } catch (Throwable ignored) {
          }
        };
    try {
      if (!executor.isShutdown()) {
        executor.execute(cleanup);
      } else {
        new Thread(cleanup, "ExDP-Mouse-Close").start();
      }
    } catch (Throwable ignored) {
      new Thread(cleanup, "ExDP-Mouse-Close").start();
    }
  }

  private void clickButtonAsync(int buttonMask) {
    executor.execute(
        () -> {
          int downMask = heldButtons | buttonMask;
          sendReportSync(downMask, 0, 0, 0, 0);
          try {
            Thread.sleep(16L);
          } catch (InterruptedException ignored) {
          }
          sendReportSync(heldButtons, 0, 0, 0, 0);
        });
  }

  private void sendReportSync(int buttons, int dx, int dy, int vWheel, int hWheel) {
    if (destroyed) return;
    try {
      if (localHidActive) {
        localHidMouse.sendReport(buttons, dx, dy, vWheel, hWheel);
      } else if (State.userService != null) {
        boolean ok = State.userService.sendVirtualMouseReport(buttons, dx, dy, vWheel, hWheel);
        if (!ok && State.userService.openVirtualMouse()) {
          bindDeviceToDisplaySync();
          State.userService.sendVirtualMouseReport(buttons, dx, dy, vWheel, hWheel);
        }
      }
    } catch (Throwable e) {
      Log.w(TAG, "sendReportSync failed: " + e.getMessage());
    }
  }

  private void preBindPortToDisplaySync() {
    try {
      DisplayInfo displayInfo =
          WorkstationServiceBridge.getDisplayManager().getDisplayInfo(displayId);
      if (displayInfo == null || displayInfo.uniqueId == null) return;
      inputManager.removeUniqueIdAssociation(VirtualHidMouse.DEVICE_PHYS);
      inputManager.addUniqueIdAssociation(
          VirtualHidMouse.DEVICE_PHYS, String.valueOf(displayInfo.uniqueId));
    } catch (Throwable ignored) {
    }
  }

  private boolean bindDeviceToDisplaySync() {
    try {
      DisplayInfo displayInfo =
          WorkstationServiceBridge.getDisplayManager().getDisplayInfo(displayId);
      if (displayInfo == null || displayInfo.uniqueId == null) return false;

      preBindPortToDisplaySync();
      for (int attempt = 0; attempt < 10 && !destroyed; attempt++) {
        int[] ids = inputManager.getInputDeviceIds();
        if (ids != null) {
          for (int id : ids) {
            InputDevice dev = inputManager.getInputDevice(id);
            if (dev != null && VirtualHidMouse.DEVICE_NAME.equals(dev.getName())) {
              Map<String, String> portMap = InputRouting.getInputDeviceDescriptorToPortMap();
              InputRouting.bindInputToDisplay(displayInfo, dev, inputManager, portMap);
              State.log(
                  "Virtual HID mouse bound to display "
                      + displayId
                      + " (deviceId="
                      + dev.getId()
                      + ")");
              return true;
            }
          }
        }
        Thread.sleep(100L);
      }
    } catch (Throwable e) {
      Log.w(TAG, "bindDeviceToDisplaySync failed: " + e.getMessage());
    }
    return false;
  }

  private void notifyActive(boolean isActive) {
    StateListener l = listener;
    if (l != null) {
      mainHandler.post(() -> l.onNativeSystemCursorChanged(isActive));
    }
  }
}
