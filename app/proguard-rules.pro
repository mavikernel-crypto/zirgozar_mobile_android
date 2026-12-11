# Zirgozar Mobile v11.3 (maviamin) — Safe R8 / ProGuard Rules

# Keep WebView @JavascriptInterface methods & bridge class intact
-keepattributes *Annotation*
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class ir.zirgozar.aether.MainActivity$ZirgozarBridge { *; }

# Keep hev-socks5-tunnel JNI native bridge intact (CRITICAL for TUN!)
-keep class hev.htproxy.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Keep Android manifest components
-keep public class ir.zirgozar.aether.MainActivity
-keep public class ir.zirgozar.aether.ZirgozarVpnService
-keep public class ir.zirgozar.aether.ZirgozarTileService
-keep public class ir.zirgozar.aether.ZirgozarWidgetProvider
-keep public class ir.zirgozar.aether.ZirgozarBootReceiver

# Keep ZXing QR Scanner, Biometric, WebKit
-keep class com.journeyapps.barcodescanner.** { *; }
-keep class com.google.zxing.** { *; }
-keep class androidx.biometric.** { *; }
-keep class androidx.webkit.** { *; }

# Suppress harmless optional warnings
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-dontwarn java.lang.invoke.**
