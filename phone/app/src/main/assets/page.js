// Runs in the TV's page before the page itself, only there and only in this app, see web/PageView.kt. It gives the page
// what a browser would not: this phone's half of the key, real vibration, a voice, a microphone, and the app's list of TVs.
(function (HALF, EDGES) {
  if (window !== window.top || location.pathname !== '/') return;
  var app = window.tvfBridge; try { delete window.tvfBridge; } catch (e) {}
  if (!app) return;
  function tell(what, more) { var o = { do: what }; for (var k in more) o[k] = more[k]; app.postMessage(JSON.stringify(o)); }

  // The half is only ever in the page's memory. The page asks its storage for it, and hears it from here.
  var get = Storage.prototype.getItem, set = Storage.prototype.setItem;
  Storage.prototype.getItem = function (k) { return k === 'half' ? HALF : get.call(this, k); };
  Storage.prototype.setItem = function (k, v) { if (k !== 'half') set.call(this, k, v); };

  // The app pairs, not the page. And it looks for the TV elsewhere when the TV has been silent for a while.
  var fetch0 = window.fetch, silent = 0, said = false;
  function back() { silent = 0; if (said) { said = false; tell('lost', { on: false }); } }
  window.fetch = function (path, o) {
    return fetch0.call(window, path, o).then(function (r) {
      back();
      if (r.status !== 401) return r;
      return r.clone().json().catch(function () { return {}; }).then(function (j) {
        if (j.error !== 'pair') return r;
        tell('refused'); throw new TypeError('Not paired');
      });
    }, function (e) {
      if (e.name !== 'AbortError' && !document.hidden) { silent = silent || Date.now(); if (!said && Date.now() - silent > 4000) { said = true; tell('lost', { on: true }); } }
      throw e;
    });
  };

  navigator.vibrate = function () { tell('tick'); return true; };
  Object.defineProperty(navigator, 'standalone', { value: true }); // it is on the home screen already

  // A phone that also takes a pen says its pointer is a fine one, as a computer's mouse. Here it is a finger.
  var media = window.matchMedia;
  window.matchMedia = function (q) { return media.call(window, q === '(pointer: coarse)' ? 'all' : q === '(pointer: fine)' ? 'not all' : q); };

  if (!window.speechSynthesis) {
    window.SpeechSynthesisUtterance = function (words) { this.text = words; this.lang = ''; this.volume = 1; };
    Object.defineProperty(window, 'speechSynthesis', { value: {
      speak: function (u) { if (u.volume > 0) tell('say', { words: String(u.text).slice(0, 8000), language: u.lang }); },
      cancel: function () { tell('hush'); }
    } });
  }

  // Where the clock and the system's bars are. Not every WebView says it by itself.
  function edges(e) { ['top', 'right', 'bottom', 'left'].forEach(function (k, i) { document.documentElement.style.setProperty('--edge-' + k, e[i] + 'px'); }); }
  document.addEventListener('readystatechange', function once() {
    document.removeEventListener('readystatechange', once);
    document.querySelectorAll('style').forEach(function (s) { s.textContent = s.textContent.replace(/env\(safe-area-inset-(top|right|bottom|left)\)/g, 'var(--edge-$1, 0px)'); });
    edges(EDGES);
  });

  var hears = null;
  app.onmessage = function (e) {
    var o = JSON.parse(e.data), h = hears; hears = null; if (!h) return;
    if (!o.sound) { h.no(new Error(o.no || 'Hold the button while you talk')); return; }
    var bytes = atob(o.sound), a = new Uint8Array(bytes.length); for (var i = 0; i < a.length; i++) a[i] = bytes.charCodeAt(i);
    h.yes(new Blob([a], { type: 'audio/wav' }));
  };
  window.tvfPhone = {
    edges: edges,
    tvs: function () { tell('tvs'); },
    // The recording, once the finger has lifted.
    record: function () { return new Promise(function (yes, no) { hears = { yes: yes, no: no }; tell('record'); }); },
    heard: function () { tell('heard'); }
  };
})
