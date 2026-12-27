package top.aryun.cloudmusic.ui.components

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import top.aryun.cloudmusic.core.anime.AnimeRuleEngine
import java.util.concurrent.atomic.AtomicReference

/** WebView 解析出的播放地址。 */
data class ResolvedVideo(
    val url: String,
    val mimeType: String?,
)

/**
 * 用隐藏 WebView 打开剧集页，拦截 m3u8/mp4 请求，并注入脚本捕获 fetch/XHR 与 video 标签。
 * 对应 Kazumi 的 WebViewVideoSourceService：页面自己播放器发出的媒体请求会被抓到。
 */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun AnimeVideoResolver(
    episodeUrl: String,
    onResolved: (ResolvedVideo) -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val currentOnResolved by rememberUpdatedState(onResolved)
    val currentOnError by rememberUpdatedState(onError)
    val webView = remember(episodeUrl) {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(1, 1)
            setBackgroundColor(Color.TRANSPARENT)
        }
    }
    val deferred = remember(episodeUrl) { CompletableDeferred<ResolvedVideo>() }
    val best = remember(episodeUrl) { AtomicReference<ResolvedVideo?>(null) }

    DisposableEffect(webView) {
        onDispose {
            runCatching {
                webView.stopLoading()
                webView.loadUrl("about:blank")
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView.destroy()
            }
        }
    }

    LaunchedEffect(episodeUrl) {
        val handler = Handler(Looper.getMainLooper())
        var delivered = false
        fun deliver(video: ResolvedVideo) {
            if (delivered) return
            delivered = true
            deferred.complete(video)
        }
        fun consider(url: String, fromRange: Boolean = false) {
            if (url.isBlank()) return
            if (url.startsWith("blob:") || url.startsWith("data:")) return
            val lower = url.lowercase()
            if (lower.contains("googleads") || lower.contains("googlesyndication") ||
                lower.contains("doubleclick") || lower.contains("adtrafficquality")
            ) return
            val isHls = lower.substringBefore('?').substringBefore('#').contains(".m3u8")
            val isMp4 = lower.substringBefore('?').substringBefore('#').contains(".mp4")
            if (!isHls && !isMp4 && !fromRange) return
            val video = ResolvedVideo(
                url = if (url.startsWith("//")) "https:$url" else url,
                mimeType = when {
                    isHls -> "application/x-mpegURL"
                    isMp4 -> "video/mp4"
                    else -> null
                },
            )
            if (isHls) {
                deliver(video)
            } else {
                // 给 HLS 清单留一点时间；很多站点会先请求一个 MP4 广告/预加载，再请求 m3u8。
                if (best.get() == null) {
                    best.set(video)
                    handler.postDelayed({
                        if (best.get() === video && !delivered && video.url == best.get()?.url) {
                            deliver(video)
                        }
                    }, 1200)
                }
            }
        }
        fun onJsUrl(url: String) {
            val fixed = if (url.startsWith("//")) "https:$url" else url
            consider(fixed, fromRange = false)
        }

        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        settings.loadsImagesAutomatically = false
        settings.blockNetworkImage = true
        settings.cacheMode = WebSettings.LOAD_NO_CACHE
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.userAgentString = AnimeRuleEngine.DEFAULT_UA
        settings.allowFileAccess = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true

        webView.addJavascriptInterface(object {
            @JavascriptInterface
            fun onVideo(url: String, method: String) {
                onJsUrl(url)
            }

            @JavascriptInterface
            fun log(message: String) {
                // 日志不向外发，只保留空实现，避免页面因缺少方法报错。
            }
        }, "YuefanBox")
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                view?.evaluateJavascript(HOOK_JS, null)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                view?.evaluateJavascript(HOOK_JS, null)
                view?.evaluateJavascript(SCAN_JS, null)
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?,
            ): WebResourceResponse? {
                val url = request?.url?.toString().orEmpty()
                val lower = url.lowercase()
                if (lower.contains("googleads") || lower.contains("googlesyndication") ||
                    lower.contains("doubleclick")
                ) return null
                val path = lower.substringBefore('?').substringBefore('#')
                if (path.endsWith(".m3u8")) {
                    consider(url)
                } else if (path.endsWith(".mp4")) {
                    consider(url)
                } else {
                    val range = request?.requestHeaders?.get("Range")
                        ?: request?.requestHeaders?.get("range")
                    if (range?.startsWith("bytes=") == true &&
                        !path.endsWith(".js") && !path.endsWith(".css") &&
                        !path.endsWith(".html") && !path.endsWith(".json") &&
                        !path.endsWith(".png") && !path.endsWith(".jpg") &&
                        !path.endsWith(".jpeg") && !path.endsWith(".gif") &&
                        !path.endsWith(".svg") && !path.endsWith(".woff") &&
                        !path.endsWith(".woff2") && !path.endsWith(".wasm")
                    ) {
                        consider(url, fromRange = true)
                    }
                }
                return null
            }
        }
        webView.loadUrl(episodeUrl)
        val result = withTimeoutOrNull(45_000) { deferred.await() }
        handler.removeCallbacksAndMessages(null)
        if (result != null) {
            currentOnResolved(result)
        } else {
            currentOnError("未能解析视频源，请换一个片源或剧集")
        }
    }

    Box(Modifier.size(1.dp)) {
        // 给页面一个正常手机视口，但透明且不占布局，避免部分站点因 1x1 视口不初始化播放器。
        AndroidView(
            factory = { webView },
            modifier = Modifier
                .requiredSize(360.dp, 640.dp)
                .alpha(0f),
        )
    }
}

