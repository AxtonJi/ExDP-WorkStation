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
  private final VirtualHidKeyboard virtualHidKeyboard = new VirtualHidKeyboard();
  private final VirtualHidMouse virtualHidMouse = new VirtualHidMouse();
  private final Object hidWatchdogLock = new Object();
  private Thread hidDisplayWatchdogThread;
  private final android.os.Binder systemNavLockToken = new android.os.Binder();
  private volatile boolean systemNavLocked = false;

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
    virtualHidKeyboard.close();
    virtualHidMouse.close();
    try {
      setSystemNavLock(false);
    } catch (Throwable ignored) {
    }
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

  private static final String OVERLAY_PKG_SYSUI = "pku.axtonji.exdp.overlay.systemui";
  private static final String OVERLAY_PKG_FRAMEWORK = "pku.axtonji.exdp.overlay.framework";
  private static final String MAGISK_MODULE_DIR = "/data/adb/modules/exdp_desktop_overlay";
  private static final String MAGISK_OVERLAY_DIR = MAGISK_MODULE_DIR + "/system/product/overlay";
  private static final String MAGISK_DISABLED_FLAG = MAGISK_MODULE_DIR + "/.exdp_disabled";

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

  private boolean _isRunningAsRoot() {
    return android.os.Process.myUid() == 0;
  }

  private int _runPrivilegedShell(String script, String... positionalArgs) {
    try {
      java.util.List<String> cmd = new java.util.ArrayList<>();
      if (_isRunningAsRoot()) {
        cmd.add("sh");
        cmd.add("-c");
        cmd.add(script);
        cmd.add("exdp");
        if (positionalArgs != null) {
          java.util.Collections.addAll(cmd, positionalArgs);
        }
      } else {
        // Fallback to su when Shizuku runs under ADB UID 2000 on a rooted device.
        StringBuilder full = new StringBuilder(script);
        if (positionalArgs != null && positionalArgs.length > 0) {
          StringBuilder escaped = new StringBuilder();
          escaped.append("set --");
          for (String arg : positionalArgs) {
            escaped.append(" '").append(arg.replace("'", "'\\''")).append("'");
          }
          escaped.append("; ").append(script);
          full = escaped;
        }
        cmd.add("su");
        cmd.add("-c");
        cmd.add(full.toString());
      }
      return _execStatus(cmd.toArray(new String[0]));
    } catch (Throwable e) {
      Log.e("ExDPPrivilegedService", "runPrivilegedShell failed: " + e.getMessage());
      return -1;
    }
  }

  private boolean _hasMagiskModulesRoot() {
    return _runPrivilegedShell("[ -d /data/adb/modules ]") == 0;
  }

  private boolean _isSafeApkPath(String path) {
    if (path == null || path.isEmpty() || path.length() > 300) return false;
    if (!path.startsWith("/data/") || !path.endsWith(".apk") || path.contains("..")) return false;
    for (int i = 0; i < path.length(); i++) {
      char c = path.charAt(i);
      boolean ok =
          (c >= 'a' && c <= 'z')
              || (c >= 'A' && c <= 'Z')
              || (c >= '0' && c <= '9')
              || c == '/'
              || c == '.'
              || c == '_'
              || c == '-';
      if (!ok) return false;
    }
    return true;
  }

  private String _queryOverlayLine(String targetPkg, String overlayPkg) {
    try {
      String out = _exec("cmd", "overlay", "list", targetPkg);
      for (String raw : out.split("\n")) {
        String line = raw.trim();
        if (line.endsWith(" " + overlayPkg) || line.equals(overlayPkg)) {
          return line;
        }
      }
    } catch (Throwable e) {
      Log.w("ExDPPrivilegedService", "list overlays failed: " + e.getMessage());
    }
    return null;
  }

  @Override
  public String getExternalStatusBarOverlayStatus() throws RemoteException {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
      return "UNSUPPORTED";
    }
    String sysUiLine = _queryOverlayLine("com.android.systemui", OVERLAY_PKG_SYSUI);
    String fwLine = _queryOverlayLine("android", OVERLAY_PKG_FRAMEWORK);
    if (sysUiLine != null || fwLine != null) {
      boolean active =
          (sysUiLine != null && sysUiLine.startsWith("[x]"))
              || (fwLine != null && fwLine.startsWith("[x]"));
      return active ? "ACTIVE" : "INSTALLED_DISABLED";
    }
    if (_runPrivilegedShell("[ -f " + MAGISK_OVERLAY_DIR + "/ExDPSystemUIOverlay.apk ]") == 0) {
      return "PENDING_REBOOT";
    }
    if (_hasMagiskModulesRoot()) {
      return "NOT_INSTALLED_ROOT";
    }
    return "NO_ROOT";
  }

  @Override
  public boolean installExternalStatusBarOverlay(String sysUiApkPath, String fwApkPath)
      throws RemoteException {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
      return false;
    }
    if (!_isSafeApkPath(sysUiApkPath) || !_isSafeApkPath(fwApkPath)) {
      Log.w("ExDPPrivilegedService", "Rejected invalid overlay APK path");
      return false;
    }
    String script =
        "set -e; "
            + "if [ ! -d /data/adb/modules ]; then exit 2; fi; "
            + "mkdir -p "
            + MAGISK_OVERLAY_DIR
            + "; "
            + "cp \"$1\" "
            + MAGISK_OVERLAY_DIR
            + "/ExDPSystemUIOverlay.apk; "
            + "cp \"$2\" "
            + MAGISK_OVERLAY_DIR
            + "/ExDPFrameworkOverlay.apk; "
            + "chmod 0755 "
            + MAGISK_MODULE_DIR
            + " "
            + MAGISK_MODULE_DIR
            + "/system "
            + MAGISK_MODULE_DIR
            + "/system/product "
            + MAGISK_OVERLAY_DIR
            + "; "
            + "chmod 0644 "
            + MAGISK_OVERLAY_DIR
            + "/ExDPSystemUIOverlay.apk "
            + MAGISK_OVERLAY_DIR
            + "/ExDPFrameworkOverlay.apk; "
            + "chcon -R u:object_r:system_file:s0 "
            + MAGISK_MODULE_DIR
            + "/system 2>/dev/null || true; "
            + "rm -f "
            + MAGISK_DISABLED_FLAG
            + "; "
            + "cat <<'EOF' > "
            + MAGISK_MODULE_DIR
            + "/module.prop\n"
            + "id=exdp_desktop_overlay\n"
            + "name=ExDP External Display StatusBar Fix (sw600dp RRO)\n"
            + "version=1.0\n"
            + "versionCode=1\n"
            + "author=pku.axtonji\n"
            + "description=Compact 28dp status bar and 0dp top padding on external displays (sw600dp+) without affecting the phone screen. Managed by ExDP WorkStation.\n"
            + "EOF\n"
            + "cat <<'EOF' > "
            + MAGISK_MODULE_DIR
            + "/service.sh\n"
            + "#!/system/bin/sh\n"
            + "while [ \"$(getprop sys.boot_completed)\" != \"1\" ]; do sleep 2; done\n"
            + "sleep 3\n"
            + "if [ ! -f "
            + MAGISK_DISABLED_FLAG
            + " ]; then\n"
            + "  cmd overlay enable "
            + OVERLAY_PKG_SYSUI
            + " >/dev/null 2>&1\n"
            + "  cmd overlay set-priority "
            + OVERLAY_PKG_SYSUI
            + " highest >/dev/null 2>&1\n"
            + "  cmd overlay enable "
            + OVERLAY_PKG_FRAMEWORK
            + " >/dev/null 2>&1\n"
            + "  cmd overlay set-priority "
            + OVERLAY_PKG_FRAMEWORK
            + " highest >/dev/null 2>&1\n"
            + "fi\n"
            + "EOF\n"
            + "chmod 0644 "
            + MAGISK_MODULE_DIR
            + "/module.prop; "
            + "chmod 0755 "
            + MAGISK_MODULE_DIR
            + "/service.sh";
    return _runPrivilegedShell(script, sysUiApkPath, fwApkPath) == 0;
  }

  @Override
  public boolean removeExternalStatusBarOverlay() throws RemoteException {
    _execStatus("cmd", "overlay", "disable", OVERLAY_PKG_SYSUI);
    _execStatus("cmd", "overlay", "disable", OVERLAY_PKG_FRAMEWORK);
    return _runPrivilegedShell("rm -rf " + MAGISK_MODULE_DIR) == 0;
  }

  @Override
  public boolean setExternalStatusBarFlush(boolean enabled) throws RemoteException {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
      return false;
    }
    if (enabled) {
      int r1 = _execStatus("cmd", "overlay", "enable", OVERLAY_PKG_SYSUI);
      _execStatus("cmd", "overlay", "set-priority", OVERLAY_PKG_SYSUI, "highest");
      int r2 = _execStatus("cmd", "overlay", "enable", OVERLAY_PKG_FRAMEWORK);
      _execStatus("cmd", "overlay", "set-priority", OVERLAY_PKG_FRAMEWORK, "highest");
      _runPrivilegedShell("rm -f " + MAGISK_DISABLED_FLAG);
      return r1 == 0 || r2 == 0 || isExternalStatusBarFlushActive();
    } else {
      int r1 = _execStatus("cmd", "overlay", "disable", OVERLAY_PKG_SYSUI);
      int r2 = _execStatus("cmd", "overlay", "disable", OVERLAY_PKG_FRAMEWORK);
      _runPrivilegedShell("[ -d " + MAGISK_MODULE_DIR + " ] && touch " + MAGISK_DISABLED_FLAG);
      return r1 == 0 || r2 == 0 || !isExternalStatusBarFlushActive();
    }
  }

  @Override
  public boolean isExternalStatusBarFlushActive() throws RemoteException {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
      return false;
    }
    String sysUiLine = _queryOverlayLine("com.android.systemui", OVERLAY_PKG_SYSUI);
    String fwLine = _queryOverlayLine("android", OVERLAY_PKG_FRAMEWORK);
    return (sysUiLine != null && sysUiLine.startsWith("[x]"))
        || (fwLine != null && fwLine.startsWith("[x]"));
  }

  @Override
  public boolean openVirtualKeyboard() throws RemoteException {
    boolean ok = virtualHidKeyboard.open();
    if (ok) {
      _ensureHidDisplayWatchdog();
    }
    return ok;
  }

  @Override
  public boolean sendVirtualKeyboardReport(int modifiers, byte[] keys) throws RemoteException {
    return virtualHidKeyboard.sendReport(modifiers, keys);
  }

  @Override
  public void closeVirtualKeyboard() throws RemoteException {
    virtualHidKeyboard.close();
  }

  @Override
  public boolean isVirtualKeyboardOpen() throws RemoteException {
    return virtualHidKeyboard.isOpen();
  }

  @Override
  public boolean openVirtualMouse() throws RemoteException {
    boolean ok = virtualHidMouse.open();
    if (ok) {
      _ensureHidDisplayWatchdog();
    }
    return ok;
  }

  @Override
  public boolean sendVirtualMouseReport(int buttons, int dx, int dy, int vWheel, int hWheel)
      throws RemoteException {
    return virtualHidMouse.sendReport(buttons, dx, dy, vWheel, hWheel);
  }

  @Override
  public void closeVirtualMouse() throws RemoteException {
    virtualHidMouse.close();
  }

  @Override
  public boolean isVirtualMouseOpen() throws RemoteException {
    return virtualHidMouse.isOpen();
  }

  /**
   * Server-side safety watchdog: while any virtual HID device is open, polls IDisplayManager
   * every 1.5s and automatically unplugs both virtual keyboard and virtual mouse as soon as no
   * external display remains (even if the main ExDP app process was killed or crashed).
   */
  private void _ensureHidDisplayWatchdog() {
    synchronized (hidWatchdogLock) {
      if (hidDisplayWatchdogThread != null && hidDisplayWatchdogThread.isAlive()) {
        return;
      }
      Thread t =
          new Thread(
              () -> {
                while (virtualHidKeyboard.isOpen() || virtualHidMouse.isOpen()) {
                  try {
                    Thread.sleep(1500L);
                  } catch (InterruptedException e) {
                    break;
                  }
                  if (!virtualHidKeyboard.isOpen() && !virtualHidMouse.isOpen()) {
                    break;
                  }
                  try {
                    boolean hasExternal = false;
                    boolean checked = false;
                    if (context != null) {
                      android.hardware.display.DisplayManager pubDm =
                          (android.hardware.display.DisplayManager)
                              context.getSystemService(Context.DISPLAY_SERVICE);
                      if (pubDm != null) {
                        checked = true;
                        for (Display d : pubDm.getDisplays()) {
                          if (d.getDisplayId() != Display.DEFAULT_DISPLAY) {
                            hasExternal = true;
                            break;
                          }
                        }
                      }
                    }
                    if (!checked) {
                      IDisplayManager dm =
                          IDisplayManager.Stub.asInterface(
                              SystemServiceHelper.getSystemService(Context.DISPLAY_SERVICE));
                      if (dm != null) {
                        int[] ids = null;
                        try {
                          ids =
                              (int[])
                                  dm.getClass()
                                      .getMethod("getDisplayIds", boolean.class)
                                      .invoke(dm, false);
                        } catch (NoSuchMethodException e) {
                          ids = (int[]) dm.getClass().getMethod("getDisplayIds").invoke(dm);
                        }
                        if (ids != null) {
                          checked = true;
                          for (int id : ids) {
                            if (id != Display.DEFAULT_DISPLAY) {
                              hasExternal = true;
                              break;
                            }
                          }
                        }
                      }
                    }
                    if (checked && !hasExternal) {
                      Log.i(
                          "ExDPPrivilegedService",
                          "External display disconnected -> auto-unplugging virtual HID keyboard & mouse");
                      virtualHidMouse.close();
                      virtualHidKeyboard.close();
                      break;
                    }
                  } catch (Throwable ignored) {
                  }
                }
              },
              "ExDP-HID-DisplayWatchdog");
      t.setDaemon(true);
      hidDisplayWatchdogThread = t;
      t.start();
    }
  }

  // StatusBarManager disable bitmasks (AOSP):
  // DISABLE_HOME (0x00200000) | DISABLE_BACK (0x00400000)
  // | DISABLE_RECENT (0x01000000) | DISABLE_SEARCH (0x02000000)
  // Intentionally omit DISABLE_EXPAND (0x00010000) and DISABLE2_NOTIFICATION_SHADE (0x00000004):
  // Android applies those flags globally across all displays, which would block opening the
  // status bar / Quick Settings on the external desktop monitor. On the phone touchpad itself,
  // sticky immersive mode + zero back-edge scale + bottom pill lock already prevent mis-swipes.
  private static final int NAV_LOCK_DISABLE1_FLAGS =
      0x00200000 | 0x00400000 | 0x01000000 | 0x02000000;
  private static final int NAV_LOCK_DISABLE2_FLAGS = 0;

  @Override
  public boolean setSystemNavLock(boolean locked) throws RemoteException {
    if (!locked && !systemNavLocked) {
      return true;
    }
    try {
      IBinder sbBinder = SystemServiceHelper.getSystemService("statusbar");
      if (sbBinder == null) {
        Log.w("ExDPPrivilegedService", "statusbar service binder unavailable");
        return false;
      }
      Class<?> stubClass = Class.forName("com.android.internal.statusbar.IStatusBarService$Stub");
      Object statusBarService = stubClass.getMethod("asInterface", IBinder.class).invoke(null, sbBinder);
      if (statusBarService == null) {
        return false;
      }
      int what1 = locked ? NAV_LOCK_DISABLE1_FLAGS : 0;
      int what2 = locked ? NAV_LOCK_DISABLE2_FLAGS : 0;
      String pkg = "android";

      boolean applied = false;
      try {
        statusBarService
            .getClass()
            .getMethod("disableForUser", int.class, IBinder.class, String.class, int.class)
            .invoke(statusBarService, what1, systemNavLockToken, pkg, 0);
        applied = true;
      } catch (NoSuchMethodException e) {
        statusBarService
            .getClass()
            .getMethod("disable", int.class, IBinder.class, String.class)
            .invoke(statusBarService, what1, systemNavLockToken, pkg);
        applied = true;
      }

      try {
        statusBarService
            .getClass()
            .getMethod("disable2ForUser", int.class, IBinder.class, String.class, int.class)
            .invoke(statusBarService, what2, systemNavLockToken, pkg, 0);
      } catch (Throwable ignored) {
        try {
          statusBarService
              .getClass()
              .getMethod("disable2", int.class, IBinder.class, String.class)
              .invoke(statusBarService, what2, systemNavLockToken, pkg);
        } catch (Throwable ignored2) {
        }
      }

      systemNavLocked = locked && applied;
      Log.i("ExDPPrivilegedService", "setSystemNavLock(" + locked + ") -> " + applied);
      return applied;
    } catch (Throwable e) {
      Log.w("ExDPPrivilegedService", "setSystemNavLock(" + locked + ") failed: " + e.getMessage());
      return false;
    }
  }

  @Override
  public String captureDisplayScreenshot(int logicalDisplayId) throws RemoteException {
    try {
      String ts =
          new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
              .format(new java.util.Date());
      java.io.File dir = new java.io.File("/sdcard/Pictures/Screenshots");
      if (!dir.exists()) {
        dir.mkdirs();
      }
      java.io.File outFile = new java.io.File(dir, "ExDP_Desktop_" + ts + ".png");
      String outPath = outFile.getAbsolutePath();

      String physId = null;
      if (logicalDisplayId > 0) {
        physId = _resolvePhysicalDisplayId(logicalDisplayId);
      }

      boolean ok = false;
      if (physId != null && !physId.isEmpty()) {
        ok = _execStatus("screencap", "-d", physId, "-p", outPath) == 0 && outFile.length() > 1024;
      }
      if (!ok && logicalDisplayId > 0) {
        ok =
            _execStatus("screencap", "-d", String.valueOf(logicalDisplayId), "-p", outPath) == 0
                && outFile.length() > 1024;
      }
      if (!ok) {
        ok = _execStatus("screencap", "-p", outPath) == 0 && outFile.length() > 1024;
      }
      if (ok) {
        Log.i("ExDPPrivilegedService", "captureDisplayScreenshot saved: " + outPath + " (physId=" + physId + ")");
        return outPath;
      }
      return null;
    } catch (Throwable e) {
      Log.e("ExDPPrivilegedService", "captureDisplayScreenshot failed", e);
      return null;
    }
  }

  private String _resolvePhysicalDisplayId(int logicalDisplayId) {
    // 1. Parse dumpsys display for exact logicalDisplayId -> uniqueId="local:<64bit>"
    try {
      String dump = _exec("dumpsys", "display");
      int curLogical = -1;
      java.util.regex.Pattern pDisplay = java.util.regex.Pattern.compile("mDisplayId=(\\d+)");
      java.util.regex.Pattern pLocal = java.util.regex.Pattern.compile("uniqueId=\"local:(\\d+)\"");
      for (String line : dump.split("\n")) {
        java.util.regex.Matcher mDisp = pDisplay.matcher(line);
        if (mDisp.find()) {
          curLogical = Integer.parseInt(mDisp.group(1));
        }
        if (curLogical == logicalDisplayId) {
          java.util.regex.Matcher mLoc = pLocal.matcher(line);
          if (mLoc.find()) {
            return mLoc.group(1);
          }
        }
      }
    } catch (Throwable ignored) {
    }
    // 2. Fallback: parse dumpsys SurfaceFlinger --display-id and take the external (non-first) display
    try {
      String sf = _exec("dumpsys", "SurfaceFlinger", "--display-id");
      java.util.regex.Pattern pSf = java.util.regex.Pattern.compile("^Display\\s+(\\d+)\\b");
      java.util.List<String> ids = new java.util.ArrayList<>();
      for (String line : sf.split("\n")) {
        java.util.regex.Matcher m = pSf.matcher(line.trim());
        if (m.find()) {
          ids.add(m.group(1));
        }
      }
      if (ids.size() >= 2) {
        return ids.get(ids.size() - 1);
      }
    } catch (Throwable ignored) {
    }
    return null;
  }

  @Override
  public boolean expandStatusBar(boolean settings) throws RemoteException {
    try {
      String cmd = settings ? "expand-settings" : "expand-notifications";
      Process proc = Runtime.getRuntime().exec(new String[] {"cmd", "statusbar", cmd});
      return proc.waitFor() == 0;
    } catch (Throwable e) {
      Log.w("ExDPPrivilegedService", "expandStatusBar failed: " + e.getMessage());
      return false;
    }
  }
}
