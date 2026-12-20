# Keep apksig classes (it is used via reflection-free direct calls, but keep rules are cheap).
-keep class com.android.apksig.** { *; }
-dontwarn com.android.apksig.**
