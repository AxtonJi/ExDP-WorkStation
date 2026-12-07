package pku.axtonji.exdp.workstation.input;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;

/**
 * Clean-room gyroscope Air-Mouse pointer driver for ExDP WorkStation (pku.axtonji, GPLv3).
 *
 * <p>Reads angular velocity (rad/s) from {@link Sensor#TYPE_GYROSCOPE}, applies a micro-tremor
 * deadzone and exponential moving average (EMA) low-pass smoothing filter, maps device orientation
 * rotation, and emits smooth pixel deltas for the external display cursor.
 */
public final class AirMouseController implements SensorEventListener {

  public interface Callback {
    void onAirMouseDelta(float dxPx, float dyPx);
  }

  private static final float BASE_PIXELS_PER_RAD = 950f;
  private static final float DEADZONE_RAD_PER_SEC = 0.032f;
  private static final float MAX_DT_SEC = 0.08f;

  private final SensorManager sensorManager;
  private final Sensor gyroSensor;
  private final Callback callback;

  private boolean active = false;
  private long lastTimestampNs = 0L;
  private float filteredDx = 0f;
  private float filteredDy = 0f;
  private float sensitivityX = 2.0f;
  private float sensitivityY = 2.0f;
  private float smoothingAlpha = 0.38f;
  private int rotationQuarterTurns = 0; // 0=0°, 1=90° ccw, 2=180°, 3=270°

  public AirMouseController(Context context, Callback callback) {
    this.sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
    this.gyroSensor =
        sensorManager != null ? sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE) : null;
    this.callback = callback;
  }

  public boolean isHardwareSupported() {
    return gyroSensor != null;
  }

  public boolean isActive() {
    return active;
  }

  public void updateConfig(float sensX, float sensY, float smoothingAlpha, int rotationQuarterTurns) {
    this.sensitivityX = Math.max(0.3f, Math.min(6.0f, sensX));
    this.sensitivityY = Math.max(0.3f, Math.min(6.0f, sensY));
    this.smoothingAlpha = Math.max(0.10f, Math.min(0.95f, smoothingAlpha));
    this.rotationQuarterTurns = ((rotationQuarterTurns % 4) + 4) % 4;
  }

  public boolean start() {
    if (gyroSensor == null || sensorManager == null) {
      return false;
    }
    if (active) {
      return true;
    }
    lastTimestampNs = 0L;
    filteredDx = 0f;
    filteredDy = 0f;
    active =
        sensorManager.registerListener(this, gyroSensor, SensorManager.SENSOR_DELAY_GAME);
    return active;
  }

  public void stop() {
    if (!active) return;
    active = false;
    if (sensorManager != null) {
      sensorManager.unregisterListener(this);
    }
    lastTimestampNs = 0L;
    filteredDx = 0f;
    filteredDy = 0f;
  }

  public void resetFilter() {
    filteredDx = 0f;
    filteredDy = 0f;
    lastTimestampNs = 0L;
  }

  @Override
  public void onSensorChanged(SensorEvent event) {
    if (!active || event == null || event.values == null || event.values.length < 3) {
      return;
    }
    long ts = event.timestamp;
    if (lastTimestampNs == 0L) {
      lastTimestampNs = ts;
      return;
    }
    float dt = (ts - lastTimestampNs) * 1e-9f;
    lastTimestampNs = ts;
    if (dt <= 0f || dt > MAX_DT_SEC) {
      return;
    }

    // Standard Android phone coordinates when held naturally pointing at an external screen:
    // +X = pitch up/down (tilt top toward/away), +Y = yaw/roll around long axis, +Z = yaw left/right.
    // Combining yaw (Z) and gentle roll (Y) feels natural whether holding the phone flat or tilted.
    float wx = event.values[0];
    float wy = event.values[1];
    float wz = event.values[2];

    float yawRate = -(wz * 0.82f + wy * 0.45f);
    float pitchRate = -wx;

    float mappedX;
    float mappedY;
    switch (rotationQuarterTurns) {
      case 1: // Landscape (phone rotated 90° CCW)
        mappedX = pitchRate;
        mappedY = -yawRate;
        break;
      case 2: // Reverse portrait
        mappedX = -yawRate;
        mappedY = -pitchRate;
        break;
      case 3: // Reverse landscape
        mappedX = -pitchRate;
        mappedY = yawRate;
        break;
      default: // Portrait
        mappedX = yawRate;
        mappedY = pitchRate;
        break;
    }

    float mag = (float) Math.hypot(mappedX, mappedY);
    if (mag < DEADZONE_RAD_PER_SEC) {
      filteredDx *= 0.5f;
      filteredDy *= 0.5f;
      return;
    }

    // Soft deadzone subtraction avoids jerky onset at low angular speeds.
    float scale = (mag - DEADZONE_RAD_PER_SEC) / mag;
    float rawDx = mappedX * scale * dt * BASE_PIXELS_PER_RAD * sensitivityX;
    float rawDy = mappedY * scale * dt * BASE_PIXELS_PER_RAD * sensitivityY;

    // EMA low-pass filter smooths sensor noise without sluggish lag.
    float a = smoothingAlpha;
    filteredDx = a * rawDx + (1f - a) * filteredDx;
    filteredDy = a * rawDy + (1f - a) * filteredDy;

    if (Math.abs(filteredDx) >= 0.15f || Math.abs(filteredDy) >= 0.15f) {
      if (callback != null) {
        callback.onAirMouseDelta(filteredDx, filteredDy);
      }
    }
  }

  @Override
  public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}
