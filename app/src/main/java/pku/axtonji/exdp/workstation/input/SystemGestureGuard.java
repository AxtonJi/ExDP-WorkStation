package pku.axtonji.exdp.workstation.input;

import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import androidx.core.view.ViewCompat;
import pku.axtonji.exdp.workstation.State;
import pku.axtonji.exdp.workstation.shizuku.IExDPPrivilegedService;
import pku.axtonji.exdp.workstation.shizuku.ShizukuUtils;
import rikka.shizuku.Shizuku;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Multi-layer system gesture guard for dedicated Touchpad / Workstation sessions.
 * Prevents accidental Android Back, Home, Recents, and Notification Shade swipes while swiping
 * across the touchpad without requiring LSPosed or breaking external display app launches.
 */
public final class SystemGestureGuard {
  private static final String TAG = "SystemGestureGuard";
  private static final String PREF_NAME = "exdp_gesture_guard";
  private static final String KEY_SUPPRESSED = "back_edges_suppressed";
  private static final String KEY_ORIG_LEFT = "orig_back_scale_left";
  private static final String KEY_ORIG_RIGHT = "orig_back_scale_right";
  private static final String SETTING_LEFT = "back_gesture_inset_scale_left";
  private static final String SETTING_RIGHT = "back_gesture_inset_scale_right";
  private static final ExecutorService NAV_LOCK_EXECUTOR = Executors.newSingleThreadExecutor();
  private static volatile boolean wantNavLocked = false;

  private SystemGestureGuard() {}

  /**
   * Locks or unlocks system bottom Home pill, Recents, Back, Assistant, and Notification Shade
   * via IStatusBarService.disableForUser in ExDPPrivilegedService. Automatically releases if the
   * app exits, pauses, or crashes (IBinder death recipient).
   */
  public static void setSystemNavBarLocked(boolean locked) {
    wantNavLocked = locked;
    if (locked && State.userService == null && ShizukuUtils.hasPermission()) {
      try {
        Shizuku.peekUserService(State.userServiceArgs, State.userServiceConnection);
        Shizuku.bindUserService(State.userServiceArgs, State.userServiceConnection);
      } catch (Throwable ignored) {
      }
    }
    syncNavLockNow();
  }

  /** Re-applies desired system nav lock state once ExDPPrivilegedService finishes connecting. */
  public static void syncNavLockNow() {
    final boolean target = wantNavLocked;
    NAV_LOCK_EXECUTOR.execute(
        () -> {
          IExDPPrivilegedService svc = State.userService;
          if (svc == null) return;
          try {
            svc.setSystemNavLock(target);
          } catch (Throwable e) {
            Log.w(TAG, "setSystemNavLock(" + target + ") IPC failed: " + e.getMessage());
          }
        });
  }

  /** Enforces full immersive sticky mode + keep-screen-on across all Android versions. */
  @SuppressWarnings("deprecation")
  public static void applyImmersiveSticky(Window window) {
    if (window == null) return;
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      WindowInsetsController controller = window.getInsetsController();
      if (controller != null) {
        controller.setSystemBarsBehavior(
            WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.hide(WindowInsets.Type.systemBars());
      }
    } else {
      View decor = window.getDecorView();
      if (decor != null) {
        decor.setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
      }
    }
  }

  /**
   * Registers Android's maximum allowed 200dp vertical gesture exclusion bands along both left
   * and right edges plus a bottom edge band on the target view (activity root or touch overlay).
   */
  public static void applyExclusionRects(View target) {
    if (target == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
    int w = target.getWidth();
    int h = target.getHeight();
    if (w <= 0 || h <= 0) return;

    float density = target.getResources().getDisplayMetrics().density;
    int edgeWidth = Math.max(1, (int) (48f * density));
    int maxBandHeight = Math.min(h, Math.max(1, (int) (200f * density)));
    int bandTop = Math.max(0, (h - maxBandHeight) / 2);
    int bandBottom = Math.min(h, bandTop + maxBandHeight);
    int bottomHeight = Math.min(h, Math.max(1, (int) (48f * density)));

    List<Rect> rects = new ArrayList<>(3);
    rects.add(new Rect(0, bandTop, Math.min(w, edgeWidth), bandBottom));
    rects.add(new Rect(Math.max(0, w - edgeWidth), bandTop, w, bandBottom));
    rects.add(new Rect(0, Math.max(0, h - bottomHeight), w, h));
    ViewCompat.setSystemGestureExclusionRects(target, rects);
  }

  /**
   * Temporarily sets AOSP back_gesture_inset_scale_left/right to 0 while the touchpad is active
   * (requires WRITE_SECURE_SETTINGS, granted automatically via ADB/Shizuku/Root). Saves original
   * values persistently so they are always restored on pause, exit, or crash recovery.
   */
  public static void suppressSystemBackEdges(Context context) {
    if (context == null) return;
    if (context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
        != PackageManager.PERMISSION_GRANTED) {
      return;
    }
    try {
      SharedPreferences prefs =
          context.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
      ContentResolver cr = context.getContentResolver();
      if (!prefs.getBoolean(KEY_SUPPRESSED, false)) {
        String origLeft = Settings.Secure.getString(cr, SETTING_LEFT);
        String origRight = Settings.Secure.getString(cr, SETTING_RIGHT);
        prefs
            .edit()
            .putString(KEY_ORIG_LEFT, origLeft != null ? origLeft : "1.0")
            .putString(KEY_ORIG_RIGHT, origRight != null ? origRight : "1.0")
            .putBoolean(KEY_SUPPRESSED, true)
            .apply();
      }
      Settings.Secure.putString(cr, SETTING_LEFT, "0.0");
      Settings.Secure.putString(cr, SETTING_RIGHT, "0.0");
    } catch (Throwable e) {
      Log.w(TAG, "suppressSystemBackEdges failed: " + e.getMessage());
    }
  }

  /** Restores the exact original back_gesture_inset_scale_left/right values. */
  public static void restoreSystemBackEdges(Context context) {
    if (context == null) return;
    SharedPreferences prefs =
        context.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    if (!prefs.getBoolean(KEY_SUPPRESSED, false)) {
      return;
    }
    if (context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
        != PackageManager.PERMISSION_GRANTED) {
      prefs.edit().putBoolean(KEY_SUPPRESSED, false).apply();
      return;
    }
    try {
      ContentResolver cr = context.getContentResolver();
      String origLeft = prefs.getString(KEY_ORIG_LEFT, "1.0");
      String origRight = prefs.getString(KEY_ORIG_RIGHT, "1.0");
      Settings.Secure.putString(cr, SETTING_LEFT, origLeft);
      Settings.Secure.putString(cr, SETTING_RIGHT, origRight);
      prefs.edit().putBoolean(KEY_SUPPRESSED, false).apply();
    } catch (Throwable e) {
      Log.w(TAG, "restoreSystemBackEdges failed: " + e.getMessage());
    }
  }
}
