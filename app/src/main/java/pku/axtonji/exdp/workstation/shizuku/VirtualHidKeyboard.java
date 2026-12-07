package pku.axtonji.exdp.workstation.shizuku;

import android.os.ParcelFileDescriptor;
import android.util.Log;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Kernel-level USB HID Boot Keyboard backed by Linux {@code /dev/uhid}.
 *
 * <p>Because it registers a real {@code BUS_USB} HID keyboard device with Android's EventHub and
 * InputReader, Android recognizes it as an external physical QWERTY keyboard (automatically
 * enabling external-keyboard IME candidate bars, Shift language toggle, Ctrl+Space IME switching,
 * key repeat, and per-display input association via {@code InputRouting}).
 *
 * <p>Requires no {@code ioctl()} or NDK: Linux {@code /dev/uhid} uses fixed packed {@code
 * struct uhid_event} reads and writes directly.
 */
public final class VirtualHidKeyboard {
  private static final String TAG = "VirtualHidKeyboard";

  public static final String DEVICE_NAME = "ExDP WorkStation Keyboard";
  public static final String DEVICE_PHYS = "exdp:kbd:0";
  public static final String DEVICE_UNIQ = "exdp-hid-kbd-0";

  private static final int UHID_DESTROY = 1;
  private static final int UHID_OUTPUT = 6;
  private static final int UHID_GET_REPORT = 9;
  private static final int UHID_GET_REPORT_REPLY = 10;
  private static final int UHID_CREATE2 = 11;
  private static final int UHID_INPUT2 = 12;
  private static final int UHID_SET_REPORT = 13;
  private static final int UHID_SET_REPORT_REPLY = 14;

  // sizeof(struct uhid_event) = 4 (type) + 4376 (uhid_create2_req) = 4380 bytes (__packed__)
  private static final int UHID_EVENT_SIZE = 4380;
  private static final short BUS_USB = 0x0003;
  private static final int VENDOR_ID = 0x18D1;
  private static final int PRODUCT_ID = 0x4EE9;
  private static final int VERSION = 0x0100;

  // USB HID 1.11 Appendix B.1 Standard Boot Keyboard Report Descriptor (63 bytes)
  private static final byte[] KEYBOARD_REPORT_DESC =
      new byte[] {
        0x05, 0x01, // Usage Page (Generic Desktop)
        0x09, 0x06, // Usage (Keyboard)
        (byte) 0xA1, 0x01, // Collection (Application)
        0x05, 0x07, //   Usage Page (Keyboard/Keypad)
        0x19, (byte) 0xE0, //   Usage Minimum (Left Control)
        0x29, (byte) 0xE7, //   Usage Maximum (Right GUI)
        0x15, 0x00, //   Logical Minimum (0)
        0x25, 0x01, //   Logical Maximum (1)
        0x75, 0x01, //   Report Size (1)
        (byte) 0x95, 0x08, //   Report Count (8)
        (byte) 0x81, 0x02, //   Input (Data, Variable, Absolute) - Modifier byte
        (byte) 0x95, 0x01, //   Report Count (1)
        0x75, 0x08, //   Report Size (8)
        (byte) 0x81, 0x01, //   Input (Constant) - Reserved byte
        (byte) 0x95, 0x05, //   Report Count (5)
        0x75, 0x01, //   Report Size (1)
        0x05, 0x08, //   Usage Page (LEDs)
        0x19, 0x01, //   Usage Minimum (Num Lock)
        0x29, 0x05, //   Usage Maximum (Kana)
        (byte) 0x91, 0x02, //   Output (Data, Variable, Absolute) - LED report
        (byte) 0x95, 0x01, //   Report Count (1)
        0x75, 0x03, //   Report Size (3)
        (byte) 0x91, 0x01, //   Output (Constant) - LED padding
        (byte) 0x95, 0x06, //   Report Count (6)
        0x75, 0x08, //   Report Size (8)
        0x15, 0x00, //   Logical Minimum (0)
        0x25, 0x65, //   Logical Maximum (101)
        0x05, 0x07, //   Usage Page (Keyboard/Keypad)
        0x19, 0x00, //   Usage Minimum (0)
        0x29, 0x65, //   Usage Maximum (101)
        (byte) 0x81, 0x00, //   Input (Data, Array) - 6 Key codes
        (byte) 0xC0 // End Collection
      };

