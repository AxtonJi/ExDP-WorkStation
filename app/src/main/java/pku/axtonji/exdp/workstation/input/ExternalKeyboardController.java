package pku.axtonji.exdp.workstation.input;

import android.hardware.input.IInputManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.DisplayInfo;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.KeyEventHidden;
import dev.rikka.tools.refine.Refine;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import pku.axtonji.exdp.workstation.State;
import pku.axtonji.exdp.workstation.TouchpadActivity;
import pku.axtonji.exdp.workstation.job.InputRouting;
import pku.axtonji.exdp.workstation.shizuku.ShizukuUtils;
import pku.axtonji.exdp.workstation.shizuku.VirtualHidKeyboard;
import pku.axtonji.exdp.workstation.shizuku.WorkstationServiceBridge;
import rikka.shizuku.Shizuku;

/**
 * Routes keystrokes from {@link Md3HardwareKeyboardView} to the external display as a genuine
 * external USB HID physical keyboard (via {@code /dev/uhid} in {@code ExDPPrivilegedService}),
 * automatically binding the virtual HID device to {@code displayId} so external-keyboard IMEs
 * (Gboard / Chinese IME candidate bars, Shift toggle, Ctrl+Space language switch) work natively on
 * the monitor.
 *
 * <p>Automatically degrades to privileged {@link IInputManager#injectInputEvent} when {@code
 * /dev/uhid} is unavailable (e.g. non-root Shizuku) and to local no-op feedback in Preview mode.
 */
public final class ExternalKeyboardController {
  private static final String TAG = "ExternalKbdController";

  public static final int MOD_LCTRL = 0x01;
  public static final int MOD_LSHIFT = 0x02;
  public static final int MOD_LALT = 0x04;
  public static final int MOD_LMETA = 0x08;
  public static final int MOD_RCTRL = 0x10;
  public static final int MOD_RSHIFT = 0x20;
  public static final int MOD_RALT = 0x40;
  public static final int MOD_RMETA = 0x80;

  public enum BackendMode {
    PREVIEW,
    HID_UHID,
    INPUT_MANAGER_FALLBACK,
    UNAVAILABLE
  }

  public interface StateListener {
    void onBackendChanged(BackendMode mode);

    void onModifierStateChanged(int activeModifiers, int stickyModifiers, boolean capsLock);
  }

  private final IInputManager inputManager;
  private final int displayId;
  private final boolean previewMode;
  private final ExecutorService executor;
  private final Handler mainHandler = new Handler(Looper.getMainLooper());
  private StateListener stateListener;

  private volatile BackendMode backendMode = BackendMode.UNAVAILABLE;
  private volatile boolean hidOpened = false;
  private volatile boolean localHidActive = false;
  private volatile boolean hidBoundToDisplay = false;
  private final VirtualHidKeyboard localHidKeyboard = new VirtualHidKeyboard();

  // Live physical + sticky keyboard state (UI thread owned)
  private int heldModifiers = 0;
  private int stickyModifiers = 0;
  private boolean capsLockOn = false;
  private final Set<Integer> heldHidUsages = new LinkedHashSet<>();

  // Fallback key repeat (only used when not in kernel HID mode; kernel handles repeat in HID mode)
  private Runnable fallbackRepeatRunnable;
  private int fallbackRepeatKeyCode = KeyEvent.KEYCODE_UNKNOWN;
  private int fallbackRepeatCount = 0;

  public ExternalKeyboardController(
      IInputManager inputManager, int displayId, boolean previewMode, ExecutorService executor) {
    this.inputManager = inputManager;
    this.displayId = displayId;
    this.previewMode = previewMode;
    this.executor = executor;
    if (previewMode) {
      this.backendMode = BackendMode.PREVIEW;
    } else if (inputManager != null) {
      this.backendMode = BackendMode.INPUT_MANAGER_FALLBACK;
    }
  }

