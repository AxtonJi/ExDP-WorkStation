package pku.axtonji.exdp.workstation.shizuku;

import android.content.Context;
import android.content.pm.IPackageManager;
import android.content.pm.PackageManager;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserHandleHidden;
import android.permission.IPermissionManager;
import dev.rikka.tools.refine.Refine;
import pku.axtonji.exdp.workstation.BuildConfig;
import pku.axtonji.exdp.workstation.ExDPApplication;
import pku.axtonji.exdp.workstation.State;

public class PermissionManager {
  public static boolean isGranted(String permissionName) {
    Context ctx = ExDPApplication.getAppContext();
    if (ctx == null || permissionName == null) {
      return false;
    }
    return ctx.checkSelfPermission(permissionName) == PackageManager.PERMISSION_GRANTED;
  }

  public static boolean grant(String permissionName) {
    // Support direct ADB `pm grant` without requiring Shizuku to be running.
    if (isGranted(permissionName)) {
      return true;
    }
    if (!ShizukuUtils.hasPermission()) {
      return false;
    }
    try {
      return _grant(permissionName);
    } catch (Throwable e) {
      State.log("grant failed: " + e);
      return false;
    }
  }

  private static boolean _grant(String permissionName) {
    UserHandle userHandle = Process.myUserHandle();
    UserHandleHidden userHandleHidden = Refine.unsafeCast(userHandle);
    String packageName = BuildConfig.APPLICATION_ID;
    IPermissionManager permissionManager = WorkstationServiceBridge.getPermissionManager();
    if (permissionManager == null) {
      IPackageManager packageManager = WorkstationServiceBridge.getPackageManager();
      if (packageManager == null) {
        return false;
      }
      packageManager.grantRuntimePermission(
          packageName, permissionName, userHandleHidden.getIdentifier());
      State.log("granted " + permissionName);
      return true;
    } else {
      try {
        permissionManager.grantRuntimePermission(
            packageName, permissionName, "0", userHandleHidden.getIdentifier());
        State.log("granted " + permissionName);
        return true;
      } catch (Throwable e) {
        try {
          permissionManager.grantRuntimePermission(
              packageName, permissionName, userHandleHidden.getIdentifier());
          State.log("granted " + permissionName);
          return true;
        } catch (Throwable e2) {
          State.log("grant failed: " + e2.getMessage());
        }
      }
    }
    return false;
  }
}
