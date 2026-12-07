package pku.axtonji.exdp.workstation;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;
import android.util.SparseArray;
import android.view.Display;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.ImageView;
import pku.axtonji.exdp.workstation.shizuku.PermissionManager;
import pku.axtonji.exdp.workstation.shizuku.ShizukuUtils;
import java.util.ArrayList;
import java.util.List;

public class TouchpadAccessibilityService extends AccessibilityService {
  private static TouchpadAccessibilityService instance;

  private ImageView cursorView;
  private WindowManager cursorWindowManager;
  private WindowManager.LayoutParams cursorParams;
  private int cursorDisplayId = Display.INVALID_DISPLAY;

  private View touchOverlayView;
  private WindowManager touchOverlayWindowManager;
  private WindowManager.LayoutParams touchOverlayParams;

  public static boolean isAccessibilityServiceEnabled(Context context) {
    String enabledServices =
        Settings.Secure.getString(
            context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
    if (enabledServices == null || enabledServices.isEmpty()) {
      return false;
    }
    ComponentName serviceComponent = new ComponentName(context, TouchpadAccessibilityService.class);
    String flattened = serviceComponent.flattenToString();
    String flattenedShort = serviceComponent.flattenToShortString();
    for (String enabledService : enabledServices.split(":")) {
      String normalized = enabledService.trim();
      if (normalized.equals(flattened) || normalized.equals(flattenedShort)) {
        return true;
      }
    }
    return false;
  }

  public static void startServiceByShizuku(Context context) {
    if (TouchpadAccessibilityService.getInstance() != null) {
      return;
    }
    if (!Pref.getAccessibilityConsent(context)) {
      return;
    }
    if (PermissionManager.grant("android.permission.WRITE_SECURE_SETTINGS")) {
      String existingServices =
          Settings.Secure.getString(
              context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);

      String newService =
          new ComponentName(context, TouchpadAccessibilityService.class).flattenToShortString();
      String finalServices;

      if (existingServices != null && !existingServices.isEmpty()) {
        finalServices = existingServices + ":" + newService;
      } else {
        finalServices = newService;
      }

      Settings.Secure.putString(
          context.getContentResolver(),
          Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
          finalServices);
      Settings.Secure.putString(
          context.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, "1");
      _startLocalService(context);
    }
  }

  public static boolean ensureServiceAvailable(Context context, boolean openSettingsFallback) {
    if (isAccessibilityServiceEnabled(context)) {
      _startLocalService(context);
      return true;
    }
    if (!Pref.getAccessibilityConsent(context)) {
      if (openSettingsFallback) {
        AccessibilityConsentActivity.start(context);
      }
      return false;
    }
    if (ShizukuUtils.hasPermission() || PermissionManager.isGranted("android.permission.WRITE_SECURE_SETTINGS")) {
      startServiceByShizuku(context);
      if (isAccessibilityServiceEnabled(context)) {
        _startLocalService(context);
        return true;
      }
    }
    if (openSettingsFallback) {
      Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      context.startActivity(intent);
    }
    return false;
  }

  private static void _startLocalService(Context context) {
    Intent serviceIntent = new Intent(context, TouchpadAccessibilityService.class);
    context.startService(serviceIntent);
  }

  @Override
  protected void onServiceConnected() {
    super.onServiceConnected();
    instance = this;
    State.log("TouchpadAccessibilityService connected");
    State.refreshUI();
  }

  @Override
  public boolean onUnbind(Intent intent) {
    removeTouchOverlay();
    hideCursor();
    instance = null;
    State.log("TouchpadAccessibilityService disconnected");
    State.refreshUI();
    return super.onUnbind(intent);
  }

  public boolean showCursor(int displayId, int iconRes) {
    if (cursorView != null && cursorDisplayId == displayId) {
      cursorView.setVisibility(View.VISIBLE);
      return true;
    }
    hideCursor();

    DisplayManager displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
    Display targetDisplay = displayManager != null ? displayManager.getDisplay(displayId) : null;
    if (targetDisplay == null) {
      return false;
    }

    Context displayContext = createDisplayContext(targetDisplay);
    WindowManager wm = (WindowManager) displayContext.getSystemService(Context.WINDOW_SERVICE);
    if (wm == null) {
      return false;
    }

    WindowManager.LayoutParams params =
        new WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT);
    params.x = 0;
    params.y = 0;

    ImageView cursor = new ImageView(displayContext);
    cursor.setImageResource(iconRes);

    try {
      wm.addView(cursor, params);
    } catch (Throwable e) {
      Log.e("AccessibilityService", "failed to add cursor overlay: " + e.getMessage());
      return false;
    }

    cursorView = cursor;
    cursorWindowManager = wm;
    cursorParams = params;
    cursorDisplayId = displayId;
    return true;
  }

