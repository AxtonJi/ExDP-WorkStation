package pku.axtonji.exdp.workstation.input;

import android.view.MotionEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Laptop-grade multi-touch gesture recognizer ported from GlassPad (MIT License, joe2643/glasspad).
 *
 * <p>Implements libinput / ChromeOS touchpad rules:
 * <ul>
 *   <li>Moving never accidentally clicks; taps hold motion until decided.
 *   <li>Single-finger tap = Left Click; two-finger tap = Right Click.
 *   <li>Tap-and-drag = Left-button drag with smooth acceleration.
 *   <li>Resting finger / palm thumb rejection.
 *   <li>Two-finger smooth scroll & cursor-centered pinch-to-zoom.
 *   <li>Three-finger navigation gestures: sideways = Back, up = Home, up+hold / 3-finger tap = Recents.
 * </ul>
 */
public final class GlassGestureRecognizer {

  public enum NavTarget {
    BACK,
    HOME,
    RECENTS,
    KEYBOARD
  }

  public interface Listener {
    void onMove(float dx, float dy);

    void onLeftClick();

    void onRightClick();

    void onScroll(float dx, float dy);

    void onDragStart();

    void onDragMove(float dx, float dy);

    void onDragEnd();

    void onPinchStart();

    void onPinch(float scale);

    void onPinchEnd();

    void onNavigate(NavTarget target);
  }

  private enum Mode {
    UNDECIDED,
    POINTER,
    SCROLL,
    PINCH,
    DRAG
  }

  private enum Swipe {
    NONE,
    SIDEWAYS,
    UP,
    DOWN
  }

  private static final class Touch {
    final int id;
    final float startX;
    final float startY;
    final long downTime;
    float x;
    float y;
    float dx;
    float dy;
    float travelMm;
    boolean thumb;
    boolean rested;
    float anchorX;
    float anchorY;

    Touch(int id, float x, float y, long downTime) {
      this.id = id;
      this.startX = x;
      this.startY = y;
      this.downTime = downTime;
      this.x = x;
      this.y = y;
      this.anchorX = x;
      this.anchorY = y;
    }
  }

  private static final int NONE = -1;
  private static final long NO_TAP = Long.MIN_VALUE;
  private static final long NO_TIME = Long.MIN_VALUE;
  private static final float NOISE_MM = 1.0f;
  private static final float PINCH_STEP = 0.0025f;
  private static final float SWIPE_STILL_MM = 1.0f;

  private static final long TAP_TIMEOUT_MS = 180L;
  private static final float TAP_MAX_MOVE_MM = 1.3f;
  private static final long DRAG_WINDOW_MS = 180L;
  private static final float SCROLL_START_MM = 1.5f;
  private static final float PINCH_START_MM = 2.5f;
  private static final float GESTURE_CERTAIN_MM = 8.0f;
  private static final long PINCH_SWITCH_MS = 300L;
  private static final float SWIPE_START_MM = 6.0f;
  private static final long SWIPE_HOLD_MS = 300L;
  private static final float REST_MAX_MOVE_MM = 1.5f;
  private static final float SCROLL_LEAD_MM = 4.0f;
  private static final long FINGER_SWITCH_MS = 100L;

  private final float pxPerMm;
  private final PointerAccel accel;
  private final float[] accelOut = new float[2];
  private final Map<Integer, Touch> touches = new LinkedHashMap<>();

  private boolean accelEnabled = true;
  private float linearSensitivity = 2.0f;
  private boolean tapHoldDragEnabled = true;
  private boolean threeFingerEnabled = true;
  private boolean pinchEnabled = true;

  private Mode mode = Mode.UNDECIDED;
  private int primaryId = NONE;
  private boolean tapCandidate = false;
  private int tapFingers = 0;
  private long lastFingerDown = 0L;
  private boolean dragCandidate = false;
  private long lastTapUp = NO_TAP;
  private long pauseUntil = Long.MIN_VALUE;
  private float heldX = 0f;
  private float heldY = 0f;
  private float pairSpan = 0f;
  private long pairStart = NO_TIME;
  private float lastPinchScale = 1f;
  private boolean pointerLocked = false;

  private boolean trio = false;
  private Swipe swipe = Swipe.NONE;
  private boolean swipeDone = false;
  private long swipeMovedAt = 0L;
  private float swipeRefX = 0f;
  private float swipeRefY = 0f;
  private float trioStartRadius = 0f;
  private boolean trioFromBottom = false;
  private float padHeightPx = 0f;

