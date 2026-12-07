package pku.axtonji.exdp.workstation.job;

import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.view.Display;
import android.view.DisplayHidden;
import dev.rikka.tools.refine.Refine;
import pku.axtonji.exdp.workstation.MainActivity;
import pku.axtonji.exdp.workstation.ManagedVirtualDisplayActivity;
import pku.axtonji.exdp.workstation.MediaProjectionService;
import pku.axtonji.exdp.workstation.Pref;
import pku.axtonji.exdp.workstation.State;
import pku.axtonji.exdp.workstation.shizuku.ShizukuUtils;

public class PresentManagedVirtualDisplay implements Job {
  private static int TYPE_WIFI = 3;
  private final AcquireShizuku acquireShizuku = new AcquireShizuku();
  private final Display hostDisplay;
  private final VirtualDisplayArgs virtualDisplayArgs;
  private boolean mediaProjectionRequested;

  public PresentManagedVirtualDisplay(Display hostDisplay, VirtualDisplayArgs virtualDisplayArgs) {
    this.hostDisplay = hostDisplay;
    this.virtualDisplayArgs = virtualDisplayArgs;
  }

  @Override
  public void start() throws YieldException {
    if (!ShizukuUtils.hasPermission()) {
      acquireShizuku.start();
      if (!acquireShizuku.acquired) {
        return;
      }
    }
    DisplayHidden displayHidden = Refine.unsafeCast(hostDisplay);
    if (requestMediaProjectionPermission(
        State.currentActivity.get(), displayHidden.getType() == TYPE_WIFI)) {
      Context context = State.currentActivity.get();
      Intent intent = new Intent(context, ManagedVirtualDisplayActivity.class);
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      intent.putExtra("virtualDisplayArgs", virtualDisplayArgs);
      ActivityOptions options = ActivityOptions.makeBasic();
      options.setLaunchDisplayId(hostDisplay.getDisplayId());
      context.startActivity(intent, options.toBundle());
    }
    State.managedVirtualDisplayHostDisplayId = hostDisplay.getDisplayId();
  }

  private boolean requestMediaProjectionPermission(Context context, boolean isWifiDisplay)
      throws YieldException {
    if (State.managedVirtualDisplay != null) {
      return true;
    }
    if (Pref.getSkipScreenCapturePermission() || isWifiDisplay) {
      // no media projection needed for wifi displays
      return true;
    }
    if (State.getMediaProjection() != null) {
      State.log("MediaProjection already exists, skipping");
      return true;
    }
    if (mediaProjectionRequested) {
      if (MediaProjectionService.isStarting && MediaProjectionService.instance == null) {
        throw new YieldException("waiting for service to start");
      }
      State.log("projection permission denied, skipping");
      return false;
    }
    MediaProjectionService.isStarting = true;
    mediaProjectionRequested = true;
    MediaProjectionManager mediaProjectionManager =
        (MediaProjectionManager) context.getSystemService(Context.MEDIA_PROJECTION_SERVICE);
    if (mediaProjectionManager != null) {
      Intent captureIntent = null;
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        captureIntent =
            mediaProjectionManager.createScreenCaptureIntent(
                MediaProjectionConfig.createConfigForDefaultDisplay());
      } else {
        captureIntent = mediaProjectionManager.createScreenCaptureIntent();
      }
      ((MainActivity) State.currentActivity.get())
          .getMediaProjectionLauncher()
          .launch(captureIntent);
      throw new YieldException("waiting for projection permission");
    } else {
      throw new RuntimeException("cannot get MediaProjectionManager");
    }
  }
}
