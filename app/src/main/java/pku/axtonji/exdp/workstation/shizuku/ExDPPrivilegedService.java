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
}
