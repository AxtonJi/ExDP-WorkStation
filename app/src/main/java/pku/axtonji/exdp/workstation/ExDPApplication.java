package pku.axtonji.exdp.workstation;

import android.app.Application;
import android.content.Context;
import android.os.Build;
import android.util.Log;
import com.google.android.material.color.DynamicColors;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

public class ExDPApplication extends Application {
  private static volatile Context appContext;

  @Override
  protected void attachBaseContext(Context base) {
    super.attachBaseContext(base);
    appContext = base;
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      try {
        HiddenApiBypass.addHiddenApiExemptions("");
      } catch (Throwable e) {
        Log.e("ExDPWorkStation", "HiddenApiBypass failed: " + e.getMessage());
      }
    }
  }

  @Override
  public void onCreate() {
    super.onCreate();
    appContext = getApplicationContext();
    pku.axtonji.exdp.workstation.input.SystemGestureGuard.restoreSystemBackEdges(appContext);
    DynamicColors.applyToActivitiesIfAvailable(this);
  }

  public static Context getAppContext() {
    return appContext;
  }
}
