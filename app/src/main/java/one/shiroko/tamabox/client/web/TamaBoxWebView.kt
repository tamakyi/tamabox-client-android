package one.shiroko.tamabox.client.web

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream

/** WebView 与宿主（Activity/控制器）的交互回调。 */
interface WebHost {
    /** 跨域链接、mailto 等交给系统浏览器/邮件/其他应用。 */
    fun openExternal(uri: Uri)

    /** 网页 <input type="file">：由宿主调起文件选择器，再把结果回调给 WebView。 */
    fun onFileChooser(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams)

    /**
     * 注入脚本拦截到「导出客户端密钥」响应后回调：返回 true 表示密钥已保存。
     * 该方法在 WebView 的 JavaBridge 线程被调用，实现方需自行切主线程/加锁。
     */
    fun onExportedKey(json: String): Boolean

    /** 注入的「客户端设置」入口被点击（在 JavaBridge 线程调用）。 */
    fun onOpenSettings()

    /** 网页触发 http(s) 下载（GET）：由宿主检查旧系统存储权限后入队 DownloadManager。 */
    fun onDownload(url: String, userAgent: String?, contentDisposition: String?, mimeType: String?)

    /** JS blob/data 下载（Base64 内容）：由宿主写入下载目录；在 JavaBridge 线程调用。 */
    fun onSaveBlob(filename: String, mimeType: String, base64: String): Boolean

    /** 下载相关的用户提示（主线程 Toast）。 */
    fun onDownloadMessage(message: String)

    /**
     * 静态资源本地镜像查找：命中返回本地文件，由 shouldInterceptRequest 直接返回，
     * 未命中返回 null 让 WebView 回源。仅在网络线程调用。
     */
    fun resolveLocalAsset(rawUrl: String): File?

    /** 页面加载完成（主线程）：用于在分享提问时向提问框注入预填内容。 */
    fun onPageFinished(url: String?)

    /**
     * 分享提问的临时图片：同源 GET /__tamabox_share_image__?t=<token> 时返回本地压缩后的图片文件。
     * 仅在网络线程调用；未命中返回 null。
     */
    fun resolveTransientAsset(rawUrl: String): File?

    /** 注入的预填脚本执行结果（在 JavaBridge 线程调用）。 */
    fun onPrefillResult(ok: Boolean, message: String?)
}

/**
 * 系统 WebView 封装：
 * - 开启 DOM 存储与 JS，关闭文件访问/混合内容；
 * - 文档开始前注入桌面标记 window.__tbDesktopClient（网页端通知脚本据此隐藏网页铃铛）、
 *   导出拦截脚本、blob 下载桥与原生设置入口；
 * - 外链拦截（仅同源在 WebView 内打开，跨域/mailto 交给系统）；
 * - 文件上传（含多选）、下载（http 走宿主 DownloadManager，blob 走 JS 桥另存）；
 * - 静态资源本地镜像：带 ?v= 且本地已同步的同源 /static/ 请求直接由本地返回。
 */
@SuppressLint("SetJavaScriptEnabled")
class TamaBoxWebView(context: Context, private val host: WebHost) : WebView(context) {
    private var allowedOrigin: String = ""

    private val bridge = ExportBridge()

    init {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        settings.mediaPlaybackRequiresUserGesture = true
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(this@TamaBoxWebView, false)
        }

