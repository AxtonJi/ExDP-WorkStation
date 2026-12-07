package pku.axtonji.exdp.workstation.input;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.chip.Chip;
import com.google.android.material.textfield.TextInputEditText;
import pku.axtonji.exdp.workstation.Pref;
import pku.axtonji.exdp.workstation.R;
import pku.axtonji.exdp.workstation.State;
import pku.axtonji.exdp.workstation.shizuku.WorkstationServiceBridge;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Clean-room Material 3 Modal Bottom Sheet for viewing running tasks on the target external display
 * and launching or switching apps directly from inside Touchpad / Air-Mouse mode.
 */
public final class ExternalAppsBottomSheet {

  private static final class AppRow {
    final String packageName;
    final String label;
    final Drawable icon;
    final boolean running;

    AppRow(String packageName, String label, Drawable icon, boolean running) {
      this.packageName = packageName;
      this.label = label;
      this.icon = icon;
      this.running = running;
    }
  }

  public static void show(Context context, int displayId, Runnable onDismissCallback) {
    BottomSheetDialog dialog = new BottomSheetDialog(context);
    View root = LayoutInflater.from(context).inflate(R.layout.sheet_external_apps, null, false);
    dialog.setContentView(root);

    TextView subtitle = root.findViewById(R.id.sheet_apps_subtitle);
    subtitle.setText(context.getString(R.string.sheet_apps_display_format, displayId));

    LinearLayout runningSection = root.findViewById(R.id.running_tasks_section);
    LinearLayout runningChips = root.findViewById(R.id.running_tasks_chips);
    TextInputEditText searchInput = root.findViewById(R.id.sheet_apps_search);
    RecyclerView recycler = root.findViewById(R.id.sheet_apps_list);
    recycler.setLayoutManager(new LinearLayoutManager(context));

    PackageManager pm = context.getPackageManager();
    Set<String> runningPackages = new LinkedHashSet<>();
    for (State.RunningTaskEntry task : State.getRunningTasksOnDisplay(context, displayId)) {
      if (task.packageName != null) {
        runningPackages.add(task.packageName);
      }
    }

    if (runningPackages.isEmpty()) {
      runningSection.setVisibility(View.GONE);
    } else {
      runningSection.setVisibility(View.VISIBLE);
      runningChips.removeAllViews();
      for (String pkg : runningPackages) {
        try {
          ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
          CharSequence label = pm.getApplicationLabel(info);
          Chip chip = new Chip(context);
          chip.setText(label);
          chip.setChipIcon(pm.getApplicationIcon(info));
          chip.setChipIconVisible(true);
          chip.setEnsureMinTouchTargetSize(true);
          LinearLayout.LayoutParams lp =
              new LinearLayout.LayoutParams(
                  ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
          lp.setMarginEnd((int) (8 * context.getResources().getDisplayMetrics().density));
          chip.setLayoutParams(lp);
          chip.setOnClickListener(
              v -> {
                _launchOnDisplay(context, pkg, displayId);
                dialog.dismiss();
              });
          runningChips.addView(chip);
        } catch (PackageManager.NameNotFoundException ignored) {
        }
      }
    }

    List<AppRow> allApps = new ArrayList<>();
    try {
      List<ApplicationInfo> installed = pm.getInstalledApplications(PackageManager.GET_META_DATA);
      for (ApplicationInfo info : installed) {
        if (pm.getLaunchIntentForPackage(info.packageName) == null) continue;
        if (context.getPackageName().equals(info.packageName)) continue;
        String label = String.valueOf(pm.getApplicationLabel(info));
        Drawable icon = pm.getApplicationIcon(info);
        allApps.add(new AppRow(info.packageName, label, icon, runningPackages.contains(info.packageName)));
      }
      Collections.sort(
          allApps,
          Comparator.comparing((AppRow r) -> !r.running)
              .thenComparing(r -> -Pref.getLaunchTime(r.packageName))
              .thenComparing(r -> r.label.toLowerCase(Locale.ROOT)));
    } catch (SecurityException e) {
      Toast.makeText(context, R.string.cannot_get_app_list, Toast.LENGTH_SHORT).show();
    }

    AppsAdapter adapter =
        new AppsAdapter(
            allApps,
            row -> {
              _launchOnDisplay(context, row.packageName, displayId);
              dialog.dismiss();
            });
    recycler.setAdapter(adapter);

    searchInput.addTextChangedListener(
        new TextWatcher() {
          @Override
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          @Override
          public void onTextChanged(CharSequence s, int start, int before, int count) {}

          @Override
          public void afterTextChanged(Editable s) {
            adapter.filter(s == null ? "" : s.toString());
          }
        });

    dialog.setOnDismissListener(
        d -> {
          if (onDismissCallback != null) onDismissCallback.run();
        });
    dialog.show();
  }

  private static void _launchOnDisplay(Context context, String packageName, int displayId) {
    Pref.setLastPackageName(packageName);
    Pref.setLaunchTime(packageName, System.currentTimeMillis());
    WorkstationServiceBridge.launchPackage(context, packageName, displayId);
  }

  private interface OnAppClickListener {
    void onClick(AppRow row);
  }

  private static final class AppsAdapter extends RecyclerView.Adapter<AppsAdapter.Holder> {
    private final List<AppRow> allRows;
    private final List<AppRow> filtered = new ArrayList<>();
    private final OnAppClickListener listener;

    AppsAdapter(List<AppRow> allRows, OnAppClickListener listener) {
      this.allRows = allRows;
      this.filtered.addAll(allRows);
      this.listener = listener;
    }

    void filter(String query) {
      String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
      filtered.clear();
      if (q.isEmpty()) {
        filtered.addAll(allRows);
      } else {
        for (AppRow row : allRows) {
          if (row.label.toLowerCase(Locale.ROOT).contains(q)
              || row.packageName.toLowerCase(Locale.ROOT).contains(q)) {
            filtered.add(row);
          }
        }
      }
      notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
      View v =
          LayoutInflater.from(parent.getContext())
              .inflate(R.layout.item_sheet_app, parent, false);
      return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
      AppRow row = filtered.get(position);
      holder.icon.setImageDrawable(row.icon);
      holder.title.setText(row.label);
      holder.subtitle.setText(
          row.running
              ? holder.itemView.getContext().getString(R.string.running_on_display_badge)
              : row.packageName);
      holder.itemView.setOnClickListener(v -> listener.onClick(row));
    }

    @Override
    public int getItemCount() {
      return filtered.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
      final ImageView icon;
      final TextView title;
      final TextView subtitle;

      Holder(@NonNull View itemView) {
        super(itemView);
        icon = itemView.findViewById(R.id.sheet_app_icon);
        title = itemView.findViewById(R.id.sheet_app_name);
        subtitle = itemView.findViewById(R.id.sheet_app_pkg);
      }
    }
  }
}
