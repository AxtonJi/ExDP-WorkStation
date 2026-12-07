package pku.axtonji.exdp.workstation.input;

import android.annotation.SuppressLint;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.IDisplayManager;
import android.hardware.display.IVirtualDisplayCallback;
import android.hardware.display.VirtualDisplayConfig;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;
import android.view.Display;
import android.view.DisplayInfo;
import android.view.Surface;
import pku.axtonji.exdp.workstation.State;
import pku.axtonji.exdp.workstation.shizuku.WorkstationServiceBridge;
import pku.axtonji.exdp.workstation.shizuku.ShizukuUtils;
import pku.axtonji.exdp.workstation.shizuku.SurfaceControl;
import java.lang.reflect.Method;

/**
 * Hardware-accelerated zero-prompt live mirror of a target external display into a local
 * {@link Surface} for WYSIWYG Direct Touch mode.
 */
public final class ExternalDisplayMirror {
  private static final String TAG = "ExternalDisplayMirror";
  private static final int MAX_MIRROR_EDGE = 2560;

  private static final int VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR =
      DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR;
  private static final int VIRTUAL_DISPLAY_FLAG_SECURE =
      DisplayManager.VIRTUAL_DISPLAY_FLAG_SECURE;

  private IVirtualDisplayCallback activeCallback;
  private int activeMirrorDisplayId = -1;
  private IBinder activeSurfaceControlToken;
  private int mirroredTargetDisplayId = Display.INVALID_DISPLAY;
  private int currentMirrorWidth = 0;
  private int currentMirrorHeight = 0;

  public synchronized boolean isRunning() {
    return activeCallback != null || activeSurfaceControlToken != null;
  }

  public static int[] computeBufferSize(int requestedWidth, int requestedHeight) {
    int w = Math.max(64, requestedWidth);
    int h = Math.max(64, requestedHeight);
    int maxEdge = Math.max(w, h);
    if (maxEdge > MAX_MIRROR_EDGE) {
      float scale = (float) MAX_MIRROR_EDGE / maxEdge;
      w = Math.round(w * scale);
      h = Math.round(h * scale);
    }
    w = Math.max(64, w & ~1);
    h = Math.max(64, h & ~1);
    return new int[] {w, h};
  }

