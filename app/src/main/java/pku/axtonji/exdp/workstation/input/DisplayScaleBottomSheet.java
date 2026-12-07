package pku.axtonji.exdp.workstation.input;

import android.content.Context;
import android.hardware.display.DisplayManager;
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
import pku.axtonji.exdp.workstation.R;
import pku.axtonji.exdp.workstation.State;
import pku.axtonji.exdp.workstation.shizuku.PermissionManager;
import pku.axtonji.exdp.workstation.shizuku.WorkstationServiceBridge;
import pku.axtonji.exdp.workstation.shizuku.ShizukuUtils;

/**
 * Material 3 Modal Bottom Sheet providing quick AR-glasses / Desktop DPI scaling slider and
 * immersive fullscreen toggle for the target external display.
 */
public final class DisplayScaleBottomSheet {

  public static void show(Context context, int displayId, Runnable onDismissCallback) {
    BottomSheetDialog dialog = new BottomSheetDialog(context);
    View root = LayoutInflater.from(context).inflate(R.layout.sheet_display_scale, null, false);
    dialog.setContentView(root);

    TextView valueText = root.findViewById(R.id.scale_value_label);
    Slider slider = root.findViewById(R.id.scale_slider);
    Chip chip75 = root.findViewById(R.id.scale_preset_75);
    Chip chip100 = root.findViewById(R.id.scale_preset_100);
    Chip chip125 = root.findViewById(R.id.scale_preset_125);
    Chip chip150 = root.findViewById(R.id.scale_preset_150);
    MaterialButton applyBtn = root.findViewById(R.id.scale_apply_btn);
    MaterialButton resetBtn = root.findViewById(R.id.scale_reset_btn);
    MaterialSwitch immersiveSwitch = root.findViewById(R.id.immersive_fullscreen_switch);

    int baseDpi = _getBaseDensity(context, displayId);
    int currentDpi = _getCurrentDensity(context, displayId, baseDpi);
    int currentPct = Math.round(currentDpi * 100f / Math.max(72, baseDpi));
    currentPct = Math.max(60, Math.min(160, ((currentPct + 2) / 5) * 5));

    slider.setValue(currentPct);
    _updateLabel(context, valueText, currentPct, baseDpi);

    slider.addOnChangeListener(
        (s, value, fromUser) -> _updateLabel(context, valueText, Math.round(value), baseDpi));

    chip75.setOnClickListener(v -> slider.setValue(75f));
    chip100.setOnClickListener(v -> slider.setValue(100f));
    chip125.setOnClickListener(v -> slider.setValue(125f));
    chip150.setOnClickListener(v -> slider.setValue(150f));

    boolean hasShizuku = ShizukuUtils.hasPermission();
    applyBtn.setEnabled(hasShizuku && displayId != Display.DEFAULT_DISPLAY);
    resetBtn.setEnabled(hasShizuku && displayId != Display.DEFAULT_DISPLAY);

    applyBtn.setOnClickListener(
        v -> {
          int pct = Math.round(slider.getValue());
          int targetDpi = Math.max(72, Math.round(baseDpi * pct / 100f));
          try {
            IWindowManager wm = WorkstationServiceBridge.getWindowManager();
            wm.setForcedDisplayDensityForUser(displayId, targetDpi, 0);
            Toast.makeText(
                    context,
                    context.getString(R.string.scale_applied_format, pct, targetDpi),
                    Toast.LENGTH_SHORT)
                .show();
          } catch (Throwable e) {
            State.log("failed to apply display scale: " + e.getMessage());
            Toast.makeText(context, R.string.shizuku_required, Toast.LENGTH_SHORT).show();
          }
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

    dialog.setOnDismissListener(
        d -> {
          if (onDismissCallback != null) onDismissCallback.run();
        });
    dialog.show();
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
