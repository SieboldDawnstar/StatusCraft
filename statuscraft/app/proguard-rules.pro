# Keep class, method, and line-number metadata readable for open-source crash reports
# while still getting R8 dead-code shrinking, resource shrinking, and bytecode optimizations.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations

# Shizuku API, provider, and Binder AIDL interfaces
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keepclassmembers class * extends android.os.IInterface { *; }

# Shizuku instantiates ShellUserService by class name via reflection in the Shizuku daemon process
-keep class dev.statuscraft.oneui9.shizuku.ShellUserService { *; }