  public GlassGestureRecognizer(float pxPerMm, float pointerSpeed) {
    this.pxPerMm = Math.max(1f, pxPerMm);
    this.accel = new PointerAccel(this.pxPerMm, pointerSpeed);
  }

  public void setPadHeight(float padHeightPx) {
    this.padHeightPx = Math.max(0f, padHeightPx);
  }

  /** True while a single stationary finger could still enter hold-to-drag/long-press. */
  public boolean isPendingSingleHold() {
    if (mode != Mode.UNDECIDED || trio || pointerLocked) return false;
    List<Touch> active = fingers();
    return active.size() == 1 && active.get(0).travelMm <= TAP_MAX_MOVE_MM;
  }

  /**
   * Called after the hold threshold (~320ms) while {@link #isPendingSingleHold()} is true.
   * Transitions into DRAG mode (pressing Left Button): moving drags, staying still triggers a
   * native long-press.
   */
  public boolean triggerHoldDrag(Listener out) {
    if (out == null || !isPendingSingleHold()) return false;
    Touch f = fingers().get(0);
    mode = Mode.DRAG;
    tapCandidate = false;
    dragCandidate = false;
    heldX = 0f;
    heldY = 0f;
    accel.reset(f.x, f.y, android.os.SystemClock.uptimeMillis());
    out.onDragStart();
    return true;
  }

  public void updateConfig(
      boolean accelEnabled,
      float pointerSpeed,
      float linearSensitivity,
      boolean tapHoldDragEnabled,
      boolean threeFingerEnabled,
      boolean pinchEnabled) {
    this.accelEnabled = accelEnabled;
    this.accel.setSpeed(pointerSpeed);
    this.linearSensitivity = Math.max(0.3f, linearSensitivity);
    this.tapHoldDragEnabled = tapHoldDragEnabled;
    this.threeFingerEnabled = threeFingerEnabled;
    this.pinchEnabled = pinchEnabled;
  }

  public void reset(Listener listener) {
    onCancel(listener);
  }

  public void onMotionEvent(MotionEvent event, Listener listener) {
    if (event == null || listener == null) return;
    int action = event.getActionMasked();
    long now = event.getEventTime();
    switch (action) {
      case MotionEvent.ACTION_DOWN:
      case MotionEvent.ACTION_POINTER_DOWN:
        {
          int idx = event.getActionIndex();
          int id = event.getPointerId(idx);
          onDown(id, event.getX(idx), event.getY(idx), now);
          break;
        }
      case MotionEvent.ACTION_MOVE:
        onMove(event, now, listener);
        break;
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_POINTER_UP:
        {
          int idx = event.getActionIndex();
          int id = event.getPointerId(idx);
          onUp(id, event.getX(idx), event.getY(idx), now, listener);
          break;
        }
      case MotionEvent.ACTION_CANCEL:
        onCancel(listener);
        break;
      default:
        break;
    }
  }

  private List<Touch> fingers() {
    List<Touch> list = new ArrayList<>(touches.size());
    for (Touch t : touches.values()) {
      if (!t.thumb) list.add(t);
    }
    return list;
  }

  private boolean isResting(Touch t, long now) {
    return t.travelMm < REST_MAX_MOVE_MM && (now - t.downTime) >= TAP_TIMEOUT_MS;
  }

  private void onDown(int id, float x, float y, long now) {
    if (touches.containsKey(id)) return;
    List<Touch> existing = fingers();
    Touch touch = new Touch(id, x, y, now);
    touches.put(id, touch);

    if (existing.isEmpty()) {
      startGesture(touch, now, true);
    } else if (mode == Mode.DRAG) {
      touch.thumb = true;
    } else if (existing.size() == 1 && isResting(existing.get(0), now)) {
      Touch resting = existing.get(0);
      startGesture(touch, now, false);
      resting.rested = true;
      pair(resting, touch, now);
    } else if (existing.size() == 1 && mode == Mode.POINTER) {
      mode = Mode.UNDECIDED;
      tapCandidate = false;
      pair(existing.get(0), touch, now);
    } else if (mode != Mode.UNDECIDED) {
      touch.thumb = true;
    } else {
      List<Touch> active = new ArrayList<>();
      for (Touch t : existing) {
        if (t.rested) {
          t.thumb = true;
        } else if (!t.thumb) {
          active.add(t);
        }
      }
      int count = active.size() + 1;
      tapFingers = Math.max(tapFingers, count);
      if (count > 3) tapCandidate = false;
      lastFingerDown = now;
      dragCandidate = false;
      if (count == 2 && !active.isEmpty()) {
        pair(active.get(0), touch, now);
      } else if (count == 3 && threeFingerEnabled) {
        List<Touch> trioList = new ArrayList<>(active);
        trioList.add(touch);
        startTrio(trioList);
      }
    }
  }

