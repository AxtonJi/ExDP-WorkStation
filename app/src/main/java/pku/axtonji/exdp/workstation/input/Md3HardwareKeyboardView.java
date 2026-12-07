package pku.axtonji.exdp.workstation.input;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.SparseArray;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import com.google.android.material.color.MaterialColors;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import pku.axtonji.exdp.workstation.R;

/**
 * Refined Material Design 3 (MD3) standard 65% QWERTY external hardware keyboard surface.
 *
 * <p>Uses Google Sans typography, Material Rounded vector icons for all functional/arrow/modifier
 * keys, delicate floating keycap elevation lips, true multi-touch chording, smart sticky modifiers,
 * and built-in 3-finger swipe-down detection to return cleanly to the touchpad.
 */
public final class Md3HardwareKeyboardView extends View {

  public interface Listener {
    void onThreeFingerSwipeDown();
  }

  private enum KeyStyle {
    STANDARD,
    TONAL,
    PRIMARY,
    SPACE
  }

  private static final String[] GOOGLE_SANS_MEDIUM_CANDIDATES = {
    "/product/fonts/GoogleSans-Medium.ttf",
    "/system/fonts/GoogleSans-Medium.ttf",
    "/system_ext/fonts/GoogleSans-Medium.ttf",
    "/product/fonts/GoogleSansText-Medium.ttf",
    "/system/fonts/GoogleSansText-Medium.ttf",
    "/product/fonts/GoogleSansFlex-Regular.ttf",
    "/system/fonts/GoogleSansFlex-Regular.ttf",
    "/product/fonts/GoogleSans-Regular.ttf",
    "/system/fonts/GoogleSans-Regular.ttf",
    "/product/fonts/GoogleSansText-Regular.ttf",
    "/system/fonts/GoogleSansText-Regular.ttf"
  };

  private static final String[] GOOGLE_SANS_REGULAR_CANDIDATES = {
    "/product/fonts/GoogleSans-Regular.ttf",
    "/system/fonts/GoogleSans-Regular.ttf",
    "/system_ext/fonts/GoogleSans-Regular.ttf",
    "/product/fonts/GoogleSansText-Regular.ttf",
    "/system/fonts/GoogleSansText-Regular.ttf",
    "/product/fonts/GoogleSansFlex-Regular.ttf",
    "/system/fonts/GoogleSansFlex-Regular.ttf"
  };

  private static final class KeyDef {
    final String label;
    final String shiftLabel;
    @DrawableRes final int iconRes;
    @DrawableRes final int activeIconRes;
    final float iconScale;
    final float weight;
    final int hidUsage;
    final int androidKeyCode;
    final int modifierBit;
    final boolean allowSticky;
    final boolean isImeSwitch;
    final boolean isLetter;
    final KeyStyle style;

    final RectF bounds = new RectF();
    final RectF drawRect = new RectF();
    final RectF shadowRect = new RectF();
    int pressedCount = 0;
    boolean usedInChord = false;

    KeyDef(
        String label,
        String shiftLabel,
        @DrawableRes int iconRes,
        @DrawableRes int activeIconRes,
        float iconScale,
        float weight,
        int hidUsage,
        int androidKeyCode,
        int modifierBit,
        boolean allowSticky,
        boolean isImeSwitch,
        boolean isLetter,
        KeyStyle style) {
      this.label = label;
      this.shiftLabel = shiftLabel;
      this.iconRes = iconRes;
      this.activeIconRes = activeIconRes;
      this.iconScale = iconScale;
      this.weight = weight;
      this.hidUsage = hidUsage;
      this.androidKeyCode = androidKeyCode;
      this.modifierBit = modifierBit;
      this.allowSticky = allowSticky;
      this.isImeSwitch = isImeSwitch;
      this.isLetter = isLetter;
      this.style = style;
    }

    static KeyDef letter(String ch, int hidUsage, int androidKeyCode, float weight) {
      return new KeyDef(
          ch.toLowerCase(),
          ch.toUpperCase(),
          0,
          0,
          1f,
          weight,
          hidUsage,
          androidKeyCode,
          0,
          false,
          false,
          true,
          KeyStyle.STANDARD);
    }

    static KeyDef dual(String primary, String shifted, int hidUsage, int androidKeyCode, float weight) {
      return new KeyDef(
          primary,
          shifted,
          0,
          0,
          1f,
          weight,
          hidUsage,
          androidKeyCode,
          0,
          false,
          false,
          false,
          KeyStyle.STANDARD);
    }

    static KeyDef tonalText(String label, int hidUsage, int androidKeyCode, float weight) {
      return new KeyDef(
          label,
          null,
          0,
          0,
          1f,
          weight,
          hidUsage,
          androidKeyCode,
          0,
          false,
          false,
          false,
          KeyStyle.TONAL);
    }

