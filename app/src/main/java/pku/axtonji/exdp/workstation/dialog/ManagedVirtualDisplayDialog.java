package pku.axtonji.exdp.workstation.dialog;

import android.content.Context;
import android.graphics.Point;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.LayoutInflater;
import android.view.View;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import pku.axtonji.exdp.workstation.TvFocus;
import pku.axtonji.exdp.workstation.Pref;
import pku.axtonji.exdp.workstation.R;
import pku.axtonji.exdp.workstation.State;
import pku.axtonji.exdp.workstation.job.PresentManagedVirtualDisplay;
import pku.axtonji.exdp.workstation.job.VirtualDisplayArgs;
import pku.axtonji.exdp.workstation.shizuku.WorkstationServiceBridge;

public class ManagedVirtualDisplayDialog {
  public static void show(Context context, Display display, int displayId) {
    View dialogView =
        LayoutInflater.from(context).inflate(R.layout.dialog_managed_virtual_display, null);

    MaterialCheckBox rotatesWithContentCheckbox =
        dialogView.findViewById(R.id.rotates_with_content_checkbox);
    MaterialCheckBox skipScreenCaptureCheckbox =
        dialogView.findViewById(R.id.skip_screen_capture_checkbox);
    MaterialCheckBox autoManagedVirtualDisplayCheckbox =
        dialogView.findViewById(R.id.auto_managed_virtual_display_checkbox);

    rotatesWithContentCheckbox.setChecked(Pref.getRotatesWithContent());
    skipScreenCaptureCheckbox.setChecked(Pref.getSkipScreenCapturePermission());
    autoManagedVirtualDisplayCheckbox.setChecked(
        Pref.getAutoManagedVirtualDisplay(display.getName()));

    Point initialSize = new Point();
    WorkstationServiceBridge.getWindowManager().getInitialDisplaySize(displayId, initialSize);
    TvFocus.attach(new MaterialAlertDialogBuilder(context)
        .setTitle(context.getString(R.string.managed_virtual_display_settings))
        .setView(dialogView)
        .setPositiveButton(
            context.getString(R.string.ok),
            (dialog, which) -> {
              Pref.setRotatesWithContent(rotatesWithContentCheckbox.isChecked());
              Pref.setSkipScreenCapturePermission(skipScreenCaptureCheckbox.isChecked());
              boolean autoManagedVirtualDisplay = autoManagedVirtualDisplayCheckbox.isChecked();
              Pref.setAutoManagedVirtualDisplay(display.getName(), autoManagedVirtualDisplay);
              if (autoManagedVirtualDisplay) {
                Pref.setAutoOpenLastApp(display.getName(), false);
              }

              DisplayMetrics metrics = new DisplayMetrics();
              display.getMetrics(metrics);
              State.startNewJob(
                  new PresentManagedVirtualDisplay(
                      display,
                      new VirtualDisplayArgs(
                          context.getString(R.string.managed_virtual_display_name),
                          initialSize.x,
                          initialSize.y,
                          (int) display.getRefreshRate(),
                          metrics.densityDpi,
                          Pref.getRotatesWithContent())));
            })
        .setNegativeButton(context.getString(R.string.cancel), null)
        .show());
  }
}