  private void startTrio(List<Touch> trioFingers) {
    trio = true;
    swipe = Swipe.NONE;
    swipeDone = false;
    pairStart = NO_TIME;
    float cx = 0f;
    float cy = 0f;
    for (Touch t : trioFingers) {
      t.anchorX = t.x;
      t.anchorY = t.y;
      cx += t.x;
      cy += t.y;
    }
    int n = Math.max(1, trioFingers.size());
    cx /= n;
    cy /= n;
    float radiusSum = 0f;
    for (Touch t : trioFingers) {
      radiusSum += (float) Math.hypot(t.x - cx, t.y - cy);
    }
    trioStartRadius = radiusSum / n;
    trioFromBottom = (padHeightPx > 0f) && (cy >= padHeightPx * 0.62f);
  }

  private void pair(Touch a, Touch b, long now) {
    a.anchorX = a.x;
    a.anchorY = a.y;
    b.anchorX = b.x;
    b.anchorY = b.y;
    pairSpan = span(a, b);
    pairStart = now;
  }

  private void startGesture(Touch t, long now, boolean allowDrag) {
    mode = Mode.UNDECIDED;
    primaryId = t.id;
    tapCandidate = true;
    tapFingers = 1;
    lastFingerDown = now;
    dragCandidate =
        tapHoldDragEnabled && allowDrag && lastTapUp != NO_TAP && (now - lastTapUp) <= DRAG_WINDOW_MS;
    lastTapUp = NO_TAP;
    pairStart = NO_TIME;
    pointerLocked = false;
    pauseUntil = Long.MIN_VALUE;
    heldX = 0f;
    heldY = 0f;
    accel.reset(t.x, t.y, now);
  }

  private void onMove(MotionEvent event, long now, Listener out) {
    boolean any = false;
    int count = event.getPointerCount();
    for (int i = 0; i < count; i++) {
      int id = event.getPointerId(i);
      Touch t = touches.get(id);
      if (t == null) continue;
      any = true;
      float px = event.getX(i);
      float py = event.getY(i);
      t.dx = px - t.x;
      t.dy = py - t.y;
      t.x = px;
      t.y = py;
      float distMm = (float) Math.hypot(px - t.startX, py - t.startY) / pxPerMm;
      if (distMm > t.travelMm) t.travelMm = distMm;
    }
    if (!any) return;

    List<Touch> active = fingers();
    if (active.isEmpty()) return;

    boolean movedTooFar = false;
    for (Touch t : active) {
      if (!t.rested && t.travelMm > TAP_MAX_MOVE_MM) {
        movedTooFar = true;
        break;
      }
    }
    if (movedTooFar || (now - lastFingerDown) > TAP_TIMEOUT_MS) {
      tapCandidate = false;
    }

    if (trio) {
      threeFingerMove(active, now, out);
      return;
    }
    if (active.size() >= 2) {
      twoFingerMove(active.get(0), active.get(1), now, out);
    } else {
      oneFingerMove(active.get(0), now, out);
    }
  }

  private boolean inPinchWindow(long now) {
    return pairStart != NO_TIME && (now - pairStart) <= PINCH_SWITCH_MS;
  }

  private void threeFingerMove(List<Touch> active, long now, Listener out) {
    if (swipeDone || active.size() < 3) return;
    float sumX = 0f;
    float sumY = 0f;
    float cx = 0f;
    float cy = 0f;
    for (Touch t : active) {
      sumX += (t.x - t.anchorX);
      sumY += (t.y - t.anchorY);
      cx += t.x;
      cy += t.y;
    }
    int n = active.size();
    float mx = sumX / n;
    float my = sumY / n;
    cx /= n;
    cy /= n;

    if (swipe == Swipe.NONE) {
      // 1. Three-finger spread outward -> Home (回到桌面)
      float radiusSum = 0f;
      for (Touch t : active) {
        radiusSum += (float) Math.hypot(t.x - cx, t.y - cy);
      }
      float curRadius = radiusSum / n;
      float spreadMm = (curRadius - trioStartRadius) / pxPerMm;
      float driftMm = (float) Math.hypot(mx, my) / pxPerMm;
      if (spreadMm >= 6.5f && spreadMm > driftMm * 0.65f) {
        tapCandidate = false;
        swipeDone = true;
        out.onNavigate(NavTarget.HOME);
        return;
      }

      if (Math.max(Math.abs(mx), Math.abs(my)) / pxPerMm < SWIPE_START_MM) return;
      tapCandidate = false;
      if (Math.abs(mx) > Math.abs(my)) {
        swipe = Swipe.SIDEWAYS;
        swipeDone = true;
        // Three-finger swipe left -> Back (三指左滑返回)
        if (mx < 0f) {
          out.onNavigate(NavTarget.BACK);
        }
      } else if (my < 0f) {
        // 2. Three-finger swipe up from bottom zone -> Open phone virtual keyboard
        if (trioFromBottom) {
          swipe = Swipe.UP;
          swipeDone = true;
          out.onNavigate(NavTarget.KEYBOARD);
          return;
        }
        swipe = Swipe.UP;
        swipeMovedAt = now;
        swipeRefX = mx;
        swipeRefY = my;
      } else {
        swipe = Swipe.DOWN;
        swipeDone = true;
      }
    } else if (swipe == Swipe.UP) {
      if ((float) Math.hypot(mx - swipeRefX, my - swipeRefY) / pxPerMm >= SWIPE_STILL_MM) {
        swipeMovedAt = now;
        swipeRefX = mx;
        swipeRefY = my;
      } else if (now - swipeMovedAt >= SWIPE_HOLD_MS) {
        swipeDone = true;
        out.onNavigate(NavTarget.RECENTS);
      }
    }
  }