  private final Object writeLock = new Object();
  private ParcelFileDescriptor pfd;
  private FileOutputStream outputStream;
  private Thread readerThread;
  private volatile boolean open = false;
  private volatile boolean capsLockLed = false;
  private final byte[] lastReport = new byte[8];

  public synchronized boolean open() {
    if (open && outputStream != null) {
      return true;
    }
    try {
      File uhidFile = new File("/dev/uhid");
      if (!uhidFile.exists()) {
        Log.w(TAG, "/dev/uhid does not exist");
        return false;
      }
      pfd = ParcelFileDescriptor.open(uhidFile, ParcelFileDescriptor.MODE_READ_WRITE);
      FileDescriptor fd = pfd.getFileDescriptor();
      outputStream = new FileOutputStream(fd);
      FileInputStream inputStream = new FileInputStream(fd);

      byte[] createBuf = buildCreate2Event();
      synchronized (writeLock) {
        outputStream.write(createBuf);
        outputStream.flush();
      }

      open = true;
      Arrays.fill(lastReport, (byte) 0);
      readerThread =
          new Thread(() -> readLoop(inputStream), "ExDP-UHID-Reader");
      readerThread.setDaemon(true);
      readerThread.start();
      Log.i(TAG, "Opened virtual USB HID keyboard via /dev/uhid (" + DEVICE_PHYS + ")");
      return true;
    } catch (Throwable e) {
      Log.w(TAG, "Failed to open /dev/uhid: " + e.getMessage());
      close();
      return false;
    }
  }

  public boolean isOpen() {
    return open && outputStream != null;
  }

  public boolean isCapsLockLedOn() {
    return capsLockLed;
  }

  public boolean sendReport(int modifiers, byte[] keys) {
    if (!open || outputStream == null) {
      return false;
    }
    byte[] report = new byte[8];
    report[0] = (byte) (modifiers & 0xFF);
    report[1] = 0;
    if (keys != null) {
      int n = Math.min(6, keys.length);
      for (int i = 0; i < n; i++) {
        report[2 + i] = keys[i];
      }
    }

    byte[] ev = new byte[UHID_EVENT_SIZE];
    ByteBuffer bb = ByteBuffer.wrap(ev).order(ByteOrder.LITTLE_ENDIAN);
    bb.putInt(0, UHID_INPUT2);
    bb.putShort(4, (short) 8);
    System.arraycopy(report, 0, ev, 6, 8);

    synchronized (writeLock) {
      if (!open || outputStream == null) {
        return false;
      }
      try {
        outputStream.write(ev);
        outputStream.flush();
        System.arraycopy(report, 0, lastReport, 0, 8);
        return true;
      } catch (Throwable e) {
        Log.e(TAG, "sendReport failed: " + e.getMessage());
        return false;
      }
    }
  }

  public synchronized void close() {
    boolean wasOpen = open;
    open = false;
    if (wasOpen && outputStream != null) {
      try {
        // Release all keys before destroying device so no key gets stuck.
        byte[] release = new byte[UHID_EVENT_SIZE];
        ByteBuffer rbb = ByteBuffer.wrap(release).order(ByteOrder.LITTLE_ENDIAN);
        rbb.putInt(0, UHID_INPUT2);
        rbb.putShort(4, (short) 8);
        synchronized (writeLock) {
          outputStream.write(release);
          outputStream.flush();

          byte[] destroy = new byte[UHID_EVENT_SIZE];
          ByteBuffer dbb = ByteBuffer.wrap(destroy).order(ByteOrder.LITTLE_ENDIAN);
          dbb.putInt(0, UHID_DESTROY);
          outputStream.write(destroy);
          outputStream.flush();
        }
      } catch (Throwable ignored) {
      }
    }
    if (readerThread != null) {
      readerThread.interrupt();
      readerThread = null;
    }
    if (outputStream != null) {
      try {
        outputStream.close();
      } catch (Throwable ignored) {
      }
      outputStream = null;
    }
    if (pfd != null) {
      try {
        pfd.close();
      } catch (Throwable ignored) {
      }
      pfd = null;
    }
    capsLockLed = false;
  }

