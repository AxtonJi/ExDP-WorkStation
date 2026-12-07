package pku.axtonji.exdp.workstation.input;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.materialswitch.MaterialSwitch;
import pku.axtonji.exdp.workstation.Pref;
import pku.axtonji.exdp.workstation.R;
import pku.axtonji.exdp.workstation.TouchpadActivity;

/**
 * Clean Material 3 Expressive Modal Bottom Sheet consolidating secondary touchpad & AR tools,
 * plus full mode switching and quick navigation when invoked from Fullscreen Direct Touch mode.
 */
public final class TouchpadToolsBottomSheet {

  public interface Callbacks {
    void onSelectMode(int mode);

    void onBack();

    void onHome();

    void onOpenKeyboard();

    void onOpenApps();

    void onExit();

    void onEnterPureFullscreenTrackpad();

    void onOpenScale();

    void onToggleOledDim();

    void onEnterScreenOffRemote();

    void onLockPad();

    void onRotatePad();

    void onRecenterCursor();

    void onRecents();

    void onRightClick();

    void onCaptureExternalScreenshot();

    void onExpandStatusBar();

    void onDirectPreviewChanged(boolean enabled);

    void onSheetDismissed();
  }

  public static void show(
      Context context,
      String statusSubtitle,
      int currentMode,
      boolean fullscreenMode,
      boolean oledDimActive,
      Callbacks cb) {
    BottomSheetDialog dialog = new BottomSheetDialog(context);
    View root = LayoutInflater.from(context).inflate(R.layout.sheet_touchpad_tools, null, false);
    dialog.setContentView(root);
    dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
    dialog.getBehavior().setSkipCollapsed(true);

    TextView subtitle = root.findViewById(R.id.tools_sheet_subtitle);
    if (subtitle != null && statusSubtitle != null) {
      subtitle.setText(statusSubtitle);
    }

    final boolean[] openingAnotherSheet = {false};

    View fullscreenControls = root.findViewById(R.id.sheet_fullscreen_controls);
    if (fullscreenControls != null) {
      fullscreenControls.setVisibility(fullscreenMode ? View.VISIBLE : View.GONE);
      if (fullscreenMode) {
        MaterialButtonToggleGroup group = root.findViewById(R.id.sheet_mode_toggle_group);
        int checkedId =
            currentMode == TouchpadActivity.MODE_AIR_MOUSE
                ? R.id.sheet_mode_airmouse_btn
                : (currentMode == TouchpadActivity.MODE_DIRECT
                    ? R.id.sheet_mode_direct_btn
                    : R.id.sheet_mode_trackpad_btn);
        group.check(checkedId);
        group.addOnButtonCheckedListener(
            (g, id, isChecked) -> {
              if (!isChecked) return;
              int targetMode =
                  id == R.id.sheet_mode_airmouse_btn
                      ? TouchpadActivity.MODE_AIR_MOUSE
                      : (id == R.id.sheet_mode_direct_btn
                          ? TouchpadActivity.MODE_DIRECT
                          : TouchpadActivity.MODE_TRACKPAD);
              if (targetMode != currentMode) {
                dialog.dismiss();
                cb.onSelectMode(targetMode);
              }
            });

        root.findViewById(R.id.sheet_nav_back)
            .setOnClickListener(
                v -> {
                  dialog.dismiss();
                  cb.onBack();
                });
        root.findViewById(R.id.sheet_nav_home)
            .setOnClickListener(
                v -> {
                  dialog.dismiss();
                  cb.onHome();
                });
        root.findViewById(R.id.sheet_nav_keyboard)
            .setOnClickListener(
                v -> {
                  openingAnotherSheet[0] = true;
                  dialog.dismiss();
                  cb.onOpenKeyboard();
                });
        root.findViewById(R.id.sheet_nav_apps)
            .setOnClickListener(
                v -> {
                  openingAnotherSheet[0] = true;
                  dialog.dismiss();
                  cb.onOpenApps();
                });
        root.findViewById(R.id.sheet_nav_exit)
            .setOnClickListener(
                v -> {
                  dialog.dismiss();
                  cb.onExit();
                });
      }
    }

    MaterialButton pureFullscreenBtn = root.findViewById(R.id.tool_pure_fullscreen_btn);
    if (pureFullscreenBtn != null) {
      pureFullscreenBtn.setOnClickListener(
          v -> {
            dialog.dismiss();
            cb.onEnterPureFullscreenTrackpad();
          });
    }

    MaterialButton scaleBtn = root.findViewById(R.id.tool_scale_btn);
    MaterialButton oledBtn = root.findViewById(R.id.tool_oled_dim_btn);
    MaterialButton screenOffBtn = root.findViewById(R.id.tool_screen_off_btn);
    MaterialButton lockBtn = root.findViewById(R.id.tool_lock_btn);
    MaterialButton rotateBtn = root.findViewById(R.id.tool_rotate_btn);
    MaterialButton recenterBtn = root.findViewById(R.id.tool_recenter_btn);
    MaterialButton recentsBtn = root.findViewById(R.id.tool_recents_btn);
    MaterialButton rightClickBtn = root.findViewById(R.id.tool_right_click_btn);
    MaterialButton screenshotBtn = root.findViewById(R.id.tool_screenshot_btn);
    MaterialButton statusBarBtn = root.findViewById(R.id.tool_statusbar_btn);
    MaterialSwitch directPreviewSwitch = root.findViewById(R.id.direct_preview_switch);

    if (oledDimActive) {
      oledBtn.setText(R.string.tool_oled_dim_exit);
    }

    scaleBtn.setOnClickListener(
        v -> {
          openingAnotherSheet[0] = true;
          dialog.dismiss();
          cb.onOpenScale();
        });

    oledBtn.setOnClickListener(
        v -> {
          dialog.dismiss();
          cb.onToggleOledDim();
        });

    screenOffBtn.setOnClickListener(
        v -> {
          dialog.dismiss();
          cb.onEnterScreenOffRemote();
        });

    lockBtn.setOnClickListener(
        v -> {
          dialog.dismiss();
          cb.onLockPad();
        });

    rotateBtn.setOnClickListener(
        v -> {
          dialog.dismiss();
          cb.onRotatePad();
        });

    recenterBtn.setOnClickListener(
        v -> {
          dialog.dismiss();
          cb.onRecenterCursor();
        });

    recentsBtn.setOnClickListener(
        v -> {
          dialog.dismiss();
          cb.onRecents();
        });

    rightClickBtn.setOnClickListener(
        v -> {
          dialog.dismiss();
          cb.onRightClick();
        });

    if (screenshotBtn != null) {
      screenshotBtn.setOnClickListener(
          v -> {
            dialog.dismiss();
            cb.onCaptureExternalScreenshot();
          });
    }

    if (statusBarBtn != null) {
      statusBarBtn.setOnClickListener(
          v -> {
            dialog.dismiss();
            cb.onExpandStatusBar();
          });
    }

    directPreviewSwitch.setChecked(Pref.getDirectTouchPreviewEnabled());
    directPreviewSwitch.setOnCheckedChangeListener(
        (btn, isChecked) -> {
          Pref.setDirectTouchPreviewEnabled(isChecked);
          cb.onDirectPreviewChanged(isChecked);
        });

    dialog.setOnDismissListener(
        d -> {
          if (!openingAnotherSheet[0]) {
            cb.onSheetDismissed();
          }
        });
    dialog.show();
  }
}
