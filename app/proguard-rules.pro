# The YouTube iframe bridge is reached reflectively by the WebView JavaScript runtime:
# keep the class itself (its name is irrelevant to the JS side, but R8 must not drop it)
# and the annotated methods.
-keep class com.tvdroid17.TrailerWebView$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
