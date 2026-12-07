package pku.axtonji.exdp.workstation.shizuku;

import android.content.Context;
import android.content.Intent;
import android.hardware.display.IDisplayManager;
import android.os.Build;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.util.Log;
import android.view.Display;
import android.view.KeyEvent;
import androidx.annotation.Keep;
import pku.axtonji.exdp.workstation.BuildConfig;
import rikka.shizuku.SystemServiceHelper;

public class ExDPPrivilegedService extends IExDPPrivilegedService.Stub {
  public static final String ACTION_EXIT_PURE_BLACK =
      BuildConfig.APPLICATION_ID + ".EXIT_PURE_BLACK";
  public static final String ACTION_REMOTE_VOLUME_KEY =
      BuildConfig.APPLICATION_ID + ".REMOTE_VOLUME_KEY";
  public static final String EXTRA_KEY_CODE = "key_code";

  private Context context;
  private volatile boolean listenVolumeKey = false;
  private volatile boolean remoteAirMouseMode = false;
  private Process listenVolumeKeyProcess;
  private Thread volumeKeyThread;

  public ExDPPrivilegedService() {
    Log.i("UserService", "constructor");
  }

  @Keep
  public ExDPPrivilegedService(Context context) {
    this.context = context;
    Log.i("UserService", "constructor with Context: context=" + context.toString());
  }

  /** reserved destroy method */
  @Override
  public void destroy() {
    Log.i("UserService", "destroy");
    stopListenVolumeKey();
    System.exit(0);
  }

  @Override
  public void exit() {
    destroy();
  }

