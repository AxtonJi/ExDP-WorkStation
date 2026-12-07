package pku.axtonji.exdp.workstation.input;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.IWindowManager;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import pku.axtonji.exdp.workstation.Pref;
import pku.axtonji.exdp.workstation.R;
import pku.axtonji.exdp.workstation.State;
import pku.axtonji.exdp.workstation.shizuku.IExDPPrivilegedService;
import pku.axtonji.exdp.workstation.shizuku.PermissionManager;
import pku.axtonji.exdp.workstation.shizuku.ShizukuUtils;
import pku.axtonji.exdp.workstation.shizuku.WorkstationServiceBridge;

/**
 * Material 3 Modal Bottom Sheet providing quick 4K/Desktop DPI presets, external status-bar top
 * padding flush (runtime fabricated RRO, no LSPosed required), immersive fullscreen toggle, and
 * per-app Desktop Mode window compatibility fixes.
 */
public final class DisplayScaleBottomSheet {

  private static final ExecutorService IO_EXEC = Executors.newSingleThreadExecutor();
  private static final Handler MAIN = new Handler(Looper.getMainLooper());

  public static void show(Context context, int displayId, Runnable onDismissCallback) {
    BottomSheetDialog dialog = new BottomSheetDialog(context);
    View root = LayoutInflater.from(context).inflate(R.layout.sheet_display_scale, null, false);
    dialog.setContentView(root);

    TextView valueText = root.findViewById(R.id.scale_value_label);
    Slider slider = root.findViewById(R.id.scale_slider);
    Chip chip160 = root.findViewById(R.id.dpi_preset_160);
    Chip chip240 = root.findViewById(R.id.dpi_preset_240);
    Chip chip280 = root.findViewById(R.id.dpi_preset_280);
    Chip chip320 = root.findViewById(R.id.dpi_preset_320);
    MaterialButton applyBtn = root.findViewById(R.id.scale_apply_btn);
    MaterialButton resetBtn = root.findViewById(R.id.scale_reset_btn);
    MaterialSwitch flushStatusBarSwitch = root.findViewById(R.id.flush_statusbar_switch);
    MaterialSwitch immersiveSwitch = root.findViewById(R.id.immersive_fullscreen_switch);
    MaterialButton openCompatBtn = root.findViewById(R.id.open_desktop_compat_btn);

    int baseDpi = _getBaseDensity(context, displayId);
    int currentDpi = _getCurrentDensity(context, displayId, baseDpi);
    int currentPct = Math.round(currentDpi * 100f / Math.max(72, baseDpi));
    currentPct = Math.max(60, Math.min(180, ((currentPct + 2) / 5) * 5));

    slider.setValue(currentPct);
    _updateLabel(context, valueText, currentPct, baseDpi);

    slider.addOnChangeListener(
        (s, value, fromUser) -> _updateLabel(context, valueText, Math.round(value), baseDpi));

    boolean hasShizuku = ShizukuUtils.hasPermission();
    boolean canModifyDisplay = hasShizuku && displayId != Display.DEFAULT_DISPLAY;
    applyBtn.setEnabled(canModifyDisplay);
    resetBtn.setEnabled(canModifyDisplay);

    java.util.function.IntConsumer applyExactDpi =
        targetDpi -> {
          if (!canModifyDisplay) {
            Toast.makeText(context, R.string.shizuku_required, Toast.LENGTH_SHORT).show();
            return;
          }
          try {
            IWindowManager wm = WorkstationServiceBridge.getWindowManager();
            wm.setForcedDisplayDensityForUser(displayId, targetDpi, 0);
            int pct = Math.max(60, Math.min(180, ((Math.round(targetDpi * 100f / Math.max(72, baseDpi)) + 2) / 5) * 5));
            slider.setValue(pct);
            valueText.setText(context.getString(R.string.scale_preview_format, pct, targetDpi));
            Toast.makeText(
                    context,
                    context.getString(R.string.scale_applied_format, pct, targetDpi),
                    Toast.LENGTH_SHORT)
                .show();
          } catch (Throwable e) {
            State.log("failed to apply DPI preset: " + e.getMessage());
            Toast.makeText(context, R.string.shizuku_required, Toast.LENGTH_SHORT).show();
          }
        };

    chip160.setOnClickListener(v -> applyExactDpi.accept(160));
    chip240.setOnClickListener(v -> applyExactDpi.accept(240));
    chip280.setOnClickListener(v -> applyExactDpi.accept(280));
    chip320.setOnClickListener(v -> applyExactDpi.accept(320));

    applyBtn.setOnClickListener(
        v -> {
          int pct = Math.round(slider.getValue());
          int targetDpi = Math.max(72, Math.round(baseDpi * pct / 100f));
          applyExactDpi.accept(targetDpi);
        });

    resetBtn.setOnClickListener(
        v -> {
          try {
            IWindowManager wm = WorkstationServiceBridge.getWindowManager();
            wm.clearForcedDisplayDensityForUser(displayId, 0);
            slider.setValue(100f);
            Toast.makeText(context, R.string.scale_reset_done, Toast.LENGTH_SHORT).show();
          } catch (Throwable e) {
            State.log("failed to reset display scale: " + e.getMessage());
            Toast.makeText(context, R.string.shizuku_required, Toast.LENGTH_SHORT).show();
          }
        });

    // External status-bar flush switch (native fabricated RRO, auto-restores on disconnect)
    flushStatusBarSwitch.setEnabled(hasShizuku && State.userService != null);
    flushStatusBarSwitch.setChecked(Pref.getAutoFlushExternalStatusBar());
    if (State.userService != null) {
      IExDPPrivilegedService svc = State.userService;
      IO_EXEC.execute(
          () -> {
            try {
              boolean active = svc.isExternalStatusBarFlushActive();
              MAIN.post(
                  () -> {
                    flushStatusBarSwitch.setOnCheckedChangeListener(null);
                    flushStatusBarSwitch.setChecked(active);
                    _bindFlushSwitch(context, flushStatusBarSwitch);
                  });
            } catch (Throwable ignored) {
              MAIN.post(() -> _bindFlushSwitch(context, flushStatusBarSwitch));
            }
          });
    } else {
      _bindFlushSwitch(context, flushStatusBarSwitch);
    }

    String policy =
        Settings.Global.getString(context.getContentResolver(), "policy_control");
    boolean immersive = policy != null && policy.contains("immersive.full");
    immersiveSwitch.setChecked(immersive);
    immersiveSwitch.setOnCheckedChangeListener(
        (btn, isChecked) -> {
          PermissionManager.grant("android.permission.WRITE_SECURE_SETTINGS");
          try {
            Settings.Global.putString(
                context.getContentResolver(),
                "policy_control",
                isChecked ? "immersive.full=*" : "null");
          } catch (SecurityException e) {
            State.log("immersive toggle requires WRITE_SECURE_SETTINGS: " + e.getMessage());
            Toast.makeText(context, R.string.shizuku_required, Toast.LENGTH_SHORT).show();
            btn.setChecked(!isChecked);
          }
        });

    final boolean[] handedOffToCompat = {false};
    openCompatBtn.setOnClickListener(
        v -> {
          handedOffToCompat[0] = true;
          dialog.dismiss();
          DesktopAppCompatSheet.show(context, displayId, onDismissCallback);
        });

    dialog.setOnDismissListener(
        d -> {
          if (!handedOffToCompat[0] && onDismissCallback != null) {
            onDismissCallback.run();
          }
        });
    dialog.show();
  }

