package pku.axtonji.exdp.workstation.job;

import android.content.Context;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.util.DisplayMetrics;
import android.view.Display;
import pku.axtonji.exdp.workstation.Pref;
import pku.axtonji.exdp.workstation.PureBlackActivity;
import pku.axtonji.exdp.workstation.R;
import pku.axtonji.exdp.workstation.State;
import pku.axtonji.exdp.workstation.shizuku.WorkstationServiceBridge;
import pku.axtonji.exdp.workstation.shizuku.ShizukuUtils;

public class DisplayMonitor {
  private static boolean registered = false;
  private static DisplayManager trackedDisplayManager;
  private static final java.util.concurrent.ExecutorService OVERLAY_EXEC =
      java.util.concurrent.Executors.newSingleThreadExecutor();

  public static void init(DisplayManager displayManager) {
    trackedDisplayManager = displayManager;
    if (registered) {
      syncExternalStatusBarFlush();
      return;
    }
    registered = true;
    for (Display display : displayManager.getDisplays()) {
      handleNewDisplay(display);
    }
    syncExternalStatusBarFlush();
    displayManager.registerDisplayListener(
        new DisplayManager.DisplayListener() {
          @Override
          public void onDisplayAdded(int displayId) {
            State.log("display added, displayId: " + displayId);
            Display display = displayManager.getDisplay(displayId);
            if (display != null) {
              handleNewDisplay(display);
            }
            syncExternalStatusBarFlush();
          }

          @Override
          public void onDisplayRemoved(int displayId) {
            State.log("display removed, displayId: " + displayId);
            if (State.floatingButtonService != null) {
              State.floatingButtonService.onDisplayRemoved(displayId);
            }
            if (!hasConnectedExternalDisplay(trackedDisplayManager)) {
              unplugVirtualHidDevicesAsync();
            }
            syncExternalStatusBarFlush();
            Context context = State.currentActivity.get();
            if (context != null) {
              State.reconcileLastSingleAppDisplay(context);
              State.refreshUI();
            }
          }

          @Override
          public void onDisplayChanged(int displayId) {
            if (State.floatingButtonService != null) {
              State.floatingButtonService.onDisplayChanged(displayId);
            }
          }
        },
        null);
  }

  public static boolean hasConnectedExternalDisplay(DisplayManager dm) {
    if (dm == null) return false;
    for (Display d : dm.getDisplays()) {
      int id = d.getDisplayId();
      if (id != Display.DEFAULT_DISPLAY
          && id != State.managedVirtualDisplayHostDisplayId
          && id != State.mirrorDisplayId) {
        return true;
      }
    }
    return false;
  }

  public static void unplugVirtualHidDevicesAsync() {
    OVERLAY_EXEC.execute(
        () -> {
          try {
            if (State.userService != null) {
              State.userService.closeVirtualMouse();
              State.userService.closeVirtualKeyboard();
              State.log("Unplugged virtual HID keyboard & mouse after external display disconnect");
            }
          } catch (Throwable ignored) {
          }
          try {
            if (ShizukuUtils.hasPermission()) {
              android.hardware.input.IInputManager im = WorkstationServiceBridge.getInputManager();
              if (im != null) {
                im.removeUniqueIdAssociation(
                    pku.axtonji.exdp.workstation.shizuku.VirtualHidMouse.DEVICE_PHYS);
                im.removeUniqueIdAssociation(
                    pku.axtonji.exdp.workstation.shizuku.VirtualHidKeyboard.DEVICE_PHYS);
              }
            }
          } catch (Throwable ignored) {
          }
        });
  }

  public static void syncExternalStatusBarFlush() {
    // Native sw600dp RRO overlays only affect external displays (sw600dp+) and leave the
    // built-in phone screen untouched, so they are managed explicitly by the user inside
    // DesktopAppCompatSheet and must not be auto-disabled on display events.
  }

  private static void handleNewDisplay(Display display) {
    if (display.getDisplayId() == Display.DEFAULT_DISPLAY) {
      return;
    }
    Context context = State.currentActivity.get();
    if (context == null) {
      return;
    }
    handleAutoScreenOff(context);
    handleAutoOpenLastApp(context, display);
  }

  private static void handleAutoScreenOff(Context context) {
    if (!Pref.getAutoScreenOff()) return;
    Intent intent = new Intent(context, PureBlackActivity.class);
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    context.startActivity(intent);
  }

  private static void handleAutoOpenLastApp(Context context, Display display) {
    boolean autoManagedVirtualDisplay = Pref.getAutoManagedVirtualDisplay(display.getName());
    if (ShizukuUtils.hasPermission()
        && (autoManagedVirtualDisplay
            || display.getDisplayId() == State.managedVirtualDisplayHostDisplayId)) {
      new Handler()
          .postDelayed(
              () -> {
                DisplayMetrics metrics = new DisplayMetrics();
                display.getMetrics(metrics);
                State.startNewJob(
                    new PresentManagedVirtualDisplay(
                        display,
                        new VirtualDisplayArgs(
                            context.getString(R.string.managed_virtual_display_name),
                            display.getWidth(),
                            display.getHeight(),
                            (int) display.getRefreshRate(),
                            metrics.densityDpi,
                            Pref.getRotatesWithContent())));
              },
              500);
      return;
    }
    boolean autoOpen = Pref.getAutoOpenLastApp(display.getName());
    if (!autoOpen) {
      return;
    }
    String lastPackageName = Pref.getLastPackageName();
    if (lastPackageName == null) {
      return;
    }
    State.log("auto-launching " + lastPackageName + " on display " + display.getName());
    new Handler()
        .postDelayed(
            () -> {
              WorkstationServiceBridge.launchPackage(context, lastPackageName, display.getDisplayId());
            },
            500);
  }
}