  @Override
  public void fetchLogs(ParcelFileDescriptor sink) throws RemoteException {
    try (java.io.OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(sink)) {
      Process process = Runtime.getRuntime().exec(new String[] {"logcat", "-d"});
      try (java.io.InputStream in = process.getInputStream()) {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
          out.write(buf, 0, n);
        }
      }
      out.flush();
      process.waitFor();
    } catch (Exception e) {
      Log.e("UserService", "logcat -d failed", e);
      throw new RemoteException("Failed to execute logcat -d: " + e.getMessage());
    }
  }

  @Override
  public String dumpInput() throws RemoteException {
    return _exec("dumpsys", "input");
  }

  private String _exec(String... command) throws RemoteException {
    try {
      Process process = Runtime.getRuntime().exec(command);
      java.io.BufferedReader reader =
          new java.io.BufferedReader(new java.io.InputStreamReader(process.getInputStream()));

      StringBuilder output = new StringBuilder();
      String line;
      while ((line = reader.readLine()) != null) {
        output.append(line).append("\n");
      }

      reader.close();
      process.waitFor();

      return output.toString();
    } catch (Exception e) {
      Log.e("UserService", "execute command failed: " + command, e);
      throw new RemoteException("Failed to execute command: " + command + " " + e.getMessage());
    }
  }

  @Override
  public void setScreenPower(int powerMode) {
    Log.i("UserService", "try to setScreenPower: " + powerMode);
    IDisplayManager displayManager =
        IDisplayManager.Stub.asInterface(
            SystemServiceHelper.getSystemService(Context.DISPLAY_SERVICE));
    if (Build.VERSION.SDK_INT >= 35) {
      if (powerMode == SurfaceControl.POWER_MODE_OFF) {
        try {
          displayManager.requestDisplayPower(Display.DEFAULT_DISPLAY, false);
          Log.i("UserService", "requestDisplayPower by bool");
        } catch (Throwable e) {
          Log.e("UserService", "failed to power off screen", e);
          try {
            displayManager.requestDisplayPower(
                Display.DEFAULT_DISPLAY, SurfaceControl.POWER_MODE_OFF);
            Log.i("UserService", "requestDisplayPower by int");
          } catch (Throwable e2) {
            Log.e("UserService", "failed to power off screen", e2);
          }
        }
      } else {
        try {
          displayManager.requestDisplayPower(Display.DEFAULT_DISPLAY, true);
          Log.i("UserService", "requestDisplayPower by bool");
        } catch (Throwable e) {
          Log.e("UserService", "failed to power up screen", e);
          try {
            displayManager.requestDisplayPower(
                Display.DEFAULT_DISPLAY, SurfaceControl.POWER_MODE_NORMAL);
            Log.i("UserService", "requestDisplayPower by int");
          } catch (Throwable e2) {
            Log.e("UserService", "failed to power up screen", e2);
          }
        }
      }
    } else {
      IBinder d = SurfaceControl.getBuiltInDisplay();
      if (d == null) {
        Log.i("UserService", "Could not get built-in display");
      } else {
        SurfaceControl.setDisplayPowerMode(d, powerMode);
        Log.i("UserService", "setDisplayPowerMode success");
      }
    }
  }

  @Override
  public void startListenVolumeKey() throws RemoteException {
    remoteAirMouseMode = false;
    _startListenInternal();
  }

  @Override
  public void startListenVolumeKeyRemote() throws RemoteException {
    remoteAirMouseMode = true;
    _startListenInternal();
  }

  private void _startListenInternal() {
    if (listenVolumeKey) {
      return;
    }
    listenVolumeKey = true;
    Thread thread =
        new Thread(
            () -> {
              long lastVolDownMs = 0L;
              try {
                listenVolumeKeyProcess = Runtime.getRuntime().exec(new String[] {"getevent"});
                java.io.BufferedReader reader =
                    new java.io.BufferedReader(
                        new java.io.InputStreamReader(listenVolumeKeyProcess.getInputStream()));
                while (true) {
                  String line = reader.readLine();
                  if (line == null || !listenVolumeKey) {
                    break;
                  }
                  boolean isVolDown = line.endsWith("0001 0072 00000001");
                  boolean isVolUp = line.endsWith("0001 0073 00000001");
                  boolean isPower = line.endsWith("0001 0074 00000001");
                  if (!isVolDown && !isVolUp && !isPower) {
                    continue;
                  }
                  if (remoteAirMouseMode) {
                    long now = System.currentTimeMillis();
                    // Power key or quick double-tap of Volume Down wakes the screen back up.
                    if (isPower || (isVolDown && (now - lastVolDownMs) < 420L)) {
                      setScreenPower(SurfaceControl.POWER_MODE_NORMAL);
                      _sendRemoteBroadcast(KeyEvent.KEYCODE_POWER);
                      lastVolDownMs = 0L;
                    } else if (isVolUp) {
                      _sendRemoteBroadcast(KeyEvent.KEYCODE_VOLUME_UP);
                    } else {
                      lastVolDownMs = now;
                      _sendRemoteBroadcast(KeyEvent.KEYCODE_VOLUME_DOWN);
                    }
                  } else if (isVolDown || isVolUp) {
                    Log.i("UserService", "try to exit pure black activity");
                    setScreenPower(SurfaceControl.POWER_MODE_NORMAL);
                    if (context != null) {
                      Intent intent = new Intent(ACTION_EXIT_PURE_BLACK);
                      intent.setPackage(BuildConfig.APPLICATION_ID);
                      context.sendBroadcast(intent);
                    }
                  }
                }
                reader.close();
                listenVolumeKeyProcess.waitFor();
                listenVolumeKeyProcess.destroyForcibly();
              } catch (Exception e) {
                Log.e("UserService", "Listen volume key failed", e);
              }
            });
    volumeKeyThread = thread;
    thread.start();
  }

  private void _sendRemoteBroadcast(int keyCode) {
    if (context == null) return;
    Intent intent = new Intent(ACTION_REMOTE_VOLUME_KEY);
    intent.setPackage(BuildConfig.APPLICATION_ID);
    intent.putExtra(EXTRA_KEY_CODE, keyCode);
    context.sendBroadcast(intent);
  }

  @Override
  public void stopListenVolumeKey() {
    listenVolumeKey = false;
    remoteAirMouseMode = false;
    if (listenVolumeKeyProcess != null) {
      listenVolumeKeyProcess.destroyForcibly();
      listenVolumeKeyProcess = null;
    }
    if (volumeKeyThread != null) {
      volumeKeyThread.interrupt();
      volumeKeyThread = null;
    }
  }

  private static final String[] MANAGED_COMPAT_CHANGES = {
    "OVERRIDE_EXCLUDE_CAPTION_INSETS_FROM_APP_BOUNDS",
    "OVERRIDE_AUTO_RESTART_ON_DISPLAY_MOVE",
    "OVERRIDE_ENABLE_COMPAT_IGNORE_REQUESTED_ORIENTATION",
    "FORCE_RESIZE_APP"
  };

  private static final String OVERLAY_STATUSBAR_TOP = "exdp_statusbar_top";
  private static final String OVERLAY_STATUSBAR_CORNER = "exdp_statusbar_corner";

  private static boolean _isSafeToken(String s) {
    if (s == null || s.isEmpty() || s.length() > 160) return false;
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      boolean ok =
          (c >= 'a' && c <= 'z')
              || (c >= 'A' && c <= 'Z')
              || (c >= '0' && c <= '9')
              || c == '.'
              || c == '_'
              || c == '-';
      if (!ok) return false;
    }
    return true;
  }

  private int _execStatus(String... command) {
    try {
      ProcessBuilder pb = new ProcessBuilder(command);
      pb.redirectErrorStream(true);
      Process process = pb.start();
      try (java.io.BufferedReader reader =
          new java.io.BufferedReader(new java.io.InputStreamReader(process.getInputStream()))) {
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
          sb.append(line).append('\n');
        }
        int code = process.waitFor();
        if (code != 0) {
          Log.w("ExDPPrivilegedService", "cmd failed (" + code + "): " + sb);
        }
        return code;
      }
    } catch (Throwable e) {
      Log.e("ExDPPrivilegedService", "execStatus error: " + e.getMessage());
      return -1;
    }
  }

  @Override
  public boolean setAppCompatOverride(String packageName, String changeName, boolean enabled)
      throws RemoteException {
    if (!_isSafeToken(packageName) || !_isSafeToken(changeName)) {
      return false;
    }
    String action = enabled ? "enable" : "reset";
    int code = _execStatus("am", "compat", action, changeName, packageName);
    return code == 0;
  }

  @Override
  public String getAppCompatFlags(String packageName) throws RemoteException {
    if (!_isSafeToken(packageName)) {
      return "";
    }
    String dump = _exec("dumpsys", "platform_compat");
    String marker = packageName + "=true";
    StringBuilder active = new StringBuilder();
    for (String line : dump.split("\n")) {
      if (!line.contains(marker)) continue;
      for (String change : MANAGED_COMPAT_CHANGES) {
        if (line.contains("name=" + change + ";")) {
          if (active.length() > 0) active.append(',');
          active.append(change);
        }
      }
    }
    return active.toString();
  }

  @Override
  public void forceStopPackage(String packageName) throws RemoteException {
    if (!_isSafeToken(packageName)) {
      return;
    }
    _execStatus("am", "force-stop", packageName);
  }

  private java.util.List<String> _findFabricatedStatusBarOverlays() {
    java.util.List<String> ids = new java.util.ArrayList<>();
    try {
      String out = _exec("cmd", "overlay", "list", "com.android.systemui");
      for (String raw : out.split("\n")) {
        String line = raw.trim();
        if (!line.contains(OVERLAY_STATUSBAR_TOP) && !line.contains(OVERLAY_STATUSBAR_CORNER)) {
          continue;
        }
        int idx = line.lastIndexOf(' ');
        String id = idx >= 0 ? line.substring(idx + 1).trim() : line;
        if (!id.isEmpty()) {
          ids.add(id);
        }
      }
    } catch (Throwable e) {
      Log.w("ExDPPrivilegedService", "list overlays failed: " + e.getMessage());
    }
    return ids;
  }

  @Override
  public boolean setExternalStatusBarFlush(boolean enabled) throws RemoteException {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
      return false;
    }
    if (enabled) {
      // Fabricate runtime RRO overriding phone punch-hole top padding & corner inset to 0dp.
      // 0x05 = TypedValue.TYPE_DIMENSION, 0x00000001 = 0dp (COMPLEX_UNIT_DIP).
      _execStatus(
          "cmd",
          "overlay",
          "fabricate",
          "--target",
          "com.android.systemui",
          "--name",
          OVERLAY_STATUSBAR_TOP,
          "com.android.systemui:dimen/status_bar_padding_top",
          "0x05",
          "0x00000001");
      _execStatus(
          "cmd",
          "overlay",
          "fabricate",
          "--target",
          "com.android.systemui",
          "--name",
          OVERLAY_STATUSBAR_CORNER,
          "com.android.systemui:dimen/rounded_corner_content_padding",
          "0x05",
          "0x00000001");

      java.util.List<String> ids = _findFabricatedStatusBarOverlays();
      boolean anyEnabled = false;
      for (String id : ids) {
        int rc = _execStatus("cmd", "overlay", "enable", id);
        _execStatus("cmd", "overlay", "set-priority", id, "highest");
        if (rc == 0) {
          anyEnabled = true;
        }
      }
      return anyEnabled || isExternalStatusBarFlushActive();
    } else {
      java.util.List<String> ids = _findFabricatedStatusBarOverlays();
      for (String id : ids) {
        _execStatus("cmd", "overlay", "disable", id);
        _execStatus("cmd", "overlay", "erase", id);
      }
      return true;
    }
  }

  @Override
  public boolean isExternalStatusBarFlushActive() throws RemoteException {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
      return false;
    }
    try {
      String out = _exec("cmd", "overlay", "list", "com.android.systemui");
      for (String raw : out.split("\n")) {
        String line = raw.trim();
        if (line.startsWith("[x]") && line.contains(OVERLAY_STATUSBAR_TOP)) {
          return true;
        }
      }
    } catch (Throwable ignored) {
    }
    return false;
  }
}
