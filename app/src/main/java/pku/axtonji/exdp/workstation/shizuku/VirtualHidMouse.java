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
 * Kernel-level USB HID Relative Mouse backed by Linux {@code /dev/uhid}.
 *
 * <p>Because it registers a real {@code BUS_USB} HID mouse with Android's EventHub and InputReader,
 * Android's native {@code PointerController} renders the genuine system pointer on the external
 * display — complete with automatic dynamic pointer icons (I-beam text cursor, link hand, window
 * resize arrows, grab cursor) and zero overlay lag.
 */
public final class VirtualHidMouse {
  private static final String TAG = "VirtualHidMouse";

  public static final String DEVICE_NAME = "ExDP WorkStation Mouse";
  public static final String DEVICE_PHYS = "exdp:mouse:0";
  public static final String DEVICE_UNIQ = "exdp-hid-mouse-0";

  public static final int BUTTON_LEFT = 0x01;
  public static final int BUTTON_RIGHT = 0x02;
  public static final int BUTTON_MIDDLE = 0x04;

  private static final int UHID_DESTROY = 1;
  private static final int UHID_GET_REPORT = 9;
  private static final int UHID_GET_REPORT_REPLY = 10;
  private static final int UHID_CREATE2 = 11;
  private static final int UHID_INPUT2 = 12;
  private static final int UHID_SET_REPORT = 13;
  private static final int UHID_SET_REPORT_REPLY = 14;

  // sizeof(struct uhid_event) = 4 (type) + 4376 (uhid_create2_req) = 4380 bytes (__packed__)
  private static final int UHID_EVENT_SIZE = 4380;
  private static final int REPORT_SIZE = 7;
  private static final short BUS_USB = 0x0003;
  private static final int VENDOR_ID = 0x18D1;
  private static final int PRODUCT_ID = 0x4EEA;
  private static final int VERSION = 0x0100;

  // Standard USB HID Relative Mouse Report Descriptor:
  // Byte 0: Buttons (3 bits: Left/Right/Middle + 5 padding bits)
  // Byte 1..2: Relative X (signed 16-bit LE, -32767..32767)
  // Byte 3..4: Relative Y (signed 16-bit LE, -32767..32767)
  // Byte 5: Vertical Wheel (signed 8-bit, -127..127)
  // Byte 6: Horizontal AC Pan (signed 8-bit, -127..127)
  private static final byte[] MOUSE_REPORT_DESC =
      new byte[] {
        0x05, 0x01, // Usage Page (Generic Desktop)
        0x09, 0x02, // Usage (Mouse)
        (byte) 0xA1, 0x01, // Collection (Application)
        0x09, 0x01, //   Usage (Pointer)
        (byte) 0xA1, 0x00, //   Collection (Physical)
        0x05, 0x09, //     Usage Page (Button)
        0x19, 0x01, //     Usage Minimum (Button 1 - Left)
        0x29, 0x03, //     Usage Maximum (Button 3 - Middle)
        0x15, 0x00, //     Logical Minimum (0)
        0x25, 0x01, //     Logical Maximum (1)
        (byte) 0x95, 0x03, //     Report Count (3)
        0x75, 0x01, //     Report Size (1)
        (byte) 0x81, 0x02, //     Input (Data, Variable, Absolute)
        (byte) 0x95, 0x01, //     Report Count (1)
        0x75, 0x05, //     Report Size (5)
        (byte) 0x81, 0x01, //     Input (Constant) - padding
        0x05, 0x01, //     Usage Page (Generic Desktop)
        0x09, 0x30, //     Usage (X)
        0x09, 0x31, //     Usage (Y)
        0x16, 0x01, (byte) 0x80, //     Logical Minimum (-32767)
        0x26, (byte) 0xFF, 0x7F, //     Logical Maximum (32767)
        0x75, 0x10, //     Report Size (16)
        (byte) 0x95, 0x02, //     Report Count (2)
        (byte) 0x81, 0x06, //     Input (Data, Variable, Relative)
        0x09, 0x38, //     Usage (Wheel)
        0x15, (byte) 0x81, //     Logical Minimum (-127)
        0x25, 0x7F, //     Logical Maximum (127)
        0x75, 0x08, //     Report Size (8)
        (byte) 0x95, 0x01, //     Report Count (1)
        (byte) 0x81, 0x06, //     Input (Data, Variable, Relative)
        0x05, 0x0C, //     Usage Page (Consumer)
        0x0A, 0x38, 0x02, //     Usage (AC Pan)
        0x15, (byte) 0x81, //     Logical Minimum (-127)
        0x25, 0x7F, //     Logical Maximum (127)
        0x75, 0x08, //     Report Size (8)
        (byte) 0x95, 0x01, //     Report Count (1)
        (byte) 0x81, 0x06, //     Input (Data, Variable, Relative)
        (byte) 0xC0, //   End Collection (Physical)
        (byte) 0xC0 // End Collection (Application)
      };