  private boolean threeFingerUp(long now, Listener out) {
    if (swipe == Swipe.UP && !swipeDone) {
      swipeDone = true;
      out.onNavigate((now - swipeMovedAt >= SWIPE_HOLD_MS) ? NavTarget.RECENTS : NavTarget.HOME);
    }
    if (!fingers().isEmpty()) return true;
    if (swipe == Swipe.NONE
        && tapCandidate
        && tapFingers >= 3
        && (now - lastFingerDown) <= TAP_TIMEOUT_MS) {
      out.onNavigate(NavTarget.RECENTS);
    }
    return false;
  }

  private void oneFingerMove(Touch f, long now, Listener out) {
    if (pointerLocked) return;
    if (f.id != primaryId || now < pauseUntil) {
      primaryId = f.id;
      accel.reset(f.x, f.y, now);
      return;
    }
    if (f.dx == 0f && f.dy == 0f) return;

    float cx;
    float cy;
    if (accelEnabled) {
      accel.accelerate(f.x, f.y, now, accelOut);
      cx = accelOut[0];
      cy = accelOut[1];
    } else {
      cx = f.dx * linearSensitivity;
      cy = f.dy * linearSensitivity;
    }

    switch (mode) {
      case UNDECIDED:
        heldX += cx;
        heldY += cy;
        if (!tapCandidate) {
          if (dragCandidate) {
            mode = Mode.DRAG;
            out.onDragStart();
            out.onDragMove(heldX, heldY);
          } else {
            mode = Mode.POINTER;
            out.onMove(heldX, heldY);
          }
          heldX = 0f;
          heldY = 0f;
        }
        break;
      case POINTER:
        out.onMove(cx, cy);
        break;
      case DRAG:
        out.onDragMove(cx, cy);
        break;
      default:
        break;
    }
  }

  private float span(Touch a, Touch b) {
    return (float) Math.hypot(a.x - b.x, a.y - b.y);
  }

  private float moved(Touch t) {
    return (float) Math.hypot(t.x - t.anchorX, t.y - t.anchorY) / pxPerMm;
  }

  private float spread(Touch a, Touch b) {
    return Math.abs(span(a, b) - pairSpan) / pxPerMm;
  }

  private float drift(Touch a, Touch b) {
    return (float)
            Math.hypot(
                ((a.x - a.anchorX) + (b.x - b.anchorX)) * 0.5f,
                ((a.y - a.anchorY) + (b.y - b.anchorY)) * 0.5f)
        / pxPerMm;
  }

  private boolean isPinch(Touch a, Touch b) {
    if (!pinchEnabled) return false;
    float s = spread(a, b);
    return s >= PINCH_START_MM && s >= drift(a, b);
  }

  private void twoFingerMove(Touch a, Touch b, long now, Listener out) {
    switch (mode) {
      case SCROLL:
        if (inPinchWindow(now) && isPinch(a, b)) {
          startPinch(a, b, out);
        } else {
          out.onScroll((a.dx + b.dx) * 0.5f, (a.dy + b.dy) * 0.5f);
        }
        break;
      case PINCH:
        pinchUpdate(a, b, out);
        break;
      case UNDECIDED:
        classifyPair(a, b, out);
        break;
      default:
        break;
    }
  }