  public void setStateListener(StateListener listener) {
    this.stateListener = listener;
    notifyBackendChanged();
    notifyModifiersChanged();
  }

  public BackendMode getBackendMode() {
    return backendMode;
  }

  public int getEffectiveModifiers() {
    return heldModifiers | stickyModifiers;
  }

  public int getStickyModifiers() {
    return stickyModifiers;
  }

  public boolean isCapsLockOn() {
    return capsLockOn;
  }

  /** Lazily opens the kernel USB HID keyboard and binds it to the external display. */
  public void ensureStarted() {
    if (previewMode) {
      backendMode = BackendMode.PREVIEW;
      notifyBackendChanged();
      return;
    }
    executor.execute(
        () -> {
          if (State.userService == null && ShizukuUtils.hasPermission()) {
            try {
              Shizuku.peekUserService(State.userServiceArgs, State.userServiceConnection);
              Shizuku.bindUserService(State.userServiceArgs, State.userServiceConnection);
              for (int i = 0; i < 8 && State.userService == null; i++) {
                Thread.sleep(120L);
              }
            } catch (Throwable ignored) {
            }
          }
          if (State.userService != null) {
            try {
              boolean ok = State.userService.isVirtualKeyboardOpen();
              if (!ok) {
                ok = State.userService.openVirtualKeyboard();
              }
              if (ok) {
                hidOpened = true;
                localHidActive = false;
                backendMode = BackendMode.HID_UHID;
                notifyBackendChanged();
                if (!hidBoundToDisplay) {
                  bindVirtualHidToDisplaySync();
                }
                if (inputManager != null) {
                  TouchpadActivity.setFocus(inputManager, displayId);
                }
                return;
              }
            } catch (Throwable e) {
              Log.w(TAG, "openVirtualKeyboard IPC failed: " + e.getMessage());
            }
          }
          if (localHidKeyboard.isOpen() || localHidKeyboard.open()) {
            hidOpened = true;
            localHidActive = true;
            backendMode = BackendMode.HID_UHID;
            notifyBackendChanged();
            if (!hidBoundToDisplay) {
              bindVirtualHidToDisplaySync();
            }
            if (inputManager != null) {
              TouchpadActivity.setFocus(inputManager, displayId);
            }
            return;
          }
          backendMode =
              (inputManager != null)
                  ? BackendMode.INPUT_MANAGER_FALLBACK
                  : BackendMode.UNAVAILABLE;
          notifyBackendChanged();
          if (inputManager != null) {
            TouchpadActivity.setFocus(inputManager, displayId);
          }
        });
  }

  public void focusExternalDisplay() {
    if (previewMode || inputManager == null) return;
    executor.execute(() -> TouchpadActivity.setFocus(inputManager, displayId));
  }

  public void onModifierDown(int modBit, int androidKeyCode) {
    heldModifiers |= modBit;
    if (backendMode == BackendMode.HID_UHID) {
      sendCurrentHidReportAsync();
    } else if (backendMode == BackendMode.INPUT_MANAGER_FALLBACK) {
      injectFallbackKeyAsync(KeyEvent.ACTION_DOWN, androidKeyCode, 0, toAndroidMeta(getEffectiveModifiers()));
    }
    notifyModifiersChanged();
  }

  /**
   * Called on modifier release.
   *
   * @param usedInChord true if any non-modifier key was pressed while this modifier was held.
   * @param allowSticky true for Ctrl/Alt/Meta (one-shot sticky on clean tap); false for Shift (so
   *     clean Shift tap sends pure Shift down+up to toggle Chinese/English in external IMEs).
   */
  public void onModifierUp(int modBit, int androidKeyCode, boolean usedInChord, boolean allowSticky) {
    boolean wasSticky = (stickyModifiers & modBit) != 0;
    heldModifiers &= ~modBit;

    if (!usedInChord && allowSticky) {
      if (wasSticky) {
        stickyModifiers &= ~modBit;
      } else {
        stickyModifiers |= modBit;
      }
    } else if (wasSticky) {
      stickyModifiers &= ~modBit;
    }

    if (backendMode == BackendMode.HID_UHID) {
      // In HID mode, keep physical report reflecting only actually-held modifiers while idle;
      // sticky modifiers are combined right when the next normal key goes down, so tapping Ctrl
      // never traps the OS in a stuck Ctrl state!
      sendHidReportAsync(heldModifiers, snapshotHeldKeys());
    } else if (backendMode == BackendMode.INPUT_MANAGER_FALLBACK) {
      injectFallbackKeyAsync(KeyEvent.ACTION_UP, androidKeyCode, 0, toAndroidMeta(heldModifiers));
    }
    notifyModifiersChanged();
  }

