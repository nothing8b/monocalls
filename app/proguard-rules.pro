# MonoCall R8 keep rules (belt-and-suspenders alongside AAPT2 manifest rules)

-keep public class com.example.MainActivity { *; }
-keep public class com.example.service.CallForegroundService { *; }
-keep public class com.example.service.MicTriggerService { *; }
-keep public class com.example.tile.MonoCallTileService { *; }
-keep public class com.example.tile.TileToggleActivity { *; }
-keep public class com.example.telecom.MonoCallConnectionService { *; }
-keep public class com.example.a11y.MonoCallAccessibilityService { *; }

# Keep Telecom endpoint callback interface cleanly on API 34+
-keepclassmembers class * implements android.os.OutcomeReceiver {
    public void onResult(...);
    public void onError(...);
}

# Remove noisy Android Log calls in minified builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
