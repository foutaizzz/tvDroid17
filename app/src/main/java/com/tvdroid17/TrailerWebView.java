package com.tvdroid17;

import android.content.Context;
import android.graphics.Color;
import android.util.Log;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;

/** Small, non-focusable YouTube IFrame surface used only while a detail card is selected. */
final class TrailerWebView extends WebView {
    interface Listener {
        void onReady();
        void onPlaying();
        void onEnded();
        void onUnavailable(String reason);
    }

    private static final String TAG = "TrailerWebView";
    // Keep the embedding page distinct from YouTube itself; YouTube rejects a youtube.com page
    // embedding another youtube.com player (player error 152).
    private static final String APP_ORIGIN = "https://com.tvdroid17";
    private final String nonce = java.util.UUID.randomUUID().toString().replace("-", "");
    private Listener listener;
    private boolean terminal;

    TrailerWebView(Context context, String videoId, Listener listener) {
        super(context);
        this.listener = listener;
        setBackgroundColor(Color.BLACK);
        setFocusable(false);
        setFocusableInTouchMode(false);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        setOverScrollMode(View.OVER_SCROLL_NEVER);
        setVerticalScrollBarEnabled(false);
        setHorizontalScrollBarEnabled(false);
        WebSettings settings = getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setSupportMultipleWindows(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        // The surface only ever loads a fixed YouTube player: no files, no other origins, no cache.
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        // No YouTube account cookie or tracker is kept on the television.
        android.webkit.CookieManager.getInstance().setAcceptCookie(false);
        android.webkit.CookieManager.getInstance().removeAllCookies(null);
        setWebChromeClient(new WebChromeClient());
        // The page never navigates top-level: refuse every main-frame navigation and every
        // certificate error instead of silently following them.
        setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return true;
            }
            @Override public void onReceivedSslError(WebView view, SslErrorHandler handler,
                    android.net.http.SslError error) {
                handler.cancel();
            }
        });
        // The bridge only answers to calls carrying this load's nonce, so the embedded player
        // iframe (a different origin that cannot read the parent page) cannot drive it.
        addJavascriptInterface(new Bridge(nonce), "TrailerBridge");
        loadDataWithBaseURL(APP_ORIGIN + "/", html(videoId, nonce), "text/html", "UTF-8", null);
    }

    private static String html(String videoId, String nonce) {
        // IDs have already been validated by TrailerClient; keep the HTML value narrowly constrained.
        String id = videoId.replaceAll("[^A-Za-z0-9_-]", "");
        return "<!doctype html><html><head><meta name=\"viewport\" content=\"width=device-width,height=device-height,initial-scale=1,maximum-scale=1,user-scalable=no\">"
                + "<style>*{box-sizing:border-box}html,body,#player{position:fixed;inset:0;margin:0;padding:0;width:100%;height:100%;overflow:hidden;background:#000;border:0}"
                + "iframe{position:absolute;inset:0;width:100%;height:100%;border:0}</style></head><body>"
                + "<div id=\"player\"></div><script>var NONCE='" + nonce + "';var tag=document.createElement('script');tag.src='https://www.youtube.com/iframe_api';"
                + "document.head.appendChild(tag);var player;"
                // The picture must not start sharp and turn pixellised a few seconds later: the
                // quality is fixed to what the connection of this television holds, and the
                // player is not allowed to lower it on its own.
                + "var QUALITY='medium';function onYouTubeIframeAPIReady(){player=new YT.Player('player',{width:'100%',height:'100%',"
                + "videoId:'" + id + "',playerVars:{autoplay:0,controls:0,disablekb:1,fs:0,playsinline:1,rel:0,cc_load_policy:0,iv_load_policy:3,autohide:1,"
                // hl asks YouTube for the French audio track when the video carries one.
                + "hl:'fr',origin:'" + APP_ORIGIN + "'},"
                + "events:{onReady:function(e){e.target.cueVideoById('" + id + "',0,true);"
                + "e.target.setPlaybackQuality(QUALITY);TrailerBridge.ready(NONCE);},"
                + "onPlaybackQualityChange:function(e){var q=e.target.getPlaybackQuality();"
                + "if(q&&q!==QUALITY)e.target.setPlaybackQuality(QUALITY);},"
                + "onStateChange:function(e){"
                + "if(e.data===YT.PlayerState.PLAYING)TrailerBridge.state(1,NONCE);else if(e.data===YT.PlayerState.ENDED)TrailerBridge.state(0,NONCE);},"
                + "onError:function(e){TrailerBridge.error('youtube_'+e.data,NONCE);},onAutoplayBlocked:function(){TrailerBridge.error('autoplay_blocked',NONCE);}}});}</script></body></html>";
    }

    void release() {
        terminal = true;
        listener = null;
        stopLoading();
        loadUrl("about:blank");
        removeJavascriptInterface("TrailerBridge");
        setWebChromeClient(null);
        setWebViewClient(null);
        clearCache(true);
        android.webkit.CookieManager.getInstance().removeAllCookies(null);
        android.webkit.CookieManager.getInstance().flush();
        destroy();
    }

    void startPlayback() {
        if (terminal) return;
        evaluateJavascript("if(player){player.setVolume(100);player.playVideo();}", null);
    }

    private final class Bridge {
        private final String expected;

        Bridge(String nonce) {
            expected = nonce;
        }

        /** Calls without this load's nonce (e.g. from the embedded player iframe) are ignored. */
        private boolean accepted(String token) {
            return expected != null && expected.equals(token);
        }

        @JavascriptInterface public void ready(String token) {
            if (!accepted(token)) return;
            post(() -> {
                if (terminal || listener == null) return;
                listener.onReady();
            });
        }

        @JavascriptInterface public void state(int state, String token) {
            if (!accepted(token)) return;
            post(() -> {
                if (terminal || listener == null) return;
                if (state == 1) listener.onPlaying();
                else if (state == 0) listener.onEnded();   // BUFFERING/CUED/PAUSED must not end the trailer
            });
        }

        @JavascriptInterface public void error(String reason, String token) {
            if (!accepted(token)) return;
            Log.w(TAG, "Trailer unavailable: " + reason);
            post(() -> {
                if (terminal || listener == null) return;
                terminal = true;
                listener.onUnavailable(reason);
            });
        }
    }
}
