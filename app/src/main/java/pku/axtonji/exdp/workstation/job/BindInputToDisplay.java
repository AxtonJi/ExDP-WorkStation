package pku.axtonji.exdp.workstation.job;

import android.view.Display;
import android.view.DisplayInfo;
import android.view.InputDevice;
import pku.axtonji.exdp.workstation.shizuku.WorkstationServiceBridge;
import java.util.Map;

public class BindInputToDisplay implements Job {
  private final AcquireShizuku acquireShizuku = new AcquireShizuku();
  private final InputDevice inputDevice;
  private final Display display;

  public BindInputToDisplay(InputDevice inputDevice, Display display) {
    this.inputDevice = inputDevice;
    this.display = display;
  }

  @Override
  public void start() throws YieldException {
    acquireShizuku.start();
    if (!acquireShizuku.acquired) {
      return;
    }
    Map<String, String> inputDeviceDescriptorToPortMap =
        InputRouting.getInputDeviceDescriptorToPortMap();
    DisplayInfo displayInfo =
        WorkstationServiceBridge.getDisplayManager().getDisplayInfo(display.getDisplayId());
    InputRouting.bindInputToDisplay(
        displayInfo, inputDevice, WorkstationServiceBridge.getInputManager(), inputDeviceDescriptorToPortMap);
  }
}