  private final Object writeLock = new Object();
  private ParcelFileDescriptor pfd;
  private FileOutputStream outputStream;
  private Thread readerThread;
  private volatile boolean open = false;
  private final byte[] lastReport = new byte[REPORT_SIZE];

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
      readerThread = new Thread(() -> readLoop(inputStream), "ExDP-UHID-Mouse-Reader");
      readerThread.setDaemon(true);
      readerThread.start();
      Log.i(TAG, "Opened virtual USB HID mouse via /dev/uhid (" + DEVICE_PHYS + ")");
      return true;
    } catch (Throwable e) {
      Log.w(TAG, "Failed to open /dev/uhid mouse: " + e.getMessage());
      close();
      return false;
    }
  }

  public boolean isOpen() {
    return open && outputStream != null;
  }

  public boolean sendReport(int buttons, int dx, int dy, int vWheel, int hWheel) {
    if (!open || outputStream == null) {
      return false;
    }
    int clampedDx = Math.max(-32767, Math.min(32767, dx));
    int clampedDy = Math.max(-32767, Math.min(32767, dy));
    int clampedV = Math.max(-127, Math.min(127, vWheel));
    int clampedH = Math.max(-127, Math.min(127, hWheel));

    byte[] ev = new byte[UHID_EVENT_SIZE];
    ByteBuffer bb = ByteBuffer.wrap(ev).order(ByteOrder.LITTLE_ENDIAN);
    bb.putInt(0, UHID_INPUT2);
    bb.putShort(4, (short) REPORT_SIZE);
    bb.put(6, (byte) (buttons & 0x07));
    bb.putShort(7, (short) clampedDx);
    bb.putShort(9, (short) clampedDy);
    bb.put(11, (byte) clampedV);
    bb.put(12, (byte) clampedH);

    synchronized (writeLock) {
      if (!open || outputStream == null) {
        return false;
      }
      try {
        outputStream.write(ev);
        outputStream.flush();
        System.arraycopy(ev, 6, lastReport, 0, REPORT_SIZE);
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
        byte[] release = new byte[UHID_EVENT_SIZE];
        ByteBuffer rbb = ByteBuffer.wrap(release).order(ByteOrder.LITTLE_ENDIAN);
        rbb.putInt(0, UHID_INPUT2);
        rbb.putShort(4, (short) REPORT_SIZE);

        byte[] destroy = new byte[UHID_EVENT_SIZE];
        ByteBuffer dbb = ByteBuffer.wrap(destroy).order(ByteOrder.LITTLE_ENDIAN);
        dbb.putInt(0, UHID_DESTROY);

        synchronized (writeLock) {
          outputStream.write(release);
          outputStream.flush();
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
        if (type == UHID_GET_REPORT && n >= 8) {
          replyGetReport(bb.getInt(4));
        } else if (type == UHID_SET_REPORT && n >= 8) {
          replySetReport(bb.getInt(4));
        }
      } catch (Throwable e) {
        if (open) {
          Log.w(TAG, "UHID mouse read loop ended: " + e.getMessage());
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
    bb.putShort(10, (short) REPORT_SIZE);
    synchronized (writeLock) {
      if (!open || outputStream == null) return;
      try {
        System.arraycopy(lastReport, 0, ev, 12, REPORT_SIZE);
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
    bb.putShort(260, (short) MOUSE_REPORT_DESC.length);
    bb.putShort(262, BUS_USB);
    bb.putInt(264, VENDOR_ID);
    bb.putInt(268, PRODUCT_ID);
    bb.putInt(272, VERSION);
    bb.putInt(276, 0);
    System.arraycopy(MOUSE_REPORT_DESC, 0, ev, 280, MOUSE_REPORT_DESC.length);
    return ev;
  }

  private static void putCString(byte[] dst, int offset, int maxLen, String value) {
    byte[] raw = value.getBytes(StandardCharsets.UTF_8);
    int len = Math.min(raw.length, maxLen - 1);
    System.arraycopy(raw, 0, dst, offset, len);
    dst[offset + len] = 0;
  }
}
