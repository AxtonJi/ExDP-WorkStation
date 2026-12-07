package pku.axtonji.exdp.workstation;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.Display;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.navigation.Navigation;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.transition.MaterialSharedAxis;
import pku.axtonji.exdp.workstation.job.AcquireShizuku;
import pku.axtonji.exdp.workstation.shizuku.ShizukuUtils;
import java.util.ArrayList;
import java.util.List;

public class OverviewFragment extends Fragment {
  private TextView shizukuStatus;
  private MaterialButton shizukuPermissionBtn;
  private TextView accessibilityStatus;
  private MaterialButton accessibilityPermissionBtn;
  private TextView inputBindingStatus;
  private LinearLayout displaysContainer;
  private MaterialCardView permissionsStatusCard;
  private TextView permissionsStatusTitle;
  private TextView permissionsStatusDetail;
  private ImageView permissionsStatusIcon;
  private MaterialButton quickTouchpadBtn;
  private MaterialButton quickAirMouseBtn;

  private final DisplayManager.DisplayListener displayListener =
      new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int id) {
          _refreshDisplayList();
        }

        @Override
        public void onDisplayRemoved(int id) {
          _refreshDisplayList();
        }

        @Override
        public void onDisplayChanged(int id) {
          _refreshDisplayList();
        }
      };

  @Override
  public void onCreate(@Nullable Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    setExitTransition(new MaterialSharedAxis(MaterialSharedAxis.X, true));
    setReenterTransition(new MaterialSharedAxis(MaterialSharedAxis.X, false));
  }

  @Override
  public View onCreateView(
      LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
    View view = inflater.inflate(R.layout.fragment_overview, container, false);

    TextView shizukuStatusPrefix = view.findViewById(R.id.shizuku_status_prefix);
    shizukuStatusPrefix.setOnClickListener(
        v ->
            startActivity(
                new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/rikkaapps/shizuku"))));

    shizukuPermissionBtn = view.findViewById(R.id.shizuku_permission_btn);
    shizukuPermissionBtn.setOnClickListener(v -> State.startNewJob(new AcquireShizuku()));

    shizukuStatus = view.findViewById(R.id.shizuku_status);
    accessibilityStatus = view.findViewById(R.id.accessibility_status);
    accessibilityPermissionBtn = view.findViewById(R.id.accessibility_permission_btn);
    accessibilityPermissionBtn.setOnClickListener(
        v -> {
          TouchpadAccessibilityService.ensureServiceAvailable(requireContext(), true);
          _updateAccessibilityStatus();
          _updatePermissionsCard();
        });
    inputBindingStatus = view.findViewById(R.id.input_binding_status);
    displaysContainer = view.findViewById(R.id.displays_container);
    permissionsStatusCard = view.findViewById(R.id.permissions_status_card);
    permissionsStatusTitle = view.findViewById(R.id.permissions_status_title);
    permissionsStatusDetail = view.findViewById(R.id.permissions_status_detail);
    permissionsStatusIcon = view.findViewById(R.id.permissions_status_icon);

    quickTouchpadBtn = view.findViewById(R.id.quick_touchpad_btn);
    quickAirMouseBtn = view.findViewById(R.id.quick_airmouse_btn);
    if (quickTouchpadBtn != null) {
      quickTouchpadBtn.setOnClickListener(v -> _launchQuickPad(TouchpadActivity.MODE_TRACKPAD));
    }
    if (quickAirMouseBtn != null) {
      quickAirMouseBtn.setOnClickListener(v -> _launchQuickPad(TouchpadActivity.MODE_AIR_MOUSE));
    }

    MaterialButton openCastBtn = view.findViewById(R.id.open_cast_btn);
    Intent castIntent = new Intent(android.provider.Settings.ACTION_CAST_SETTINGS);
    boolean castAvailable =
        castIntent.resolveActivity(requireContext().getPackageManager()) != null;
    openCastBtn.setEnabled(castAvailable);
    if (castAvailable) {
      openCastBtn.setOnClickListener(v -> startActivity(castIntent));
    }
    view.findViewById(R.id.open_mirror_overview_btn)
        .setOnClickListener(v -> MirrorIntegrationHelper.openMirrorOverview(requireContext()));

    view.findViewById(R.id.screen_off_button)
        .setOnClickListener(
            v -> {
              Intent intent = new Intent(requireContext(), PureBlackActivity.class);
              startActivity(intent);
            });

    view.findViewById(R.id.input_binding_row)
        .setOnClickListener(
            v -> Navigation.findNavController(v).navigate(R.id.action_overview_to_input_binding));

    State.uiState.observe(getViewLifecycleOwner(), this::_updateUI);

    return view;
  }

  private void _launchQuickPad(int mode) {
    Context ctx = requireContext();
    Pref.setDefaultPadMode(mode);
    Display ext = _findFirstExternalDisplay(ctx);
    if (ext != null) {
      TouchpadActivity.startTouchpad(ctx, ext.getDisplayId(), false);
    } else {
      TouchpadActivity.startPreview(ctx, mode);
    }
  }

  private Display _findFirstExternalDisplay(Context ctx) {
    DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
    if (dm == null) return null;
    for (Display d : dm.getDisplays()) {
      int id = d.getDisplayId();
      if (id != Display.DEFAULT_DISPLAY
          && id != State.managedVirtualDisplayHostDisplayId
          && id != State.mirrorDisplayId) {
        return d;
      }
    }
    return null;
  }

  @Override
  public void onResume() {
    super.onResume();
    Context ctx = getContext();
    if (ctx != null) {
      ((DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE))
          .registerDisplayListener(displayListener, null);
    }
    State.refreshUI();
    _refreshDisplayList();
    _updateInputBindingStatus();
  }

  @Override
  public void onPause() {
    super.onPause();
    Context ctx = getContext();
    if (ctx != null) {
      ((DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE))
          .unregisterDisplayListener(displayListener);
    }
  }

  private void _updateUI(WorkstationUiState state) {
    if (state == null) return;

    if (state.shizukuStatus != null) {
      shizukuStatus.setText(state.shizukuStatus);
    }
    shizukuPermissionBtn.setVisibility(state.shizukuPermissionVisible ? View.VISIBLE : View.GONE);
    _updateAccessibilityStatus();
    _updatePermissionsCard();

    _refreshDisplayList();
    _updateInputBindingStatus();
  }

  private void _updatePermissionsCard() {
    if (permissionsStatusTitle == null || getContext() == null) return;
    boolean shizukuReady = ShizukuUtils.hasShizukuStarted() && ShizukuUtils.hasPermission();
    boolean adbSecureReady = ShizukuUtils.hasWriteSecureSettings(requireContext());
    boolean a11yReady = TouchpadAccessibilityService.isAccessibilityServiceEnabled(requireContext());
    boolean fullReady = shizukuReady && a11yReady;
    boolean compatReady = shizukuReady || a11yReady || adbSecureReady;

    if (fullReady) {
      permissionsStatusTitle.setText(
          ShizukuUtils.isRootMode()
              ? R.string.permissions_granted_root
              : R.string.permissions_granted_adb);
      permissionsStatusDetail.setText(R.string.permissions_granted_detail);
    } else if (shizukuReady) {
      permissionsStatusTitle.setText(
          ShizukuUtils.isRootMode()
              ? R.string.permissions_granted_root
              : R.string.permissions_granted_adb);
      permissionsStatusDetail.setText(R.string.permissions_shizuku_only_detail);
    } else if (adbSecureReady && a11yReady) {
      permissionsStatusTitle.setText(R.string.permissions_adb_a11y_ready);
      permissionsStatusDetail.setText(R.string.permissions_adb_a11y_detail);
    } else if (a11yReady) {
      permissionsStatusTitle.setText(R.string.permissions_a11y_ready);
      permissionsStatusDetail.setText(R.string.permissions_a11y_detail);
    } else if (adbSecureReady) {
      permissionsStatusTitle.setText(R.string.permissions_partial);
      permissionsStatusDetail.setText(R.string.permissions_adb_only_detail);
    } else {
      permissionsStatusTitle.setText(R.string.permissions_not_granted);
      permissionsStatusDetail.setText(R.string.permissions_not_granted_detail);
    }

    permissionsStatusIcon.setImageResource(
        (fullReady || shizukuReady || a11yReady)
            ? R.drawable.ic_check_circle
            : R.drawable.ic_error);

    if (permissionsStatusCard != null) {
      int bgAttr =
          (fullReady || shizukuReady)
              ? com.google.android.material.R.attr.colorPrimaryContainer
              : (compatReady
                  ? com.google.android.material.R.attr.colorSecondaryContainer
                  : com.google.android.material.R.attr.colorErrorContainer);
      int fgAttr =
          (fullReady || shizukuReady)
              ? com.google.android.material.R.attr.colorOnPrimaryContainer
              : (compatReady
                  ? com.google.android.material.R.attr.colorOnSecondaryContainer
                  : com.google.android.material.R.attr.colorOnErrorContainer);
      int bgColor = MaterialColors.getColor(permissionsStatusCard, bgAttr);
      int fgColor = MaterialColors.getColor(permissionsStatusCard, fgAttr);
      permissionsStatusCard.setCardBackgroundColor(bgColor);
      permissionsStatusTitle.setTextColor(fgColor);
      permissionsStatusDetail.setTextColor(fgColor);
      permissionsStatusIcon.setImageTintList(ColorStateList.valueOf(fgColor));
    }
  }

  private void _updateAccessibilityStatus() {
    if (accessibilityStatus == null || accessibilityPermissionBtn == null || getContext() == null) {
      return;
    }
    boolean enabled = TouchpadAccessibilityService.isAccessibilityServiceEnabled(requireContext());
    if (enabled) {
      accessibilityStatus.setText(R.string.accessibility_status_enabled);
      accessibilityPermissionBtn.setVisibility(View.GONE);
      return;
    }
    accessibilityStatus.setText(
        Pref.getTouchpadAccessibilityOverlay()
            ? R.string.accessibility_status_required_for_touchpad_surfaces
            : R.string.accessibility_status_optional_for_touchpad_surfaces);
    accessibilityPermissionBtn.setVisibility(View.VISIBLE);
  }

  private void _refreshDisplayList() {
    if (displaysContainer == null || getContext() == null) return;
    DisplayManager dm = (DisplayManager) requireContext().getSystemService(Context.DISPLAY_SERVICE);
    Display[] displays = dm.getDisplays();
    List<Display> displayList = new ArrayList<>();
    for (Display d : displays) {
      if (d.getDisplayId() != State.managedVirtualDisplayHostDisplayId
          && d.getDisplayId() != State.mirrorDisplayId) {
        displayList.add(d);
      }
    }
    displaysContainer.removeAllViews();
    LayoutInflater inflater = LayoutInflater.from(displaysContainer.getContext());
    for (Display display : displayList) {
      displaysContainer.addView(_createDisplayRow(inflater, displaysContainer, display));
    }
  }

  private void _updateInputBindingStatus() {
    if (inputBindingStatus == null) return;
    inputBindingStatus.setText(
        Pref.getAutoBindInput()
            ? R.string.input_binding_status_auto
            : R.string.input_binding_status_manual);
  }

  private void _onDisplayItemClick(Display display) {
    if (getView() != null) {
      Bundle args = new Bundle();
      args.putInt("display_id", display.getDisplayId());
      Navigation.findNavController(getView())
          .navigate(R.id.action_overview_to_display_detail, args);
    }
  }

  private View _createDisplayRow(LayoutInflater inflater, ViewGroup parent, Display display) {
    View row = inflater.inflate(R.layout.item_display, parent, false);
    TextView displayId = row.findViewById(R.id.display_id);
    TextView displayName = row.findViewById(R.id.display_name);
    ImageView displayIcon = row.findViewById(R.id.display_icon);
    View quickActions = row.findViewById(R.id.display_quick_actions);
    MaterialButton padBtn = row.findViewById(R.id.display_quick_pad_btn);
    MaterialButton appsBtn = row.findViewById(R.id.display_quick_apps_btn);

    boolean isBuiltIn = display.getDisplayId() == Display.DEFAULT_DISPLAY;
    String displayInfo =
        String.format(
            requireContext().getString(R.string.display_id_format),
            display.getDisplayId(),
            display.getWidth(),
            display.getHeight());
    displayId.setText(displayInfo);
    displayName.setText(
        requireContext().getString(R.string.display_name_format, display.getName()));
    displayIcon.setImageResource(
        isBuiltIn ? R.drawable.ic_builtin_display : R.drawable.ic_screens);

    if (quickActions != null) {
      quickActions.setVisibility(isBuiltIn ? View.GONE : View.VISIBLE);
    }
    if (!isBuiltIn && padBtn != null) {
      padBtn.setOnClickListener(
          v -> TouchpadActivity.startTouchpad(requireContext(), display.getDisplayId(), false));
    }
    if (!isBuiltIn && appsBtn != null) {
      appsBtn.setOnClickListener(
          v -> LauncherActivity.start(requireContext(), display.getDisplayId()));
    }

    row.setOnClickListener(v -> _onDisplayItemClick(display));
    return row;
  }
}
