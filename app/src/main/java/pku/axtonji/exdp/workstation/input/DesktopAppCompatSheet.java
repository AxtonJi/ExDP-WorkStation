package pku.axtonji.exdp.workstation.input;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import pku.axtonji.exdp.workstation.Pref;
import pku.axtonji.exdp.workstation.R;
import pku.axtonji.exdp.workstation.State;
import pku.axtonji.exdp.workstation.shizuku.IExDPPrivilegedService;
import pku.axtonji.exdp.workstation.shizuku.ShizukuUtils;
import pku.axtonji.exdp.workstation.shizuku.WorkstationServiceBridge;
import rikka.shizuku.Shizuku;

/**
 * Native Android 15-17 per-app Desktop Mode compatibility manager (no LSPosed required).
 * Uses {@code am compat} via {@link IExDPPrivilegedService} (supports both Shizuku ADB UID 2000
 * and Shizuku Root UID 0).
 */
public final class DesktopAppCompatSheet {

  public static final String CHANGE_EXCLUDE_CAPTION =
      "OVERRIDE_EXCLUDE_CAPTION_INSETS_FROM_APP_BOUNDS";
  public static final String CHANGE_AUTO_RESTART_ON_MOVE =
      "OVERRIDE_AUTO_RESTART_ON_DISPLAY_MOVE";
  public static final String CHANGE_IGNORE_ORIENTATION =
      "OVERRIDE_ENABLE_COMPAT_IGNORE_REQUESTED_ORIENTATION";
  public static final String CHANGE_FORCE_RESIZE = "FORCE_RESIZE_APP";

  private static final String[] COMMON_DESKTOP_PACKAGES = {
    "cn.wps.moffice_hd",
    "cn.wps.moffice_eng",
    "tv.danmaku.bili",
    "tv.danmaku.bilibilihd",
    "com.adobe.reader",
    "com.tencent.mm",
    "com.tencent.mobileqq",
    "com.microsoft.office.officehubrow"
  };

  private static final ExecutorService IO_EXEC = Executors.newSingleThreadExecutor();
  private static final Handler MAIN = new Handler(Looper.getMainLooper());