    static KeyDef tonalIcon(
        @DrawableRes int iconRes, float iconScale, int hidUsage, int androidKeyCode, float weight) {
      return new KeyDef(
          "",
          null,
          iconRes,
          0,
          iconScale,
          weight,
          hidUsage,
          androidKeyCode,
          0,
          false,
          false,
          false,
          KeyStyle.TONAL);
    }

    static KeyDef modText(
        String label, int modBit, int androidKeyCode, float weight, boolean allowSticky) {
      return new KeyDef(
          label,
          null,
          0,
          0,
          1f,
          weight,
          0,
          androidKeyCode,
          modBit,
          allowSticky,
          false,
          false,
          KeyStyle.TONAL);
    }

    static KeyDef modIcon(
        @DrawableRes int iconRes,
        @DrawableRes int activeIconRes,
        float iconScale,
        int modBit,
        int androidKeyCode,
        float weight,
        boolean allowSticky) {
      return new KeyDef(
          "",
          null,
          iconRes,
          activeIconRes,
          iconScale,
          weight,
          0,
          androidKeyCode,
          modBit,
          allowSticky,
          false,
          false,
          KeyStyle.TONAL);
    }

    static KeyDef primaryIcon(
        @DrawableRes int iconRes, float iconScale, int hidUsage, int androidKeyCode, float weight) {
      return new KeyDef(
          "",
          null,
          iconRes,
          0,
          iconScale,
          weight,
          hidUsage,
          androidKeyCode,
          0,
          false,
          false,
          false,
          KeyStyle.PRIMARY);
    }

    static KeyDef space(float weight) {
      return new KeyDef(
          "",
          null,
          0,
          0,
          1f,
          weight,
          0x2C,
          KeyEvent.KEYCODE_SPACE,
          0,
          false,
          false,
          false,
          KeyStyle.SPACE);
    }

    static KeyDef imeSwitch(float weight) {
      return new KeyDef(
          "",
          null,
          R.drawable.ic_key_language,
          0,
          0.92f,
          weight,
          0,
          KeyEvent.KEYCODE_LANGUAGE_SWITCH,
          0,
          false,
          true,
          false,
          KeyStyle.TONAL);
    }
  }

  private final List<List<KeyDef>> rows = new ArrayList<>(5);
  private final SparseArray<KeyDef> pointerToKey = new SparseArray<>();
  private final Map<Integer, Drawable> iconCache = new HashMap<>();
  private final Handler mainHandler = new Handler(Looper.getMainLooper());

  private ExternalKeyboardController controller;
  private Listener listener;

  // Dynamic MD3 palette
  private int colorSurfaceContainer;
  private int colorKeyStandard;
  private int colorKeyTonal;
  private int colorKeyPrimary;
  private int colorKeyPressed;
  private int colorKeyOutline;
  private int colorOnSurface;
  private int colorOnSurfaceMuted;
  private int colorOnTonal;
  private int colorOnPrimary;

  private Typeface googleSansMedium;
  private Typeface googleSansRegular;

