package pku.axtonji.exdp.workstation.shizuku;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import rikka.shizuku.Shizuku;

public class ShizukuUtils {
  public static final int UID_ROOT = 0;
  public static final int UID_SHELL = 2000;

  public static boolean hasPermission() {
    try {
      return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
    } catch (Exception e) {
      return false;
    }
  }

  public static boolean hasShizukuStarted() {
    try {
      Shizuku.checkSelfPermission();
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  public static int getServerUid() {
    try {
      return Shizuku.getUid();
    } catch (Exception e) {
      return -1;
    }
  }

  public static boolean isRootMode() {
    return hasPermission() && getServerUid() == UID_ROOT;
  }

  public static boolean isAdbShizukuMode() {
    return hasPermission() && getServerUid() == UID_SHELL;
  }

  public static boolean hasWriteSecureSettings(Context context) {
    if (context == null) return false;
    return context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
        == PackageManager.PERMISSION_GRANTED;
  }
}
