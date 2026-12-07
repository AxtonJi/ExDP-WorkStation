-dontobfuscate

# Shizuku UserService (instantiated by Shizuku in a separate process by name)
-keep class pku.axtonji.exdp.workstation.shizuku.UserService { *; }
-keep class pku.axtonji.exdp.workstation.shizuku.IExDPPrivilegedService { *; }
-keep class pku.axtonji.exdp.workstation.shizuku.IExDPPrivilegedService$Stub { *; }

# AIDL generated
-keep class * implements android.os.IInterface { *; }

-keep class pku.axtonji.exdp.workstation.** extends android.os.Binder { *; }

# Shizuku
-keep class rikka.shizuku.** { *; }
