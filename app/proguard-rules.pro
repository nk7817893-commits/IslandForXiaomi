# Keep AccessibilityService, NotificationListenerService, ForegroundService & Receivers
-keep class com.aircapsule.hyperos.service.** { *; }
-keep class com.aircapsule.hyperos.receiver.** { *; }

# Keep reflective hotspot state helpers if used
-keepclassmembers class android.net.wifi.WifiManager {
    public int getWifiApState();
}
-keepclassmembers class android.net.ConnectivityManager {
    public void stopTethering(int);
}
