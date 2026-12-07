package pku.axtonji.exdp.workstation;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.annotation.SuppressLint;
import android.app.ActivityTaskManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.input.IInputManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.SparseArray;
import android.view.Display;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.KeyEventHidden;
import android.view.MotionEvent;
import android.view.MotionEventHidden;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.color.MaterialColors;
import dev.rikka.tools.refine.Refine;
import pku.axtonji.exdp.workstation.input.AirMouseController;
import pku.axtonji.exdp.workstation.input.DisplayScaleBottomSheet;
import pku.axtonji.exdp.workstation.input.ExternalAppsBottomSheet;
import pku.axtonji.exdp.workstation.input.ExternalDisplayMirror;
import pku.axtonji.exdp.workstation.input.ExternalKeyboardController;
import pku.axtonji.exdp.workstation.input.ExternalMouseController;
import pku.axtonji.exdp.workstation.input.GlassGestureRecognizer;
import pku.axtonji.exdp.workstation.input.LockController;
import pku.axtonji.exdp.workstation.input.Md3HardwareKeyboardView;
import pku.axtonji.exdp.workstation.input.SystemGestureGuard;
import pku.axtonji.exdp.workstation.input.TouchpadToolsBottomSheet;
import pku.axtonji.exdp.workstation.job.StartTouchPad;
import pku.axtonji.exdp.workstation.shizuku.WorkstationServiceBridge;
import pku.axtonji.exdp.workstation.shizuku.ShizukuUtils;
import pku.axtonji.exdp.workstation.shizuku.SurfaceControl;
import pku.axtonji.exdp.workstation.shizuku.ExDPPrivilegedService;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class TouchpadActivity extends AppCompatActivity {

  public static final int INJECT_INPUT_EVENT_MODE_ASYNC = 0;
  public static final String EXTRA_DISPLAY_ID = "display_id";
  public static final String EXTRA_PREVIEW_MODE = "preview_mode";
  public static final String EXTRA_INITIAL_MODE = "initial_mode";

  public static final int MODE_TRACKPAD = 0;
  public static final int MODE_AIR_MOUSE = 1;
  public static final int MODE_DIRECT = 2;

  private static final String TAG = "TouchpadActivity";
  private static final long DRAG_SEGMENT_DURATION_MS = 20L;
  private static final float PINCH_BASE_HALF_SPAN_PX = 140f;

  // Minimal UI views
  private View touchpadRoot;
  private View topBar;
  private View touchpadArea;
  private View touchpadColumn;
  private View bottomButtons;
  private View lockOverlay;
  private View previewCursorDot;
  private FrameLayout directPreviewContainer;
  private SurfaceView directPreviewView;
  private ImageView directFullscreenFab;
  private TextView gestureHint;
  private MaterialButtonToggleGroup modeToggleGroup;
  private MaterialButton toolsButton;
  private MaterialButton exitButton;
  private MaterialButton airRecenterButton;
  private MaterialButton backButton;
  private MaterialButton homeButton;
  private MaterialButton keyboardButton;
  private MaterialButton appsButton;
  private MaterialButton unlockButton;

  // MD3 External Hardware Keyboard panel
  private View md3KeyboardPanel;
  private View md3KeyboardHeader;
  private MaterialButton md3KeyboardCloseBtn;
  private Md3HardwareKeyboardView md3KeyboardView;
  private ExternalKeyboardController externalKeyboardController;
  private boolean md3KeyboardVisible = false;
  private final ExecutorService keyboardExecutor = Executors.newSingleThreadExecutor();
  private ExternalMouseController externalMouseController;
  private volatile boolean nativeHidMouseActive = false;
  private final ExecutorService mouseHidExecutor = Executors.newSingleThreadExecutor();

  // Saved insets & orientation for Direct Fullscreen restoration
  private int savedInsetLeft = 0;
  private int savedInsetTop = 0;
  private int savedInsetRight = 0;
  private int savedInsetBottom = 0;
  private int defaultPadMarginStart = 0;
  private int defaultPadMarginEnd = 0;
  private int defaultColPadStart = 0;
  private int defaultColPadTop = 0;
  private int defaultColPadBottom = 0;
  private boolean userManualRotation = false;

  // Display & overlay state
  private DisplayManager displayManager;
  private int displayId = Display.DEFAULT_DISPLAY;
  private boolean isPreviewMode = false;
  private int targetDisplayWidth = 1920;
  private int targetDisplayHeight = 1080;
  private float halfWidth = 960f;
  private float halfHeight = 540f;
  private float cursorX = 0f;
  private float cursorY = 0f;
  private View touchpadOverlay;
  private ImageView cursorView;
  private WindowManager cursorWindowManager;
  private WindowManager.LayoutParams cursorParams;
  private boolean useAccessibilityCursor = false;
  private boolean useAccessibilityTouchOverlay = false;
  private IInputManager inputManager;
  private final java.util.concurrent.atomic.AtomicBoolean hoverInjectPending =
      new java.util.concurrent.atomic.AtomicBoolean(false);
  private volatile float latestHoverX = 0f;
  private volatile float latestHoverY = 0f;

  // Live direct-touch mirror (SurfaceView + dedicated background executor)
  private final ExternalDisplayMirror directMirror = new ExternalDisplayMirror();
  private final ExecutorService mirrorExecutor = Executors.newSingleThreadExecutor();
  private volatile boolean directSurfaceReady = false;
  private volatile boolean directMirrorActive = false;
  private int directSurfaceWidth = 0;
  private int directSurfaceHeight = 0;

  // Mode & power state
  private int currentMode = MODE_TRACKPAD;
  private int rotation = 0;
  private boolean isPureFullscreenTrackpad = false;
  private boolean isOledDimEnabled = false;
  private boolean isTrueScreenOffRemote = false;
  private boolean modalOpen = false;
  private boolean hintFaded = false;
  private float savedBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
  private OnBackPressedCallback systemBackGuardCallback;
  private long lastBackHintMs = 0L;
  private final Runnable rehideSystemBarsRunnable = this::_applyStatusBarVisibility;

  // Input engines
  private GlassGestureRecognizer gestureRecognizer;
  private AirMouseController airMouseController;
  private final LockController lockController = new LockController();
  private final ExecutorService ipcExecutor = Executors.newSingleThreadExecutor();
  private final Handler mainHandler = new Handler(Looper.getMainLooper());

  // Mouse drag / pinch / direct state
  private static final long HOLD_DRAG_TRIGGER_MS = 320L;
  private static final long MIN_LONG_PRESS_HOLD_MS = 520L;
  private boolean dragActive = false;
  private boolean dragFromHold = false;
  private float dragTravelPx = 0f;
  private long dragDownTime = 0L;
  private final Runnable trackpadHoldDragRunnable = this::_onTrackpadHoldTimer;

  private void _onTrackpadHoldTimer() {
    if (currentMode == MODE_TRACKPAD && !lockController.isLocked() && !modalOpen) {
      if (gestureRecognizer != null) {
        dragFromHold = true;
        if (gestureRecognizer.triggerHoldDrag(glassListener)) {
          _hapticLongPress();
        } else {
          dragFromHold = false;
        }
      }
    }
  }
  private boolean pinchActive = false;
  private long pinchDownTime = 0L;
  private float pinchCenterX = 0f;
  private float pinchCenterY = 0f;
  private float pinchLastScale = 1f;
  private final List<MotionEvent> directEvents = new ArrayList<>();

  // Air-mouse pad touch state
  private boolean airPadDown = false;
  private boolean airPadDragging = false;
  private int airPadMaxPointers = 0;
  private long airPadDownTime = 0L;
  private float airPadLastScrollX = 0f;
  private float airPadLastScrollY = 0f;
  private boolean airPadScrolling = false;
  private final Runnable airHoldDragRunnable =
      () -> {
        if (airPadDown && !airPadScrolling && airPadMaxPointers == 1 && !airPadDragging) {
          airPadDragging = true;
          _hapticTick();
          _startDrag();
        }
      };

  // Accessibility drag stroke state
  private GestureDescription.StrokeDescription dragStroke;
  private boolean dragStrokeInFlight = false;
  private float lastStrokeX;
  private float lastStrokeY;
  private float pendingDragX;
  private float pendingDragY;
  private boolean dragEndPending = false;
  private float scrollAccumX = 0f;
  private float scrollAccumY = 0f;

  private final DisplayManager.DisplayListener displayListener =
      new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int id) {}

        @Override
        public void onDisplayRemoved(int id) {
          if (!isPreviewMode && id == displayId) {
            if (externalMouseController != null) {
              externalMouseController.destroy();
            }
            if (externalKeyboardController != null) {
              externalKeyboardController.destroy();
            }
            pku.axtonji.exdp.workstation.job.DisplayMonitor.unplugVirtualHidDevicesAsync();
            finish();
          }
        }

        @Override
        public void onDisplayChanged(int id) {
          if (isPreviewMode || id != displayId) return;
          int prevW = targetDisplayWidth;
          int prevH = targetDisplayHeight;
          _refreshTargetDisplayMetrics();
          // Only re-layout / resize mirror when resolution or aspect ratio actually changed!
          if (targetDisplayWidth == prevW && targetDisplayHeight == prevH) {
            return;
          }
          if (currentMode == MODE_DIRECT) {
            _layoutDirectPreviewFrame();
          }
        }
      };

  private boolean remoteReceiverRegistered = false;
  private final BroadcastReceiver remoteVolumeReceiver =
      new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
          if (!ExDPPrivilegedService.ACTION_REMOTE_VOLUME_KEY.equals(intent.getAction())) return;
          int keyCode = intent.getIntExtra(ExDPPrivilegedService.EXTRA_KEY_CODE, KeyEvent.KEYCODE_UNKNOWN);
          if (keyCode == KeyEvent.KEYCODE_POWER) {
            _exitTrueScreenOffRemote();
          } else if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            _performLeftClick();
          } else if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            performBackGesture(inputManager, displayId);
          }
        }
      };

  private static class StrokePoint {
    float x;
    float y;
    long time;

    StrokePoint(float x, float y, long time) {
      this.x = x;
      this.y = y;
      this.time = time;
    }
  }

  public static boolean startTouchpad(Context context, int displayId, boolean dryRun) {
    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q && !ShizukuUtils.hasPermission()) {
      return false;
    }
    if (displayId == Display.DEFAULT_DISPLAY) {
      return false;
    }

    boolean a11yEnabled = TouchpadAccessibilityService.isAccessibilityServiceEnabled(context);
    boolean shizukuAuthorized = ShizukuUtils.hasPermission();
    boolean shizukuStarted = ShizukuUtils.hasShizukuStarted();

    // Pure Accessibility mode draws cursor & overlays via TYPE_ACCESSIBILITY_OVERLAY without
    // requiring SYSTEM_ALERT_WINDOW. Only request overlay permission when Accessibility is off.
    if (!a11yEnabled && !Settings.canDrawOverlays(context)) {
      if (!dryRun) {
        Intent intent =
            new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + context.getPackageName()));
        context.startActivity(intent);
      }
      return false;
    }

    if (shizukuAuthorized || (shizukuStarted && !a11yEnabled)) {
      if (!dryRun && Pref.getTouchpadAccessibilityOverlay()) {
        TouchpadAccessibilityService.ensureServiceAvailable(context, false);
      }
      if (!dryRun) {
        State.startNewJob(new StartTouchPad(displayId, context));
      }
      return true;
    }

    if (!a11yEnabled) {
      if (!dryRun) {
        TouchpadAccessibilityService.ensureServiceAvailable(context, true);
      }
      return false;
    }

    if (!dryRun) {
      if (TouchpadAccessibilityService.getInstance() != null) {
        Intent touchpadIntent = new Intent(context, TouchpadActivity.class);
        touchpadIntent.putExtra(EXTRA_DISPLAY_ID, displayId);
        context.startActivity(touchpadIntent);
        return true;
      }
      Intent serviceIntent = new Intent(context, TouchpadAccessibilityService.class);
      context.startService(serviceIntent);

      new Handler(Looper.getMainLooper())
          .postDelayed(
              () -> {
                if (TouchpadAccessibilityService.getInstance() == null) {
                  TouchpadAccessibilityService.ensureServiceAvailable(context, true);
                } else {
                  Intent touchpadIntent = new Intent(context, TouchpadActivity.class);
                  touchpadIntent.putExtra(EXTRA_DISPLAY_ID, displayId);
                  context.startActivity(touchpadIntent);
                }
              },
              1000);
    }
    return true;
  }

  public static void startPreview(Context context, int initialMode) {
    Intent intent = new Intent(context, TouchpadActivity.class);
    intent.putExtra(EXTRA_DISPLAY_ID, Display.DEFAULT_DISPLAY);
    intent.putExtra(EXTRA_PREVIEW_MODE, true);
    intent.putExtra(EXTRA_INITIAL_MODE, initialMode);
    context.startActivity(intent);
  }

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    EdgeToEdge.enable(this);
    super.onCreate(savedInstanceState);
    setContentView(R.layout.activity_touchpad);

    _bindViews();
    _applyInsets();

    if (savedInstanceState != null) {
      rotation = savedInstanceState.getInt("rotation", 1);
      isOledDimEnabled = savedInstanceState.getBoolean("oled_dim_enabled", false);
      currentMode = savedInstanceState.getInt("pad_mode", Pref.getDefaultPadMode());
      userManualRotation = savedInstanceState.getBoolean("user_manual_rotation", false);
      isPureFullscreenTrackpad =
          savedInstanceState.getBoolean("pure_fullscreen_trackpad", false);
      md3KeyboardVisible = savedInstanceState.getBoolean("md3_keyboard_visible", false);
    } else {
      rotation = 1;
      currentMode = getIntent().getIntExtra(EXTRA_INITIAL_MODE, Pref.getDefaultPadMode());
    }

    systemBackGuardCallback =
        new OnBackPressedCallback(true) {
          @Override
          public void handleOnBackPressed() {
            // Always swallow system edge-back gestures so swiping near screen edges never exits
            // the trackpad. Users exit intentionally via the top-right Exit button (or Volume keys
            // in Pure Fullscreen Trackpad).
            if (isPureFullscreenTrackpad) return;
            long now = SystemClock.uptimeMillis();
            if (now - lastBackHintMs > 4000L) {
              lastBackHintMs = now;
              Toast.makeText(
                      TouchpadActivity.this,
                      R.string.touchpad_system_gesture_locked_hint,
                      Toast.LENGTH_SHORT)
                  .show();
            }
          }
        };
    getOnBackPressedDispatcher().addCallback(this, systemBackGuardCallback);

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      WindowManager.LayoutParams wlp = getWindow().getAttributes();
      wlp.layoutInDisplayCutoutMode =
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
              ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
              : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
      getWindow().setAttributes(wlp);
    }

    displayId = getIntent().getIntExtra(EXTRA_DISPLAY_ID, Display.DEFAULT_DISPLAY);
    isPreviewMode =
        getIntent().getBooleanExtra(EXTRA_PREVIEW_MODE, false)
            || displayId == Display.DEFAULT_DISPLAY;

    if (!isPreviewMode && ShizukuUtils.hasPermission()) {
      inputManager = WorkstationServiceBridge.getInputManager();
    }

    displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
    Display targetDisplay = displayManager != null ? displayManager.getDisplay(displayId) : null;
    if (targetDisplay == null) {
      finish();
      return;
    }

    if (isPreviewMode) {
      targetDisplayWidth = 1920;
      targetDisplayHeight = 1080;
      halfWidth = 400f;
      halfHeight = 300f;
    } else {
      _refreshTargetDisplayMetrics();
    }

    DisplayMetrics dm = getResources().getDisplayMetrics();
    float pxPerMm = ((dm.xdpi + dm.ydpi) * 0.5f) / 25.4f;
    if (pxPerMm < 2f || Float.isNaN(pxPerMm)) {
      pxPerMm = dm.densityDpi / 25.4f;
    }
    gestureRecognizer = new GlassGestureRecognizer(pxPerMm, Pref.getPointerSpeed());
    _refreshEngineConfig();

    airMouseController =
        new AirMouseController(
            this,
            (dx, dy) -> {
              if (lockController.isLocked() || currentMode != MODE_AIR_MOUSE) return;
              mainHandler.post(
                  () -> {
                    _moveCursorByPixels(dx, dy);
                    if (airPadDragging) _continueDrag();
                  });
            });
    _refreshAirMouseConfig();

    _setupDirectPreviewSurface();
    _setupDirectTouchAndFab();
    _setupMd3HardwareKeyboard();

    if (!isPreviewMode) {
      _showMouseCursor(targetDisplay);
      if (inputManager != null) {
        externalMouseController =
            new ExternalMouseController(inputManager, displayId, mouseHidExecutor);
        externalMouseController.setStateListener(
            active -> {
              nativeHidMouseActive = active;
              if (active) {
                _setOverlayCursorVisible(false);
              } else if (currentMode != MODE_DIRECT) {
                _setOverlayCursorVisible(true);
              }
            });
        externalMouseController.startAsync();
      }
    } else if (previewCursorDot != null) {
      previewCursorDot.setVisibility(View.VISIBLE);
    }

    if (touchpadRoot != null) {
      touchpadRoot.addOnLayoutChangeListener(
          (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
              SystemGestureGuard.applyExclusionRects(v));
    }

    touchpadArea.addOnLayoutChangeListener(
        (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
          SystemGestureGuard.applyExclusionRects(v);
          if (gestureRecognizer != null) {
            gestureRecognizer.setPadHeight(Math.max(1, bottom - top));
          }
          if (isPreviewMode) {
            halfWidth = Math.max(100f, (right - left) / 2.0f);
            halfHeight = Math.max(100f, (bottom - top) / 2.0f);
            _syncPreviewDot();
          } else if (currentMode != MODE_DIRECT) {
            _syncTouchpadOverlay();
          }
          if (currentMode == MODE_DIRECT) {
            _layoutDirectPreviewFrame();
          }
        });

    _setupControls();
    _selectMode(currentMode, false);
    _applyOledDimMode();

    if (displayManager != null && !isPreviewMode) {
      displayManager.registerDisplayListener(displayListener, mainHandler);
    }

    IntentFilter filter = new IntentFilter(ExDPPrivilegedService.ACTION_REMOTE_VOLUME_KEY);
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      registerReceiver(remoteVolumeReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
    } else {
      registerReceiver(remoteVolumeReceiver, filter);
    }
    remoteReceiverRegistered = true;
  }

  private void _bindViews() {
    touchpadRoot = findViewById(R.id.touchpad_root);
    topBar = findViewById(R.id.top_bar);
    touchpadArea = findViewById(R.id.touchpad_area);
    touchpadColumn =
        (touchpadArea != null
                && touchpadArea.getParent() instanceof View
                && touchpadArea.getParent() != touchpadRoot)
            ? (View) touchpadArea.getParent()
            : null;
    bottomButtons = findViewById(R.id.bottom_buttons);
    lockOverlay = findViewById(R.id.lock_overlay);
    previewCursorDot = findViewById(R.id.preview_cursor_dot);
    directPreviewContainer = findViewById(R.id.direct_preview_container);
    directPreviewView = findViewById(R.id.direct_preview_view);
    directFullscreenFab = findViewById(R.id.direct_fullscreen_fab);
    gestureHint = findViewById(R.id.touchpad_gesture_hint);
    modeToggleGroup = findViewById(R.id.mode_toggle_group);
    toolsButton = findViewById(R.id.tools_button);
    exitButton = findViewById(R.id.exit_button);
    airRecenterButton = findViewById(R.id.air_recenter_btn);
    backButton = findViewById(R.id.back_button);
    homeButton = findViewById(R.id.home_button);
    keyboardButton = findViewById(R.id.keyboard_button);
    appsButton = findViewById(R.id.apps_button);
    unlockButton = findViewById(R.id.unlock_pad_button);
    md3KeyboardPanel = findViewById(R.id.md3_keyboard_panel);
    md3KeyboardHeader = findViewById(R.id.md3_keyboard_header);
    md3KeyboardCloseBtn = findViewById(R.id.md3_keyboard_close_btn);
    md3KeyboardView = findViewById(R.id.md3_keyboard_view);

    if (touchpadArea != null
        && touchpadArea.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
      ViewGroup.MarginLayoutParams mlp =
          (ViewGroup.MarginLayoutParams) touchpadArea.getLayoutParams();
      defaultPadMarginStart = mlp.leftMargin;
      defaultPadMarginEnd = mlp.rightMargin;
    }
    if (touchpadColumn != null) {
      defaultColPadStart = touchpadColumn.getPaddingLeft();
      defaultColPadTop = touchpadColumn.getPaddingTop();
      defaultColPadBottom = touchpadColumn.getPaddingBottom();
    }
  }

  private void _applyInsets() {
    ViewCompat.setOnApplyWindowInsetsListener(
        touchpadRoot,
        (v, windowInsets) -> {
          Insets cutout = windowInsets.getInsets(WindowInsetsCompat.Type.displayCutout());
          savedInsetLeft = cutout.left;
          savedInsetTop = cutout.top;
          savedInsetRight = cutout.right;
          savedInsetBottom = cutout.bottom;
          if (currentMode == MODE_DIRECT || isPureFullscreenTrackpad) {
            v.setPadding(0, 0, 0, 0);
          } else {
            v.setPadding(cutout.left, cutout.top, cutout.right, cutout.bottom);
          }
          if (md3KeyboardPanel != null) {
            md3KeyboardPanel.setPadding(cutout.left, cutout.top, cutout.right, cutout.bottom);
          }
          // If the user transiently reveals status/nav bars by swiping an edge, re-hide quickly
          // so a follow-up swipe stays inside the touchpad instead of jumping Home.
          if (!modalOpen
              && (windowInsets.isVisible(WindowInsetsCompat.Type.statusBars())
                  || windowInsets.isVisible(WindowInsetsCompat.Type.navigationBars()))) {
            mainHandler.removeCallbacks(rehideSystemBarsRunnable);
            mainHandler.postDelayed(rehideSystemBarsRunnable, 150L);
          }
          return windowInsets;
        });
  }

  private void _refreshTargetDisplayMetrics() {
    if (displayManager == null || isPreviewMode) return;
    Display target = displayManager.getDisplay(displayId);
    if (target == null) return;
    android.graphics.Point size = new android.graphics.Point();
    target.getRealSize(size);
    if (size.x > 0 && size.y > 0) {
      targetDisplayWidth = size.x;
      targetDisplayHeight = size.y;
    } else {
      targetDisplayWidth = Math.max(1, target.getWidth());
      targetDisplayHeight = Math.max(1, target.getHeight());
    }
    halfWidth = targetDisplayWidth / 2.0f;
    halfHeight = targetDisplayHeight / 2.0f;
  }

  private void _setupDirectPreviewSurface() {
    if (directPreviewView == null) return;
    directPreviewView
        .getHolder()
        .addCallback(
            new SurfaceHolder.Callback() {
              @Override
              public void surfaceCreated(@NonNull SurfaceHolder holder) {
                directSurfaceReady = true;
                _startOrUpdateDirectMirrorAsync(holder);
              }

              @Override
              public void surfaceChanged(
                  @NonNull SurfaceHolder holder, int format, int width, int height) {
                directSurfaceReady = true;
                directSurfaceWidth = width;
                directSurfaceHeight = height;
                _startOrUpdateDirectMirrorAsync(holder);
              }

              @Override
              public void surfaceDestroyed(@NonNull SurfaceHolder holder) {
                directSurfaceReady = false;
                _stopDirectMirrorAsync();
              }
            });
  }

  @SuppressLint("ClickableViewAccessibility")
  private void _setupDirectTouchAndFab() {
    // Native touch listener on touchpadArea handles Preview mode AND Direct Touch (since
    // touchpadOverlay is hidden in Direct Touch so FAB and edge-back are never blocked!).
    if (touchpadArea != null) {
      touchpadArea.setOnTouchListener(
          (v, event) -> {
            if (isPreviewMode || currentMode == MODE_DIRECT || touchpadOverlay == null) {
              return _handlePadMotionEvent(event);
            }
            return false;
          });
    }

    // Native tap + drag on the tiny translucent floating dot in Direct Fullscreen mode!
    if (directFullscreenFab != null) {
      final float[] downRaw = new float[2];
      final float[] startPos = new float[2];
      final boolean[] dragged = {false};
      directFullscreenFab.setOnTouchListener(
          (v, event) -> {
            switch (event.getActionMasked()) {
              case MotionEvent.ACTION_DOWN:
                dragged[0] = false;
                downRaw[0] = event.getRawX();
                downRaw[1] = event.getRawY();
                startPos[0] = v.getX();
                startPos[1] = v.getY();
                v.setAlpha(0.92f);
                return true;
              case MotionEvent.ACTION_MOVE:
                float dx = event.getRawX() - downRaw[0];
                float dy = event.getRawY() - downRaw[1];
                if (!dragged[0] && Math.hypot(dx, dy) > 12f) {
                  dragged[0] = true;
                }
                if (dragged[0] && touchpadArea != null) {
                  float maxX = Math.max(0f, touchpadArea.getWidth() - v.getWidth());
                  float maxY = Math.max(0f, touchpadArea.getHeight() - v.getHeight());
                  v.setX(Math.max(0f, Math.min(maxX, startPos[0] + dx)));
                  v.setY(Math.max(0f, Math.min(maxY, startPos[1] + dy)));
                }
                return true;
              case MotionEvent.ACTION_UP:
              case MotionEvent.ACTION_CANCEL:
                v.setAlpha(0.48f);
                if (!dragged[0] && event.getActionMasked() == MotionEvent.ACTION_UP) {
                  _hapticTick();
                  _openToolsSheet();
                }
                return true;
              default:
                return false;
            }
          });
    }
  }

  private void _layoutDirectPreviewFrame() {
    if (directPreviewContainer == null || touchpadArea == null) return;
    int availW = touchpadArea.getWidth();
    int availH = touchpadArea.getHeight();
    if (availW <= 0 || availH <= 0 || targetDisplayWidth <= 0 || targetDisplayHeight <= 0) return;

    float displayAspect = (float) targetDisplayWidth / (float) targetDisplayHeight;
    float boxAspect = (float) availW / (float) availH;

    int fitW;
    int fitH;
    if (displayAspect > boxAspect) {
      fitW = availW;
      fitH = Math.max(64, Math.round(availW / displayAspect));
    } else {
      fitH = availH;
      fitW = Math.max(64, Math.round(availH * displayAspect));
    }

    ViewGroup.LayoutParams lp = directPreviewContainer.getLayoutParams();
    if (lp.width != fitW || lp.height != fitH) {
      lp.width = fitW;
      lp.height = fitH;
      directPreviewContainer.setLayoutParams(lp);
    }

    if (directPreviewView != null) {
      int[] bufSize = ExternalDisplayMirror.computeBufferSize(fitW, fitH);
      directPreviewView.getHolder().setFixedSize(bufSize[0], bufSize[1]);
    }
  }

  private void _updateDirectMirrorVisibility() {
    boolean wantMirror =
        currentMode == MODE_DIRECT
            && !isPreviewMode
            && !isOledDimEnabled
            && ShizukuUtils.hasPermission()
            && Pref.getDirectTouchPreviewEnabled();
    if (directPreviewContainer == null) return;

    if (wantMirror) {
      _layoutDirectPreviewFrame();
      directPreviewContainer.setVisibility(View.VISIBLE);
      if (directSurfaceReady && directPreviewView != null) {
        _startOrUpdateDirectMirrorAsync(directPreviewView.getHolder());
      }
    } else {
      _stopDirectMirrorAsync();
      directPreviewContainer.setVisibility(View.GONE);
    }
    _updateHelp();
  }

  private void _startOrUpdateDirectMirrorAsync(SurfaceHolder holder) {
    if (holder == null
        || isPreviewMode
        || currentMode != MODE_DIRECT
        || isOledDimEnabled
        || !Pref.getDirectTouchPreviewEnabled()) {
      return;
    }
    final Surface surface = holder.getSurface();
    if (surface == null || !surface.isValid()) return;

    final int containerW =
        directPreviewContainer != null && directPreviewContainer.getWidth() > 0
            ? directPreviewContainer.getWidth()
            : directSurfaceWidth;
    final int containerH =
        directPreviewContainer != null && directPreviewContainer.getHeight() > 0
            ? directPreviewContainer.getHeight()
            : directSurfaceHeight;
    if (containerW <= 0 || containerH <= 0) return;

    final int targetW = targetDisplayWidth;
    final int targetH = targetDisplayHeight;

    mirrorExecutor.execute(
        () -> {
          if (directMirror.isRunning()) {
            directMirror.resizeIfChanged(containerW, containerH);
            return;
          }
          boolean started =
              directMirror.start(displayId, targetW, targetH, containerW, containerH, surface);
          directMirrorActive = started;
          mainHandler.post(
              () -> {
                if (!started && directPreviewContainer != null) {
                  directPreviewContainer.setVisibility(View.GONE);
                }
                _updateHelp();
              });
        });
  }

  private void _stopDirectMirrorAsync() {
    directMirrorActive = false;
    mirrorExecutor.execute(directMirror::stop);
  }

  private void _updateTouchpadOverlayVisibility() {
    if (touchpadOverlay == null) return;
    boolean showOverlay =
        !isPreviewMode
            && currentMode != MODE_DIRECT
            && !modalOpen
            && !md3KeyboardVisible
            && !lockController.isLocked();
    touchpadOverlay.setVisibility(showOverlay ? View.VISIBLE : View.GONE);
  }

  private void _setupControls() {
    if (modeToggleGroup != null) {
      modeToggleGroup.addOnButtonCheckedListener(
          (group, checkedId, isChecked) -> {
            if (!isChecked) return;
            if (checkedId == R.id.mode_trackpad_btn) {
              _selectMode(MODE_TRACKPAD, true);
            } else if (checkedId == R.id.mode_airmouse_btn) {
              _selectMode(MODE_AIR_MOUSE, true);
            } else if (checkedId == R.id.mode_direct_btn) {
              _selectMode(MODE_DIRECT, true);
            }
          });
    }

    if (toolsButton != null) {
      toolsButton.setOnClickListener(v -> _openToolsSheet());
    }

    if (exitButton != null) {
      exitButton.setOnClickListener(v -> finish());
    }

    if (airRecenterButton != null) {
      airRecenterButton.setOnClickListener(v -> _recenterCursor());
    }

    if (backButton != null) {
      backButton.setOnClickListener(
          v -> {
            _hapticTick();
            if (isPreviewMode) {
              Toast.makeText(this, R.string.preview_action_back, Toast.LENGTH_SHORT).show();
            } else {
              performBackGesture(inputManager, displayId);
            }
          });
    }

    if (homeButton != null) {
      homeButton.setOnClickListener(
          v -> {
            _hapticTick();
            if (isPreviewMode) {
              Toast.makeText(this, R.string.preview_action_home, Toast.LENGTH_SHORT).show();
            } else {
              _performHomeAction();
            }
          });
    }

    if (keyboardButton != null) {
      keyboardButton.setOnClickListener(
          v -> {
            _hapticTick();
            _showMd3Keyboard(true);
          });
    }

    if (appsButton != null) {
      appsButton.setOnClickListener(
          v -> {
            if (isPreviewMode) {
              Toast.makeText(this, R.string.preview_connect_display_hint, Toast.LENGTH_SHORT)
                  .show();
              return;
            }
            _setModalOpen(true);
            ExternalAppsBottomSheet.show(this, displayId, () -> _setModalOpen(false));
          });
    }

    if (unlockButton != null) {
      unlockButton.setOnLongClickListener(
          v -> {
            _hapticTick();
            _setPadLocked(false);
            return true;
          });
      unlockButton.setOnClickListener(
          v -> Toast.makeText(this, R.string.hold_to_unlock_hint, Toast.LENGTH_SHORT).show());
    }
  }

  private void _openToolsSheet() {
    _setModalOpen(true);
    String modeName =
        currentMode == MODE_AIR_MOUSE
            ? getString(R.string.mode_air_mouse)
            : (currentMode == MODE_DIRECT
                ? getString(R.string.mode_direct_touch)
                : getString(R.string.mode_trackpad));
    String subtitle =
        isPreviewMode
            ? getString(R.string.status_preview_format, modeName)
            : getString(
                R.string.tools_sheet_subtitle_format,
                displayId,
                targetDisplayWidth,
                targetDisplayHeight,
                modeName);

    TouchpadToolsBottomSheet.show(
        this,
        subtitle,
        currentMode,
        currentMode == MODE_DIRECT,
        isOledDimEnabled,
        new TouchpadToolsBottomSheet.Callbacks() {
          @Override
          public void onSelectMode(int mode) {
            _selectMode(mode, true);
          }

          @Override
          public void onBack() {
            _hapticTick();
            if (isPreviewMode) {
              Toast.makeText(TouchpadActivity.this, R.string.preview_action_back, Toast.LENGTH_SHORT)
                  .show();
            } else {
              performBackGesture(inputManager, displayId);
            }
          }

          @Override
          public void onHome() {
            _hapticTick();
            if (isPreviewMode) {
              Toast.makeText(TouchpadActivity.this, R.string.preview_action_home, Toast.LENGTH_SHORT)
                  .show();
            } else {
              _performHomeAction();
            }
          }

          @Override
          public void onOpenKeyboard() {
            _setModalOpen(false);
            _showMd3Keyboard(true);
          }

          @Override
          public void onOpenApps() {
            if (isPreviewMode) {
              Toast.makeText(
                      TouchpadActivity.this,
                      R.string.preview_connect_display_hint,
                      Toast.LENGTH_SHORT)
                  .show();
              _setModalOpen(false);
              return;
            }
            ExternalAppsBottomSheet.show(
                TouchpadActivity.this, displayId, () -> _setModalOpen(false));
          }

          @Override
          public void onExit() {
            finish();
          }

          @Override
          public void onEnterPureFullscreenTrackpad() {
            _enterPureFullscreenTrackpad();
          }

          @Override
          public void onOpenScale() {
            DisplayScaleBottomSheet.show(
                TouchpadActivity.this, displayId, () -> _setModalOpen(false));
          }

          @Override
          public void onToggleOledDim() {
            _toggleOledDimMode();
          }

          @Override
          public void onEnterScreenOffRemote() {
            _enterTrueScreenOffRemote();
          }

          @Override
          public void onLockPad() {
            _setPadLocked(true);
          }

          @Override
          public void onRotatePad() {
            userManualRotation = true;
            rotation = (rotation + 1) % 4;
            cursorX = 0f;
            cursorY = 0f;
            _refreshAirMouseConfig();
            _moveCursorByPixels(0f, 0f);
            _applyRotation();
          }

          @Override
          public void onRecenterCursor() {
            _recenterCursor();
          }

          @Override
          public void onRecents() {
            _hapticTick();
            if (isPreviewMode) {
              Toast.makeText(
                      TouchpadActivity.this, R.string.preview_action_recents, Toast.LENGTH_SHORT)
                  .show();
            } else {
              _performRecentsAction();
            }
          }

          @Override
          public void onRightClick() {
            _hapticTick();
            _performRightClick();
          }

          @Override
          public void onCaptureExternalScreenshot() {
            _hapticTick();
            _captureExternalDisplayScreenshot();
          }

          @Override
          public void onExpandStatusBar() {
            _hapticTick();
            _expandExternalStatusBar();
          }

          @Override
          public void onDirectPreviewChanged(boolean enabled) {
            _updateDirectMirrorVisibility();
          }

          @Override
          public void onSheetDismissed() {
            _setModalOpen(false);
          }
        });
  }

  private void _captureExternalDisplayScreenshot() {
    final int targetId = displayId;
    keyboardExecutor.execute(
        () -> {
          pku.axtonji.exdp.workstation.shizuku.IExDPPrivilegedService svc = State.userService;
          if (svc == null) {
            runOnUiThread(
                () ->
                    Toast.makeText(
                            TouchpadActivity.this,
                            R.string.screenshot_failed_shizuku,
                            Toast.LENGTH_SHORT)
                        .show());
            return;
          }
          try {
            String savedPath = svc.captureDisplayScreenshot(targetId);
            if (savedPath != null && !savedPath.isEmpty()) {
              android.media.MediaScannerConnection.scanFile(
                  getApplicationContext(),
                  new String[] {savedPath},
                  new String[] {"image/png"},
                  null);
              runOnUiThread(
                  () ->
                      Toast.makeText(
                              TouchpadActivity.this,
                              R.string.screenshot_saved_gallery,
                              Toast.LENGTH_SHORT)
                          .show());
            } else {
              runOnUiThread(
                  () ->
                      Toast.makeText(
                              TouchpadActivity.this,
                              R.string.screenshot_failed_shizuku,
                              Toast.LENGTH_SHORT)
                          .show());
            }
          } catch (Throwable e) {
            Log.w(TAG, "captureDisplayScreenshot failed: " + e.getMessage());
            runOnUiThread(
                () ->
                    Toast.makeText(
                            TouchpadActivity.this,
                            R.string.screenshot_failed_shizuku,
                            Toast.LENGTH_SHORT)
                        .show());
          }
        });
  }

  private void _expandExternalStatusBar() {
    keyboardExecutor.execute(
        () -> {
          pku.axtonji.exdp.workstation.shizuku.IExDPPrivilegedService svc = State.userService;
          if (svc == null) {
            runOnUiThread(
                () ->
                    Toast.makeText(
                            TouchpadActivity.this,
                            R.string.statusbar_failed_shizuku,
                            Toast.LENGTH_SHORT)
                        .show());
            return;
          }
          try {
            svc.expandStatusBar(true);
          } catch (Throwable e) {
            Log.w(TAG, "expandStatusBar failed: " + e.getMessage());
          }
        });
  }

  private void _recenterCursor() {
    _hapticTick();
    cursorX = 0f;
    cursorY = 0f;
    if (airMouseController != null) airMouseController.resetFilter();
    _moveCursorByPixels(0f, 0f);
    Toast.makeText(this, R.string.cursor_recentered, Toast.LENGTH_SHORT).show();
  }

  private void _selectMode(int mode, boolean persist) {
    if (mode == MODE_AIR_MOUSE && !airMouseController.isHardwareSupported()) {
      Toast.makeText(this, R.string.air_mouse_no_gyro, Toast.LENGTH_SHORT).show();
      mode = MODE_TRACKPAD;
    }
    currentMode = mode;
    hintFaded = false;
    if (persist) {
      Pref.setDefaultPadMode(mode);
    }

    if (modeToggleGroup != null) {
      int btnId =
          mode == MODE_AIR_MOUSE
              ? R.id.mode_airmouse_btn
              : (mode == MODE_DIRECT ? R.id.mode_direct_btn : R.id.mode_trackpad_btn);
      if (modeToggleGroup.getCheckedButtonId() != btnId) {
        modeToggleGroup.check(btnId);
      }
    }

    gestureRecognizer.reset(null);
    _endDragIfActive();
    _endPinchIfActive();
    _recycleDirectEvents();

    if (mode == MODE_AIR_MOUSE) {
      _setCursorVisible(true);
      if (!lockController.isLocked() && !modalOpen) {
        airMouseController.start();
      }
    } else {
      airMouseController.stop();
      _setCursorVisible(mode != MODE_DIRECT);
    }

    if (airRecenterButton != null) {
      airRecenterButton.setVisibility(
          (mode == MODE_AIR_MOUSE && !isOledDimEnabled) ? View.VISIBLE : View.GONE);
    }

    if (mode != MODE_TRACKPAD && isPureFullscreenTrackpad) {
      isPureFullscreenTrackpad = false;
    }

    _applyFullscreenChrome();
    _updateTouchpadOverlayVisibility();
    if (mode != MODE_DIRECT && !isPreviewMode) {
      mainHandler.post(this::_syncTouchpadOverlay);
    }
    _updateDirectMirrorVisibility();
    _updateHelp();
  }

  private void _enterPureFullscreenTrackpad() {
    isPureFullscreenTrackpad = true;
    if (currentMode != MODE_TRACKPAD) {
      _selectMode(MODE_TRACKPAD, true);
    } else {
      _applyFullscreenChrome();
      _updateHelp();
      if (!isPreviewMode) {
        mainHandler.post(this::_syncTouchpadOverlay);
      }
    }
    Toast.makeText(this, R.string.pure_fullscreen_entered, Toast.LENGTH_SHORT).show();
  }

  private void _exitPureFullscreenTrackpad() {
    if (!isPureFullscreenTrackpad) return;
    isPureFullscreenTrackpad = false;
    _applyFullscreenChrome();
    _updateHelp();
    if (!isPreviewMode) {
      mainHandler.post(this::_syncTouchpadOverlay);
    }
    Toast.makeText(this, R.string.pure_fullscreen_exited, Toast.LENGTH_SHORT).show();
  }

  private void _applyFullscreenChrome() {
    boolean directFullscreen = (currentMode == MODE_DIRECT);
    boolean pureTrackpad = (currentMode == MODE_TRACKPAD && isPureFullscreenTrackpad);
    boolean anyFullscreen = directFullscreen || pureTrackpad;

    if (!userManualRotation) {
      int curOrientation = getResources().getConfiguration().orientation;
      boolean wantLandscape =
          currentMode == MODE_TRACKPAD
              || (directFullscreen && (isPreviewMode || targetDisplayWidth >= targetDisplayHeight));
      if (wantLandscape) {
        if (curOrientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
          setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        }
      } else {
        if (curOrientation != android.content.res.Configuration.ORIENTATION_PORTRAIT) {
          setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        }
      }
    }

    if (anyFullscreen) {
      if (topBar != null) topBar.setVisibility(View.GONE);
      if (bottomButtons != null) bottomButtons.setVisibility(View.GONE);
      if (airRecenterButton != null) airRecenterButton.setVisibility(View.GONE);
      if (touchpadRoot != null) {
        touchpadRoot.setPadding(0, 0, 0, 0);
        touchpadRoot.setBackgroundColor(
            (directFullscreen || isOledDimEnabled)
                ? Color.BLACK
                : MaterialColors.getColor(
                    touchpadRoot, com.google.android.material.R.attr.colorSurfaceContainerHigh));
      }
      if (touchpadColumn != null) {
        touchpadColumn.setPadding(0, 0, 0, 0);
      }
      if (touchpadArea != null) {
        if (touchpadArea.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
          ViewGroup.MarginLayoutParams mlp =
              (ViewGroup.MarginLayoutParams) touchpadArea.getLayoutParams();
          mlp.leftMargin = 0;
          mlp.rightMargin = 0;
          touchpadArea.setLayoutParams(mlp);
        }
        touchpadArea.setBackgroundColor(
            (directFullscreen || isOledDimEnabled)
                ? Color.BLACK
                : MaterialColors.getColor(
                    touchpadArea, com.google.android.material.R.attr.colorSurfaceContainerHigh));
      }
      if (directFullscreenFab != null) {
        if (directFullscreen) {
          directFullscreenFab.setVisibility(View.VISIBLE);
          directFullscreenFab.bringToFront();
        } else {
          directFullscreenFab.setVisibility(View.GONE);
        }
      }
    } else {
      if (topBar != null) topBar.setVisibility(View.VISIBLE);
      if (bottomButtons != null) bottomButtons.setVisibility(View.VISIBLE);
      if (touchpadRoot != null) {
        touchpadRoot.setPadding(savedInsetLeft, savedInsetTop, savedInsetRight, savedInsetBottom);
        touchpadRoot.setBackgroundColor(
            isOledDimEnabled
                ? Color.BLACK
                : MaterialColors.getColor(
                    touchpadRoot, com.google.android.material.R.attr.colorSurface));
      }
      if (touchpadColumn != null) {
        touchpadColumn.setPadding(defaultColPadStart, defaultColPadTop, 0, defaultColPadBottom);
      }
      if (touchpadArea != null) {
        if (touchpadArea.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
          ViewGroup.MarginLayoutParams mlp =
              (ViewGroup.MarginLayoutParams) touchpadArea.getLayoutParams();
          mlp.leftMargin = defaultPadMarginStart;
          mlp.rightMargin = defaultPadMarginEnd;
          touchpadArea.setLayoutParams(mlp);
        }
        touchpadArea.setBackgroundResource(
            isOledDimEnabled
                ? R.drawable.touchpad_background_night
                : R.drawable.touchpad_background);
      }
      if (directFullscreenFab != null) {
        directFullscreenFab.setVisibility(View.GONE);
      }
    }
    _applyStatusBarVisibility();
  }

  private void _refreshEngineConfig() {
    if (gestureRecognizer == null) return;
    gestureRecognizer.updateConfig(
        Pref.getPointerAccelEnabled(),
        Pref.getPointerSpeed(),
        Pref.getTouchpadSensitivity(),
        Pref.getTouchpadTapHoldDrag(),
        Pref.getThreeFingerGestures(),
        Pref.getPinchToZoom());
  }

  private void _refreshAirMouseConfig() {
    if (airMouseController == null) return;
    airMouseController.updateConfig(
        Pref.getAirMouseSensX(), Pref.getAirMouseSensY(), Pref.getAirMouseSmoothing(), rotation);
  }

  private void _setPadLocked(boolean locked) {
    if (locked) {
      lockController.lock();
      airMouseController.stop();
      _endDragIfActive();
      _endPinchIfActive();
      if (lockOverlay != null) {
        lockOverlay.setVisibility(View.VISIBLE);
        lockOverlay.bringToFront();
      }
    } else {
      lockController.unlock();
      if (lockOverlay != null) lockOverlay.setVisibility(View.GONE);
      if (currentMode == MODE_AIR_MOUSE) airMouseController.start();
    }
    _updateTouchpadOverlayVisibility();
  }

  private void _setModalOpen(boolean open) {
    modalOpen = open;
    _updateTouchpadOverlayVisibility();
    if (open) {
      airMouseController.stop();
    } else {
      _applyStatusBarVisibility();
      _refreshGestureExclusion();
      if (currentMode == MODE_AIR_MOUSE && !lockController.isLocked()) {
        airMouseController.start();
      }
    }
  }

  private void _toggleOledDimMode() {
    isOledDimEnabled = !isOledDimEnabled;
    _applyOledDimMode();
  }

  private void _applyOledDimMode() {
    WindowManager.LayoutParams lp = getWindow().getAttributes();
    if (isOledDimEnabled) {
      if (savedBrightness == WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
        savedBrightness = lp.screenBrightness;
      }
      lp.screenBrightness = 0.01f;
      getWindow().setAttributes(lp);
      touchpadRoot.setBackgroundColor(Color.BLACK);
      if (touchpadArea != null) {
        touchpadArea.setBackgroundResource(R.drawable.touchpad_background_night);
      }
      if (topBar != null) topBar.setAlpha(0.18f);
      if (bottomButtons != null) bottomButtons.setAlpha(0.18f);
      if (airRecenterButton != null) airRecenterButton.setVisibility(View.GONE);
    } else {
      lp.screenBrightness = savedBrightness;
      getWindow().setAttributes(lp);
      touchpadRoot.setBackgroundColor(
          MaterialColors.getColor(
              touchpadRoot, com.google.android.material.R.attr.colorSurface));
      if (touchpadArea != null) {
        touchpadArea.setBackgroundResource(R.drawable.touchpad_background);
      }
      if (topBar != null) topBar.setAlpha(1f);
      if (bottomButtons != null) bottomButtons.setAlpha(1f);
      if (airRecenterButton != null) {
        airRecenterButton.setVisibility(currentMode == MODE_AIR_MOUSE ? View.VISIBLE : View.GONE);
      }
    }
    if (currentMode == MODE_DIRECT || isPureFullscreenTrackpad) {
      _applyFullscreenChrome();
    }
    _applyStatusBarVisibility();
    _updateDirectMirrorVisibility();
    _updateHelp();
  }

  private void _enterTrueScreenOffRemote() {
    if (isPreviewMode) {
      Toast.makeText(this, R.string.preview_connect_display_hint, Toast.LENGTH_SHORT).show();
      return;
    }
    if (!ShizukuUtils.hasPermission() || State.userService == null) {
      Toast.makeText(this, R.string.screen_off_remote_needs_shizuku, Toast.LENGTH_LONG).show();
      _toggleOledDimMode();
      return;
    }
    if (!airMouseController.isHardwareSupported()) {
      Toast.makeText(this, R.string.air_mouse_no_gyro, Toast.LENGTH_SHORT).show();
      return;
    }
    _selectMode(MODE_AIR_MOUSE, false);
    isOledDimEnabled = true;
    _applyOledDimMode();
    isTrueScreenOffRemote = true;
    Toast.makeText(this, R.string.screen_off_remote_started, Toast.LENGTH_LONG).show();
    mainHandler.postDelayed(
        () -> {
          if (!isTrueScreenOffRemote || State.userService == null) return;
          try {
            State.userService.startListenVolumeKeyRemote();
            State.userService.setScreenPower(SurfaceControl.POWER_MODE_OFF);
          } catch (RemoteException e) {
            State.log("true screen-off remote failed: " + e.getMessage());
            isTrueScreenOffRemote = false;
          }
        },
        600L);
  }

  private void _exitTrueScreenOffRemote() {
    if (!isTrueScreenOffRemote) return;
    isTrueScreenOffRemote = false;
    if (State.userService != null) {
      try {
        State.userService.stopListenVolumeKey();
        State.userService.setScreenPower(SurfaceControl.POWER_MODE_NORMAL);
      } catch (RemoteException ignored) {
      }
    }
    isOledDimEnabled = false;
    _applyOledDimMode();
  }

  // ---- Input event routing ----

  private boolean _handlePadMotionEvent(MotionEvent event) {
    if (lockController.isLocked()) {
      return true;
    }
    if (!hintFaded && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
      hintFaded = true;
      if (gestureHint != null && gestureHint.getVisibility() == View.VISIBLE) {
        gestureHint.animate().alpha(0f).setDuration(300).start();
      }
    }
    if (currentMode == MODE_AIR_MOUSE
        && airRecenterButton != null
        && airRecenterButton.getVisibility() == View.VISIBLE
        && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
      float x = event.getX();
      float y = event.getY();
      if (x >= airRecenterButton.getLeft()
          && x <= airRecenterButton.getRight()
          && y >= airRecenterButton.getTop()
          && y <= airRecenterButton.getBottom()) {
        _recenterCursor();
        return true;
      }
    }
    switch (currentMode) {
      case MODE_TRACKPAD:
        {
          int masked = event.getActionMasked();
          if (masked == MotionEvent.ACTION_DOWN) {
            mainHandler.removeCallbacks(trackpadHoldDragRunnable);
            gestureRecognizer.onMotionEvent(event, glassListener);
            if (gestureRecognizer.isPendingSingleHold()) {
              mainHandler.postDelayed(trackpadHoldDragRunnable, HOLD_DRAG_TRIGGER_MS);
            }
          } else {
            gestureRecognizer.onMotionEvent(event, glassListener);
            if (masked == MotionEvent.ACTION_UP
                || masked == MotionEvent.ACTION_CANCEL
                || masked == MotionEvent.ACTION_POINTER_DOWN
                || !gestureRecognizer.isPendingSingleHold()) {
              mainHandler.removeCallbacks(trackpadHoldDragRunnable);
            }
          }
          return true;
        }
      case MODE_AIR_MOUSE:
        return _handleAirMousePadTouch(event);
      case MODE_DIRECT:
        return _handleDirectTouch(event);
      default:
        return false;
    }
  }

  private final GlassGestureRecognizer.Listener glassListener =
      new GlassGestureRecognizer.Listener() {
        @Override
        public void onMove(float dx, float dy) {
          _moveCursorByPixels(dx, dy);
        }

        @Override
        public void onLeftClick() {
          _hapticTick();
          _performLeftClick();
        }

        @Override
        public void onRightClick() {
          _hapticTick();
          _performRightClick();
        }

        @Override
        public void onScroll(float dx, float dy) {
          _performTwoFingerScroll(dx, dy);
        }

        @Override
        public void onDragStart() {
          if (!dragFromHold) {
            _hapticTick();
          }
          _startDrag();
        }

        @Override
        public void onDragMove(float dx, float dy) {
          dragTravelPx += (float) Math.hypot(dx, dy);
          _moveCursorByPixels(dx, dy);
          _continueDrag();
        }

        @Override
        public void onDragEnd() {
          _endDragIfActive();
        }

        @Override
        public void onPinchStart() {
          _startPinch();
        }

        @Override
        public void onPinch(float scale) {
          _updatePinch(scale);
        }

        @Override
        public void onPinchEnd() {
          _endPinchIfActive();
        }

        @Override
        public void onNavigate(GlassGestureRecognizer.NavTarget target) {
          _hapticTick();
          if (target == GlassGestureRecognizer.NavTarget.KEYBOARD) {
            _showMd3Keyboard(true);
            return;
          }
          if (isPreviewMode) {
            Toast.makeText(
                    TouchpadActivity.this,
                    getString(R.string.preview_gesture_format, target.name()),
                    Toast.LENGTH_SHORT)
                .show();
            return;
          }
          switch (target) {
            case BACK:
              performBackGesture(inputManager, displayId);
              break;
            case HOME:
              _performHomeAction();
              break;
            case RECENTS:
              _performRecentsAction();
              break;
            default:
              break;
          }
        }
      };

  private boolean _handleAirMousePadTouch(MotionEvent event) {
    int action = event.getActionMasked();
    long now = event.getEventTime();
    switch (action) {
      case MotionEvent.ACTION_DOWN:
        airPadDown = true;
        airPadDragging = false;
        airPadScrolling = false;
        airPadMaxPointers = 1;
        airPadDownTime = now;
        mainHandler.removeCallbacks(airHoldDragRunnable);
        mainHandler.postDelayed(airHoldDragRunnable, 240L);
        return true;

      case MotionEvent.ACTION_POINTER_DOWN:
        airPadMaxPointers = Math.max(airPadMaxPointers, event.getPointerCount());
        mainHandler.removeCallbacks(airHoldDragRunnable);
        if (event.getPointerCount() >= 2) {
          airPadLastScrollX = (event.getX(0) + event.getX(1)) * 0.5f;
          airPadLastScrollY = (event.getY(0) + event.getY(1)) * 0.5f;
        }
        return true;

      case MotionEvent.ACTION_MOVE:
        if (event.getPointerCount() >= 2 && !airPadDragging) {
          float cx = (event.getX(0) + event.getX(1)) * 0.5f;
          float cy = (event.getY(0) + event.getY(1)) * 0.5f;
          float dx = cx - airPadLastScrollX;
          float dy = cy - airPadLastScrollY;
          if (Math.hypot(dx, dy) > 4f) {
            airPadScrolling = true;
            _performTwoFingerScroll(dx, dy);
            airPadLastScrollX = cx;
            airPadLastScrollY = cy;
          }
        }
        return true;

      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_CANCEL:
        mainHandler.removeCallbacks(airHoldDragRunnable);
        if (airPadDragging) {
          airPadDragging = false;
          _endDragIfActive();
        } else if (action == MotionEvent.ACTION_UP && !airPadScrolling) {
          long dt = now - airPadDownTime;
          if (dt <= 260L) {
            _hapticTick();
            if (airPadMaxPointers >= 2) {
              _performRightClick();
            } else {
              _performLeftClick();
            }
          }
        }
        airPadDown = false;
        airPadScrolling = false;
        airPadMaxPointers = 0;
        return true;
      default:
        return true;
    }
  }

  private boolean _handleDirectTouch(MotionEvent event) {
    if (isPreviewMode || touchpadArea == null) return true;

    float originX = 0f;
    float originY = 0f;
    float boxW = touchpadArea.getWidth();
    float boxH = touchpadArea.getHeight();
    if (directPreviewContainer != null
        && directPreviewContainer.getVisibility() == View.VISIBLE
        && directPreviewContainer.getWidth() > 0
        && directPreviewContainer.getHeight() > 0) {
      originX = directPreviewContainer.getLeft();
      originY = directPreviewContainer.getTop();
      boxW = directPreviewContainer.getWidth();
      boxH = directPreviewContainer.getHeight();
    }
    if (boxW <= 0f || boxH <= 0f) return true;

    int pointerCount = event.getPointerCount();
    MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[pointerCount];
    MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[pointerCount];
    for (int i = 0; i < pointerCount; i++) {
      props[i] = new MotionEvent.PointerProperties();
      event.getPointerProperties(i, props[i]);
      props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
      coords[i] = new MotionEvent.PointerCoords();
      event.getPointerCoords(i, coords[i]);
      float normX = Math.max(0f, Math.min(1f, (coords[i].x - originX) / boxW));
      float normY = Math.max(0f, Math.min(1f, (coords[i].y - originY) / boxH));
      coords[i].x = normX * targetDisplayWidth;
      coords[i].y = normY * targetDisplayHeight;
      if (coords[i].pressure <= 0f) coords[i].pressure = 1f;
      if (coords[i].size <= 0f) coords[i].size = 0.2f;
    }

    MotionEvent mapped =
        MotionEvent.obtain(
            event.getDownTime(),
            event.getEventTime(),
            event.getAction(),
            pointerCount,
            props,
            coords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0);

    if (inputManager != null) {
      final boolean focusOnDown = (event.getActionMasked() == MotionEvent.ACTION_DOWN);
      ipcExecutor.execute(
          () -> {
            try {
              if (focusOnDown) {
                setFocus(inputManager, displayId);
              }
              MotionEventHidden hidden = Refine.unsafeCast(mapped);
              hidden.setDisplayId(displayId);
              inputManager.injectInputEvent(mapped, INJECT_INPUT_EVENT_MODE_ASYNC);
            } catch (Throwable e) {
              Log.e(TAG, "direct touch inject failed: " + e.getMessage());
            } finally {
              mapped.recycle();
            }
          });
      return true;
    }

    directEvents.add(mapped);
    if (event.getAction() == MotionEvent.ACTION_UP
        || event.getAction() == MotionEvent.ACTION_CANCEL) {
      _replayDirectViaAccessibility();
      _recycleDirectEvents();
    }
    return true;
  }

  private void _recycleDirectEvents() {
    for (MotionEvent e : directEvents) {
      e.recycle();
    }
    directEvents.clear();
  }

  // ---- Hardware volume key interception for Air-Mouse ----

  @Override
  public boolean dispatchKeyEvent(KeyEvent event) {
    int code = event.getKeyCode();
    // Pure Fullscreen Trackpad: exit ONLY via Volume Up / Volume Down keys!
    if (isPureFullscreenTrackpad && !modalOpen) {
      if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
          _hapticTick();
          _exitPureFullscreenTrackpad();
        }
        return true;
      }
    }
    if (currentMode == MODE_AIR_MOUSE
        && !lockController.isLocked()
        && !modalOpen
        && Pref.getAirMouseVolumeKeys()) {
      if (code == KeyEvent.KEYCODE_VOLUME_UP) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
          _hapticTick();
          _performLeftClick();
        }
        return true;
      }
      if (code == KeyEvent.KEYCODE_VOLUME_DOWN) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
          _hapticTick();
          if (isPreviewMode) {
            Toast.makeText(this, R.string.preview_action_back, Toast.LENGTH_SHORT).show();
          } else {
            performBackGesture(inputManager, displayId);
          }
        }
        return true;
      }
    }
    return super.dispatchKeyEvent(event);
  }

  // ---- Input injection primitives ----

  private boolean _usesNativeMouseCursor() {
    return !isPreviewMode && inputManager != null;
  }

  private void _scheduleNativeHoverMove() {
    if (!_usesNativeMouseCursor() || dragActive) return;
    latestHoverX = Math.max(0f, Math.min(halfWidth * 2f, cursorX + halfWidth));
    latestHoverY = Math.max(0f, Math.min(halfHeight * 2f, cursorY + halfHeight));
    if (hoverInjectPending.compareAndSet(false, true)) {
      ipcExecutor.execute(
          () -> {
            hoverInjectPending.set(false);
            if (inputManager == null || dragActive) return;
            try {
              long now = SystemClock.uptimeMillis();
              _injectMouseEventAt(
                  latestHoverX, latestHoverY, now, now, MotionEvent.ACTION_HOVER_MOVE, 0, 0);
            } catch (Throwable e) {
              Log.e(TAG, "hover move inject failed: " + e.getMessage());
            }
          });
    }
  }

  private void _moveCursorByPixels(float dx, float dy) {
    cursorX = Math.max(-halfWidth, Math.min(halfWidth, cursorX + dx));
    cursorY = Math.max(-halfHeight, Math.min(halfHeight, cursorY + dy));

    if (isPreviewMode) {
      _syncPreviewDot();
      return;
    }

    if (nativeHidMouseActive && externalMouseController != null && externalMouseController.isActive()) {
      externalMouseController.move(dx, dy);
      return;
    }

    // Also emit native hover events when privileged InputManager is available so desktop hover
    // tooltips and button highlights stay responsive alongside the visible overlay cursor.
    if (_usesNativeMouseCursor()) {
      _scheduleNativeHoverMove();
    }

    if (useAccessibilityCursor) {
      TouchpadAccessibilityService service = TouchpadAccessibilityService.getInstance();
      if (service != null) {
        service.updateCursorPosition((int) cursorX, (int) cursorY);
      }
      return;
    }

    if (cursorView != null && cursorParams != null) {
      cursorParams.x = (int) cursorX;
      cursorParams.y = (int) cursorY;
      WindowManager windowManager =
          cursorWindowManager != null
              ? cursorWindowManager
              : (WindowManager) getSystemService(Context.WINDOW_SERVICE);
      try {
        windowManager.updateViewLayout(cursorView, cursorParams);
      } catch (Exception e) {
        Log.e(TAG, "failed to update cursor: " + e.getMessage());
      }
    }
  }

  private void _syncPreviewDot() {
    if (previewCursorDot == null || touchpadArea == null) return;
    float px = cursorX + halfWidth;
    float py = cursorY + halfHeight;
    previewCursorDot.setX(
        Math.max(
            0f,
            Math.min(
                touchpadArea.getWidth() - previewCursorDot.getWidth(),
                px - previewCursorDot.getWidth() * 0.5f)));
    previewCursorDot.setY(
        Math.max(
            0f,
            Math.min(
                touchpadArea.getHeight() - previewCursorDot.getHeight(),
                py - previewCursorDot.getHeight() * 0.5f)));
  }

  private void _performLeftClick() {
    if (isPreviewMode) {
      _flashPreviewDot();
      return;
    }
    if (nativeHidMouseActive && externalMouseController != null && externalMouseController.isActive()) {
      externalMouseController.leftClick();
      return;
    }
    final float absX = cursorX + halfWidth;
    final float absY = cursorY + halfHeight;
    if (inputManager != null) {
      ipcExecutor.execute(
          () -> {
            try {
              long now = SystemClock.uptimeMillis();
              _injectMouseEventAt(absX, absY, now, now, MotionEvent.ACTION_DOWN, 0, MotionEvent.BUTTON_PRIMARY);
              _injectMouseEventAt(absX, absY, now, now, MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.BUTTON_PRIMARY, MotionEvent.BUTTON_PRIMARY);
              _injectMouseEventAt(absX, absY, now, now + 18, MotionEvent.ACTION_BUTTON_RELEASE, MotionEvent.BUTTON_PRIMARY, 0);
              _injectMouseEventAt(absX, absY, now, now + 18, MotionEvent.ACTION_UP, 0, 0);
            } catch (Throwable e) {
              Log.e(TAG, "left click inject failed: " + e.getMessage());
            }
          });
      return;
    }
    TouchpadAccessibilityService service = TouchpadAccessibilityService.getInstance();
    if (service != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      Path path = new Path();
      path.moveTo(Math.max(0f, absX), Math.max(0f, absY));
      path.lineTo(Math.max(0f, absX) + 0.1f, Math.max(0f, absY));
      GestureDescription.Builder b = new GestureDescription.Builder();
      b.setDisplayId(displayId);
      b.addStroke(new GestureDescription.StrokeDescription(path, 0, 40, false));
      service.setFocus(displayId);
      service.dispatchGesture(b.build(), null, null);
    }
  }

  private void _performRightClick() {
    if (isPreviewMode) {
      Toast.makeText(this, R.string.preview_action_right_click, Toast.LENGTH_SHORT).show();
      return;
    }
    if (nativeHidMouseActive && externalMouseController != null && externalMouseController.isActive()) {
      externalMouseController.rightClick();
      return;
    }
    final float absX = cursorX + halfWidth;
    final float absY = cursorY + halfHeight;
    if (inputManager != null) {
      ipcExecutor.execute(
          () -> {
            try {
              long now = SystemClock.uptimeMillis();
              _injectMouseEventAt(absX, absY, now, now, MotionEvent.ACTION_DOWN, 0, MotionEvent.BUTTON_SECONDARY);
              _injectMouseEventAt(absX, absY, now, now, MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.BUTTON_SECONDARY, MotionEvent.BUTTON_SECONDARY);
              _injectMouseEventAt(absX, absY, now, now + 20, MotionEvent.ACTION_BUTTON_RELEASE, MotionEvent.BUTTON_SECONDARY, 0);
              _injectMouseEventAt(absX, absY, now, now + 20, MotionEvent.ACTION_UP, 0, 0);
            } catch (Throwable e) {
              Log.e(TAG, "right click inject failed: " + e.getMessage());
            }
          });
      return;
    }
    TouchpadAccessibilityService service = TouchpadAccessibilityService.getInstance();
    if (service != null) {
      service.performLongPressAt(displayId, absX, absY);
    }
  }

  private void _performTwoFingerScroll(float dx, float dy) {
    if (isPreviewMode) return;
    float dir = Pref.getNaturalScroll() ? 1f : -1f;
    float vScroll = (dy / 42f) * dir;
    float hScroll = (-dx / 42f) * dir;
    if (nativeHidMouseActive && externalMouseController != null && externalMouseController.isActive()) {
      externalMouseController.scroll(hScroll, vScroll);
      return;
    }
    if (inputManager != null) {
      ipcExecutor.execute(() -> _injectScrollAxes(hScroll, vScroll));
      return;
    }
    scrollAccumX += dx * dir;
    scrollAccumY += dy * dir;
    if (Math.hypot(scrollAccumX, scrollAccumY) >= 48f) {
      final float sx = scrollAccumX;
      final float sy = scrollAccumY;
      scrollAccumX = 0f;
      scrollAccumY = 0f;
      TouchpadAccessibilityService service = TouchpadAccessibilityService.getInstance();
      if (service != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        float cx = Math.max(20f, cursorX + halfWidth);
        float cy = Math.max(20f, cursorY + halfHeight);
        Path p = new Path();
        p.moveTo(cx, cy);
        p.lineTo(Math.max(0f, cx + sx * 1.4f), Math.max(0f, cy + sy * 1.4f));
        GestureDescription.Builder b = new GestureDescription.Builder();
        b.setDisplayId(displayId);
        b.addStroke(new GestureDescription.StrokeDescription(p, 0, 120));
        service.setFocus(displayId);
        service.dispatchGesture(b.build(), null, null);
      }
    }
  }

  private void _startDrag() {
    if (dragActive) return;
    dragActive = true;
    dragTravelPx = 0f;
    if (isPreviewMode) {
      _flashPreviewDot();
      return;
    }
    dragDownTime = SystemClock.uptimeMillis();
    if (nativeHidMouseActive && externalMouseController != null && externalMouseController.isActive()) {
      externalMouseController.setLeftButtonDown(true);
      return;
    }
    if (inputManager != null) {
      long now = dragDownTime;
      final float absX = cursorX + halfWidth;
      final float absY = cursorY + halfHeight;
      ipcExecutor.execute(
          () -> {
            try {
              _injectMouseEventAt(absX, absY, now, now, MotionEvent.ACTION_DOWN, 0, MotionEvent.BUTTON_PRIMARY);
              _injectMouseEventAt(absX, absY, now, now, MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.BUTTON_PRIMARY, MotionEvent.BUTTON_PRIMARY);
            } catch (Throwable e) {
              Log.e(TAG, "drag start failed: " + e.getMessage());
            }
          });
    } else {
      _startDragStroke();
    }
  }

  private void _continueDrag() {
    if (!dragActive || isPreviewMode) return;
    if (nativeHidMouseActive && externalMouseController != null && externalMouseController.isActive()) {
      // _moveCursorByPixels already sends relative motion with BUTTON_LEFT held
      return;
    }
    if (inputManager != null) {
      long down = dragDownTime;
      long now = SystemClock.uptimeMillis();
      final float absX = cursorX + halfWidth;
      final float absY = cursorY + halfHeight;
      ipcExecutor.execute(
          () -> {
            try {
              _injectMouseEventAt(absX, absY, down, now, MotionEvent.ACTION_MOVE, 0, MotionEvent.BUTTON_PRIMARY);
            } catch (Throwable ignored) {
            }
          });
    } else {
      _continueDragStroke(false);
    }
  }

  private void _endDragIfActive() {
    mainHandler.removeCallbacks(trackpadHoldDragRunnable);
    if (!dragActive) {
      dragFromHold = false;
      return;
    }
    boolean wasHoldWithoutDrag = dragFromHold && dragTravelPx < 10f;
    dragActive = false;
    dragFromHold = false;
    dragTravelPx = 0f;
    if (isPreviewMode) return;
    if (nativeHidMouseActive && externalMouseController != null && externalMouseController.isActive()) {
      long elapsed = SystemClock.uptimeMillis() - dragDownTime;
      long extraDelayMs =
          (wasHoldWithoutDrag && elapsed < MIN_LONG_PRESS_HOLD_MS)
              ? (MIN_LONG_PRESS_HOLD_MS - elapsed)
              : 0L;
      Runnable releaseTask = () -> {
        if (externalMouseController != null) {
          externalMouseController.setLeftButtonDown(false);
        }
      };
      if (extraDelayMs > 0L) {
        mainHandler.postDelayed(releaseTask, extraDelayMs);
      } else {
        releaseTask.run();
      }
      return;
    }
    if (inputManager != null) {
      long down = dragDownTime;
      long elapsed = SystemClock.uptimeMillis() - down;
      // If user held until vibration and lifted without moving, preserve full native long-press!
      long extraDelayMs =
          (wasHoldWithoutDrag && elapsed < MIN_LONG_PRESS_HOLD_MS)
              ? (MIN_LONG_PRESS_HOLD_MS - elapsed)
              : 0L;
      final float absX = cursorX + halfWidth;
      final float absY = cursorY + halfHeight;
      Runnable releaseTask =
          () ->
              ipcExecutor.execute(
                  () -> {
                    try {
                      long upNow = SystemClock.uptimeMillis();
                      _injectMouseEventAt(
                          absX, absY, down, upNow, MotionEvent.ACTION_BUTTON_RELEASE, MotionEvent.BUTTON_PRIMARY, 0);
                      _injectMouseEventAt(absX, absY, down, upNow, MotionEvent.ACTION_UP, 0, 0);
                    } catch (Throwable ignored) {
                    }
                  });
      if (extraDelayMs > 0L) {
        mainHandler.postDelayed(releaseTask, extraDelayMs);
      } else {
        releaseTask.run();
      }
    } else {
      long elapsed = SystemClock.uptimeMillis() - dragDownTime;
      long extraDelayMs =
          (wasHoldWithoutDrag && elapsed < MIN_LONG_PRESS_HOLD_MS)
              ? (MIN_LONG_PRESS_HOLD_MS - elapsed)
              : 0L;
      if (extraDelayMs > 0L) {
        mainHandler.postDelayed(() -> _continueDragStroke(true), extraDelayMs);
      } else {
        _continueDragStroke(true);
      }
    }
  }

  private void _startPinch() {
    if (isPreviewMode || pinchActive) return;
    pinchActive = true;
    pinchDownTime = SystemClock.uptimeMillis();
    pinchLastScale = 1f;
    pinchCenterX = Math.max(40f, Math.min(halfWidth * 2f - 40f, cursorX + halfWidth));
    pinchCenterY = Math.max(40f, Math.min(halfHeight * 2f - 40f, cursorY + halfHeight));
    if (inputManager == null) {
      return;
    }
    final long down = pinchDownTime;
    final float cx = pinchCenterX;
    final float cy = pinchCenterY;
    ipcExecutor.execute(
        () -> {
          try {
            _injectTouchPinch(down, down, MotionEvent.ACTION_DOWN, 1, cx - PINCH_BASE_HALF_SPAN_PX, cy, cx + PINCH_BASE_HALF_SPAN_PX, cy);
            _injectTouchPinch(
                down,
                down + 4,
                MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                2,
                cx - PINCH_BASE_HALF_SPAN_PX,
                cy,
                cx + PINCH_BASE_HALF_SPAN_PX,
                cy);
          } catch (Throwable ignored) {
          }
        });
  }

  private void _updatePinch(float scale) {
    if (!pinchActive) return;
    float clamped = Math.max(0.25f, Math.min(3.5f, scale));
    if (inputManager == null) {
      pinchLastScale = clamped;
      return;
    }
    float halfSpan = Math.max(20f, Math.min(halfWidth - 20f, PINCH_BASE_HALF_SPAN_PX * clamped));
    final long down = pinchDownTime;
    final long now = SystemClock.uptimeMillis();
    final float cx = pinchCenterX;
    final float cy = pinchCenterY;
    ipcExecutor.execute(
        () -> {
          try {
            _injectTouchPinch(down, now, MotionEvent.ACTION_MOVE, 2, cx - halfSpan, cy, cx + halfSpan, cy);
          } catch (Throwable ignored) {
          }
        });
  }

  private void _endPinchIfActive() {
    if (!pinchActive) return;
    pinchActive = false;
    if (inputManager == null) {
      TouchpadAccessibilityService service = TouchpadAccessibilityService.getInstance();
      if (service != null && Math.abs(pinchLastScale - 1f) > 0.08f) {
        float targetHalfSpan =
            Math.max(24f, Math.min(halfWidth - 24f, PINCH_BASE_HALF_SPAN_PX * pinchLastScale));
        service.performPinchAt(
            displayId, pinchCenterX, pinchCenterY, PINCH_BASE_HALF_SPAN_PX, targetHalfSpan, 180L);
      }
      pinchLastScale = 1f;
      return;
    }
    final long down = pinchDownTime;
    final long now = SystemClock.uptimeMillis();
    final float cx = pinchCenterX;
    final float cy = pinchCenterY;
    ipcExecutor.execute(
        () -> {
          try {
            _injectTouchPinch(
                down,
                now,
                MotionEvent.ACTION_POINTER_UP | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                2,
                cx - PINCH_BASE_HALF_SPAN_PX,
                cy,
                cx + PINCH_BASE_HALF_SPAN_PX,
                cy);
            _injectTouchPinch(down, now + 4, MotionEvent.ACTION_UP, 1, cx - PINCH_BASE_HALF_SPAN_PX, cy, cx + PINCH_BASE_HALF_SPAN_PX, cy);
          } catch (Throwable ignored) {
          }
        });
  }

  private void _injectTouchPinch(
      long downTime, long eventTime, int action, int count, float x0, float y0, float x1, float y1) {
    MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[count];
    MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
    for (int i = 0; i < count; i++) {
      props[i] = new MotionEvent.PointerProperties();
      props[i].id = i;
      props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
      coords[i] = new MotionEvent.PointerCoords();
      coords[i].x = Math.max(0f, Math.min(halfWidth * 2f, i == 0 ? x0 : x1));
      coords[i].y = Math.max(0f, Math.min(halfHeight * 2f, i == 0 ? y0 : y1));
      coords[i].pressure = 1f;
      coords[i].size = 1f;
    }
    MotionEvent ev =
        MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            count,
            props,
            coords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0);
    MotionEventHidden hidden = Refine.unsafeCast(ev);
    hidden.setDisplayId(displayId);
    inputManager.injectInputEvent(ev, INJECT_INPUT_EVENT_MODE_ASYNC);
    ev.recycle();
  }

  private void _injectMouseEventAt(
      float absX,
      float absY,
      long downTime,
      long eventTime,
      int action,
      int actionButton,
      int buttonState) {
    MotionEvent.PointerProperties[] props = {new MotionEvent.PointerProperties()};
    props[0].id = 0;
    props[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;
    MotionEvent.PointerCoords[] coords = {new MotionEvent.PointerCoords()};
    coords[0].x = Math.max(0f, Math.min(halfWidth * 2f, absX));
    coords[0].y = Math.max(0f, Math.min(halfHeight * 2f, absY));
    MotionEvent event =
        MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            1,
            props,
            coords,
            0,
            buttonState,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_MOUSE,
            0);
    MotionEventHidden hidden = Refine.unsafeCast(event);
    hidden.setDisplayId(displayId);
    if (action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE) {
      hidden.setActionButton(actionButton);
    }
    inputManager.injectInputEvent(event, INJECT_INPUT_EVENT_MODE_ASYNC);
    event.recycle();
  }

  private void _injectScrollAxes(float hScroll, float vScroll) {
    if (inputManager == null) return;
    try {
      long now = SystemClock.uptimeMillis();
      MotionEvent.PointerProperties[] props = {new MotionEvent.PointerProperties()};
      props[0].id = 0;
      props[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;
      MotionEvent.PointerCoords[] coords = {new MotionEvent.PointerCoords()};
      coords[0].x = cursorX + halfWidth;
      coords[0].y = cursorY + halfHeight;
      coords[0].setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll);
      coords[0].setAxisValue(MotionEvent.AXIS_HSCROLL, hScroll);
      MotionEvent event =
          MotionEvent.obtain(
              now,
              now,
              MotionEvent.ACTION_SCROLL,
              1,
              props,
              coords,
              0,
              0,
              1f,
              1f,
              0,
              0,
              InputDevice.SOURCE_MOUSE,
              0);
      MotionEventHidden hidden = Refine.unsafeCast(event);
      hidden.setDisplayId(displayId);
      inputManager.injectInputEvent(event, INJECT_INPUT_EVENT_MODE_ASYNC);
      event.recycle();
    } catch (Throwable ignored) {
    }
  }

  private void _performHomeAction() {
    if (inputManager != null) {
      ipcExecutor.execute(
          () -> {
            try {
              _injectKeyEvent(inputManager, displayId, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HOME, 0, 0, INJECT_INPUT_EVENT_MODE_ASYNC);
              _injectKeyEvent(inputManager, displayId, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HOME, 0, 0, INJECT_INPUT_EVENT_MODE_ASYNC);
            } catch (Throwable ignored) {
            }
          });
      return;
    }
    TouchpadAccessibilityService service = TouchpadAccessibilityService.getInstance();
    if (service != null) {
      service.performHomeGesture(displayId);
    } else {
      launchLastPackage(this, displayId);
    }
  }

  private void _performRecentsAction() {
    if (inputManager != null) {
      ipcExecutor.execute(
          () -> {
            try {
              _injectKeyEvent(inputManager, displayId, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_APP_SWITCH, 0, 0, INJECT_INPUT_EVENT_MODE_ASYNC);
              _injectKeyEvent(inputManager, displayId, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_APP_SWITCH, 0, 0, INJECT_INPUT_EVENT_MODE_ASYNC);
            } catch (Throwable ignored) {
            }
          });
      return;
    }
    TouchpadAccessibilityService service = TouchpadAccessibilityService.getInstance();
    if (service != null) {
      service.performRecentsGesture(displayId);
    }
  }

  // ---- Accessibility drag stroke helpers ----

  private final AccessibilityService.GestureResultCallback dragStrokeCallback =
      new AccessibilityService.GestureResultCallback() {
        @Override
        public void onCompleted(GestureDescription gestureDescription) {
          mainHandler.post(TouchpadActivity.this::_onDragStrokeFinished);
        }

        @Override
        public void onCancelled(GestureDescription gestureDescription) {
          mainHandler.post(TouchpadActivity.this::_onDragStrokeFinished);
        }
      };

  private void _startDragStroke() {
    TouchpadAccessibilityService service = TouchpadAccessibilityService.getInstance();
    if (service == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
    float x = Math.max(0f, cursorX + halfWidth);
    float y = Math.max(0f, cursorY + halfHeight);
    Path p = new Path();
    p.moveTo(x, y);
    p.lineTo(x + 0.1f, y);
    lastStrokeX = x + 0.1f;
    lastStrokeY = y;
    dragStroke = new GestureDescription.StrokeDescription(p, 0, DRAG_SEGMENT_DURATION_MS, true);
    GestureDescription.Builder b = new GestureDescription.Builder();
    b.setDisplayId(displayId);
    b.addStroke(dragStroke);
    service.setFocus(displayId);
    dragStrokeInFlight = true;
    service.dispatchGesture(b.build(), dragStrokeCallback, mainHandler);
  }

  private void _continueDragStroke(boolean finalSegment) {
    if (dragStroke == null) return;
    float toX = Math.max(0f, cursorX + halfWidth);
    float toY = Math.max(0f, cursorY + halfHeight);
    if (dragStrokeInFlight) {
      pendingDragX = toX;
      pendingDragY = toY;
      if (finalSegment) dragEndPending = true;
      return;
    }
    _dispatchDragSegment(toX, toY, !finalSegment);
  }

  @SuppressLint("NewApi")
  private void _dispatchDragSegment(float toX, float toY, boolean willContinue) {
    TouchpadAccessibilityService service = TouchpadAccessibilityService.getInstance();
    if (service == null || dragStroke == null) return;
    float fromX = lastStrokeX;
    float fromY = lastStrokeY;
    if (toX == fromX && toY == fromY) toX = fromX + 0.1f;
    Path p = new Path();
    p.moveTo(fromX, fromY);
    p.lineTo(toX, toY);
    GestureDescription.StrokeDescription next =
        dragStroke.continueStroke(p, 0, DRAG_SEGMENT_DURATION_MS, willContinue);
    lastStrokeX = toX;
    lastStrokeY = toY;
    dragStroke = willContinue ? next : null;
    GestureDescription.Builder b = new GestureDescription.Builder();
    b.setDisplayId(displayId);
    b.addStroke(next);
    dragStrokeInFlight = true;
    service.dispatchGesture(b.build(), willContinue ? dragStrokeCallback : null, mainHandler);
  }

  private void _onDragStrokeFinished() {
    dragStrokeInFlight = false;
    if (dragEndPending) {
      dragEndPending = false;
      _dispatchDragSegment(pendingDragX, pendingDragY, false);
      return;
    }
    if (dragActive) {
      _dispatchDragSegment(cursorX + halfWidth, cursorY + halfHeight, true);
    }
  }

  private void _replayDirectViaAccessibility() {
    TouchpadAccessibilityService service = TouchpadAccessibilityService.getInstance();
    if (service == null || directEvents.isEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
      return;
    }
    SparseArray<StrokePoint> startPoints = new SparseArray<>();
    SparseArray<StrokePoint> endPoints = new SparseArray<>();
    long baseTime = directEvents.get(0).getDownTime();

    for (MotionEvent event : directEvents) {
      int action = event.getActionMasked();
      int pointerIndex = event.getActionIndex();
      switch (action) {
        case MotionEvent.ACTION_DOWN:
        case MotionEvent.ACTION_POINTER_DOWN:
          startPoints.put(
              event.getPointerId(pointerIndex),
              new StrokePoint(
                  Math.max(0f, event.getX(pointerIndex)),
                  Math.max(0f, event.getY(pointerIndex)),
                  event.getEventTime() - baseTime));
          break;
        case MotionEvent.ACTION_UP:
        case MotionEvent.ACTION_POINTER_UP:
          endPoints.put(
              event.getPointerId(pointerIndex),
              new StrokePoint(
                  Math.max(0f, event.getX(pointerIndex)),
                  Math.max(0f, event.getY(pointerIndex)),
                  event.getEventTime() - baseTime));
          break;
        case MotionEvent.ACTION_MOVE:
          for (int i = 0; i < event.getPointerCount(); i++) {
            endPoints.put(
                event.getPointerId(i),
                new StrokePoint(
                    Math.max(0f, event.getX(i)),
                    Math.max(0f, event.getY(i)),
                    event.getEventTime() - baseTime));
          }
          break;
      }
    }

    GestureDescription.Builder gestureBuilder = new GestureDescription.Builder();
    gestureBuilder.setDisplayId(displayId);
    for (int i = 0; i < startPoints.size(); i++) {
      int pid = startPoints.keyAt(i);
      StrokePoint start = startPoints.get(pid);
      StrokePoint end = endPoints.get(pid);
      if (end == null) end = start;
      Path strokePath = new Path();
      strokePath.moveTo(start.x, start.y);
      strokePath.lineTo(end.x, end.y);
      long duration = Math.max(50L, end.time - start.time);
      gestureBuilder.addStroke(
          new GestureDescription.StrokeDescription(strokePath, start.time, duration, false));
    }
    if (startPoints.size() > 0) {
      service.setFocus(displayId);
      service.dispatchGesture(gestureBuilder.build(), null, null);
    }
  }

  // ---- Overlays & UI helpers ----

  private void _syncTouchpadOverlay() {
    if (isPreviewMode || currentMode == MODE_DIRECT || touchpadArea == null) return;
    int width = touchpadArea.getWidth();
    int height = touchpadArea.getHeight();
    if (width == 0 || height == 0) return;

    int[] loc = new int[2];
    touchpadArea.getLocationOnScreen(loc);

    if (touchpadOverlay == null) {
      boolean canSystemOverlay = Settings.canDrawOverlays(this);
      if (Pref.getTouchpadAccessibilityOverlay() || !canSystemOverlay) {
        TouchpadAccessibilityService service = TouchpadAccessibilityService.getInstance();
        if (service != null) {
          View overlay =
              service.addTouchOverlay(Display.DEFAULT_DISPLAY, loc[0], loc[1], width, height);
          if (overlay != null) {
            touchpadOverlay = overlay;
            useAccessibilityTouchOverlay = true;
            touchpadOverlay.setOnTouchListener((v, ev) -> _handlePadMotionEvent(ev));
            touchpadOverlay.addOnLayoutChangeListener(
                (v, l, t, r, b, ol, ot, orr, ob) -> SystemGestureGuard.applyExclusionRects(v));
            _updateTouchpadOverlayVisibility();
            return;
          }
        }
      }

      if (!canSystemOverlay) {
        // Fallback: native touchpadArea.setOnTouchListener handles all gestures cleanly without overlay.
        return;
      }

      View overlayView = new View(this);
      WindowManager.LayoutParams params =
          new WindowManager.LayoutParams(
              width,
              height,
              WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
              WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                  | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
                  | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
              PixelFormat.TRANSLUCENT);
      params.gravity = Gravity.TOP | Gravity.START;
      params.x = loc[0];
      params.y = loc[1];

      WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
      try {
        wm.addView(overlayView, params);
        touchpadOverlay = overlayView;
        touchpadOverlay.setOnTouchListener((v, ev) -> _handlePadMotionEvent(ev));
        touchpadOverlay.addOnLayoutChangeListener(
            (v, l, t, r, b, ol, ot, orr, ob) -> SystemGestureGuard.applyExclusionRects(v));
        _updateTouchpadOverlayVisibility();
      } catch (Throwable e) {
        Log.w(TAG, "overlay attach failed, using activity touch surface: " + e.getMessage());
      }
      return;
    }

    if (useAccessibilityTouchOverlay) {
      TouchpadAccessibilityService service = TouchpadAccessibilityService.getInstance();
      if (service != null) {
        service.updateTouchOverlayBounds(loc[0], loc[1], width, height);
      }
      _updateTouchpadOverlayVisibility();
      return;
    }

    WindowManager.LayoutParams params =
        (WindowManager.LayoutParams) touchpadOverlay.getLayoutParams();
    if (params.x == loc[0]
        && params.y == loc[1]
        && params.width == width
        && params.height == height) {
      _updateTouchpadOverlayVisibility();
      return;
    }
    params.x = loc[0];
    params.y = loc[1];
    params.width = width;
    params.height = height;
    WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
    wm.updateViewLayout(touchpadOverlay, params);
    _updateTouchpadOverlayVisibility();
  }

  private void _showMouseCursor(Display targetDisplay) {
    boolean canSystemOverlay = Settings.canDrawOverlays(this);
    if (Pref.getTouchpadAccessibilityOverlay() || !canSystemOverlay) {
      TouchpadAccessibilityService service = TouchpadAccessibilityService.getInstance();
      if (service != null && service.showCursor(displayId, R.drawable.mouse_cursor)) {
        useAccessibilityCursor = true;
        return;
      }
    }

    if (!canSystemOverlay) {
      Toast.makeText(this, getString(R.string.show_cursor_failed), Toast.LENGTH_SHORT).show();
      return;
    }

    cursorParams =
        new WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT);
    cursorParams.x = 0;
    cursorParams.y = 0;

    Context displayContext = createDisplayContext(targetDisplay);
    WindowManager windowManager =
        (WindowManager) displayContext.getSystemService(Context.WINDOW_SERVICE);
    ImageView view = new ImageView(displayContext);
    view.setImageResource(R.drawable.mouse_cursor);

    try {
      windowManager.addView(view, cursorParams);
      cursorView = view;
      cursorWindowManager = windowManager;
    } catch (Throwable e) {
      Toast.makeText(this, getString(R.string.show_cursor_failed), Toast.LENGTH_SHORT).show();
      Log.e(TAG, "failed to show cursor: " + e.getMessage());
    }
  }

  private void _setCursorVisible(boolean visible) {
    if (isPreviewMode) {
      if (previewCursorDot != null) {
        previewCursorDot.setVisibility(visible ? View.VISIBLE : View.GONE);
      }
      return;
    }
    if (nativeHidMouseActive) {
      _setOverlayCursorVisible(false);
      return;
    }
    _setOverlayCursorVisible(visible);
  }

  private void _setOverlayCursorVisible(boolean visible) {
    if (useAccessibilityCursor) {
      TouchpadAccessibilityService service = TouchpadAccessibilityService.getInstance();
      if (service != null) service.setCursorVisible(visible);
      return;
    }
    if (cursorView != null) {
      cursorView.setVisibility(visible ? View.VISIBLE : View.GONE);
    }
  }

  private void _updateHelp() {
    if (gestureHint == null) return;
    if (isOledDimEnabled
        || isPureFullscreenTrackpad
        || (currentMode == MODE_DIRECT && directMirrorActive)) {
      gestureHint.setVisibility(View.GONE);
      return;
    }
    gestureHint.setVisibility(View.VISIBLE);
    gestureHint.setAlpha(hintFaded ? 0f : 0.58f);
    if (currentMode == MODE_AIR_MOUSE) {
      gestureHint.setText(R.string.hint_minimal_airmouse);
    } else if (currentMode == MODE_DIRECT) {
      gestureHint.setText(
          isPreviewMode
              ? R.string.hint_minimal_direct_preview
              : R.string.hint_minimal_direct_blind);
    } else {
      gestureHint.setText(R.string.hint_minimal_trackpad);
    }
  }

  private void _flashPreviewDot() {
    if (previewCursorDot == null) return;
    previewCursorDot
        .animate()
        .scaleX(1.6f)
        .scaleY(1.6f)
        .setDuration(80)
        .withEndAction(
            () -> previewCursorDot.animate().scaleX(1f).scaleY(1f).setDuration(120).start())
        .start();
  }

  private void _hapticTick() {
    if (touchpadRoot != null) {
      touchpadRoot.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    }
  }

  private void _hapticLongPress() {
    if (touchpadRoot != null) {
      touchpadRoot.performHapticFeedback(
          HapticFeedbackConstants.LONG_PRESS,
          HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
    }
  }

  private void _applyStatusBarVisibility() {
    // Always keep the dedicated touchpad in immersive sticky mode so top/bottom edge swipes
    // cannot accidentally pull down Notification Shade or swipe out to Home / Recents.
    SystemGestureGuard.applyImmersiveSticky(getWindow());
  }

  private void _refreshGestureExclusion() {
    SystemGestureGuard.applyExclusionRects(touchpadRoot);
    SystemGestureGuard.applyExclusionRects(touchpadArea);
    SystemGestureGuard.applyExclusionRects(touchpadOverlay);
    SystemGestureGuard.applyExclusionRects(md3KeyboardPanel);
  }

  // ---- MD3 External Hardware Keyboard (3-finger swipe up / down) ----

  @SuppressLint("ClickableViewAccessibility")
  private void _setupMd3HardwareKeyboard() {
    externalKeyboardController =
        new ExternalKeyboardController(inputManager, displayId, isPreviewMode, keyboardExecutor);

    if (md3KeyboardView != null) {
      md3KeyboardView.setController(externalKeyboardController);
      md3KeyboardView.setListener(() -> _hideMd3Keyboard(true));
    }

    externalKeyboardController.setStateListener(
        new ExternalKeyboardController.StateListener() {
          @Override
          public void onBackendChanged(ExternalKeyboardController.BackendMode mode) {
            State.log("MD3 external keyboard backend: " + mode);
          }

          @Override
          public void onModifierStateChanged(
              int activeModifiers, int stickyModifiers, boolean capsLock) {
            if (md3KeyboardView != null) {
              md3KeyboardView.updateModifierVisuals(activeModifiers, stickyModifiers, capsLock);
            }
          }
        });

    if (md3KeyboardCloseBtn != null) {
      md3KeyboardCloseBtn.setOnClickListener(
          v -> {
            _hapticTick();
            _hideMd3Keyboard(true);
          });
    }

    if (md3KeyboardHeader != null) {
      final float[] dragStartY = {0f};
      final boolean[] dismissed = {false};
      final float threshold = 32f * getResources().getDisplayMetrics().density;
      md3KeyboardHeader.setOnTouchListener(
          (v, event) -> {
            switch (event.getActionMasked()) {
              case MotionEvent.ACTION_DOWN:
              case MotionEvent.ACTION_POINTER_DOWN:
                dismissed[0] = false;
                dragStartY[0] = event.getRawY();
                return true;
              case MotionEvent.ACTION_MOVE:
                if (!dismissed[0] && (event.getRawY() - dragStartY[0]) >= threshold) {
                  dismissed[0] = true;
                  _hapticTick();
                  _hideMd3Keyboard(true);
                }
                return true;
              case MotionEvent.ACTION_UP:
              case MotionEvent.ACTION_CANCEL:
                return true;
              default:
                return false;
            }
          });
    }

    if (md3KeyboardPanel != null) {
      md3KeyboardPanel.addOnLayoutChangeListener(
          (v, l, t, r, b, ol, ot, orr, ob) -> SystemGestureGuard.applyExclusionRects(v));
      if (md3KeyboardVisible) {
        md3KeyboardPanel.post(() -> _showMd3Keyboard(false));
      }
    }
  }

  private void _showMd3Keyboard(boolean animate) {
    if (md3KeyboardPanel == null) return;
    md3KeyboardVisible = true;
    _endDragIfActive();
    _endPinchIfActive();
    if (gestureRecognizer != null) {
      gestureRecognizer.reset(null);
    }
    if (airMouseController != null) {
      airMouseController.stop();
    }
    _updateTouchpadOverlayVisibility();

    if (externalKeyboardController != null) {
      externalKeyboardController.ensureStarted();
      externalKeyboardController.focusExternalDisplay();
    }

    // Keep the phone window non-focusable while the MD3 hardware keyboard is active so tapping
    // keys on the phone never steals focus from the external monitor or its external-keyboard IME.
    if (!isPreviewMode) {
      getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
    }

    md3KeyboardPanel.animate().cancel();
    md3KeyboardPanel.setVisibility(View.VISIBLE);
    md3KeyboardPanel.bringToFront();
    if (animate) {
      float startOffset =
          md3KeyboardPanel.getHeight() > 0
              ? md3KeyboardPanel.getHeight()
              : getResources().getDisplayMetrics().heightPixels;
      md3KeyboardPanel.setTranslationY(startOffset);
      md3KeyboardPanel.setAlpha(0.85f);
      md3KeyboardPanel
          .animate()
          .translationY(0f)
          .alpha(1f)
          .setDuration(220L)
          .setInterpolator(new android.view.animation.DecelerateInterpolator(2.2f))
          .withEndAction(this::_refreshGestureExclusion)
          .start();
    } else {
      md3KeyboardPanel.setTranslationY(0f);
      md3KeyboardPanel.setAlpha(1f);
      _refreshGestureExclusion();
    }
  }

  private void _hideMd3Keyboard(boolean animate) {
    if (!md3KeyboardVisible && (md3KeyboardPanel == null || md3KeyboardPanel.getVisibility() != View.VISIBLE)) {
      return;
    }
    md3KeyboardVisible = false;
    if (md3KeyboardView != null) {
      md3KeyboardView.cancelAllActiveTouches();
    }
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);

    Runnable finishHide =
        () -> {
          if (md3KeyboardPanel != null) {
            md3KeyboardPanel.setVisibility(View.GONE);
            md3KeyboardPanel.setTranslationY(0f);
            md3KeyboardPanel.setAlpha(1f);
          }
          _updateTouchpadOverlayVisibility();
          _applyStatusBarVisibility();
          _refreshGestureExclusion();
          if (currentMode == MODE_AIR_MOUSE && !lockController.isLocked() && !modalOpen) {
            airMouseController.start();
          }
        };

    if (animate && md3KeyboardPanel != null) {
      float endOffset =
          md3KeyboardPanel.getHeight() > 0
              ? md3KeyboardPanel.getHeight()
              : getResources().getDisplayMetrics().heightPixels;
      md3KeyboardPanel.animate().cancel();
      md3KeyboardPanel
          .animate()
          .translationY(endOffset)
          .alpha(0.7f)
          .setDuration(180L)
          .setInterpolator(new android.view.animation.AccelerateInterpolator(1.8f))
          .withEndAction(finishHide)
          .start();
    } else {
      finishHide.run();
    }
  }

  // ---- Static helpers preserved for Extend compatibility ----

  public static void launchLastPackage(Context context, int displayId) {
    String lastPackageName = Pref.getLastPackageName();
    if (lastPackageName == null) return;
    WorkstationServiceBridge.launchPackage(context, lastPackageName, displayId);
  }

  public static void performBackGesture(IInputManager inputManager, int displayId) {
    new Thread(() -> _performBackGestureSync(inputManager, displayId)).start();
  }

  private static void _performBackGestureSync(IInputManager inputManager, int displayId) {
    TouchpadAccessibilityService accessibilityService = TouchpadAccessibilityService.getInstance();
    if (inputManager != null && _trySetTaskFocus(displayId)) {
      _injectKeyEvent(inputManager, displayId, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0, 0, INJECT_INPUT_EVENT_MODE_ASYNC);
      _injectKeyEvent(inputManager, displayId, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0, 0, INJECT_INPUT_EVENT_MODE_ASYNC);
      return;
    }
    if (accessibilityService != null) {
      accessibilityService.performBackGesture(displayId);
    } else if (inputManager != null) {
      _injectKeyEvent(inputManager, displayId, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0, 0, INJECT_INPUT_EVENT_MODE_ASYNC);
      _injectKeyEvent(inputManager, displayId, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0, 0, INJECT_INPUT_EVENT_MODE_ASYNC);
    }
  }

  private static void _injectKeyEvent(
      IInputManager inputManager,
      int displayId,
      int action,
      int keyCode,
      int repeat,
      int metaState,
      int injectMode) {
    setFocus(inputManager, displayId);
    long now = SystemClock.uptimeMillis();
    KeyEvent event =
        new KeyEvent(
            now,
            now,
            action,
            keyCode,
            repeat,
            metaState,
            KeyCharacterMap.VIRTUAL_KEYBOARD,
            0,
            0,
            InputDevice.SOURCE_KEYBOARD);
    KeyEventHidden eventHidden = Refine.unsafeCast(event);
    eventHidden.setDisplayId(displayId);
    inputManager.injectInputEvent(event, injectMode);
  }

  private static boolean _trySetTaskFocus(int displayId) {
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        WorkstationServiceBridge.getActivityTaskManager().focusTopTask(displayId);
        return true;
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        List<ActivityTaskManager.RootTaskInfo> taskInfos =
            WorkstationServiceBridge.getActivityTaskManager().getAllRootTaskInfosOnDisplay(displayId);
        for (ActivityTaskManager.RootTaskInfo taskInfo : taskInfos) {
          WorkstationServiceBridge.getActivityTaskManager().setFocusedRootTask(taskInfo.taskId);
          return true;
        }
        return false;
      }
      List<Object> stackInfos =
          WorkstationServiceBridge.getActivityTaskManager().getAllStackInfosOnDisplay(displayId);
      if (!stackInfos.isEmpty()) {
        Object stackInfo = stackInfos.get(0);
        Field stackIdField = stackInfo.getClass().getDeclaredField("stackId");
        stackIdField.setAccessible(true);
        int stackId = stackIdField.getInt(stackInfo);
        WorkstationServiceBridge.getActivityTaskManager().setFocusedStack(stackId);
        return true;
      }
    } catch (Throwable e) {
      Log.e(TAG, "failed to set task focus", e);
    }
    return false;
  }

  public static boolean setFocus(IInputManager inputManager, int displayId) {
    if (inputManager != null && _trySetTaskFocus(displayId)) {
      return true;
    }
    try {
      TouchpadAccessibilityService accessibilityService =
          TouchpadAccessibilityService.getInstance();
      if (accessibilityService != null) {
        return accessibilityService.setFocus(displayId);
      }
    } catch (Throwable e) {
      Log.e(TAG, "failed to set focus", e);
    }
    return false;
  }

  // ---- Lifecycle ----

  private static final int[] ORIENTATIONS = {
    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
    ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
    ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT,
    ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
  };

  private void _applyRotation() {
    setRequestedOrientation(ORIENTATIONS[rotation]);
  }

  @Override
  public void onWindowFocusChanged(boolean hasFocus) {
    super.onWindowFocusChanged(hasFocus);
    if (hasFocus && !modalOpen) {
      _applyStatusBarVisibility();
      _refreshGestureExclusion();
    }
  }

  @Override
  protected void onPause() {
    super.onPause();
    mainHandler.removeCallbacks(rehideSystemBarsRunnable);
    SystemGestureGuard.restoreSystemBackEdges(this);
    SystemGestureGuard.setSystemNavBarLocked(false);
    if (md3KeyboardView != null) {
      md3KeyboardView.cancelAllActiveTouches();
    }
    if (!isTrueScreenOffRemote) {
      _stopDirectMirrorAsync();
      airMouseController.stop();
      if (touchpadOverlay != null) touchpadOverlay.setVisibility(View.GONE);
      _setCursorVisible(false);
    }
  }

  @Override
  protected void onResume() {
    super.onResume();
    _applyStatusBarVisibility();
    _refreshGestureExclusion();
    SystemGestureGuard.suppressSystemBackEdges(this);
    SystemGestureGuard.setSystemNavBarLocked(true);
    _refreshEngineConfig();
    _refreshAirMouseConfig();
    _updateTouchpadOverlayVisibility();
    if (currentMode != MODE_DIRECT) {
      _setCursorVisible(true);
    } else {
      _updateDirectMirrorVisibility();
    }
    if (currentMode == MODE_AIR_MOUSE && !lockController.isLocked() && !modalOpen && !md3KeyboardVisible) {
      airMouseController.start();
    }
    if (md3KeyboardVisible && externalKeyboardController != null) {
      externalKeyboardController.focusExternalDisplay();
    }
  }

  @Override
  protected void onSaveInstanceState(Bundle outState) {
    super.onSaveInstanceState(outState);
    outState.putInt("rotation", rotation);
    outState.putBoolean("oled_dim_enabled", isOledDimEnabled);
    outState.putInt("pad_mode", currentMode);
    outState.putBoolean("user_manual_rotation", userManualRotation);
    outState.putBoolean("pure_fullscreen_trackpad", isPureFullscreenTrackpad);
    outState.putBoolean("md3_keyboard_visible", md3KeyboardVisible);
  }

  @Override
  protected void onDestroy() {
    super.onDestroy();
    SystemGestureGuard.restoreSystemBackEdges(this);
    SystemGestureGuard.setSystemNavBarLocked(false);
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
    mainHandler.removeCallbacksAndMessages(null);
    if (externalKeyboardController != null) {
      externalKeyboardController.destroy();
    }
    keyboardExecutor.shutdownNow();
    if (externalMouseController != null) {
      externalMouseController.destroy();
    }
    mouseHidExecutor.shutdown();
    directMirror.stop();
    mirrorExecutor.shutdownNow();
    _exitTrueScreenOffRemote();
    if (displayManager != null && !isPreviewMode) {
      try {
        displayManager.unregisterDisplayListener(displayListener);
      } catch (Throwable ignored) {
      }
    }
    if (airMouseController != null) airMouseController.stop();
    if (remoteReceiverRegistered) {
      try {
        unregisterReceiver(remoteVolumeReceiver);
      } catch (Throwable ignored) {
      }
      remoteReceiverRegistered = false;
    }
    _endDragIfActive();
    _endPinchIfActive();
    _recycleDirectEvents();
    ipcExecutor.shutdown();

    if (!isPreviewMode) {
      WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
      TouchpadAccessibilityService service = TouchpadAccessibilityService.getInstance();
      if (useAccessibilityTouchOverlay) {
        if (service != null) service.removeTouchOverlay();
      } else if (touchpadOverlay != null && touchpadOverlay.getWindowToken() != null) {
        try {
          wm.removeView(touchpadOverlay);
        } catch (Throwable ignored) {
        }
      }
      if (useAccessibilityCursor) {
        if (service != null) service.hideCursor();
      } else if (cursorView != null && cursorView.getWindowToken() != null) {
        try {
          (cursorWindowManager != null ? cursorWindowManager : wm).removeView(cursorView);
        } catch (Throwable ignored) {
        }
      }
    }
  }
}