  private final Paint keyShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint keyFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint keyStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint primaryTextPaint =
      new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG | Paint.LINEAR_TEXT_FLAG);
  private final Paint secondaryTextPaint =
      new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG | Paint.LINEAR_TEXT_FLAG);
  private final Paint accentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF spaceBarPillRect = new RectF();

  private int activeModifiers = 0;
  private int stickyModifiers = 0;
  private boolean capsLockOn = false;
  private boolean imeLongPressFired = false;
  private final Runnable imeLongPressRunnable =
      () -> {
        imeLongPressFired = true;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        if (controller != null) {
          controller.triggerImeSwitch(true); // Meta+Space
        }
      };

  // 3-finger swipe-down back to touchpad
  private boolean trioTracking = false;
  private boolean trioTriggered = false;
  private float trioStartX = 0f;
  private float trioStartY = 0f;
  private float density = 1f;

  public Md3HardwareKeyboardView(Context context) {
    super(context);
    init(context);
  }

  public Md3HardwareKeyboardView(Context context, @Nullable AttributeSet attrs) {
    super(context, attrs);
    init(context);
  }

  public Md3HardwareKeyboardView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
    super(context, attrs, defStyleAttr);
    init(context);
  }

  private void init(Context context) {
    setFocusable(false);
    setFocusableInTouchMode(false);
    density = context.getResources().getDisplayMetrics().density;

    googleSansMedium = loadGoogleSans(GOOGLE_SANS_MEDIUM_CANDIDATES, "google-sans-medium", "sans-serif-medium");
    googleSansRegular = loadGoogleSans(GOOGLE_SANS_REGULAR_CANDIDATES, "google-sans", "sans-serif");

    resolveThemeColors();
    buildLayoutModel();

    keyShadowPaint.setStyle(Paint.Style.FILL);
    keyShadowPaint.setColor(0x28000000);

    keyFillPaint.setStyle(Paint.Style.FILL);

    keyStrokePaint.setStyle(Paint.Style.STROKE);
    keyStrokePaint.setStrokeWidth(Math.max(1f, density * 0.65f));

    primaryTextPaint.setTextAlign(Paint.Align.CENTER);
    primaryTextPaint.setTypeface(googleSansMedium);

    secondaryTextPaint.setTextAlign(Paint.Align.RIGHT);
    secondaryTextPaint.setTypeface(googleSansRegular);

    accentPaint.setStyle(Paint.Style.FILL);
  }

  private static Typeface loadGoogleSans(
      String[] fileCandidates, String namedFamily, String fallbackFamily) {
    boolean wantMedium = namedFamily.contains("medium");
    for (String path : fileCandidates) {
      try {
        File f = new File(path);
        if (f.exists() && f.isFile() && f.canRead()) {
          if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            Typeface built =
                new Typeface.Builder(f)
                    .setFontVariationSettings(wantMedium ? "'wght' 500" : "'wght' 400")
                    .build();
            if (built != null) {
              return built;
            }
          }
          return Typeface.createFromFile(f);
        }
      } catch (Throwable ignored) {
      }
    }
    try {
      Typeface named = Typeface.create(namedFamily, Typeface.NORMAL);
      if (named != null && !named.equals(Typeface.DEFAULT)) {
        return named;
      }
    } catch (Throwable ignored) {
    }
    try {
      Typeface gs = Typeface.create("google-sans", Typeface.NORMAL);
      if (gs != null && !gs.equals(Typeface.DEFAULT)) {
        return gs;
      }
    } catch (Throwable ignored) {
    }
    return Typeface.create(fallbackFamily, Typeface.NORMAL);
  }

  @Nullable
  private Drawable getKeyIcon(@DrawableRes int resId) {
    if (resId == 0) return null;
    Drawable cached = iconCache.get(resId);
    if (cached != null) return cached;
    Drawable raw = ContextCompat.getDrawable(getContext(), resId);
    if (raw == null) return null;
    Drawable mutated = raw.mutate();
    iconCache.put(resId, mutated);
    return mutated;
  }

  public void resolveThemeColors() {
    colorSurfaceContainer =
        MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorSurfaceContainer, 0xFF1B1D22);
    colorKeyStandard =
        MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorSurfaceContainerHighest, 0xFF2B2F37);
    colorKeyTonal =
        MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorSecondaryContainer, 0xFF374356);
    colorKeyPrimary =
        MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, 0xFFA8C7FA);
    colorKeyPressed =
        MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorPrimaryContainer, 0xFF004A77);
    colorKeyOutline =
        MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorOutlineVariant, 0xFF44474E);
    colorOnSurface =
        MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorOnSurface, 0xFFE6E8EE);
    colorOnSurfaceMuted =
        MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFFA3A9B5);
    colorOnTonal =
        MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorOnSecondaryContainer, 0xFFD9E3F6);
    colorOnPrimary =
        MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorOnPrimary, 0xFF062E6F);
    invalidate();
  }

  public void setController(@Nullable ExternalKeyboardController controller) {
    this.controller = controller;
  }

  public void setListener(@Nullable Listener listener) {
    this.listener = listener;
  }

  public void updateModifierVisuals(int activeModifiers, int stickyModifiers, boolean capsLockOn) {
    this.activeModifiers = activeModifiers;
    this.stickyModifiers = stickyModifiers;
    this.capsLockOn = capsLockOn;
    invalidate();
  }

  public void cancelAllActiveTouches() {
    mainHandler.removeCallbacks(imeLongPressRunnable);
    for (int i = 0; i < pointerToKey.size(); i++) {
      KeyDef k = pointerToKey.valueAt(i);
      if (k != null) {
        k.pressedCount = 0;
        k.usedInChord = false;
      }
    }
    pointerToKey.clear();
    trioTracking = false;
    trioTriggered = false;
    if (controller != null) {
      controller.releaseAllKeys();
    }
    invalidate();
  }

  private void buildLayoutModel() {
    rows.clear();

    // Row 1: Esc, `, 1 2 3 4 5 6 7 8 9 0, -, =, Backspace (Total weight = 15.0)
    List<KeyDef> r1 = new ArrayList<>();
    r1.add(KeyDef.tonalText("esc", 0x29, KeyEvent.KEYCODE_ESCAPE, 1.00f));
    r1.add(KeyDef.dual("`", "~", 0x35, KeyEvent.KEYCODE_GRAVE, 0.90f));
    r1.add(KeyDef.dual("1", "!", 0x1E, KeyEvent.KEYCODE_1, 0.95f));
    r1.add(KeyDef.dual("2", "@", 0x1F, KeyEvent.KEYCODE_2, 0.95f));
    r1.add(KeyDef.dual("3", "#", 0x20, KeyEvent.KEYCODE_3, 0.95f));
    r1.add(KeyDef.dual("4", "$", 0x21, KeyEvent.KEYCODE_4, 0.95f));
    r1.add(KeyDef.dual("5", "%", 0x22, KeyEvent.KEYCODE_5, 0.95f));
    r1.add(KeyDef.dual("6", "^", 0x23, KeyEvent.KEYCODE_6, 0.95f));
    r1.add(KeyDef.dual("7", "&", 0x24, KeyEvent.KEYCODE_7, 0.95f));
    r1.add(KeyDef.dual("8", "*", 0x25, KeyEvent.KEYCODE_8, 0.95f));
    r1.add(KeyDef.dual("9", "(", 0x26, KeyEvent.KEYCODE_9, 0.95f));
    r1.add(KeyDef.dual("0", ")", 0x27, KeyEvent.KEYCODE_0, 0.95f));
    r1.add(KeyDef.dual("-", "_", 0x2D, KeyEvent.KEYCODE_MINUS, 0.95f));
    r1.add(KeyDef.dual("=", "+", 0x2E, KeyEvent.KEYCODE_EQUALS, 0.95f));
    r1.add(KeyDef.tonalIcon(R.drawable.ic_key_backspace, 0.86f, 0x2A, KeyEvent.KEYCODE_DEL, 1.70f));
    rows.add(r1);

    // Row 2: Tab, Q W E R T Y U I O P, [, ], \ (Total weight = 15.0)
    List<KeyDef> r2 = new ArrayList<>();
    r2.add(KeyDef.tonalIcon(R.drawable.ic_key_tab, 0.82f, 0x2B, KeyEvent.KEYCODE_TAB, 1.45f));
    r2.add(KeyDef.letter("Q", 0x14, KeyEvent.KEYCODE_Q, 1.00f));
    r2.add(KeyDef.letter("W", 0x1A, KeyEvent.KEYCODE_W, 1.00f));
    r2.add(KeyDef.letter("E", 0x08, KeyEvent.KEYCODE_E, 1.00f));
    r2.add(KeyDef.letter("R", 0x15, KeyEvent.KEYCODE_R, 1.00f));
    r2.add(KeyDef.letter("T", 0x17, KeyEvent.KEYCODE_T, 1.00f));
    r2.add(KeyDef.letter("Y", 0x1C, KeyEvent.KEYCODE_Y, 1.00f));
    r2.add(KeyDef.letter("U", 0x18, KeyEvent.KEYCODE_U, 1.00f));
    r2.add(KeyDef.letter("I", 0x0C, KeyEvent.KEYCODE_I, 1.00f));
    r2.add(KeyDef.letter("O", 0x12, KeyEvent.KEYCODE_O, 1.00f));
    r2.add(KeyDef.letter("P", 0x13, KeyEvent.KEYCODE_P, 1.00f));
    r2.add(KeyDef.dual("[", "{", 0x2F, KeyEvent.KEYCODE_LEFT_BRACKET, 1.00f));
    r2.add(KeyDef.dual("]", "}", 0x30, KeyEvent.KEYCODE_RIGHT_BRACKET, 1.00f));
    r2.add(KeyDef.dual("\\", "|", 0x31, KeyEvent.KEYCODE_BACKSLASH, 1.55f));
    rows.add(r2);

    // Row 3: Caps, A S D F G H J K L, ;, ', Enter (Total weight = 15.0)
    List<KeyDef> r3 = new ArrayList<>();
    r3.add(
        KeyDef.tonalIcon(
            R.drawable.ic_key_capslock, 0.84f, 0x39, KeyEvent.KEYCODE_CAPS_LOCK, 1.75f));
    r3.add(KeyDef.letter("A", 0x04, KeyEvent.KEYCODE_A, 1.00f));
    r3.add(KeyDef.letter("S", 0x16, KeyEvent.KEYCODE_S, 1.00f));
    r3.add(KeyDef.letter("D", 0x07, KeyEvent.KEYCODE_D, 1.00f));
    r3.add(KeyDef.letter("F", 0x09, KeyEvent.KEYCODE_F, 1.00f));
    r3.add(KeyDef.letter("G", 0x0A, KeyEvent.KEYCODE_G, 1.00f));
    r3.add(KeyDef.letter("H", 0x0B, KeyEvent.KEYCODE_H, 1.00f));
    r3.add(KeyDef.letter("J", 0x0D, KeyEvent.KEYCODE_J, 1.00f));
    r3.add(KeyDef.letter("K", 0x0E, KeyEvent.KEYCODE_K, 1.00f));
    r3.add(KeyDef.letter("L", 0x0F, KeyEvent.KEYCODE_L, 1.00f));
    r3.add(KeyDef.dual(";", ":", 0x33, KeyEvent.KEYCODE_SEMICOLON, 1.00f));
    r3.add(KeyDef.dual("'", "\"", 0x34, KeyEvent.KEYCODE_APOSTROPHE, 1.00f));
    r3.add(KeyDef.primaryIcon(R.drawable.ic_key_return, 0.80f, 0x28, KeyEvent.KEYCODE_ENTER, 2.25f));
    rows.add(r3);

    // Row 4: Shift, Z.. /, RShift, Up, Del (Total weight = 15.0; Up aligns directly over Down)
    List<KeyDef> r4 = new ArrayList<>();
    r4.add(
        KeyDef.modIcon(
            R.drawable.ic_key_shift,
            R.drawable.ic_key_shift_filled,
            0.84f,
            ExternalKeyboardController.MOD_LSHIFT,
            KeyEvent.KEYCODE_SHIFT_LEFT,
            2.05f,
            false));
    r4.add(KeyDef.letter("Z", 0x1D, KeyEvent.KEYCODE_Z, 0.96f));
    r4.add(KeyDef.letter("X", 0x1B, KeyEvent.KEYCODE_X, 0.96f));
    r4.add(KeyDef.letter("C", 0x06, KeyEvent.KEYCODE_C, 0.96f));
    r4.add(KeyDef.letter("V", 0x19, KeyEvent.KEYCODE_V, 0.96f));
    r4.add(KeyDef.letter("B", 0x05, KeyEvent.KEYCODE_B, 0.96f));
    r4.add(KeyDef.letter("N", 0x11, KeyEvent.KEYCODE_N, 0.96f));
    r4.add(KeyDef.letter("M", 0x10, KeyEvent.KEYCODE_M, 0.96f));
    r4.add(KeyDef.dual(",", "<", 0x36, KeyEvent.KEYCODE_COMMA, 0.96f));
    r4.add(KeyDef.dual(".", ">", 0x37, KeyEvent.KEYCODE_PERIOD, 0.96f));
    r4.add(KeyDef.dual("/", "?", 0x38, KeyEvent.KEYCODE_SLASH, 0.96f));
    r4.add(
        KeyDef.modIcon(
            R.drawable.ic_key_shift,
            R.drawable.ic_key_shift_filled,
            0.80f,
            ExternalKeyboardController.MOD_RSHIFT,
            KeyEvent.KEYCODE_SHIFT_RIGHT,
            1.05f,
            false));
    r4.add(
        KeyDef.tonalIcon(
            R.drawable.ic_key_arrow_up, 0.92f, 0x52, KeyEvent.KEYCODE_DPAD_UP, 1.15f));
    r4.add(KeyDef.tonalText("del", 0x4C, KeyEvent.KEYCODE_FORWARD_DEL, 1.15f));
    rows.add(r4);

    // Row 5: Ctrl, Meta, Alt, Language, Space, RAlt, Left, Down, Right (Total weight = 15.0)
    List<KeyDef> r5 = new ArrayList<>();
    r5.add(
        KeyDef.modText(
            "ctrl",
            ExternalKeyboardController.MOD_LCTRL,
            KeyEvent.KEYCODE_CTRL_LEFT,
            1.25f,
            true));
    r5.add(
        KeyDef.modIcon(
            R.drawable.ic_key_meta,
            0,
            0.74f,
            ExternalKeyboardController.MOD_LMETA,
            KeyEvent.KEYCODE_META_LEFT,
            1.05f,
            true));
    r5.add(
        KeyDef.modText(
            "alt",
            ExternalKeyboardController.MOD_LALT,
            KeyEvent.KEYCODE_ALT_LEFT,
            1.10f,
            true));
    r5.add(KeyDef.imeSwitch(1.05f));
    r5.add(KeyDef.space(6.05f));
    r5.add(
        KeyDef.modText(
            "alt",
            ExternalKeyboardController.MOD_RALT,
            KeyEvent.KEYCODE_ALT_RIGHT,
            1.05f,
            true));
    r5.add(
        KeyDef.tonalIcon(
            R.drawable.ic_key_arrow_left, 0.92f, 0x50, KeyEvent.KEYCODE_DPAD_LEFT, 1.15f));
    r5.add(
        KeyDef.tonalIcon(
            R.drawable.ic_key_arrow_down, 0.92f, 0x51, KeyEvent.KEYCODE_DPAD_DOWN, 1.15f));
    r5.add(
        KeyDef.tonalIcon(
            R.drawable.ic_key_arrow_right, 0.92f, 0x4F, KeyEvent.KEYCODE_DPAD_RIGHT, 1.15f));
    rows.add(r5);
  }

  @Override
  protected void onSizeChanged(int w, int h, int oldw, int oldh) {
    super.onSizeChanged(w, h, oldw, oldh);
    layoutKeys(w, h);
  }

  private void layoutKeys(int width, int height) {
    if (width <= 0 || height <= 0) return;
    float padH = Math.max(5f * density, Math.min(11f * density, width * 0.013f));
    float padTop = Math.max(2f * density, Math.min(5f * density, height * 0.012f));
    float padBottom = Math.max(6f * density, Math.min(10f * density, height * 0.025f));
    float gapH = Math.max(3f * density, Math.min(5.5f * density, width * 0.006f));
    float gapV = Math.max(4f * density, Math.min(7f * density, height * 0.02f));

    int rowCount = rows.size();
    float availW = Math.max(1f, width - padH * 2f);
    float availH = Math.max(1f, height - padTop - padBottom);
    float rowH = (availH - gapV * (rowCount - 1)) / rowCount;

    float y = padTop;
    for (int r = 0; r < rowCount; r++) {
      List<KeyDef> row = rows.get(r);
      float totalWeight = 0f;
      for (KeyDef k : row) totalWeight += k.weight;
      float totalGaps = gapH * (row.size() - 1);
      float unitW = (availW - totalGaps) / Math.max(1f, totalWeight);

      float x = padH;
      for (KeyDef k : row) {
        float kw = unitW * k.weight;
        k.bounds.set(x, y, x + kw, y + rowH);
        x += kw + gapH;
      }
      y += rowH + gapV;
    }
  }

  @Override
  protected void onDraw(@NonNull Canvas canvas) {
    super.onDraw(canvas);
    canvas.drawColor(colorSurfaceContainer);

    boolean shiftActive =
        (activeModifiers
                & (ExternalKeyboardController.MOD_LSHIFT | ExternalKeyboardController.MOD_RSHIFT))
            != 0;
    float rowH =
        rows.isEmpty() || rows.get(0).isEmpty() ? 48f * density : rows.get(0).get(0).bounds.height();
    float keyRadius = Math.max(7f * density, Math.min(12f * density, rowH * 0.24f));
    float pillRadius = Math.max(10f * density, Math.min(16f * density, rowH * 0.34f));
    float unitW =
        rows.size() > 1 && rows.get(1).size() > 1 ? rows.get(1).get(1).bounds.width() : 42f * density;
    float baseTextSize =
        Math.max(11.5f * density, Math.min(16.5f * density, Math.min(rowH * 0.33f, unitW * 0.40f)));
    float funcTextSize = baseTextSize * 0.76f;
    float subTextSize = baseTextSize * 0.58f;
    float baseIconSize = Math.max(14f * density, Math.min(22f * density, rowH * 0.40f));

    for (List<KeyDef> row : rows) {
      for (KeyDef k : row) {
        boolean isPressed = k.pressedCount > 0;
        boolean isModLit =
            (k.modifierBit != 0
                    && ((activeModifiers & k.modifierBit) != 0
                        || (stickyModifiers & k.modifierBit) != 0))
                || (k.hidUsage == 0x39 && capsLockOn);

        float radius = (k.style == KeyStyle.PRIMARY || k.style == KeyStyle.SPACE) ? pillRadius : keyRadius;

        k.drawRect.set(k.bounds);
        if (isPressed) {
          float inset = Math.max(1.0f * density, rowH * 0.025f);
          k.drawRect.inset(inset, inset);
        } else {
          // Delicate floating keycap micro-lip for physical tactile depth
          k.shadowRect.set(k.drawRect);
          k.shadowRect.offset(0f, Math.max(1f, density * 1.0f));
          canvas.drawRoundRect(k.shadowRect, radius, radius, keyShadowPaint);
        }

        int fillColor;
        int labelColor;
        if (isModLit) {
          fillColor = colorKeyPrimary;
          labelColor = colorOnPrimary;
        } else if (isPressed) {
          fillColor = (k.style == KeyStyle.PRIMARY) ? colorKeyPrimary : colorKeyPressed;
          labelColor = (k.style == KeyStyle.PRIMARY) ? colorOnPrimary : colorOnSurface;
        } else {
          switch (k.style) {
            case PRIMARY:
              fillColor = colorKeyPrimary;
              labelColor = colorOnPrimary;
              break;
            case TONAL:
              fillColor = colorKeyTonal;
              labelColor = colorOnTonal;
              break;
            case SPACE:
            case STANDARD:
            default:
              fillColor = colorKeyStandard;
              labelColor = colorOnSurface;
              break;
          }
        }

        keyFillPaint.setColor(fillColor);
        canvas.drawRoundRect(k.drawRect, radius, radius, keyFillPaint);

        if (!isModLit && k.style != KeyStyle.PRIMARY) {
          keyStrokePaint.setColor(colorKeyOutline);
          keyStrokePaint.setAlpha(isPressed ? 90 : 38);
          canvas.drawRoundRect(k.drawRect, radius, radius, keyStrokePaint);
        }

        float cx = k.drawRect.centerX();
        float cy = k.drawRect.centerY();

        if (k.style == KeyStyle.SPACE) {
          // Quiet Pixel-style horizontal capsule indicator on spacebar
          float barW = Math.min(k.drawRect.width() * 0.22f, 44f * density);
          float barH = Math.max(2f * density, rowH * 0.048f);
          spaceBarPillRect.set(cx - barW * 0.5f, cy - barH * 0.5f, cx + barW * 0.5f, cy + barH * 0.5f);
          accentPaint.setColor(colorOnSurfaceMuted);
          accentPaint.setAlpha(isPressed ? 130 : 62);
          canvas.drawRoundRect(spaceBarPillRect, barH * 0.5f, barH * 0.5f, accentPaint);
          accentPaint.setAlpha(255);
          continue;
        }

        if (k.iconRes != 0) {
          int resToUse = (isModLit && k.activeIconRes != 0) ? k.activeIconRes : k.iconRes;
          Drawable icon = getKeyIcon(resToUse);
          if (icon != null) {
            float sz = Math.min(baseIconSize * k.iconScale, Math.min(k.drawRect.width(), k.drawRect.height()) * 0.58f);
            int half = Math.round(sz * 0.5f);
            int ix = Math.round(cx);
            int iy = Math.round(cy);
            icon.setBounds(ix - half, iy - half, ix + half, iy + half);
            icon.setTint(labelColor);
            icon.draw(canvas);
          }
          drawActiveDotIfNeeded(canvas, k, rowH);
          continue;
        }

        if (k.isLetter) {
          String display = (shiftActive ^ capsLockOn) ? k.shiftLabel : k.label;
          primaryTextPaint.setTypeface(googleSansMedium);
          primaryTextPaint.setColor(labelColor);
          primaryTextPaint.setTextSize(baseTextSize);
          float baseline = cy - (primaryTextPaint.descent() + primaryTextPaint.ascent()) * 0.5f;
          canvas.drawText(display, cx, baseline, primaryTextPaint);
        } else if (k.shiftLabel != null) {
          String mainText = shiftActive ? k.shiftLabel : k.label;
          String subText = shiftActive ? k.label : k.shiftLabel;

          secondaryTextPaint.setColor(isModLit ? colorOnPrimary : colorOnSurfaceMuted);
          secondaryTextPaint.setAlpha(122);
          secondaryTextPaint.setTextSize(subTextSize);
          float subX = k.drawRect.right - Math.max(4.5f * density, k.drawRect.width() * 0.14f);
          float subY = k.drawRect.top - secondaryTextPaint.ascent() + Math.max(2.5f * density, rowH * 0.06f);
          canvas.drawText(subText, subX, subY, secondaryTextPaint);

          primaryTextPaint.setTypeface(googleSansMedium);
          primaryTextPaint.setColor(labelColor);
          primaryTextPaint.setTextSize(baseTextSize * 0.96f);
          float baseline =
              cy + rowH * 0.075f - (primaryTextPaint.descent() + primaryTextPaint.ascent()) * 0.5f;
          canvas.drawText(mainText, cx, baseline, primaryTextPaint);
        } else {
          primaryTextPaint.setTypeface(googleSansMedium);
          primaryTextPaint.setColor(labelColor);
          primaryTextPaint.setTextSize(funcTextSize);
          float baseline = cy - (primaryTextPaint.descent() + primaryTextPaint.ascent()) * 0.5f;
          canvas.drawText(k.label, cx, baseline, primaryTextPaint);
          drawActiveDotIfNeeded(canvas, k, rowH);
        }
      }
    }
  }

  private void drawActiveDotIfNeeded(Canvas canvas, KeyDef k, float rowH) {
    boolean showDot =
        (k.hidUsage == 0x39 && capsLockOn)
            || (k.modifierBit != 0 && (stickyModifiers & k.modifierBit) != 0);
    if (!showDot) return;
    accentPaint.setColor(colorOnPrimary);
    accentPaint.setAlpha(230);
    float r = Math.max(2.0f * density, rowH * 0.048f);
    canvas.drawCircle(
        k.drawRect.right - r * 2.6f, k.drawRect.top + r * 2.6f, r, accentPaint);
    accentPaint.setAlpha(255);
  }

  @Override
  public boolean onTouchEvent(MotionEvent event) {
    int action = event.getActionMasked();
    int pointerCount = event.getPointerCount();

    // 3-finger swipe down anywhere on keyboard returns cleanly to touchpad
    if (pointerCount >= 3) {
      if (!trioTracking) {
        trioTracking = true;
        trioTriggered = false;
        releaseAllPointerKeysSilently();
        trioStartX = centroidX(event);
        trioStartY = centroidY(event);
      } else if (!trioTriggered && action == MotionEvent.ACTION_MOVE) {
        float dx = centroidX(event) - trioStartX;
        float dy = centroidY(event) - trioStartY;
        float thresholdPx = 38f * density;
        if (dy >= thresholdPx && dy > Math.abs(dx) * 1.15f) {
          trioTriggered = true;
          performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
          if (listener != null) {
            listener.onThreeFingerSwipeDown();
          }
        }
      }
      return true;
    }

    if (trioTracking) {
      if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
        trioTracking = false;
        trioTriggered = false;
      }
      return true;
    }

    switch (action) {
      case MotionEvent.ACTION_DOWN:
      case MotionEvent.ACTION_POINTER_DOWN:
        {
          int idx = event.getActionIndex();
          int pid = event.getPointerId(idx);
          KeyDef key = findKeyAt(event.getX(idx), event.getY(idx));
          if (key != null) {
            pointerToKey.put(pid, key);
            pressKey(key);
          }
          return true;
        }
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_POINTER_UP:
        {
          int idx = event.getActionIndex();
          int pid = event.getPointerId(idx);
          KeyDef key = pointerToKey.get(pid);
          pointerToKey.remove(pid);
          if (key != null) {
            releaseKey(key, false);
          }
          return true;
        }
      case MotionEvent.ACTION_CANCEL:
        cancelAllActiveTouches();
        return true;
      case MotionEvent.ACTION_MOVE:
      default:
        return true;
    }
  }

  private void pressKey(KeyDef key) {
    key.pressedCount++;
    if (key.pressedCount > 1) return;

    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);

    if (key.isImeSwitch) {
      imeLongPressFired = false;
      mainHandler.removeCallbacks(imeLongPressRunnable);
      mainHandler.postDelayed(imeLongPressRunnable, 420L);
      invalidate();
      return;
    }

    if (key.modifierBit != 0) {
      key.usedInChord = false;
      if (controller != null) {
        controller.onModifierDown(key.modifierBit, key.androidKeyCode);
      }
    } else {
      for (int i = 0; i < pointerToKey.size(); i++) {
        KeyDef held = pointerToKey.valueAt(i);
        if (held != null && held.modifierBit != 0) {
          held.usedInChord = true;
        }
      }
      if (controller != null) {
        controller.onKeyDown(key.hidUsage, key.androidKeyCode);
      }
    }
    invalidate();
  }

  private void releaseKey(KeyDef key, boolean cancelled) {
    if (key.pressedCount <= 0) return;
    key.pressedCount--;
    if (key.pressedCount > 0) return;

    if (key.isImeSwitch) {
      mainHandler.removeCallbacks(imeLongPressRunnable);
      if (!cancelled && !imeLongPressFired && controller != null) {
        controller.triggerImeSwitch(false); // Ctrl+Space
      }
      imeLongPressFired = false;
      invalidate();
      return;
    }

    if (key.modifierBit != 0) {
      if (controller != null) {
        controller.onModifierUp(
            key.modifierBit, key.androidKeyCode, key.usedInChord || cancelled, key.allowSticky);
      }
      key.usedInChord = false;
    } else {
      if (controller != null) {
        controller.onKeyUp(key.hidUsage, key.androidKeyCode);
      }
    }
    invalidate();
  }

  private void releaseAllPointerKeysSilently() {
    mainHandler.removeCallbacks(imeLongPressRunnable);
    for (int i = 0; i < pointerToKey.size(); i++) {
      KeyDef k = pointerToKey.valueAt(i);
      if (k != null) {
        k.pressedCount = 0;
        k.usedInChord = false;
      }
    }
    pointerToKey.clear();
    if (controller != null) {
      controller.releaseAllKeys();
    }
    invalidate();
  }

  @Nullable
  private KeyDef findKeyAt(float x, float y) {
    for (List<KeyDef> row : rows) {
      for (KeyDef k : row) {
        if (k.bounds.contains(x, y)) {
          return k;
        }
      }
    }
    KeyDef nearest = null;
    float bestDistSq = (18f * density) * (18f * density);
    for (List<KeyDef> row : rows) {
      for (KeyDef k : row) {
        float clampedX = Math.max(k.bounds.left, Math.min(x, k.bounds.right));
        float clampedY = Math.max(k.bounds.top, Math.min(y, k.bounds.bottom));
        float dx = x - clampedX;
        float dy = y - clampedY;
        float d2 = dx * dx + dy * dy;
        if (d2 < bestDistSq) {
          bestDistSq = d2;
          nearest = k;
        }
      }
    }
    return nearest;
  }

  private static float centroidX(MotionEvent ev) {
    float sum = 0f;
    int n = ev.getPointerCount();
    for (int i = 0; i < n; i++) sum += ev.getX(i);
    return sum / Math.max(1, n);
  }

  private static float centroidY(MotionEvent ev) {
    float sum = 0f;
    int n = ev.getPointerCount();
    for (int i = 0; i < n; i++) sum += ev.getY(i);
    return sum / Math.max(1, n);
  }
}