private const val HOOK_JS = """
(function () {
  if (window.__yuefanHooked) return;
  window.__yuefanHooked = true;
  function isAd(u) {
    var s = String(u || '').toLowerCase();
    return s.indexOf('googleads') >= 0 || s.indexOf('googlesyndication') >= 0 ||
      s.indexOf('doubleclick') >= 0 || s.indexOf('adtrafficquality') >= 0;
  }
  function isMedia(u) {
    if (!u) return false;
    var s = String(u).toLowerCase();
    if (isAd(s)) return false;
    return s.indexOf('.m3u8') >= 0 || s.indexOf('.mp4') >= 0 || s.indexOf('.flv') >= 0;
  }
  function report(u, method) {
    try {
      if (!u || isAd(u)) return;
      var s = String(u);
      if (s.indexOf('blob:') === 0 || s.indexOf('data:') === 0) return;
      if (s.indexOf('http') !== 0 && s.indexOf('//') !== 0) return;
      window.YuefanBox.onVideo(s, method || 'GET');
    } catch (e) {}
  }
  try {
    var oldFetch = window.fetch;
    if (oldFetch) {
      window.fetch = function (input, init) {
        var url = typeof input === 'string' ? input : (input && input.url);
        if (isMedia(url)) report(url, (init && init.method) || 'GET');
        return oldFetch.apply(this, arguments).then(function (resp) {
          try {
            var ct = resp.headers ? resp.headers.get('content-type') : '';
            if (isMedia(url) || (ct && (ct.indexOf('mpegurl') >= 0 || ct.indexOf('video/') >= 0))) {
              report(url, 'GET');
            }
          } catch (e) {}
          return resp;
        });
      };
    }
  } catch (e) {}
  try {
    var oldOpen = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function (method, url) {
      this.__yuefanUrl = url;
      return oldOpen.apply(this, arguments);
    };
    var oldSend = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.send = function () {
      this.addEventListener('load', function () {
        try {
          var url = this.responseURL || this.__yuefanUrl;
          if (isMedia(url)) report(url, 'GET');
          if (this.responseText && this.responseText.substring(0, 7) === '#EXTM3U') report(url, 'GET');
        } catch (e) {}
      });
      return oldSend.apply(this, arguments);
    };
  } catch (e) {}
  function scanVideos() {
    try {
      var vids = document.querySelectorAll('video');
      for (var i = 0; i < vids.length; i++) {
        var v = vids[i];
        if (v.src && v.src.indexOf('http') === 0) report(v.src, 'GET');
        var ss = v.querySelectorAll('source');
        for (var j = 0; j < ss.length; j++) if (ss[j].src) report(ss[j].src, 'GET');
      }
    } catch (e) {}
    try {
      var iframes = document.querySelectorAll('iframe');
      for (var k = 0; k < iframes.length; k++) {
        try {
          var w = iframes[k].contentWindow;
          if (!w) continue;
          var vs = w.document.querySelectorAll('video');
          for (var m = 0; m < vs.length; m++) if (vs[m].src) report(vs[m].src, 'GET');
        } catch (e) {}
      }
    } catch (e) {}
  }
  setInterval(scanVideos, 1200);
  scanVideos();
})();
"""

private const val SCAN_JS = """
(function () {
  try {
    var entries = performance.getEntriesByType('resource') || [];
    for (var i = 0; i < entries.length; i++) {
      var n = entries[i].name || '';
      var s = n.toLowerCase();
      if (s.indexOf('.m3u8') >= 0 || s.indexOf('.mp4') >= 0) window.YuefanBox.onVideo(n, 'GET');
    }
  } catch (e) {}
  try {
    var vids = document.querySelectorAll('video');
    for (var j = 0; j < vids.length; j++) {
      var v = vids[j];
      if (v.src && v.src.indexOf('http') === 0) window.YuefanBox.onVideo(v.src, 'GET');
      var ss = v.querySelectorAll('source');
      for (var k = 0; k < ss.length; k++) if (ss[k].src) window.YuefanBox.onVideo(ss[k].src, 'GET');
    }
  } catch (e) {}
})();
"""
