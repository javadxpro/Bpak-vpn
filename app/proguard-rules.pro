# WireGuard tunnel AAR uses JNI method names and a private static future that
# the single VpnService coordinates by reflection. Minification is currently
# disabled for both build types, but keep these names if it is ever enabled.
-keep class com.wireguard.** { *; }
-keepclassmembers class com.wireguard.android.backend.GoBackend {
    private static com.wireguard.android.backend.GoBackend$GhettoCompletableFuture vpnService;
    private static native java.lang.String wgGetConfig(int);
    private static native int wgGetSocketV4(int);
    private static native int wgGetSocketV6(int);
    private static native void wgTurnOff(int);
    private static native int wgTurnOn(java.lang.String, int, java.lang.String);
    private static native java.lang.String wgVersion();
}
-keep class com.wireguard.android.backend.GoBackend$GhettoCompletableFuture { *; }
