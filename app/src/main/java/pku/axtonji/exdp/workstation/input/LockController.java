package pku.axtonji.exdp.workstation.input;

/**
 * Simple accidental-touch lock gate ported from GlassPad (MIT License, joe2643/glasspad).
 * When locked, all pointer/gesture/air-mouse input is suppressed until explicitly unlocked.
 */
public final class LockController {
  private boolean locked = false;

  public boolean isLocked() {
    return locked;
  }

  public void lock() {
    locked = true;
  }

  public void unlock() {
    locked = false;
  }

  public void toggle() {
    locked = !locked;
  }
}
