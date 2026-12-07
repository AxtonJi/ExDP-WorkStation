package pku.axtonji.exdp.workstation.input;

import java.util.ArrayDeque;

/**
 * Speed-dependent pointer acceleration ported from GlassPad (MIT License, joe2643/glasspad),
 * implementing libinput's adaptive touchpad acceleration profile.
 *
 * <p>Slow finger motion is damped for pixel-accurate targeting, normal speed is linear, and fast
 * swipes accelerate smoothly so a single stroke can traverse a large external monitor or AR display.
 */
public final class PointerAccel {
  private static final float UNITS_PER_MM = 39.37f * 0.2968f; // ~11.685, libinput normalization
  private static final long WINDOW_MS = 100L;
  private static final int MAX_SAMPLES = 32;
  private static final float NO_GAIN = -1f;

  private static final class Sample {
    final long t;
    final float x;
    final float y;

    Sample(long t, float x, float y) {
      this.t = t;
      this.x = x;
      this.y = y;
    }
  }

  private final float pxPerMm;
  private float speedFactor;
  private final ArrayDeque<Sample> samples = new ArrayDeque<>();
  private float lastGain = NO_GAIN;

  public PointerAccel(float pxPerMm, float speed) {
    this.pxPerMm = Math.max(1f, pxPerMm);
    setSpeed(speed);
  }

  public void setSpeed(float speed) {
    float clamped = Math.max(-1f, Math.min(1f, speed));
    this.speedFactor = (float) (Math.pow(clamped + 1.0, 2.38) * 0.95 + 0.05);
  }

  public void reset(float xPx, float yPx, long timeMs) {
    samples.clear();
    samples.addLast(new Sample(timeMs, xPx / pxPerMm, yPx / pxPerMm));
    lastGain = NO_GAIN;
  }

  public void accelerate(float xPx, float yPx, long timeMs, float[] outDelta) {
    Sample prev = samples.peekLast();
    if (prev == null) {
      reset(xPx, yPx, timeMs);
      outDelta[0] = 0f;
      outDelta[1] = 0f;
      return;
    }
    Sample s = new Sample(timeMs, xPx / pxPerMm, yPx / pxPerMm);
    float dx = s.x - prev.x;
    float dy = s.y - prev.y;
    samples.addLast(s);
    while (samples.size() > 2
        && (timeMs - samples.peekFirst().t > WINDOW_MS || samples.size() > MAX_SAMPLES)) {
      samples.removeFirst();
    }

    float gain = gainFor(velocity(dx, dy));
    float g = (lastGain == NO_GAIN) ? gain : (gain + lastGain) * 0.5f;
    lastGain = gain;
    float k = UNITS_PER_MM * g * speedFactor;
    outDelta[0] = dx * k;
    outDelta[1] = dy * k;
  }

  private float velocity(float dx, float dy) {
    Sample[] arr = samples.toArray(new Sample[0]);
    int n = arr.length;
    if (n < 2) return 0f;
    Sample newest = arr[n - 1];
    Sample oldest = arr[n - 2];
    for (int i = n - 3; i >= 0; i--) {
      Sample a = arr[i];
      Sample b = arr[i + 1];
      if (newest.t - a.t > WINDOW_MS) break;
      if ((b.x - a.x) * dx + (b.y - a.y) * dy < 0f) break;
      oldest = a;
    }
    long dt = Math.max(1L, newest.t - oldest.t);
    return (float) (Math.hypot(newest.x - oldest.x, newest.y - oldest.y) / dt * 1000.0);
  }

  private static float gainFor(float v) {
    if (v < 7f) {
      return Math.min(0.9f, 0.1f * v + 0.3f);
    }
    if (v < 130f) {
      return 0.9f;
    }
    float vc = Math.min(v, 520f);
    return 0.9f + 0.0025f * (vc / 130f) * (vc - 130f);
  }
}