  private void readLoop(FileInputStream in) {
    byte[] buf = new byte[UHID_EVENT_SIZE];
    while (open) {
      try {
        int n = in.read(buf);
        if (n < 4) {
          if (n < 0) break;
          continue;
        }
        ByteBuffer bb = ByteBuffer.wrap(buf, 0, n).order(ByteOrder.LITTLE_ENDIAN);
        int type = bb.getInt(0);
        if (type == UHID_OUTPUT && n >= 4 + 4096 + 2) {
          // struct uhid_output_req { __u8 data[4096]; __u16 size; __u8 rtype; }
          int size = bb.getShort(4 + 4096) & 0xFFFF;
          if (size >= 1) {
            int leds = buf[4] & 0xFF;
            capsLockLed = (leds & 0x02) != 0;
          }
        } else if (type == UHID_GET_REPORT && n >= 8) {
          int id = bb.getInt(4);
          replyGetReport(id);
        } else if (type == UHID_SET_REPORT && n >= 8) {
          int id = bb.getInt(4);
          replySetReport(id);
        }
      } catch (Throwable e) {
        if (open) {
          Log.w(TAG, "UHID read loop ended: " + e.getMessage());
        }
        break;
      }
    }
  }

  private void replyGetReport(int id) {
    byte[] ev = new byte[UHID_EVENT_SIZE];
    ByteBuffer bb = ByteBuffer.wrap(ev).order(ByteOrder.LITTLE_ENDIAN);
    bb.putInt(0, UHID_GET_REPORT_REPLY);
    bb.putInt(4, id);
    bb.putShort(8, (short) 0);
    bb.putShort(10, (short) 8);
    synchronized (writeLock) {
      if (!open || outputStream == null) return;
      try {
        System.arraycopy(lastReport, 0, ev, 12, 8);
        outputStream.write(ev);
        outputStream.flush();
      } catch (Throwable ignored) {
      }
    }
  }

  private void replySetReport(int id) {
    byte[] ev = new byte[UHID_EVENT_SIZE];
    ByteBuffer bb = ByteBuffer.wrap(ev).order(ByteOrder.LITTLE_ENDIAN);
    bb.putInt(0, UHID_SET_REPORT_REPLY);
    bb.putInt(4, id);
    bb.putShort(8, (short) 0);
    synchronized (writeLock) {
      if (!open || outputStream == null) return;
      try {
        outputStream.write(ev);
        outputStream.flush();
      } catch (Throwable ignored) {
      }
    }
  }

  private static byte[] buildCreate2Event() {
    byte[] ev = new byte[UHID_EVENT_SIZE];
    ByteBuffer bb = ByteBuffer.wrap(ev).order(ByteOrder.LITTLE_ENDIAN);
    bb.putInt(0, UHID_CREATE2);
    putCString(ev, 4, 128, DEVICE_NAME);
    putCString(ev, 132, 64, DEVICE_PHYS);
    putCString(ev, 196, 64, DEVICE_UNIQ);
    bb.putShort(260, (short) KEYBOARD_REPORT_DESC.length);
    bb.putShort(262, BUS_USB);
    bb.putInt(264, VENDOR_ID);
    bb.putInt(268, PRODUCT_ID);
    bb.putInt(272, VERSION);
    bb.putInt(276, 0);
    System.arraycopy(KEYBOARD_REPORT_DESC, 0, ev, 280, KEYBOARD_REPORT_DESC.length);
    return ev;
  }

  private static void putCString(byte[] dst, int offset, int maxLen, String value) {
    byte[] raw = value.getBytes(StandardCharsets.UTF_8);
    int len = Math.min(raw.length, maxLen - 1);
    System.arraycopy(raw, 0, dst, offset, len);
    dst[offset + len] = 0;
  }
}
