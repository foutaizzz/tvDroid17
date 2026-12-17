# The YouTube iframe bridge is reached reflectively by the WebView JavaScript runtime.
-keepclassmembers class com.tvdroid17.TrailerWebView$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