  private void classifyPair(Touch a, Touch b, Listener out) {
    float ma = moved(a);
    float mb = moved(b);
    if (ma < NOISE_MM && mb < NOISE_MM) return;
    if (isPinch(a, b)) {
      startPinch(a, b, out);
      return;
    }
    boolean sameWay =
        (a.x - a.anchorX) * (b.x - b.anchorX) + (a.y - a.anchorY) * (b.y - b.anchorY) > 0f;
    boolean together =
        ma >= SCROLL_START_MM && mb >= SCROLL_START_MM && spread(a, b) < 0.5f * drift(a, b);
    boolean certain = ma >= GESTURE_CERTAIN_MM || mb >= GESTURE_CERTAIN_MM;
    boolean lagging =
        (ma >= SCROLL_LEAD_MM && mb < REST_MAX_MOVE_MM)
            || (mb >= SCROLL_LEAD_MM && ma < REST_MAX_MOVE_MM);
    if (together || (certain && sameWay) || lagging) {
      mode = Mode.SCROLL;
      tapCandidate = false;
      pointerLocked = true;
      out.onScroll((a.dx + b.dx) * 0.5f, (a.dy + b.dy) * 0.5f);
    } else if (pinchEnabled && ma >= GESTURE_CERTAIN_MM && mb >= GESTURE_CERTAIN_MM) {
      startPinch(a, b, out);
    }
  }

  private void startPinch(Touch a, Touch b, Listener out) {
    mode = Mode.PINCH;
    tapCandidate = false;
    pointerLocked = true;
    lastPinchScale = 1f;
    out.onPinchStart();
    pinchUpdate(a, b, out);
  }

  private void pinchUpdate(Touch a, Touch b, Listener out) {
    if (pairSpan <= 0f) return;
    float scale = span(a, b) / pairSpan;
    if (Math.abs(scale - lastPinchScale) < PINCH_STEP) return;
    out.onPinch(scale);
    lastPinchScale = scale;
  }

  private void onUp(int id, float x, float y, long now, Listener out) {
    Touch t = touches.remove(id);
    if (t == null) return;
    float distMm = (float) Math.hypot(x - t.startX, y - t.startY) / pxPerMm;
    if (distMm > t.travelMm) t.travelMm = distMm;
    if (t.thumb) return;
    if (t.travelMm > TAP_MAX_MOVE_MM) tapCandidate = false;

    if (trio) {
      if (!threeFingerUp(now, out)) endGesture();
      return;
    }

    List<Touch> remaining = fingers();
    if (!remaining.isEmpty()) {
      boolean allRested = true;
      for (Touch r : remaining) {
        if (!r.rested) {
          allRested = false;
          break;
        }
      }
      if (allRested && tapCandidate && (now - lastFingerDown) <= TAP_TIMEOUT_MS) {
        if (tapFingers >= 2) out.onRightClick();
        else out.onLeftClick();
        tapCandidate = false;
      }
      if (mode == Mode.SCROLL || mode == Mode.PINCH) {
        if (mode == Mode.PINCH) out.onPinchEnd();
        mode = Mode.POINTER;
        tapCandidate = false;
      }
      Touch next = remaining.get(0);
      primaryId = next.id;
      pauseUntil = now + FINGER_SWITCH_MS;
      accel.reset(next.x, next.y, now);
      heldX = 0f;
      heldY = 0f;
      return;
    }

    if (mode == Mode.DRAG) {
      out.onDragEnd();
    } else if (mode == Mode.PINCH) {
      out.onPinchEnd();
    } else if (tapCandidate && (now - lastFingerDown) <= TAP_TIMEOUT_MS) {
      if (tapFingers >= 2) {
        out.onRightClick();
      } else {
        out.onLeftClick();
        lastTapUp = now;
      }
    }
    endGesture();
  }

  private void onCancel(Listener out) {
    if (out != null) {
      if (mode == Mode.DRAG) out.onDragEnd();
      if (mode == Mode.PINCH) out.onPinchEnd();
    }
    touches.clear();
    endGesture();
    lastTapUp = NO_TAP;
  }

  private void endGesture() {
    mode = Mode.UNDECIDED;
    primaryId = NONE;
    tapCandidate = false;
    tapFingers = 0;
    dragCandidate = false;
    pauseUntil = Long.MIN_VALUE;
    heldX = 0f;
    heldY = 0f;
    pairSpan = 0f;
    pairStart = NO_TIME;
    lastPinchScale = 1f;
    pointerLocked = false;
    trio = false;
    swipe = Swipe.NONE;
    swipeDone = false;
    trioStartRadius = 0f;
    trioFromBottom = false;
  }
}
