// 新提问浏览器桌面通知：登录用户在任意页面均可通过顶栏铃铛开启。
//
// 基线与去重放在 localStorage：
//   - 首次轮询不带 after，仅记录 latest_id 作为基线（避免把历史提问当新通知弹出来）；
//   - 之后带 after=<上次 latest_id>（0 也合法，表示之前没有任何提问）；
//   - 服务端返回 count>0 时弹浏览器 Notification，点击通知跳转到对应提问。
// 桌面客户端 WebView 内由客户端原生轮询接管（window.__tbDesktopClient），这里直接跳过避免重复弹窗。
(function () {
  var cfg = window.TB_NOTIFY_CONFIG;
  var toggles = document.querySelectorAll('[data-tb-notify-toggle]');
  var banner = document.getElementById('tb-notify-banner');

  if (window.__tbDesktopClient) {
    document.querySelectorAll('[data-tb-notify-ui], #tb-notify-banner').forEach(function (el) {
      el.style.display = 'none';
    });
    return;
  }
  if (!cfg || !cfg.endpoint) return;

  var i18n = cfg.i18n || {};
  var supported = typeof window.Notification === 'function';

  function storageGet(k) {
    try { return window.localStorage.getItem(k); } catch (e) { return null; }
  }
  function storageSet(k, v) {
    try { window.localStorage.setItem(k, v); } catch (e) {}
  }
  function toast(msg, status, timeout) {
    if (!msg) return;
    if (window.UIkit && window.UIkit.notification) {
      var opts = { message: msg, pos: 'top-center', timeout: timeout || 2600 };
      if (status) opts.status = status;
      window.UIkit.notification(opts);
      return;
    }
    if (status === 'danger') alert(msg);
  }
  function toastError(msg) {
    toast(msg, 'danger', 5000);
  }

  var enabled = supported && window.Notification.permission === 'granted' && storageGet('tb_notify_enabled') !== '0';
  var lastKey = 'tb_notify_last_' + (cfg.key || 'user');
  var hasLast = storageGet(lastKey) !== null;
  var timer = null;
  var polling = false;
  var es = null;
  var useSSE = !!cfg.sseEndpoint && typeof window.EventSource === 'function';
  var baselineLoading = false;
  var sseRetryTimer = null;
  var sseRetryDelay = 2000;
  var SSE_RETRY_MAX_MS = 60000;

  function updateControls() {
    var title = enabled ? (i18n.bellDisable || '') : (i18n.bellEnable || '');
    toggles.forEach(function (el) {
      el.title = title;
      el.setAttribute('aria-label', title);
      el.setAttribute('aria-pressed', enabled ? 'true' : 'false');
      if (el.id === 'tb-notify-toggle' || el.id === 'notify-toggle-mobile') {
        el.style.color = enabled ? 'var(--tb-primary)' : '';
      } else if (el.hasAttribute('data-tb-notify-label')) {
        el.textContent = enabled ? (i18n.disableBtn || '') : (i18n.enableBtn || '');
      }
    });
    if (banner) {
      var dismissed = storageGet('tb_notify_banner_dismissed') === '1';
      var show = supported && !enabled && window.Notification.permission === 'default' && !dismissed;
      banner.hidden = !show;
    }
  }

  function showQuestionNotification(data) {
    if (!supported || window.Notification.permission !== 'granted') return;
    var latest = data.latest || {};
    var content = latest.content || '';
    var prefix;
    if (Number(data.count) > 1) {
      prefix = (i18n.newQuestions || '%d').replace('%d', String(data.count));
    } else if (latest.is_private) {
      prefix = i18n.newQuestionPrivate || '';
    } else {
      prefix = i18n.newQuestion || '';
    }
    try {
      var n = new window.Notification(i18n.title || document.title, {
        body: prefix + content,
        icon: cfg.icon || undefined,
        tag: 'tb-question-' + (latest.id || '')
      });
      n.onclick = function () {
        try { window.focus(); } catch (e) {}
        if (latest.link) window.location.href = latest.link;
        try { n.close(); } catch (e) {}
      };
    } catch (e) {}
  }

  function applySummary(data) {
    if (!data) return;
    var latestID = Number(data.latest_id || 0);
    if (!hasLast) {
      hasLast = true;
      storageSet(lastKey, String(latestID));
      return;
    }
    var prevRaw = storageGet(lastKey);
    if (prevRaw === null) {
      hasLast = true;
      storageSet(lastKey, String(latestID));
      return;
    }
    var prevID = Number(prevRaw);
    if (Number(data.count) > 0 && data.latest && Number(data.latest.id) > prevID) {
      showQuestionNotification(data);
      storageSet(lastKey, String(latestID));
      return;
    }
    if (Number(data.count) > 0) {
      // 服务端两次查询之间刚好有新提问到达的极小窗口：保留旧基线，下个周期重试。
      return;
    }
    if (latestID < prevID) {
      // 站点数据被清理/重建后 ID 回退，同步基线避免一直等不到新通知。
      storageSet(lastKey, String(latestID));
    }
  }

  function fetchSummary(url, onDone) {
    fetch(url, { credentials: 'same-origin', headers: { 'Accept': 'application/json' } })
      .then(function (r) { return r.json(); })
      .then(function (res) {
        var ok = !!(res && res.code === 0 && res.data && typeof res.data.latest_id !== 'undefined');
        if (ok) {
          try { applySummary(res.data); } catch (e) {}
        }
        if (onDone) onDone(ok);
      })
      .catch(function () { if (onDone) onDone(false); });
  }

  function afterURL() {
    return cfg.endpoint + (cfg.endpoint.indexOf('?') >= 0 ? '&' : '?') +
      'after=' + encodeURIComponent(storageGet(lastKey) || '0');
  }

  function pollOnce() {
    if (!enabled || polling) return;
    polling = true;
    fetchSummary(hasLast ? afterURL() : cfg.endpoint, function () { polling = false; });
  }

  var POLL_INTERVAL_MS = 30000;

  function stopSSE() {
    var old = es;
    es = null;
    if (old) {
      try { old.close(); } catch (e) {}
    }
  }
  function clearSSERetry() {
    if (sseRetryTimer) {
      window.clearTimeout(sseRetryTimer);
      sseRetryTimer = null;
    }
  }
  function scheduleSSERetry() {
    if (sseRetryTimer || !enabled || document.hidden) return;
    var delay = sseRetryDelay;
    sseRetryDelay = Math.min(sseRetryDelay * 2, SSE_RETRY_MAX_MS);
    sseRetryTimer = window.setTimeout(function () {
      sseRetryTimer = null;
      startSSE();
    }, delay);
  }
  // 订阅生效后才轮询：覆盖基线/降级轮询结束到 SSE 订阅建立之间到达的提问。
  function catchUpAfterSSEOpen() {
    if (!enabled || !hasLast) return;
    fetchSummary(afterURL(), null);
  }
  function openSSE() {
    if (es || !enabled || document.hidden) return;
    clearSSERetry();
    try {
      var source = new window.EventSource(cfg.sseEndpoint);
      es = source;
      source.onopen = function () {
        if (es !== source) return;
        sseRetryDelay = 2000;
        clearSSERetry();
        stopPolling();
        catchUpAfterSSEOpen();
      };
      source.onmessage = function (evt) {
        if (es !== source) return;
        try {
          var data = JSON.parse(evt.data);
          if (data && typeof data.latest_id !== 'undefined') applySummary(data);
        } catch (e) {}
      };
      source.onerror = function () {
        if (es !== source) return;
        stopSSE();
        if (!enabled || document.hidden) return;
        // 长连接断开期间先用轮询兜底，页面保持可见也按指数退避重试 SSE。
        startPolling();
        scheduleSSERetry();
      };
    } catch (e) {
      stopSSE();
      if (enabled && !document.hidden) {
        startPolling();
        scheduleSSERetry();
      }
    }
  }
  function startSSE() {
    if (es || document.hidden) return;
    if (!hasLast) {
      // SSE 只推建立连接之后的新提问：先成功拿到基线再建连，
      // 否则首条推送会被 applySummary 当作基线吞掉；失败按退避重试基线。
      if (baselineLoading) return;
      baselineLoading = true;
      fetchSummary(cfg.endpoint, function (ok) {
        baselineLoading = false;
        if (!ok) {
          scheduleSSERetry();
          return;
        }
        if (!enabled || document.hidden) return;
        sseRetryDelay = 2000;
        openSSE();
      });
      return;
    }
    openSSE();
  }
  function stopPolling() {
    if (timer) {
      window.clearInterval(timer);
      timer = null;
    }
  }
  function startPolling() {
    if (timer || document.hidden) return;
    pollOnce();
    timer = window.setInterval(pollOnce, POLL_INTERVAL_MS);
  }
  function start() {
    if (!enabled || document.hidden) return;
    sseRetryDelay = 2000;
    clearSSERetry();
    if (useSSE) startSSE();
    else startPolling();
  }
  function stop() {
    stopSSE();
    stopPolling();
    clearSSERetry();
  }
  document.addEventListener('visibilitychange', function () {
    if (document.hidden) stop();
    else if (enabled) start();
  });
  function setEnabled(v) {
    enabled = v;
    storageSet('tb_notify_enabled', v ? '1' : '0');
    updateControls();
    if (v) {
      start();
      toast(i18n.enabled || '', 'success');
    } else {
      stop();
      toast(i18n.disabled || '');
    }
  }

  function handleToggleClick(e) {
    if (e && e.preventDefault) e.preventDefault();
    if (!supported) {
      toastError(i18n.unsupported || '');
      return;
    }
    if (enabled) {
      setEnabled(false);
      return;
    }
    if (window.Notification.permission === 'denied') {
      toastError(i18n.denied || '');
      return;
    }
    if (window.Notification.permission === 'granted') {
      setEnabled(true);
      return;
    }
    window.Notification.requestPermission().then(function (perm) {
      if (perm === 'granted') setEnabled(true);
      else toastError(i18n.denied || '');
    });
  }

  toggles.forEach(function (el) {
    el.addEventListener('click', handleToggleClick);
  });
  var dismissBtn = document.querySelector('[data-tb-notify-dismiss]');
  if (dismissBtn) {
    dismissBtn.addEventListener('click', function () {
      storageSet('tb_notify_banner_dismissed', '1');
      if (banner) banner.hidden = true;
    });
  }

  updateControls();
  if (enabled) start();
})();
