package pku.axtonji.exdp.workstation.job;

import android.view.IWindowManager;
import pku.axtonji.exdp.workstation.State;
import pku.axtonji.exdp.workstation.shizuku.WorkstationServiceBridge;

public class ChangeRotation implements Job {
  private static final int FIXED_TO_USER_ROTATION_DEFAULT = 0;
  private static final int FIXED_TO_USER_ROTATION_ENABLED = 2;
  private final AcquireShizuku acquireShizuku = new AcquireShizuku();
  public final int displayId;
  public final int rotation;

  public ChangeRotation(int displayId, int rotation) {
    this.displayId = displayId;
    this.rotation = rotation;
  }

  @Override
  public void start() throws YieldException {
    acquireShizuku.start();
    if (!acquireShizuku.acquired) {
      return;
    }
    IWindowManager windowManager = WorkstationServiceBridge.getWindowManager();
    if (rotation == -1) {
      try {
        windowManager.setIgnoreOrientationRequest(displayId, false);
      } catch (Throwable e) {
        State.log("failed to setIgnoreOrientationRequest" + e.getMessage());
      }
      try {
        windowManager.setFixedToUserRotation(displayId, FIXED_TO_USER_ROTATION_DEFAULT);
      } catch (Throwable e) {
        State.log("failed to setFixedToUserRotation" + e.getMessage());
      }
      try {
        windowManager.thawDisplayRotation(displayId, "WindowManagerShellCommand#free");
        State.log("rotation applied");
      } catch (Error e) {
        try {
          windowManager.thawDisplayRotation(displayId);
          State.log("rotation applied");
        } catch (Throwable e2) {
          State.log("failed to set rotation: " + e2.getMessage());
        }
      }
    } else {
      try {
        windowManager.setIgnoreOrientationRequest(displayId, true);
      } catch (Throwable e) {
        State.log("failed to setIgnoreOrientationRequest" + e.getMessage());
      }
      try {
        windowManager.setFixedToUserRotation(displayId, FIXED_TO_USER_ROTATION_ENABLED);
      } catch (Throwable e) {
        State.log("failed to setFixedToUserRotation" + e.getMessage());
      }
      try {
        windowManager.freezeDisplayRotation(displayId, rotation, "WindowManagerShellCommand#lock");
        State.log("rotation applied");
      } catch (Error e) {
        try {
          windowManager.freezeDisplayRotation(displayId, rotation);
          State.log("rotation applied");
        } catch (Throwable e2) {
          State.log("failed to set rotation: " + e2.getMessage());
        }
      }
    }
  }
}
