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
}
