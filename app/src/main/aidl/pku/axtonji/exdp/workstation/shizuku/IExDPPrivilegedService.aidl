package pku.axtonji.exdp.workstation.shizuku;

import android.os.ParcelFileDescriptor;

interface IExDPPrivilegedService {

    void destroy() = 16777114; // destroy method defined by Shizuku server

    void exit() = 1; // exit method defined by user

    void fetchLogs(in ParcelFileDescriptor sink) = 2;

    String dumpInput() = 3;

    void setScreenPower(int powerMode) = 4;

    void startListenVolumeKey() = 5;

    void stopListenVolumeKey() = 6;

    void startListenVolumeKeyRemote() = 7;

    boolean setAppCompatOverride(String packageName, String changeName, boolean enabled) = 8;

    String getAppCompatFlags(String packageName) = 9;

    void forceStopPackage(String packageName) = 10;

    boolean setExternalStatusBarFlush(boolean enabled) = 11;

    boolean isExternalStatusBarFlushActive() = 12;

    String getExternalStatusBarOverlayStatus() = 13;

    boolean installExternalStatusBarOverlay(String sysUiApkPath, String fwApkPath) = 14;

    boolean removeExternalStatusBarOverlay() = 15;

    boolean openVirtualKeyboard() = 16;

    boolean sendVirtualKeyboardReport(int modifiers, in byte[] keys) = 17;

    void closeVirtualKeyboard() = 18;

    boolean isVirtualKeyboardOpen() = 19;

    boolean setSystemNavLock(boolean locked) = 20;

    String captureDisplayScreenshot(int logicalDisplayId) = 21;

    boolean expandStatusBar(boolean settings) = 22;

    boolean openVirtualMouse() = 23;

    boolean sendVirtualMouseReport(int buttons, int dx, int dy, int vWheel, int hWheel) = 24;

    void closeVirtualMouse() = 25;

    boolean isVirtualMouseOpen() = 26;
}