  public void updateCursorPosition(int x, int y) {
    if (cursorView == null || cursorWindowManager == null || cursorParams == null) {
      return;
    }
    cursorParams.x = x;
    cursorParams.y = y;
    try {
      cursorWindowManager.updateViewLayout(cursorView, cursorParams);
    } catch (Throwable e) {
      Log.e("AccessibilityService", "failed to update cursor overlay: " + e.getMessage());
    }
  }

  public void setCursorVisible(boolean visible) {
    if (cursorView != null) {
      cursorView.setVisibility(visible ? View.VISIBLE : View.GONE);
    }
  }

  public void hideCursor() {
    if (cursorView != null && cursorWindowManager != null) {
      try {
        cursorWindowManager.removeView(cursorView);
      } catch (Throwable ignored) {
      }
    }
    cursorView = null;
    cursorWindowManager = null;
    cursorParams = null;
    cursorDisplayId = Display.INVALID_DISPLAY;
  }

  public View addTouchOverlay(int displayId, int x, int y, int width, int height) {
    removeTouchOverlay();

    DisplayManager displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
    Display targetDisplay = displayManager != null ? displayManager.getDisplay(displayId) : null;
    if (targetDisplay == null) {
      return null;
    }

    Context displayContext = createDisplayContext(targetDisplay);
    WindowManager wm = (WindowManager) displayContext.getSystemService(Context.WINDOW_SERVICE);
    if (wm == null) {
      return null;
    }

    WindowManager.LayoutParams params =
        new WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
                // screen coords to match getLocationOnScreen, else offset by status bar
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT);
    params.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
    params.x = x;
    params.y = y;

    View overlay = new View(displayContext);

    try {
      wm.addView(overlay, params);
    } catch (Throwable e) {
      Log.e("AccessibilityService", "failed to add touch overlay: " + e.getMessage());
      return null;
    }