  public static void show(Context context, int targetDisplayId, Runnable onDismissCallback) {
    if (ShizukuUtils.hasPermission() && State.userService == null) {
      try {
        Shizuku.bindUserService(State.userServiceArgs, State.userServiceConnection);
      } catch (Throwable ignored) {
      }
    }

    BottomSheetDialog dialog = new BottomSheetDialog(context);
    View root =
        LayoutInflater.from(context).inflate(R.layout.sheet_desktop_app_compat, null, false);
    dialog.setContentView(root);

    LinearLayout quickApps = root.findViewById(R.id.compat_quick_apps);
    MaterialButton pickOtherBtn = root.findViewById(R.id.compat_pick_other_app_btn);
    ImageView selectedIcon = root.findViewById(R.id.compat_selected_icon);
    TextView selectedName = root.findViewById(R.id.compat_selected_name);
    TextView selectedPkg = root.findViewById(R.id.compat_selected_pkg);
    MaterialSwitch swCaption = root.findViewById(R.id.compat_switch_caption);
    MaterialSwitch swRestart = root.findViewById(R.id.compat_switch_restart);
    MaterialSwitch swOrientation = root.findViewById(R.id.compat_switch_orientation);
    MaterialSwitch swResize = root.findViewById(R.id.compat_switch_resize);
    MaterialButton resetBtn = root.findViewById(R.id.compat_reset_btn);
    MaterialButton applyBtn = root.findViewById(R.id.compat_apply_btn);
    TextView rroStatusText = root.findViewById(R.id.compat_rro_status_text);
    MaterialSwitch rroSwitch = root.findViewById(R.id.compat_rro_switch);
    MaterialButton rroInstallBtn = root.findViewById(R.id.compat_rro_install_btn);
    MaterialButton rroRemoveBtn = root.findViewById(R.id.compat_rro_remove_btn);

    final boolean[] rroUpdating = {false};
    Runnable refreshRroStatus =
        () -> {
          IExDPPrivilegedService svc = State.userService;
          if (svc == null) {
            rroStatusText.setText(R.string.rro_statusbar_need_shizuku);
            rroSwitch.setVisibility(View.GONE);
            rroInstallBtn.setVisibility(View.GONE);
            rroRemoveBtn.setVisibility(View.GONE);
            return;
          }
          rroStatusText.setText(R.string.rro_statusbar_checking);
          IO_EXEC.execute(
              () -> {
                String status = "NO_ROOT";
                try {
                  String s = svc.getExternalStatusBarOverlayStatus();
                  if (s != null) status = s;
                } catch (Throwable e) {
                  State.log("getExternalStatusBarOverlayStatus failed: " + e.getMessage());
                }
                final String finalStatus = status;
                MAIN.post(
                    () -> {
                      rroUpdating[0] = true;
                      switch (finalStatus) {
                        case "ACTIVE":
                          rroStatusText.setText(R.string.rro_statusbar_status_active);
                          rroSwitch.setVisibility(View.VISIBLE);
                          rroSwitch.setEnabled(true);
                          rroSwitch.setChecked(true);
                          rroInstallBtn.setVisibility(View.GONE);
                          rroRemoveBtn.setVisibility(View.VISIBLE);
                          break;
                        case "INSTALLED_DISABLED":
                          rroStatusText.setText(R.string.rro_statusbar_status_disabled);
                          rroSwitch.setVisibility(View.VISIBLE);
                          rroSwitch.setEnabled(true);
                          rroSwitch.setChecked(false);
                          rroInstallBtn.setVisibility(View.GONE);
                          rroRemoveBtn.setVisibility(View.VISIBLE);
                          break;
                        case "PENDING_REBOOT":
                          rroStatusText.setText(R.string.rro_statusbar_status_pending_reboot);
                          rroSwitch.setVisibility(View.GONE);
                          rroInstallBtn.setVisibility(View.GONE);
                          rroRemoveBtn.setVisibility(View.VISIBLE);
                          break;
                        case "NOT_INSTALLED_ROOT":
                          rroStatusText.setText(R.string.rro_statusbar_status_ready);
                          rroSwitch.setVisibility(View.GONE);
                          rroInstallBtn.setVisibility(View.VISIBLE);
                          rroInstallBtn.setEnabled(true);
                          rroRemoveBtn.setVisibility(View.GONE);
                          break;
                        default:
                          rroStatusText.setText(R.string.rro_statusbar_status_no_root);
                          rroSwitch.setVisibility(View.GONE);
                          rroInstallBtn.setVisibility(View.GONE);
                          rroRemoveBtn.setVisibility(View.GONE);
                          break;
                      }
                      rroUpdating[0] = false;
                    });
              });
        };

    rroSwitch.setOnCheckedChangeListener(
        (btn, isChecked) -> {
          if (rroUpdating[0]) return;
          IExDPPrivilegedService svc = State.userService;
          if (svc == null) return;
          rroSwitch.setEnabled(false);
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
                      rroSwitch.setEnabled(true);
                      Toast.makeText(
                              context,
                              finalOk
                                  ? (isChecked
                                      ? R.string.flush_external_statusbar_enabled
                                      : R.string.flush_external_statusbar_restored)
                                  : R.string.rro_statusbar_action_failed,
                              Toast.LENGTH_SHORT)
                          .show();
                      refreshRroStatus.run();
                    });
              });
        });

    rroInstallBtn.setOnClickListener(
        v -> {
          IExDPPrivilegedService svc = State.userService;
          if (svc == null) {
            Toast.makeText(context, R.string.shizuku_required, Toast.LENGTH_SHORT).show();
            return;
          }
          rroInstallBtn.setEnabled(false);
          IO_EXEC.execute(
              () -> {
                boolean ok = false;
                try {
                  java.io.File sysUiApk =
                      _extractAssetOverlay(
                          context, "overlays/ExDPSystemUIOverlay.apk", "ExDPSystemUIOverlay.apk");
                  java.io.File fwApk =
                      _extractAssetOverlay(
                          context, "overlays/ExDPFrameworkOverlay.apk", "ExDPFrameworkOverlay.apk");
                  if (sysUiApk != null && fwApk != null) {
                    ok =
                        svc.installExternalStatusBarOverlay(
                            sysUiApk.getAbsolutePath(), fwApk.getAbsolutePath());
                  }
                } catch (Throwable e) {
                  State.log("installExternalStatusBarOverlay failed: " + e.getMessage());
                }
                final boolean finalOk = ok;
                MAIN.post(
                    () -> {
                      rroInstallBtn.setEnabled(true);
                      Toast.makeText(
                              context,
                              finalOk
                                  ? R.string.rro_statusbar_installed_reboot
                                  : R.string.rro_statusbar_action_failed,
                              Toast.LENGTH_LONG)
                          .show();
                      refreshRroStatus.run();
                    });
              });
        });

    rroRemoveBtn.setOnClickListener(
        v -> {
          IExDPPrivilegedService svc = State.userService;
          if (svc == null) return;
          rroRemoveBtn.setEnabled(false);
          IO_EXEC.execute(
              () -> {
                boolean ok = false;
                try {
                  ok = svc.removeExternalStatusBarOverlay();
                } catch (Throwable e) {
                  State.log("removeExternalStatusBarOverlay failed: " + e.getMessage());
                }
                final boolean finalOk = ok;
                MAIN.post(
                    () -> {
                      rroRemoveBtn.setEnabled(true);
                      Toast.makeText(
                              context,
                              finalOk
                                  ? R.string.rro_statusbar_removed
                                  : R.string.rro_statusbar_action_failed,
                              Toast.LENGTH_SHORT)
                          .show();
                      refreshRroStatus.run();
                    });
              });
        });

    refreshRroStatus.run();

    PackageManager pm = context.getPackageManager();
    final String[] currentPkg = {null};

    Runnable updateButtons =
        () -> {
          boolean ready =
              currentPkg[0] != null && ShizukuUtils.hasPermission() && State.userService != null;
          swCaption.setEnabled(ready);
          swRestart.setEnabled(ready);
          swOrientation.setEnabled(ready);
          swResize.setEnabled(ready);
          resetBtn.setEnabled(ready);
          applyBtn.setEnabled(ready);
        };

    java.util.function.Consumer<String> selectPackage =
        pkg -> {
          currentPkg[0] = pkg;
          try {
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            selectedIcon.setImageDrawable(pm.getApplicationIcon(info));
            selectedName.setText(pm.getApplicationLabel(info));
            selectedPkg.setText(pkg);
          } catch (PackageManager.NameNotFoundException e) {
            selectedName.setText(pkg);
            selectedPkg.setText(pkg);
          }
          updateButtons.run();
          IExDPPrivilegedService svc = State.userService;
          if (svc == null) {
            if (!ShizukuUtils.hasPermission()) {
              Toast.makeText(context, R.string.shizuku_required, Toast.LENGTH_SHORT).show();
            }
            return;
          }
          IO_EXEC.execute(
              () -> {
                Set<String> active = new HashSet<>();
                try {
                  String csv = svc.getAppCompatFlags(pkg);
                  if (csv != null && !csv.isEmpty()) {
                    active.addAll(Arrays.asList(csv.split(",")));
                  }
                } catch (Throwable e) {
                  State.log("getAppCompatFlags failed: " + e.getMessage());
                }
                MAIN.post(
                    () -> {
                      if (!pkg.equals(currentPkg[0])) return;
                      swCaption.setChecked(active.contains(CHANGE_EXCLUDE_CAPTION));
                      swRestart.setChecked(active.contains(CHANGE_AUTO_RESTART_ON_MOVE));
                      swOrientation.setChecked(active.contains(CHANGE_IGNORE_ORIENTATION));
                      swResize.setChecked(active.contains(CHANGE_FORCE_RESIZE));
                    });
              });
        };

    // Populate quick chips: running external display apps + installed common desktop apps
    Set<String> quickPkgs = new LinkedHashSet<>();
    if (targetDisplayId > Display.DEFAULT_DISPLAY) {
      for (State.RunningTaskEntry t : State.getRunningTasksOnDisplay(context, targetDisplayId)) {
        if (t.packageName != null) quickPkgs.add(t.packageName);
      }
    }
    for (String pkg : COMMON_DESKTOP_PACKAGES) {
      if (_isInstalled(pm, pkg)) {
        quickPkgs.add(pkg);
      }
    }

    quickApps.removeAllViews();
    float density = context.getResources().getDisplayMetrics().density;
    for (String pkg : quickPkgs) {
      try {
        ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
        Chip chip = new Chip(context);
        chip.setText(pm.getApplicationLabel(info));
        chip.setChipIcon(pm.getApplicationIcon(info));
        chip.setChipIconVisible(true);
        LinearLayout.LayoutParams lp =
            new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd((int) (8 * density));
        chip.setLayoutParams(lp);
        chip.setOnClickListener(v -> selectPackage.accept(pkg));
        quickApps.addView(chip);
      } catch (PackageManager.NameNotFoundException ignored) {
      }
    }

    if (!quickPkgs.isEmpty()) {
      selectPackage.accept(quickPkgs.iterator().next());
    } else {
      updateButtons.run();
    }

    pickOtherBtn.setOnClickListener(
        v -> _showAllAppsPicker(context, pm, selectPackage::accept));

    applyBtn.setOnClickListener(
        v -> {
          String pkg = currentPkg[0];
          IExDPPrivilegedService svc = State.userService;
          if (pkg == null || svc == null) {
            Toast.makeText(context, R.string.shizuku_required, Toast.LENGTH_SHORT).show();
            return;
          }
          boolean cCaption = swCaption.isChecked();
          boolean cRestart = swRestart.isChecked();
          boolean cOrient = swOrientation.isChecked();
          boolean cResize = swResize.isChecked();
          applyBtn.setEnabled(false);
          IO_EXEC.execute(
              () -> {
                boolean ok = true;
                try {
                  ok &= svc.setAppCompatOverride(pkg, CHANGE_EXCLUDE_CAPTION, cCaption);
                  ok &= svc.setAppCompatOverride(pkg, CHANGE_AUTO_RESTART_ON_MOVE, cRestart);
                  ok &= svc.setAppCompatOverride(pkg, CHANGE_IGNORE_ORIENTATION, cOrient);
                  ok &= svc.setAppCompatOverride(pkg, CHANGE_FORCE_RESIZE, cResize);
                  svc.forceStopPackage(pkg);
                } catch (Throwable e) {
                  ok = false;
                  State.log("apply desktop compat failed: " + e.getMessage());
                }
                final boolean finalOk = ok;
                MAIN.post(
                    () -> {
                      applyBtn.setEnabled(true);
                      Toast.makeText(
                              context,
                              finalOk
                                  ? R.string.compat_applied_restarting
                                  : R.string.compat_apply_partial,
                              Toast.LENGTH_SHORT)
                          .show();
                      if (targetDisplayId > Display.DEFAULT_DISPLAY) {
                        MAIN.postDelayed(
                            () ->
                                WorkstationServiceBridge.launchPackage(
                                    context, pkg, targetDisplayId),
                            260);
                      }
                    });
              });
        });

    resetBtn.setOnClickListener(
        v -> {
          String pkg = currentPkg[0];
          IExDPPrivilegedService svc = State.userService;
          if (pkg == null || svc == null) return;
          IO_EXEC.execute(
              () -> {
                try {
                  svc.setAppCompatOverride(pkg, CHANGE_EXCLUDE_CAPTION, false);
                  svc.setAppCompatOverride(pkg, CHANGE_AUTO_RESTART_ON_MOVE, false);
                  svc.setAppCompatOverride(pkg, CHANGE_IGNORE_ORIENTATION, false);
                  svc.setAppCompatOverride(pkg, CHANGE_FORCE_RESIZE, false);
                  svc.forceStopPackage(pkg);
                } catch (Throwable e) {
                  State.log("reset desktop compat failed: " + e.getMessage());
                }
                MAIN.post(
                    () -> {
                      swCaption.setChecked(false);
                      swRestart.setChecked(false);
                      swOrientation.setChecked(false);
                      swResize.setChecked(false);
                      Toast.makeText(context, R.string.compat_reset_done, Toast.LENGTH_SHORT)
                          .show();
                    });
              });
        });

    dialog.setOnDismissListener(
        d -> {
          if (onDismissCallback != null) onDismissCallback.run();
        });
    dialog.show();
  }

  private static java.io.File _extractAssetOverlay(
      Context context, String assetPath, String outName) {
    java.io.File dir = new java.io.File(context.getCacheDir(), "exdp_overlays");
    if (!dir.exists() && !dir.mkdirs()) {
      return null;
    }
    java.io.File outFile = new java.io.File(dir, outName);
    try (java.io.InputStream in = context.getAssets().open(assetPath);
        java.io.FileOutputStream out = new java.io.FileOutputStream(outFile)) {
      byte[] buf = new byte[8192];
      int n;
      while ((n = in.read(buf)) != -1) {
        out.write(buf, 0, n);
      }
      out.flush();
      outFile.setReadable(true, false);
      return outFile;
    } catch (Throwable e) {
      State.log("extractAssetOverlay failed (" + assetPath + "): " + e.getMessage());
      return null;
    }
  }

  private static boolean _isInstalled(PackageManager pm, String pkg) {
    try {
      pm.getPackageInfo(pkg, 0);
      return true;
    } catch (PackageManager.NameNotFoundException e) {
      return false;
    }
  }

  private static void _showAllAppsPicker(
      Context context, PackageManager pm, java.util.function.Consumer<String> onSelected) {
    List<ApplicationInfo> installed = pm.getInstalledApplications(0);
    List<ApplicationInfo> launchable = new ArrayList<>();
    for (ApplicationInfo info : installed) {
      if (pm.getLaunchIntentForPackage(info.packageName) == null) continue;
      if (context.getPackageName().equals(info.packageName)) continue;
      launchable.add(info);
    }
    Collections.sort(
        launchable,
        Comparator.comparingLong((ApplicationInfo a) -> -Pref.getLaunchTime(a.packageName))
            .thenComparing(a -> String.valueOf(pm.getApplicationLabel(a)).toLowerCase(Locale.ROOT)));

    String[] labels = new String[launchable.size()];
    for (int i = 0; i < launchable.size(); i++) {
      ApplicationInfo info = launchable.get(i);
      labels[i] = pm.getApplicationLabel(info) + "\n" + info.packageName;
    }

    new MaterialAlertDialogBuilder(context)
        .setTitle(R.string.compat_pick_any_app)
        .setItems(
            labels,
            (d, which) -> {
              if (which >= 0 && which < launchable.size()) {
                onSelected.accept(launchable.get(which).packageName);
              }
            })
        .setNegativeButton(R.string.cancel, null)
        .show();
  }
}