  public void onKeyDown(int hidUsage, int androidKeyCode) {
    if (hidUsage == 0x39) { // CapsLock
      capsLockOn = !capsLockOn;
      notifyModifiersChanged();
    }
    heldHidUsages.add(hidUsage);

    int combinedMods = heldModifiers | stickyModifiers;
    if (backendMode == BackendMode.HID_UHID) {
      sendHidReportAsync(combinedMods, snapshotHeldKeys());
    } else if (backendMode == BackendMode.INPUT_MANAGER_FALLBACK) {
      int meta = toAndroidMeta(combinedMods);
      injectFallbackKeyAsync(KeyEvent.ACTION_DOWN, androidKeyCode, 0, meta);
      startFallbackRepeat(androidKeyCode, meta);
    }
  }

  public void onKeyUp(int hidUsage, int androidKeyCode) {
    boolean wasHeld = heldHidUsages.remove(hidUsage);
    int combinedMods = heldModifiers | stickyModifiers;
    boolean hadSticky = stickyModifiers != 0;
    if (wasHeld && hadSticky) {
      stickyModifiers = 0;
      notifyModifiersChanged();
    }

    if (backendMode == BackendMode.HID_UHID) {
      sendHidReportAsync(heldModifiers, snapshotHeldKeys());
    } else if (backendMode == BackendMode.INPUT_MANAGER_FALLBACK) {
      stopFallbackRepeat();
      injectFallbackKeyAsync(KeyEvent.ACTION_UP, androidKeyCode, 0, toAndroidMeta(combinedMods));
    }
  }

  /** Triggers external-keyboard IME switch (Ctrl+Space or Meta+Space on long press). */
  public void triggerImeSwitch(boolean useMetaSpace) {
    int modBit = useMetaSpace ? MOD_LMETA : MOD_LCTRL;
    int androidMeta =
        useMetaSpace
            ? (KeyEvent.META_META_ON | KeyEvent.META_META_LEFT_ON)
            : (KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON);
    if (backendMode == BackendMode.HID_UHID) {
      executor.execute(
          () -> {
            if (!hidOpened) return;
            try {
              if (inputManager != null) {
                TouchpadActivity.setFocus(inputManager, displayId);
              }
              if (localHidActive) {
                localHidKeyboard.sendReport(modBit, new byte[] {0x2C});
                Thread.sleep(32L);
                localHidKeyboard.sendReport(0, new byte[0]);
              } else if (State.userService != null) {
                State.userService.sendVirtualKeyboardReport(modBit, new byte[] {0x2C});
                Thread.sleep(32L);
                State.userService.sendVirtualKeyboardReport(0, new byte[0]);
              }
            } catch (Throwable e) {
              Log.w(TAG, "triggerImeSwitch HID failed: " + e.getMessage());
            }
          });
    } else if (backendMode == BackendMode.INPUT_MANAGER_FALLBACK) {
      executor.execute(
          () -> {
            injectFallbackKeySync(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE, 0, androidMeta);
            injectFallbackKeySync(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SPACE, 0, androidMeta);
          });
    }
  }