  private static void _bindFlushSwitch(Context context, MaterialSwitch sw) {
    sw.setOnCheckedChangeListener(
        (btn, isChecked) -> {
          IExDPPrivilegedService svc = State.userService;
          if (svc == null) {
            Toast.makeText(context, R.string.shizuku_required, Toast.LENGTH_SHORT).show();
            btn.setChecked(!isChecked);
            return;
          }
          Pref.setAutoFlushExternalStatusBar(isChecked);
          btn.setEnabled(false);
          IO_EXEC.execute(
              () -> {
                boolean ok = false;
                try {
                  ok = svc.setExternalStatusBarFlush(isChecked);
                } catch (Throwable e) {
                  State.log("setExternalStatusBarFlush failed: " + e.getMessage());
                }
                final boolean finalOk = ok;
                MAIN.post(
                    () -> {
                      btn.setEnabled(true);
                      if (!finalOk) {
                        btn.setOnCheckedChangeListener(null);
                        btn.setChecked(!isChecked);
                        _bindFlushSwitch(context, sw);
                        Toast.makeText(
                                context, R.string.flush_external_statusbar_failed, Toast.LENGTH_SHORT)
                            .show();
                      } else {
                        Toast.makeText(
                                context,
                                isChecked
                                    ? R.string.flush_external_statusbar_enabled
                                    : R.string.flush_external_statusbar_restored,
                                Toast.LENGTH_SHORT)
                            .show();
                      }
                    });
              });
        });
  }

  private static void _updateLabel(Context ctx, TextView tv, int pct, int baseDpi) {
    int targetDpi = Math.max(72, Math.round(baseDpi * pct / 100f));
    tv.setText(ctx.getString(R.string.scale_preview_format, pct, targetDpi));
  }

  private static int _getBaseDensity(Context context, int displayId) {
    if (ShizukuUtils.hasPermission()) {
      try {
        int base = WorkstationServiceBridge.getWindowManager().getInitialDisplayDensity(displayId);
        if (base >= 72) return base;
      } catch (Throwable ignored) {
      }
    }
    return _getCurrentDensity(context, displayId, DisplayMetrics.DENSITY_XHIGH);
  }

  private static int _getCurrentDensity(Context context, int displayId, int fallback) {
    DisplayManager dm = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
    Display display = dm != null ? dm.getDisplay(displayId) : null;
    if (display != null) {
      DisplayMetrics metrics = new DisplayMetrics();
      display.getRealMetrics(metrics);
      if (metrics.densityDpi >= 72) return metrics.densityDpi;
    }
    return fallback;
  }
}
