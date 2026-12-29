(function () {
  if (window.__nanoShellBridgeLoaded) return;
  window.__nanoShellBridgeLoaded = true;

  var seenCmds = new Set();
  var baselineSeeded = false;

  function safeParse(str) {
    try { return JSON.parse(str); } catch (e) { return null; }
  }

  function findChatInput() {
    var candidates = [
      'textarea:not([disabled])',
      'div[contenteditable="true"]',
      'input[type="text"]:not([disabled])'
    ];
    for (var i = 0; i < candidates.length; i++) {
      var list = document.querySelectorAll(candidates[i]);
      for (var j = list.length - 1; j >= 0; j--) {
        var el = list[j];
        var rect = el.getBoundingClientRect();
        if (rect.width > 80 && rect.height > 20) return el;
      }
    }
    return null;
  }

  function setInputValue(el, text) {
    el.focus();
    if (el.tagName === 'TEXTAREA' || el.tagName === 'INPUT') {
      var proto = el.tagName === 'TEXTAREA' ? window.HTMLTextAreaElement.prototype : window.HTMLInputElement.prototype;
      var desc = Object.getOwnPropertyDescriptor(proto, 'value');
      if (desc && desc.set) desc.set.call(el, text);
      else el.value = text;
      el.dispatchEvent(new Event('input', { bubbles: true }));
      el.dispatchEvent(new Event('change', { bubbles: true }));
    } else {
      el.innerText = text;
      el.dispatchEvent(new InputEvent('input', { bubbles: true, data: text }));
    }
  }

  function clickSendButton() {
    var buttons = document.querySelectorAll('button');
    for (var i = buttons.length - 1; i >= 0; i--) {
      var b = buttons[i];
      var lbl = ((b.innerText || '') + ' ' + (b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('title') || '')).toLowerCase();
      if (/send|gửi|submit|reply|generate/.test(lbl) && !b.disabled) {
        b.click();
        return true;
      }
    }
    return false;
  }

  window.__fillPromptToChat = function (text, autoSend) {
    var el = findChatInput();
    if (!el) return false;
    setInputValue(el, text);
    if (autoSend) {
      setTimeout(function () {
        if (!clickSendButton()) {
          el.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', bubbles: true }));
        }
      }, 220);
    }
    return true;
  };

  window.__seedBridgeBaseline = function () {
    var bodyText = (document.body && document.body.innerText) || '';
    var re = /<app_cmd>([\s\S]*?)<\/app_cmd>/g;
    var m;
    while ((m = re.exec(bodyText)) !== null) {
      seenCmds.add(m[1].trim());
    }
    baselineSeeded = true;
    return seenCmds.size;
  };

  function scanAndExecute() {
    if (!window.AppStudio || !window.AppStudio.canExecuteAutoCommands) return;
    if (!window.AppStudio.canExecuteAutoCommands()) return;
    if (!baselineSeeded) { window.__seedBridgeBaseline(); return; }

    var bodyText = (document.body && document.body.innerText) || '';
    var re = /<app_cmd>([\s\S]*?)<\/app_cmd>/g;
    var m;
    var fresh = [];
    while ((m = re.exec(bodyText)) !== null) {
      var raw = m[1].trim();
      if (raw && !seenCmds.has(raw)) {
        seenCmds.add(raw);
        fresh.push(raw);
      }
    }
    if (!fresh.length) return;

    var results = [];
    for (var i = 0; i < fresh.length; i++) {
      var payload = safeParse(fresh[i]);
      if (!payload || !payload.cmd) {
        results.push({ ok: false, error: 'INVALID_JSON', raw: fresh[i].slice(0, 120) });
        continue;
      }
      try {
        var resStr = window.AppStudio.call(String(payload.cmd), JSON.stringify(payload.args || {}));
        results.push({ cmd: payload.cmd, result: safeParse(resStr) || resStr });
      } catch (err) {
        results.push({ cmd: payload.cmd, ok: false, error: String(err) });
      }
    }

    if (window.AppStudio.shouldAutoReply && window.AppStudio.shouldAutoReply()) {
      if (window.AppStudio.consumeAutoReplyTurn && window.AppStudio.consumeAutoReplyTurn()) {
        var reply = '[APP_RESULT]\n' + JSON.stringify(results.length === 1 ? results[0] : results, null, 2);
        window.__fillPromptToChat(reply, true);
      }
    }
  }

  window.NanoShell = {
    ping: function () { return window.AppStudio ? safeParse(window.AppStudio.ping()) : { ok: false }; },
    call: function (cmd, args) {
      if (!window.AppStudio) return { ok: false, error: 'NO_BRIDGE' };
      return safeParse(window.AppStudio.call(cmd, JSON.stringify(args || {}))) || {};
    },
    seedBaseline: window.__seedBridgeBaseline,
    fillPrompt: window.__fillPromptToChat
  };

  setInterval(scanAndExecute, 1800);
})();