    touchOverlayView = overlay;
    touchOverlayWindowManager = wm;
    touchOverlayParams = params;
    return overlay;
  }

  public void updateTouchOverlayBounds(int x, int y, int width, int height) {
    if (touchOverlayView == null
        || touchOverlayWindowManager == null
        || touchOverlayParams == null) {
      return;
    }
    touchOverlayParams.x = x;
    touchOverlayParams.y = y;
    touchOverlayParams.width = width;
    touchOverlayParams.height = height;
    try {
      touchOverlayWindowManager.updateViewLayout(touchOverlayView, touchOverlayParams);
    } catch (Throwable e) {
      Log.e("AccessibilityService", "failed to update touch overlay: " + e.getMessage());
    }
  }

  public void removeTouchOverlay() {
    if (touchOverlayView != null && touchOverlayWindowManager != null) {
      try {
        touchOverlayWindowManager.removeView(touchOverlayView);
      } catch (Throwable ignored) {
      }
    }
    touchOverlayView = null;
    touchOverlayWindowManager = null;
    touchOverlayParams = null;
  }

  public static TouchpadAccessibilityService getInstance() {
    return instance;
  }

  @Override
  protected boolean onKeyEvent(KeyEvent event) {
    if (event.getKeyCode() == KeyEvent.KEYCODE_HOME && State.lastSingleAppDisplay > 0) {
      TouchpadActivity.launchLastPackage(getApplicationContext(), State.lastSingleAppDisplay);
      return true;
    }
    return false;
  }

  @Override
  public void onAccessibilityEvent(AccessibilityEvent event) {}

  @Override
  public void onInterrupt() {}

  private boolean _isActionableNode(AccessibilityNodeInfo node) {
    if (node == null || !node.isVisibleToUser()) {
      return false;
    }
    return node.isFocusable()
        || node.isClickable()
        || node.isLongClickable()
        || node.isCheckable()
        || node.isScrollable()
        || node.isEditable();
  }

  private List<AccessibilityNodeInfo> _findActionableNodes(
      AccessibilityNodeInfo root, List<AccessibilityNodeInfo> results) {
    if (root == null) return results;

    if (_isActionableNode(root)) {
      results.add(root);
      if (results.size() >= 5) {
        return results;
      }
    }

    for (int i = 0; i < root.getChildCount(); i++) {
      AccessibilityNodeInfo child = root.getChild(i);
      if (child != null) {
        _findActionableNodes(child, results);
        if (results.size() >= 5) {
          return results;
        }
      }
    }

    return results;
  }

  private List<AccessibilityWindowInfo> _getWindowsForDisplay(int displayId) {
    List<AccessibilityWindowInfo> targetDisplayWindows = null;
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      SparseArray<List<AccessibilityWindowInfo>> windows = getWindowsOnAllDisplays();
      if (windows != null) {
        targetDisplayWindows = windows.get(displayId);
      }
    }
    if (targetDisplayWindows == null || targetDisplayWindows.isEmpty()) {
      List<AccessibilityWindowInfo> fallbackWindows = getWindows();
      if (fallbackWindows != null && !fallbackWindows.isEmpty()) {
        List<AccessibilityWindowInfo> filteredWindows = new ArrayList<>();
        for (AccessibilityWindowInfo window : fallbackWindows) {
          if (PlatformCompat.windowMatchesDisplay(window, displayId)) {
            filteredWindows.add(window);
          }
        }
        if (!filteredWindows.isEmpty()) {
          targetDisplayWindows = filteredWindows;
        }
      }
    }
    return targetDisplayWindows;
  }

  private AccessibilityWindowInfo _findTopActionableWindow(int displayId) {
    List<AccessibilityWindowInfo> targetDisplayWindows = _getWindowsForDisplay(displayId);
    android.util.Log.d(
        "AccessibilityService",
        "window list: "
            + (targetDisplayWindows != null ? targetDisplayWindows.size() : 0)
            + " windows");

    if (targetDisplayWindows == null || targetDisplayWindows.isEmpty()) {
      return null;
    }

    AccessibilityWindowInfo topWindow = null;
    int topLayer = Integer.MIN_VALUE;

    for (AccessibilityWindowInfo window : targetDisplayWindows) {
      if (!PlatformCompat.windowMatchesDisplay(window, displayId)) {
        continue;
      }
      AccessibilityNodeInfo rootNode = window.getRoot();
      if (rootNode == null) {
        continue;
      }
      boolean actionable = false;
      try {
        List<AccessibilityNodeInfo> actionableNodes =
            _findActionableNodes(rootNode, new ArrayList<>());
        actionable = !actionableNodes.isEmpty();
        for (AccessibilityNodeInfo node : actionableNodes) {
          try {
            node.recycle();
          } catch (Throwable ignored) {
          }
        }
      } finally {
        try {
          rootNode.recycle();
        } catch (Throwable ignored) {
        }
      }
      if (!actionable) {
        continue;
      }
      if (window.getLayer() > topLayer) {
        topLayer = window.getLayer();
        topWindow = window;
      }
    }
    return topWindow;
  }

  public boolean setFocus(int displayId) {
    AccessibilityWindowInfo topWindow = _findTopActionableWindow(displayId);
    if (topWindow == null) {
      android.util.Log.d("AccessibilityService", "could not find actionable top window");
      return false;
    }
    if (topWindow.isFocused()) {
      android.util.Log.d("AccessibilityService", "top actionable window already focused");
      return true;
    }
    android.util.Log.d(
        "AccessibilityService",
        "found top actionable window, type: "
            + topWindow.getType()
            + ", layer: "
            + topWindow.getLayer());

    AccessibilityNodeInfo rootNode = topWindow.getRoot();
    android.util.Log.d(
        "AccessibilityService", "root node: " + (rootNode != null ? "found" : "null"));
    if (rootNode == null) {
      return false;
    }

    boolean rootRecycled = false;
    try {
      List<AccessibilityNodeInfo> actionableNodes =
          _findActionableNodes(rootNode, new ArrayList<>());
      android.util.Log.d(
          "AccessibilityService", "found " + actionableNodes.size() + " actionable nodes");

      boolean focusSuccess = false;
      for (AccessibilityNodeInfo node : actionableNodes) {
        try {
          boolean focusResult = node.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
          android.util.Log.d(
              "AccessibilityService", "set focus: " + (focusResult ? "success" : "failed"));
          if (focusResult) {
            focusSuccess = true;
            break;
          }
          try {
            focusResult = node.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS);
            if (focusResult) {
              focusSuccess = true;
              break;
            }
          } catch (Throwable ignored) {
          }
        } catch (Throwable ignored) {
          try {
            boolean focusResult =
                node.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS);
            if (focusResult) {
              focusSuccess = true;
              break;
            }
          } catch (Throwable ignored2) {
          }
        }
      }
      try {
        for (AccessibilityNodeInfo node : actionableNodes) {
          node.recycle();
          if (node == rootNode) {
            rootRecycled = true;
          }
        }
      } catch (Throwable ignored) {
      }
      return focusSuccess;
    } finally {
      if (!rootRecycled) {
        try {
          rootNode.recycle();
        } catch (Throwable ignored) {
        }
      }
      android.util.Log.d("AccessibilityService", "recycled root node");
    }
  }

  public void performBackGesture(int displayId) {
    android.util.Log.d("AccessibilityService", "performing back gesture, displayId: " + displayId);
    setFocus(displayId);
    boolean backResult = performGlobalAction(GLOBAL_ACTION_BACK);
    android.util.Log.d(
        "AccessibilityService", "back action: " + (backResult ? "success" : "failed"));
  }

  public void performHomeGesture(int displayId) {
    setFocus(displayId);
    performGlobalAction(GLOBAL_ACTION_HOME);
  }

  public void performRecentsGesture(int displayId) {
    setFocus(displayId);
    performGlobalAction(GLOBAL_ACTION_RECENTS);
  }

  public void performLongPressAt(int displayId, float x, float y) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
    android.graphics.Path path = new android.graphics.Path();
    path.moveTo(Math.max(0f, x), Math.max(0f, y));
    path.lineTo(Math.max(0f, x) + 0.1f, Math.max(0f, y));
    android.accessibilityservice.GestureDescription.Builder b =
        new android.accessibilityservice.GestureDescription.Builder();
    b.setDisplayId(displayId);
    b.addStroke(new android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 520, false));
    setFocus(displayId);
    dispatchGesture(b.build(), null, null);
  }

  public void performPinchAt(
      int displayId,
      float centerX,
      float centerY,
      float fromHalfSpan,
      float toHalfSpan,
      long durationMs) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
    float x0Start = Math.max(4f, centerX - fromHalfSpan);
    float x1Start = Math.max(x0Start + 4f, centerX + fromHalfSpan);
    float x0End = Math.max(4f, centerX - toHalfSpan);
    float x1End = Math.max(x0End + 4f, centerX + toHalfSpan);
    float cy = Math.max(4f, centerY);

    android.graphics.Path p0 = new android.graphics.Path();
    p0.moveTo(x0Start, cy);
    p0.lineTo(x0End, cy);

    android.graphics.Path p1 = new android.graphics.Path();
    p1.moveTo(x1Start, cy);
    p1.lineTo(x1End, cy);

    long dur = Math.max(80L, Math.min(350L, durationMs));
    android.accessibilityservice.GestureDescription.Builder b =
        new android.accessibilityservice.GestureDescription.Builder();
    b.setDisplayId(displayId);
    b.addStroke(new android.accessibilityservice.GestureDescription.StrokeDescription(p0, 0, dur, false));
    b.addStroke(new android.accessibilityservice.GestureDescription.StrokeDescription(p1, 0, dur, false));
    setFocus(displayId);
    dispatchGesture(b.build(), null, null);
  }

  private AccessibilityNodeInfo _findEditableNodeOnDisplay(int displayId) {
    List<AccessibilityWindowInfo> windows = _getWindowsForDisplay(displayId);
    if (windows == null || windows.isEmpty()) {
      return null;
    }
    AccessibilityNodeInfo fallbackEditable = null;
    for (AccessibilityWindowInfo window : windows) {
      if (!PlatformCompat.windowMatchesDisplay(window, displayId)) continue;
      AccessibilityNodeInfo root = window.getRoot();
      if (root == null) continue;
      AccessibilityNodeInfo focusedInput = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
      if (focusedInput != null && focusedInput.isEditable()) {
        if (focusedInput != root) {
          try {
            root.recycle();
          } catch (Throwable ignored) {
          }
        }
        return focusedInput;
      }
      if (focusedInput != null) {
        try {
          focusedInput.recycle();
        } catch (Throwable ignored) {
        }
      }
      if (fallbackEditable == null) {
        fallbackEditable = _findFirstEditableRecursive(root);
      }
      if (fallbackEditable != root) {
        try {
          root.recycle();
        } catch (Throwable ignored) {
        }
      }
    }
    return fallbackEditable;
  }

  private AccessibilityNodeInfo _findFirstEditableRecursive(AccessibilityNodeInfo node) {
    if (node == null || !node.isVisibleToUser()) return null;
    if (node.isEditable()) return node;
    int count = node.getChildCount();
    for (int i = 0; i < count; i++) {
      AccessibilityNodeInfo child = node.getChild(i);
      if (child == null) continue;
      AccessibilityNodeInfo found = _findFirstEditableRecursive(child);
      if (found != null) {
        if (found != child) {
          try {
            child.recycle();
          } catch (Throwable ignored) {
          }
        }
        return found;
      }
      try {
        child.recycle();
      } catch (Throwable ignored) {
      }
    }
    return null;
  }

  public boolean inputTextOnDisplay(Context context, int displayId, String text) {
    if (text == null || text.isEmpty()) return false;
    AccessibilityNodeInfo target = _findEditableNodeOnDisplay(displayId);
    if (target == null) return false;
    try {
      android.content.ClipboardManager cm =
          (android.content.ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
      if (cm != null) {
        cm.setPrimaryClip(android.content.ClipData.newPlainText("ExDP WorkStation", text));
        if (target.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
          return true;
        }
      }
      CharSequence existing = target.getText();
      String combined = (existing != null ? existing.toString() : "") + text;
      android.os.Bundle args = new android.os.Bundle();
      args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, combined);
      return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
    } catch (Throwable e) {
      Log.w("AccessibilityService", "inputTextOnDisplay failed: " + e.getMessage());
      return false;
    } finally {
      try {
        target.recycle();
      } catch (Throwable ignored) {
      }
    }
  }

  public boolean performKeyActionOnDisplay(
      Context context, int displayId, int keyCode, int metaState) {
    if (keyCode == KeyEvent.KEYCODE_ESCAPE) {
      performBackGesture(displayId);
      return true;
    }
    AccessibilityNodeInfo target = _findEditableNodeOnDisplay(displayId);
    if (target == null) return false;
    try {
      boolean ctrl = (metaState & KeyEvent.META_CTRL_ON) != 0;
      if (ctrl && keyCode == KeyEvent.KEYCODE_V) {
        return target.performAction(AccessibilityNodeInfo.ACTION_PASTE);
      }
      if (ctrl && keyCode == KeyEvent.KEYCODE_C) {
        return target.performAction(AccessibilityNodeInfo.ACTION_COPY);
      }
      if (ctrl && keyCode == KeyEvent.KEYCODE_A) {
        CharSequence existing = target.getText();
        int len = existing != null ? existing.length() : 0;
        android.os.Bundle args = new android.os.Bundle();
        args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0);
        args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len);
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args);
      }
      if (keyCode == KeyEvent.KEYCODE_DEL) {
        CharSequence existing = target.getText();
        if (existing != null && existing.length() > 0) {
          android.os.Bundle args = new android.os.Bundle();
          args.putCharSequence(
              AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
              existing.subSequence(0, existing.length() - 1));
          return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        }
        return true;
      }
      if (keyCode == KeyEvent.KEYCODE_ENTER && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        return target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
      }
      return false;
    } catch (Throwable e) {
      Log.w("AccessibilityService", "performKeyActionOnDisplay failed: " + e.getMessage());
      return false;
    } finally {
      try {
        target.recycle();
      } catch (Throwable ignored) {
      }
    }
  }
}
