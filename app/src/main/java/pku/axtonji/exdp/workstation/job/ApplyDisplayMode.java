package pku.axtonji.exdp.workstation.job;

import android.view.Display;
import pku.axtonji.exdp.workstation.State;
import pku.axtonji.exdp.workstation.shizuku.WorkstationServiceBridge;

public class ApplyDisplayMode implements Job {
  private final AcquireShizuku acquireShizuku = new AcquireShizuku();
  private final int displayId;
  private final Display.Mode mode;

  public ApplyDisplayMode(int displayId, Display.Mode mode) {
    this.displayId = displayId;
    this.mode = mode;
  }

  @Override
  public void start() throws YieldException {
    acquireShizuku.start();
    if (!acquireShizuku.acquired) return;

    WorkstationServiceBridge.setUserPreferredDisplayMode(displayId, mode, false);
    State.log("applied display mode " + mode.getModeId() + " to display " + displayId);
    State.resumeJobLater(750);
  }
}