  /** Releases all currently held/sticky keys immediately (e.g. on 3-finger swipe down or pause). */
  public void releaseAllKeys() {
    stopFallbackRepeat();
    heldModifiers = 0;
    stickyModifiers = 0;
    heldHidUsages.clear();
    notifyModifiersChanged();
    if (backendMode == BackendMode.HID_UHID && hidOpened) {
      sendHidReportAsync(0, new byte[0]);
    }
  }

  /** Permanently closes the kernel HID device when TouchpadActivity exits. */
  public void destroy() {
    stopFallbackRepeat();
    heldModifiers = 0;
    stickyModifiers = 0;
    heldHidUsages.clear();
    if (localHidActive) {
      localHidActive = false;
      localHidKeyboard.close();
    }
    if (hidOpened && State.userService != null) {
      hidOpened = false;
      hidBoundToDisplay = false;
      try {
        State.userService.closeVirtualKeyboard();
      } catch (Throwable ignored) {
      }
    }
    hidOpened = false;
    hidBoundToDisplay = false;
  }

  private byte[] snapshotHeldKeys() {
    List<Byte> list = new ArrayList<>(6);
    for (Integer usage : heldHidUsages) {
      if (list.size() >= 6) break;
      if (usage != null && usage > 0) {
        list.add((byte) (usage & 0xFF));
      }
    }
    byte[] out = new byte[list.size()];
    for (int i = 0; i < list.size(); i++) {
      out[i] = list.get(i);
    }
    return out;
  }

  private void sendCurrentHidReportAsync() {
    sendHidReportAsync(heldModifiers | stickyModifiers, snapshotHeldKeys());
  }

  private void sendHidReportAsync(int modifiers, byte[] keys) {
    executor.execute(
        () -> {
          if (!hidOpened) return;
          if (localHidActive) {
            localHidKeyboard.sendReport(modifiers, keys);
            return;
          }
          if (State.userService == null) return;
          try {
            if (!State.userService.sendVirtualKeyboardReport(modifiers, keys)) {
              // Attempt automatic reopen once if privileged service restarted
              if (State.userService.openVirtualKeyboard()) {
                hidBoundToDisplay = false;
                bindVirtualHidToDisplaySync();
                State.userService.sendVirtualKeyboardReport(modifiers, keys);
              }
            }
          } catch (Throwable e) {
            Log.w(TAG, "sendVirtualKeyboardReport failed: " + e.getMessage());
          }
        });
  }

  private void bindVirtualHidToDisplaySync() {
    if (inputManager == null || displayId <= 0) return;
    try {
      DisplayInfo displayInfo =
          WorkstationServiceBridge.getDisplayManager().getDisplayInfo(displayId);
      if (displayInfo == null || displayInfo.uniqueId == null) return;

      // Immediately associate the known UHID phys port so routing works even before descriptor lookup.
      try {
        inputManager.removeUniqueIdAssociation(VirtualHidKeyboard.DEVICE_PHYS);
        inputManager.addUniqueIdAssociation(
            VirtualHidKeyboard.DEVICE_PHYS, String.valueOf(displayInfo.uniqueId));
      } catch (Throwable ignored) {
      }

      for (int attempt = 0; attempt < 8; attempt++) {
        int[] ids = inputManager.getInputDeviceIds();
        if (ids != null) {
          for (int id : ids) {
            InputDevice dev = inputManager.getInputDevice(id);
            if (dev != null && VirtualHidKeyboard.DEVICE_NAME.equals(dev.getName())) {
              Map<String, String> portMap = InputRouting.getInputDeviceDescriptorToPortMap();
              InputRouting.bindInputToDisplay(displayInfo, dev, inputManager, portMap);
              hidBoundToDisplay = true;
              State.log(
                  "Virtual HID keyboard bound to display "
                      + displayId
                      + " (deviceId="
                      + dev.getId()
                      + ")");
              return;
            }
          }
        }
        Thread.sleep(130L);
      }
    } catch (Throwable e) {
      Log.w(TAG, "bindVirtualHidToDisplay failed: " + e.getMessage());
    }
  }