        addJavascriptInterface(bridge, JS_BRIDGE_NAME)

        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                interceptUrl(request.url)

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                // addDocumentStartJavaScript 不可用时的兜底（可能略晚于页面脚本，仅影响铃铛闪现）。
                try {
                    view.evaluateJavascript(DESKTOP_FLAG_JS, null)
                } catch (_: Exception) {
                    // 页面尚未就绪时忽略
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                host.onPageFinished(url)
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (request.method != "GET") return null
                if (request.requestHeaders?.keys?.any { it.equals("Range", ignoreCase = true) } == true) return null
                host.resolveTransientAsset(request.url.toString())?.let { file ->
                    return runCatching { transientAssetResponse(file) }.getOrNull()
                }
                val file = host.resolveLocalAsset(request.url.toString()) ?: return null
                return runCatching { localAssetResponse(file) }.getOrNull()
            }
        }

        webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams,
            ): Boolean {
                host.onFileChooser(filePathCallback, fileChooserParams)
                return true
            }
        }

        setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                // blob:/data: 走页面捕获脚本 + TamaBoxAndroid.saveBlob；这里不处理。
                return@setDownloadListener
            }
            host.onDownload(url, userAgent, contentDisposition, mimeType)
        }
    }

    /** 为当前站点注册文档开始脚本（每个 origin 一条，重复调用由脚本自身的幂等守卫防重复）。 */
    fun attachServer(server: String) {
        if (server.isEmpty()) return
        val uri = Uri.parse(server)
        val scheme = uri.scheme ?: return
        val host = uri.host ?: return
        val port = if (uri.port != -1) ":${uri.port}" else ""
        val origin = "$scheme://$host$port"
        if (origin == allowedOrigin) return
        allowedOrigin = origin
        val script = DESKTOP_FLAG_JS + EXPORT_HOOK_JS + BLOB_DOWNLOAD_HOOK_JS
        val added = runCatching {
            WebViewCompat.addDocumentStartJavaScript(this, script, setOf(origin))
        }.isSuccess
        if (!added) {
            try {
                WebViewCompat.addDocumentStartJavaScript(this, script, setOf("*"))
            } catch (_: Exception) {
                // 兜底也失败时页面仍可正常使用，仅少一层注入
            }
        }
    }

    private fun interceptUrl(uri: Uri): Boolean {
        return when (uri.scheme?.lowercase()) {
            "http", "https" -> {
                val origin = "${uri.scheme?.lowercase()}://${uri.host}${if (uri.port != -1) ":${uri.port}" else ""}"
                if (allowedOrigin.isNotEmpty() && origin == allowedOrigin) {
                    false // 同源：WebView 内加载（站点自身页面/表单跳转）
                } else {
                    host.openExternal(uri)
                    true
                }
            }
            "mailto" -> {
                host.openExternal(uri)
                true
            }
            "intent" -> {
                try {
                    val intent = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) {
                    // 无效 intent 或目标应用不存在时忽略
                }
                true
            }
            else -> {
                // 拒绝 file:/javascript: 等未知 scheme；about/blob/data 交给 WebView。
                if (uri.scheme?.lowercase() == "about" || uri.scheme?.lowercase() == "blob" || uri.scheme?.lowercase() == "data") {
                    false
                } else {
                    true
                }
            }
        }
    }

    private fun transientAssetResponse(file: File): WebResourceResponse {
        val (mime, charset) = mimeForFile(file.name)
        val headers = mutableMapOf(
            "Cache-Control" to "no-store",
            "X-Content-Type-Options" to "nosniff",
        )
        val stream = FileInputStream(file)
        return WebResourceResponse(mime, charset, 200, "OK", headers, stream)
    }

    private fun localAssetResponse(file: File): WebResourceResponse {
        val (mime, charset) = mimeForFile(file.name)
        val headers = mutableMapOf(
            "Cache-Control" to "public, max-age=31536000, immutable",
            "X-Content-Type-Options" to "nosniff",
        )
        if (charset != null) headers["Content-Type"] = "$mime; charset=$charset"
        val stream = FileInputStream(file)
        return WebResourceResponse(mime, charset, 200, "OK", headers, stream)
    }

    private fun mimeForFile(name: String): Pair<String, String?> {
        return when (name.substringAfterLast('.', "").lowercase()) {
            "css" -> "text/css" to "utf-8"
            "js", "mjs" -> "application/javascript" to "utf-8"
            "json" -> "application/json" to "utf-8"
            "txt" -> "text/plain" to "utf-8"
            "xml" -> "application/xml" to "utf-8"
            "svg" -> "image/svg+xml" to "utf-8"
            "html", "htm" -> "text/html" to "utf-8"
            "png" -> "image/png" to null
            "jpg", "jpeg" -> "image/jpeg" to null
            "webp" -> "image/webp" to null
            "gif" -> "image/gif" to null
            "ico" -> "image/x-icon" to null
            "woff2" -> "font/woff2" to null
            "woff" -> "font/woff" to null
            else -> "application/octet-stream" to null
        }
    }

    inner class ExportBridge {
        @JavascriptInterface
        fun importExportedKey(json: String?): Boolean {
            if (json.isNullOrBlank()) return false
            return host.onExportedKey(json)
        }

        @JavascriptInterface
        fun openSettings() {
            host.onOpenSettings()
        }

        @JavascriptInterface
        fun saveBlob(filename: String?, mimeType: String?, base64: String?): Boolean {
            if (base64.isNullOrEmpty()) return false
            return host.onSaveBlob(filename.orEmpty(), mimeType.orEmpty(), base64)
        }

        @JavascriptInterface
        fun downloadMessage(message: String?) {
            if (!message.isNullOrEmpty()) host.onDownloadMessage(message)
        }

        @JavascriptInterface
        fun prefillResult(ok: Boolean, message: String?) {
            host.onPrefillResult(ok, message)
        }
    }

    companion object {
        const val JS_BRIDGE_NAME = "TamaBoxAndroid"
        const val DESKTOP_FLAG_JS = "window.__tbDesktopClient = true;"

        /**
         * 在「防护设置 → 客户端登录」点「导出客户端密钥」时拦截表单提交：
         * 改用 fetch 读取响应（成功 = JSON 附件，失败 = 303 后 HTML 页面），
         * 把成功响应的 JSON 通过 TamaBoxAndroid 桥交给原生，由原生校验并存入 Keystore。
         * 任何异常都回退原生表单提交，保证网页功能本身不受影响。
         */
        const val EXPORT_HOOK_JS = """(function () {
  if (window.__tbAndroidExportHook) { return; }
  window.__tbAndroidExportHook = true;
  document.addEventListener('submit', function (e) {
    var f = e.target;
    if (!f || !f.matches || !f.matches('form[action^="/user/profile/client-keys/create"]')) { return; }
    e.preventDefault();
    e.stopPropagation();
    fetch(f.action, { method: 'POST', body: new FormData(f), credentials: 'same-origin' })
      .then(function (r) { return r.text().then(function (t) { return { r: r, t: t }; }); })
      .then(function (x) {
        var ct = x.r.headers.get('content-type') || '';
        if (ct.indexOf('application/json') !== -1 && window.TamaBoxAndroid && window.TamaBoxAndroid.importExportedKey(x.t)) {
          return;
        }
        window.location.reload();
      })
      .catch(function () { f.submit(); });
  }, true);

  // 在「设置 → 防护设置 → 客户端登录」小节插入原生设置入口（仅 Android 客户端有 TamaBoxAndroid 桥）。
  // 复用导出表单作为锚点：该表单本就是导出拦截脚本依赖的稳定结构。
  function addNativeSettingsEntry() {
    if (window.__tbAndroidSettingsEntry) { return; }
    var form = document.querySelector('form[action^="/user/profile/client-keys/create"]');
    if (!form) { return; }
    window.__tbAndroidSettingsEntry = true;
    var wrap = document.createElement('div');
    wrap.className = 'uk-margin';
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'uk-button uk-button-default uk-button-small';
    btn.textContent = '客户端设置（后台提醒 / 更新 / 站点管理）';
    btn.addEventListener('click', function () { window.TamaBoxAndroid.openSettings(); });
    wrap.appendChild(btn);
    form.parentNode.insertBefore(wrap, form);
  }
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', addNativeSettingsEntry);
  } else {
    addNativeSettingsEntry();
  }
})();"""

        /**
         * 拦截 blob:/data: 链接的下载（如分享卡：页面把 fetch 结果转成 object URL 再 a.download 点击）。
         * WebView 的 DownloadListener 拿到 blob URL 后 DownloadManager 无法下载，这里在事件捕获阶段
         * 改用 FileReader 读取 Base64 交给原生保存到「下载」目录。
         */
        const val BLOB_DOWNLOAD_HOOK_JS = """(function () {
  if (window.__tbAndroidBlobHook) { return; }
  window.__tbAndroidBlobHook = true;
  var MAX_BYTES = 16 * 1024 * 1024;
  var blobMap = {};
  // 页面常见写法：createObjectURL(blob) → a.click() → 100ms 后 revokeObjectURL。
  // 原生读 Base64 是异步的，若直接 fetch(blob URL) 会撞上 revoke 竞态，这里缓存 Blob 并延迟释放。
  if (window.URL && URL.createObjectURL) {
    var origCreate = URL.createObjectURL.bind(URL);
    var origRevoke = URL.revokeObjectURL.bind(URL);
    URL.createObjectURL = function (blob) {
      var url = origCreate(blob);
      try { blobMap[url] = blob; } catch (e) {}
      return url;
    };
    URL.revokeObjectURL = function (url) {
      setTimeout(function () {
        try { delete blobMap[url]; } catch (e) {}
        try { origRevoke(url); } catch (e) {}
      }, 10000);
    };
  }
  function fail(message) {
    if (window.TamaBoxAndroid && window.TamaBoxAndroid.downloadMessage) {
      window.TamaBoxAndroid.downloadMessage(message);
    }
  }
  function deliver(blob, name) {
    if (!blob || !window.TamaBoxAndroid) { return; }
    if (blob.size > MAX_BYTES) {
      fail('文件超过 16 MB，请在浏览器中打开站点下载。');
      return;
    }
    var reader = new FileReader();
    reader.onload = function () {
      var s = String(reader.result || '');
      var i = s.indexOf(',');
      if (i < 0) { fail('下载文件失败，请重试。'); return; }
      window.TamaBoxAndroid.saveBlob(name, blob.type || '', s.substring(i + 1));
    };
    reader.onerror = function () { fail('读取下载文件失败，请重试。'); };
    reader.readAsDataURL(blob);
  }
  document.addEventListener('click', function (e) {
    var el = e.target;
    while (el && el !== document && !(el.tagName === 'A')) { el = el.parentNode; }
    if (!el || el.tagName !== 'A') { return; }
    var href = el.getAttribute('href') || '';
    if (href.indexOf('blob:') !== 0 && href.indexOf('data:') !== 0) { return; }
    e.preventDefault();
    e.stopImmediatePropagation();
    var name = el.getAttribute('download') || 'download';
    if (href.indexOf('blob:') === 0 && blobMap[href]) {
      deliver(blobMap[href], name);
      return;
    }
    fetch(el.href)
      .then(function (r) { return r.blob(); })
      .then(function (blob) { deliver(blob, name); })
      .catch(function () { fail('下载文件失败，请重试。'); });
  }, true);
})();"""

        /**
         * 分享/选中文本提问：页面加载完成后把分享的文字与图片填进提问框（#form）。
         * 图片经同源临时地址 /__tamabox_share_image__ 由 shouldInterceptRequest 提供，
         * 避免大 Base64 走 evaluateJavascript 触发 Binder 传输上限。
         * 结果通过 TamaBoxAndroid.prefillResult 回调原生（清临时文件 / 失败提示）。
         */
        fun buildSharePrefillJs(text: String, imageUrl: String?, imageName: String): String {
            val textLit = JSONObject.quote(text)
            val imgLit = if (imageUrl.isNullOrEmpty()) "''" else JSONObject.quote(imageUrl)
            val nameLit = JSONObject.quote(imageName.ifEmpty { "shared-image.jpg" })
            return """(function(){
  if (window.__tbSharePrefillRunning) { return; }
  window.__tbSharePrefillRunning = true;
  var TEXT = $textLit;
  var IMG = $imgLit;
  var NAME = $nameLit;
  var tries = 0;
  function finish(ok, msg) {
    window.__tbSharePrefillRunning = false;
    try {
      if (window.TamaBoxAndroid && TamaBoxAndroid.prefillResult) {
        TamaBoxAndroid.prefillResult(!!ok, msg || '');
      }
    } catch (e) {}
  }
  function apply() {
    var ta = document.querySelector('#form textarea[name="content"]');
    if (!ta) { return false; }
    if (TEXT) {
      ta.value = TEXT;
      try { ta.dispatchEvent(new Event('input', { bubbles: true })); } catch (e) {}
    }
    if (IMG) {
      fetch(IMG, { credentials: 'same-origin' }).then(function (r) {
        if (!r.ok) { throw new Error('http ' + r.status); }
        return r.blob();
      }).then(function (blob) {
        var input = document.querySelector('#form input[type="file"][data-tb-img-uploader]');
        if (input) {
          try {
            var dt = new DataTransfer();
            dt.items.add(new File([blob], NAME, { type: blob.type || 'image/jpeg' }));
            input.files = dt.files;
            input.dispatchEvent(new Event('change', { bubbles: true }));
          } catch (e) {}
        }
        finish(true, '');
      }).catch(function () { finish(false, '图片载入失败，请手动添加图片。'); });
    } else {
      finish(true, '');
    }
    try { ta.scrollIntoView({ block: 'center' }); } catch (e) {}
    try { ta.focus({ preventScroll: true }); } catch (e) {}
    return true;
  }
  (function wait() {
    if (apply()) { return; }
    if (++tries > 25) { finish(false, '未找到提问框，该站点可能已关闭提问。'); return; }
    setTimeout(wait, 200);
  })();
})();"""
        }
    }
}
