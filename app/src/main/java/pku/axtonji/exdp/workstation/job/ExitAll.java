package pku.axtonji.exdp.workstation.job;

import android.content.Context;
import android.content.Intent;
import pku.axtonji.exdp.workstation.FloatingButtonService;
import pku.axtonji.exdp.workstation.ManagedVirtualDisplayActivity;
import pku.axtonji.exdp.workstation.MediaProjectionService;
import pku.axtonji.exdp.workstation.State;
import pku.axtonji.exdp.workstation.TouchpadAccessibilityService;

public class ExitAll {
  public static void execute(Context context) {
    if (State.mediaProjectionInUse != null) {
      State.mediaProjectionInUse.stop();
      State.mediaProjectionInUse = null;
    }
    State.setMediaProjection(null);
    context.stopService(new Intent(context, MediaProjectionService.class));

    context.stopService(new Intent(context, FloatingButtonService.class));

    Intent touchpadIntent = new Intent(context, TouchpadAccessibilityService.class);
    touchpadIntent.setAction(TouchpadAccessibilityService.class.getName());
    context.stopService(touchpadIntent);

    try {
      if (State.userService != null) {
        State.userService.closeVirtualMouse();
        State.userService.closeVirtualKeyboard();
      }
    } catch (Throwable ignored) {
    }

    if (ManagedVirtualDisplayActivity.getInstance() != null) {
      ManagedVirtualDisplayActivity.getInstance().finish();
    }
    if (State.managedVirtualDisplay != null) {
      State.managedVirtualDisplay.release();
      State.managedVirtualDisplay = null;
    }
    if (State.currentActivity.get() != null) {
      State.currentActivity.get().finish();
    }

    android.os.Process.killProcess(android.os.Process.myPid());
    System.exit(0);
  }
}