  public synchronized boolean start(
      int targetDisplayId,
      int targetDisplayWidth,
      int targetDisplayHeight,
      int bufferWidth,
      int bufferHeight,
      Surface surface) {
    stop();
    if (targetDisplayId == Display.DEFAULT_DISPLAY
        || targetDisplayId == Display.INVALID_DISPLAY
        || surface == null
        || !surface.isValid()
        || bufferWidth <= 0
        || bufferHeight <= 0) {
      return false;
    }
    if (!ShizukuUtils.hasPermission()) {
      Log.w(TAG, "Shizuku permission required for live external display mirror");
      return false;
    }

    int[] size = computeBufferSize(bufferWidth, bufferHeight);
    int mirrorW = size[0];
    int mirrorH = size[1];

    // Tier 1: Android 14+ VirtualDisplayConfig.setDisplayIdToMirror (60fps GPU hardware mirror)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      if (_startViaVirtualDisplayConfig(targetDisplayId, mirrorW, mirrorH, surface, true)
          || _startViaVirtualDisplayConfig(targetDisplayId, mirrorW, mirrorH, surface, false)) {
        mirroredTargetDisplayId = targetDisplayId;
        currentMirrorWidth = mirrorW;
        currentMirrorHeight = mirrorH;
        return true;
      }
    }

    // Tier 2: Legacy SurfaceControl virtual display bound to target display's layerStack
    if (Build.VERSION.SDK_INT < 35) {
      if (_startViaSurfaceControl(
          targetDisplayId, targetDisplayWidth, targetDisplayHeight, mirrorW, mirrorH, surface)) {
        mirroredTargetDisplayId = targetDisplayId;
        currentMirrorWidth = mirrorW;
        currentMirrorHeight = mirrorH;
        return true;
      }
    }

    return false;
  }

  public synchronized void resizeIfChanged(int bufferWidth, int bufferHeight) {
    if (activeCallback == null || bufferWidth <= 0 || bufferHeight <= 0) return;
    int[] size = computeBufferSize(bufferWidth, bufferHeight);
    if (size[0] == currentMirrorWidth && size[1] == currentMirrorHeight) {
      return;
    }
    try {
      WorkstationServiceBridge.getDisplayManager()
          .resizeVirtualDisplay(activeCallback, size[0], size[1], 160);
      currentMirrorWidth = size[0];
      currentMirrorHeight = size[1];
    } catch (Throwable e) {
      Log.w(TAG, "resizeVirtualDisplay failed: " + e.getMessage());
    }
  }

  public synchronized void stop() {
    if (activeCallback != null) {
      try {
        WorkstationServiceBridge.getDisplayManager().releaseVirtualDisplay(activeCallback);
      } catch (Throwable e) {
        Log.w(TAG, "releaseVirtualDisplay failed: " + e.getMessage());
      }
      activeCallback = null;
    }
    if (activeSurfaceControlToken != null) {
      try {
        SurfaceControl.destroyDisplay(activeSurfaceControlToken);
      } catch (Throwable e) {
        Log.w(TAG, "destroyDisplay failed: " + e.getMessage());
      }
      activeSurfaceControlToken = null;
    }
    if (activeMirrorDisplayId != -1 && State.mirrorDisplayId == activeMirrorDisplayId) {
      State.mirrorDisplayId = -1;
    }
    activeMirrorDisplayId = -1;
    mirroredTargetDisplayId = Display.INVALID_DISPLAY;
    currentMirrorWidth = 0;
    currentMirrorHeight = 0;
  }

  @SuppressLint("NewApi")
  private boolean _startViaVirtualDisplayConfig(
      int targetDisplayId, int width, int height, Surface surface, boolean secure) {
    try {
      int flags = VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR;
      if (secure) {
        flags |= VIRTUAL_DISPLAY_FLAG_SECURE;
      }
      VirtualDisplayConfig.Builder builder =
          new VirtualDisplayConfig.Builder("ExDPDirectPreview", width, height, 160)
              .setSurface(surface)
              .setFlags(flags);

      Method setMirrorMethod =
          VirtualDisplayConfig.Builder.class.getMethod("setDisplayIdToMirror", int.class);
      setMirrorMethod.invoke(builder, targetDisplayId);

      VirtualDisplayConfig config = builder.build();
      IVirtualDisplayCallback callback =
          new IVirtualDisplayCallback.Stub() {
            @Override
            public void onPaused() {}

            @Override
            public void onResumed() {}

            @Override
            public void onStopped() {}
          };

      IDisplayManager dm = WorkstationServiceBridge.getDisplayManager();
      int mirrorId = dm.createVirtualDisplay(config, callback, null, "com.android.shell");
      if (mirrorId < 0) {
        return false;
      }
      activeCallback = callback;
      activeMirrorDisplayId = mirrorId;
      State.mirrorDisplayId = mirrorId;
      State.log(
          "Direct touch live mirror started: target="
              + targetDisplayId
              + " mirrorId="
              + mirrorId
              + " ("
              + width
              + "x"
              + height
              + ", secure="
              + secure
              + ")");
      return true;
    } catch (Throwable e) {
      Log.w(TAG, "VirtualDisplay mirror (secure=" + secure + ") failed: " + e.getMessage());
      return false;
    }
  }

  private boolean _startViaSurfaceControl(
      int targetDisplayId,
      int targetWidth,
      int targetHeight,
      int mirrorW,
      int mirrorH,
      Surface surface) {
    try {
      DisplayInfo info = WorkstationServiceBridge.getDisplayManager().getDisplayInfo(targetDisplayId);
      if (info == null) return false;
      int layerStack = info.layerStack;
      IBinder token = SurfaceControl.createDisplay("ExDPDirectPreview", false);
      if (token == null) return false;

      SurfaceControl.openTransaction();
      try {
        SurfaceControl.setDisplaySurface(token, surface);
        SurfaceControl.setDisplayProjection(
            token,
            0,
            new Rect(0, 0, targetWidth, targetHeight),
            new Rect(0, 0, mirrorW, mirrorH));
        SurfaceControl.setDisplayLayerStack(token, layerStack);
      } finally {
        SurfaceControl.closeTransaction();
      }
      activeSurfaceControlToken = token;
      State.log(
          "Direct touch live mirror started via SurfaceControl: target="
              + targetDisplayId
              + " layerStack="
              + layerStack);
      return true;
    } catch (Throwable e) {
      Log.w(TAG, "SurfaceControl mirror failed: " + e.getMessage());
      return false;
    }
  }
}