  private void startFallbackRepeat(int androidKeyCode, int metaState) {
    stopFallbackRepeat();
    fallbackRepeatKeyCode = androidKeyCode;
    fallbackRepeatCount = 0;
    fallbackRepeatRunnable =
        new Runnable() {
          @Override
          public void run() {
            if (fallbackRepeatKeyCode != androidKeyCode) return;
            fallbackRepeatCount++;
            injectFallbackKeyAsync(
                KeyEvent.ACTION_DOWN, androidKeyCode, fallbackRepeatCount, metaState);
            mainHandler.postDelayed(this, 55L);
          }
        };
    mainHandler.postDelayed(fallbackRepeatRunnable, 380L);
  }

  private void stopFallbackRepeat() {
    if (fallbackRepeatRunnable != null) {
      mainHandler.removeCallbacks(fallbackRepeatRunnable);
      fallbackRepeatRunnable = null;
    }
    fallbackRepeatKeyCode = KeyEvent.KEYCODE_UNKNOWN;
    fallbackRepeatCount = 0;
  }

  private void injectFallbackKeyAsync(int action, int keyCode, int repeat, int metaState) {
    executor.execute(() -> injectFallbackKeySync(action, keyCode, repeat, metaState));
  }

  private void injectFallbackKeySync(int action, int keyCode, int repeat, int metaState) {
    if (inputManager == null || keyCode == KeyEvent.KEYCODE_UNKNOWN) return;
    try {
      TouchpadActivity.setFocus(inputManager, displayId);
      long now = SystemClock.uptimeMillis();
      KeyEvent ev =
          new KeyEvent(
              now,
              now,
              action,
              keyCode,
              repeat,
              metaState,
              KeyCharacterMap.VIRTUAL_KEYBOARD,
              0,
              0,
              InputDevice.SOURCE_KEYBOARD);
      KeyEventHidden hidden = Refine.unsafeCast(ev);
      hidden.setDisplayId(displayId);
      inputManager.injectInputEvent(ev, TouchpadActivity.INJECT_INPUT_EVENT_MODE_ASYNC);
    } catch (Throwable e) {
      Log.w(TAG, "fallback key inject failed: " + e.getMessage());
    }
  }

  private int toAndroidMeta(int hidMods) {
    int meta = 0;
    if ((hidMods & MOD_LCTRL) != 0) meta |= KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON;
    if ((hidMods & MOD_RCTRL) != 0) meta |= KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_RIGHT_ON;
    if ((hidMods & MOD_LSHIFT) != 0) meta |= KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON;
    if ((hidMods & MOD_RSHIFT) != 0) meta |= KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_RIGHT_ON;
    if ((hidMods & MOD_LALT) != 0) meta |= KeyEvent.META_ALT_ON | KeyEvent.META_ALT_LEFT_ON;
    if ((hidMods & MOD_RALT) != 0) meta |= KeyEvent.META_ALT_ON | KeyEvent.META_ALT_RIGHT_ON;
    if ((hidMods & MOD_LMETA) != 0) meta |= KeyEvent.META_META_ON | KeyEvent.META_META_LEFT_ON;
    if ((hidMods & MOD_RMETA) != 0) meta |= KeyEvent.META_META_ON | KeyEvent.META_META_RIGHT_ON;
    if (capsLockOn) meta |= KeyEvent.META_CAPS_LOCK_ON;
    return meta;
  }

  private void notifyBackendChanged() {
    StateListener l = stateListener;
    if (l != null) {
      BackendMode m = backendMode;
      mainHandler.post(() -> l.onBackendChanged(m));
    }
  }

  private void notifyModifiersChanged() {
    StateListener l = stateListener;
    if (l != null) {
      int active = getEffectiveModifiers();
      int sticky = stickyModifiers;
      boolean caps = capsLockOn;
      mainHandler.post(() -> l.onModifierStateChanged(active, sticky, caps));
    }
  }
}
