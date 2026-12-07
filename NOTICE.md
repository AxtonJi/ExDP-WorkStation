# ExDP WorkStation (Android External Display WorkStation) License & Attribution Notice

**ExDP WorkStation** (`Android External Display WorkStation`, `pku.axtonji.exdp.workstation`) by **pku.axtonji** is distributed under the **GNU General Public License v3.0 (GPL-3.0)**.

## Acknowledgments & Upstream Licenses

1. **android-display-extend (`jqssun/android-display-extend`)**
   - License: GNU General Public License v3.0 (GPL-3.0)
   - Role: Core multi-display management, Shizuku privileged IPC, resolution/DPI/FPS/rotation control, physical input binding, managed virtual display, and built-in screen power control.

2. **GlassPad / DeskPad (`joe2643/glasspad`)**
   - License: MIT License (compatible with GPL-3.0)
   - Role: Libinput adaptive pointer acceleration curve (`PointerAccel.java`), laptop-grade multi-touch gesture recognizer (`GlassGestureRecognizer.java`), and client-side accidental-touch lock gate (`LockController.java`).

3. **Shizuku (`RikkaApps/Shizuku`)**
   - License: Apache License 2.0 (compatible with GPL-3.0)
   - Role: Privileged Binder IPC bridge supporting both Root (UID 0) and ADB (UID 2000) modes.

4. **Additional Technical References**
   - `SecondScreen` (Braden Farmer), `connect-screen` (Tao Wen), and `scrcpy` (Genymobile) for Android display and hardware screen-off API references.

5. **ExDP WorkStation Original Modules**
   - License: GPL-3.0
   - Role: Gyroscope Air-Mouse pointer driver (`AirMouseController.java`), 60fps live Direct Touch mirror (`ExternalDisplayMirror.java`), Pure Fullscreen Trackpad mode, ADB/Accessibility multi-tier compatibility layer, Material Design 3 Expressive UI, external display running-apps sheet (`ExternalAppsBottomSheet.java`), quick display scale sheet (`DisplayScaleBottomSheet.java`), and phone keyboard relay (`KeyboardRelayDialog.java`).
