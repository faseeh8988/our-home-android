# Keep JavaScript bridge methods visible to WebView.
-keepclassmembers class com.ourhome.family.MainActivity$AppBridge {
    @android.webkit.JavascriptInterface <methods>;
}
