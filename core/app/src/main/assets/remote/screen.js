// The TV's screen, live, for the remote page.
//
// TvScreen.start(container, options) fills an empty element with the picture,
// TvScreen.stop() ends it, TvScreen.full(on) asks for a larger one, and
// TvScreen.onState is called with { live, blank, fps, failed }.
//
// There are four ways to show it, best first. Each is tried only where the
// browser has what it needs, and one that shows nothing hands over to the next:
//   film   H.264 through the browser's own decoder, drawn as each frame arrives
//   tape   the same H.264 through a video element, for browsers that keep the decoder to https
//   photo  JPEGs the TV sends by itself whenever its screen changed
//   ask    one JPEG per request, which works everywhere
window.TvScreen = (function () {
  'use strict';
  var box = null, canvas, video, pen, ways = [], way = 0, wide = 640;
  var on = false, run = 0, id = '', cancel = null, timer = null, beat = null, player = null;
  var shown = 0, shownAt = 0, times = [], fresh = false, blank = false, live = false, failed = false, told = '';
  var misses = 0, useless = {}, fedAt = 0, startedAt = 0;
  var probe = document.createElement('canvas'); probe.width = 16; probe.height = 9;
  var api = { start: start, stop: stop, full: full, onState: null };

  function tapeSource() { return window.ManagedMediaSource || window.MediaSource; }
  function able() {
    var w = [], pushed = false;
    try { pushed = !!(window.AbortController && window.ReadableStream && window.Response && 'body' in Response.prototype); } catch (e) {}
    if (pushed && window.VideoDecoder && window.EncodedVideoChunk) w.push('film');
    try { if (pushed && tapeSource() && tapeSource().isTypeSupported('video/mp4; codecs="avc1.42C01F"')) w.push('tape'); } catch (e) {}
    if (pushed) w.push('photo');
    w.push('ask');
    return w;
  }

  // ---- What the page is told ----

  function tell() {
    var now = Date.now();
    while (times.length && now - times[0] > 2000) times.shift();
    var s = { live: live, blank: blank, fps: Math.round(times.length / 2), failed: failed };
    var text = JSON.stringify(s);
    if (text === told) return;
    told = text;
    if (typeof api.onState === 'function') api.onState(s);
  }
  // A film on a TV is often drawn where a picture of the screen cannot reach, and comes out black.
  function look() {
    if (!fresh || !live) return;
    fresh = false;
    try {
      var c = probe.getContext('2d', { willReadFrequently: true });
      c.drawImage(video.style.display === 'none' ? canvas : video, 0, 0, 16, 9);
      var d = c.getImageData(0, 0, 16, 9).data, sum = 0;
      for (var i = 0; i < d.length; i += 4) sum += d[i] + d[i + 1] + d[i + 2];
      blank = sum / (16 * 9 * 3) < 5;
    } catch (e) { blank = false; }
  }
  function drawn() {
    shown++; shownAt = Date.now(); times.push(shownAt); fresh = true; misses = 0;
    if (!live) { live = true; failed = false; look(); tell(); }
  }
  function face(el) {
    canvas.style.display = el === canvas ? 'block' : 'none';
    video.style.display = el === video ? 'block' : 'none';
  }
  function paint(source, w, h) {
    if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; }
    pen.drawImage(source, 0, 0, w, h);
    face(canvas);
    drawn();
  }

  // ---- Ways to show a film ----

  // Where each unit of an H.264 frame starts and ends, without its start code.
  function units(b) {
    var list = [], from = -1, n = b.length;
    for (var i = 0; i + 2 < n; i++) {
      if (b[i] !== 0 || b[i + 1] !== 0 || b[i + 2] !== 1) continue;
      if (from >= 0) list.push(b.subarray(from, i > 0 && b[i - 1] === 0 ? i - 1 : i));
      from = i + 3; i += 2;
    }
    if (from >= 0) list.push(b.subarray(from));
    return list;
  }
  function codecOf(sps) {
    function h(v) { return (v < 16 ? '0' : '') + v.toString(16); }
    return 'avc1.' + h(sps[1]) + h(sps[2]) + h(sps[3]);
  }

  function filmPlayer(broken) {
    var name = '', ended = false;
    var decoder = new VideoDecoder({
      output: function (f) { if (!ended) paint(f, f.displayWidth, f.displayHeight); f.close(); },
      error: function () { if (!ended) broken(); }
    });
    return {
      feed: function (p) {
        if (p.whole) {
          var sps = units(p.body).filter(function (u) { return (u[0] & 31) === 7; })[0];
          if (!sps) return broken();
          var c = codecOf(sps) + ':' + sps.length + ':' + Array.prototype.join.call(sps, ',');
          if (c !== name) { name = c; decoder.configure({ codec: codecOf(sps), optimizeForLatency: true }); }
        } else if (!name) return;
        decoder.decode(new EncodedVideoChunk({ type: p.whole ? 'key' : 'delta', timestamp: p.time * 1000, data: p.body }));
        // A phone that decodes slower than the TV films would fall behind for good.
        if (decoder.decodeQueueSize > 12) { name = ''; decoder.reset(); return true; }
      },
      end: function () { ended = true; try { decoder.close(); } catch (e) {} }
    };
  }

  // A video element only takes MP4, so each frame is wrapped in a small MP4 fragment of its own.
  function bytes() {
    var n = 0, i, a = arguments;
    for (i = 0; i < a.length; i++) n += a[i].length;
    var out = new Uint8Array(n); n = 0;
    for (i = 0; i < a.length; i++) { out.set(a[i], n); n += a[i].length; }
    return out;
  }
  function u16(v) { return [v >> 8 & 255, v & 255]; }
  function u32(v) { return [v >>> 24, v >> 16 & 255, v >> 8 & 255, v & 255]; }
  function atom(name) {
    var parts = [[0, 0, 0, 0], [name.charCodeAt(0), name.charCodeAt(1), name.charCodeAt(2), name.charCodeAt(3)]];
    for (var i = 1; i < arguments.length; i++) parts.push(arguments[i]);
    var b = bytes.apply(null, parts); b.set(u32(b.length), 0);
    return b;
  }
  function zeros(n) { return new Uint8Array(n); }
  var SQUARE = [0, 1, 0, 0].concat([0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0], [0, 1, 0, 0], [0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0], [64, 0, 0, 0]);
  function opening(sps, pps, w, h) {
    var avcC = atom('avcC', [1, sps[1], sps[2], sps[3], 255, 225], u16(sps.length), sps, [1], u16(pps.length), pps);
    var avc1 = atom('avc1', zeros(6), [0, 1], zeros(16), u16(w), u16(h), [0, 72, 0, 0, 0, 72, 0, 0, 0, 0, 0, 0, 0, 1], zeros(32), [0, 24, 255, 255], avcC);
    var table = atom('stbl', atom('stsd', [0, 0, 0, 0, 0, 0, 0, 1], avc1), atom('stts', zeros(8)), atom('stsc', zeros(8)), atom('stsz', zeros(12)), atom('stco', zeros(8)));
    var info = atom('minf', atom('vmhd', [0, 0, 0, 1], zeros(8)), atom('dinf', atom('dref', [0, 0, 0, 0, 0, 0, 0, 1], atom('url ', [0, 0, 0, 1]))), table);
    var media = atom('mdia', atom('mdhd', zeros(12), u32(1000), zeros(4), [85, 196, 0, 0]), atom('hdlr', zeros(8), [118, 105, 100, 101], zeros(13)), info);
    var track = atom('trak', atom('tkhd', [0, 0, 0, 3], zeros(8), u32(1), zeros(24), SQUARE, u16(w), [0, 0], u16(h), [0, 0]), media);
    var movie = atom('mvhd', zeros(12), u32(1000), zeros(4), [0, 1, 0, 0, 1, 0], zeros(10), SQUARE, zeros(24), u32(2));
    return bytes(atom('ftyp', [105, 115, 111, 53], u32(1), [105, 115, 111, 53, 97, 118, 99, 49]),
      atom('moov', movie, track, atom('mvex', atom('trex', zeros(4), u32(1), u32(1), zeros(12)))));
  }
  function fragment(n, at, lasts, whole, list) {
    var parts = [];
    list.forEach(function (u) { parts.push(u32(u.length), u); });
    var data = atom.apply(null, ['mdat'].concat(parts));
    function head(offset) {
      return atom('moof', atom('mfhd', zeros(4), u32(n)), atom('traf',
        atom('tfhd', [0, 2, 0, 0], u32(1)),
        atom('tfdt', [1, 0, 0, 0], u32(Math.floor(at / 4294967296)), u32(at % 4294967296)),
        atom('trun', [0, 0, 7, 1], u32(1), u32(offset), u32(lasts), u32(data.length - 8), whole ? [2, 0, 0, 0] : [1, 1, 0, 0])));
    }
    var h = head(0);
    return bytes(head(h.length + 8), data);
  }
  // Width and height, read from the encoder's settings.
  function sizeOf(sps) {
    var b = [], i;
    for (i = 1; i < sps.length; i++) if (!(i > 2 && sps[i] === 3 && !sps[i - 1] && !sps[i - 2])) b.push(sps[i]);
    var at = 24;
    function bit() { var v = b[at >> 3] >> (7 - (at & 7)) & 1; at++; return v; }
    function ue() { var z = 0, v = 0; while (!bit() && z < 32) z++; for (var k = 0; k < z; k++) v = v * 2 + bit(); return Math.pow(2, z) - 1 + v; }
    function se() { ue(); }
    var profile = b[0]; ue();
    if (profile >= 100) {
      if (ue() === 3) bit();
      ue(); ue(); bit();
      if (bit()) return null;
    }
    ue();
    var order = ue();
    if (order === 0) ue(); else if (order === 1) { bit(); se(); se(); for (i = ue(); i > 0; i--) se(); }
    ue(); bit();
    var w = (ue() + 1) * 16, tall = ue() + 1, frames = bit(), h = (2 - frames) * tall * 16;
    if (!frames) bit();
    bit();
    if (bit()) { w -= (ue() + ue()) * 2; h -= (ue() + ue()) * 2 * (2 - frames); }
    return [w, h];
  }

  function tapePlayer(broken) {
    var Source = tapeSource(), source = new Source(), buffer = null, queue = [], ended = false, setup = '', n = 0, clock = 0, keys = [], url = URL.createObjectURL(source), seen = -1;
    video.disableRemotePlayback = true; // Safari on a phone only takes a live source with this set
    video.muted = true;
    video.src = url;
    source.addEventListener('sourceopen', function () { if (!ended) pump(); });
    function pump() {
      if (ended || !buffer || buffer.updating || !queue.length || source.readyState !== 'open') return;
      try {
        // What piled up goes in at once.
        var all = bytes.apply(null, queue); queue = [];
        buffer.appendBuffer(all);
      } catch (e) { broken(); }
    }
    function settle() {
      if (ended) return;
      try {
        var r = video.buffered, end = r.length ? r.end(r.length - 1) : 0, ahead = end - video.currentTime;
        if (r.length && video.currentTime < r.start(r.length - 1)) video.currentTime = r.start(r.length - 1);
        // Plays a little faster to stay close to now; a jump would need a whole picture to land on.
        var fast = ahead > 0.4 ? 3 : ahead > 0.12 ? 1.5 : 1;
        if (video.playbackRate !== fast) video.playbackRate = fast;
        if (video.paused && r.length) { var p = video.play(); if (p) p.catch(function (e) { if (!ended && e && e.name === 'NotAllowedError') broken(); }); }
        // Old film is let go up to a whole picture that has already been shown.
        while (keys.length > 1 && keys[1] < video.currentTime - 1) keys.shift();
        if (!queue.length && keys.length && r.length && keys[0] - r.start(0) > 5 && !buffer.updating) { buffer.remove(0, keys[0] - 0.01); return; }
      } catch (e) {}
      pump();
    }
    var watch = setInterval(function () {
      if (video.currentTime !== seen && video.readyState >= 2 && video.videoWidth) { seen = video.currentTime; if (!video.requestVideoFrameCallback) { face(video); drawn(); } }
      settle();
    }, 100);
    function frame() { if (ended) return; face(video); drawn(); video.requestVideoFrameCallback(frame); }
    if (video.requestVideoFrameCallback) video.requestVideoFrameCallback(frame);
    video.onerror = function () { if (!ended) broken(); };
    return {
      feed: function (p) {
        var list = units(p.body), slices = list.filter(function (u) { var t = u[0] & 31; return t === 1 || t === 5; });
        if (p.whole) {
          var sps = list.filter(function (u) { return (u[0] & 31) === 7; })[0], pps = list.filter(function (u) { return (u[0] & 31) === 8; })[0];
          var size = sps && pps && sizeOf(sps);
          if (!size) return broken();
          var is = Array.prototype.join.call(sps, ',');
          if (is !== setup) {
            if (source.readyState !== 'open') return true; // not ready yet: ask for a whole picture again
            if (!buffer) {
              buffer = source.addSourceBuffer('video/mp4; codecs="' + codecOf(sps) + '"');
              buffer.addEventListener('updateend', settle);
              source.duration = Infinity;
            }
            setup = is;
            queue.push(opening(sps, pps, size[0], size[1]));
          }
          keys.push(clock / 1000);
        } else if (!setup) return;
        // The film's own clock has long gaps where the screen stood still. Here every frame follows the last.
        queue.push(fragment(++n, clock, 33, p.whole, slices));
        clock += 33;
        pump();
        return clock / 1000 - keys[keys.length - 1] > 20; // a new place to cut old film from
      },
      end: function () {
        ended = true; clearInterval(watch); video.onerror = null;
        try { video.pause(); video.removeAttribute('src'); video.load(); } catch (e) {}
        URL.revokeObjectURL(url);
      }
    };
  }

  // ---- JPEGs, pushed or asked for ----

  var drawing = false, next = null;
  function photo(blob) {
    if (drawing) { next = blob; return; } // only the newest matters
    drawing = true;
    var mine = run, url = URL.createObjectURL(blob), img = new Image();
    img.onload = img.onerror = function (e) {
      drawing = false;
      if (e.type === 'load' && mine === run && on) paint(img, img.naturalWidth, img.naturalHeight);
      URL.revokeObjectURL(url);
      if (next) { var b = next; next = null; if (mine === run) photo(b); }
    };
    img.src = url;
  }

  // ---- The link to the TV ----

  function name() {
    var b = new Uint8Array(12), s = '';
    (window.crypto || window.msCrypto).getRandomValues(b);
    for (var i = 0; i < b.length; i++) s += (b[i] < 16 ? '0' : '') + b[i].toString(16);
    return s;
  }
  // Tells the TV how far this phone got, one answer at a time, so it knows how fast the link is.
  function talker(mine, me) {
    var busy = false, said = -1, got = -1, whole = false, size = wide;
    function say() {
      if (busy || mine !== run || (got === said && !whole && size === wide)) return;
      var o = { id: me, seq: got };
      if (whole) o.whole = true;
      if (size !== wide) o.w = wide;
      busy = true; said = got; whole = false; size = wide;
      fetch('/api/screen/ack', { method: 'POST', credentials: 'same-origin', headers: { 'X-Tvf': '1' }, body: JSON.stringify(o) })
        .then(function (r) { return r.text(); }).catch(function () {}).then(function () { busy = false; setTimeout(say, 60); });
    }
    return { bye: function () { fetch('/api/screen/ack', { method: 'POST', credentials: 'same-origin', keepalive: true, headers: { 'X-Tvf': '1' }, body: JSON.stringify({ id: me, bye: true }) }).catch(function () {}); }, got: function (n) { got = n; say(); }, whole: function () { whole = true; say(); }, size: function () { say(); } };
  }
  var talk = null;

  function open() {
    var mine = ++run, how = ways[way];
    clearTimeout(timer);
    if (!on || document.hidden) return;
    startedAt = Date.now(); fedAt = 0;
    box.setAttribute('data-way', how);
    if (how === 'ask') return ask(mine);
    id = name();
    talk = talker(mine, id);
    var stopper = new AbortController(); cancel = function () { stopper.abort(); };
    fetch('/api/screen/live?id=' + id + '&w=' + wide + '&as=' + (how === 'photo' ? 'jpeg' : 'h264'), { credentials: 'same-origin', headers: { 'X-Tvf': '1' }, cache: 'no-store', signal: stopper.signal }).then(function (r) {
      if (r.status === 404) { way = ways.length - 1; throw new Error('old'); } // a TV that only knows single pictures
      if (!r.ok || !r.body) throw new Error('no');
      var reader = r.body.getReader(), store = new Uint8Array(1 << 17), have = 0;
      return (function more() {
        return reader.read().then(function (x) {
          if (mine !== run) return;
          if (x.done) throw new Error('ended');
          if (have + x.value.length > store.length) { var big = new Uint8Array(Math.max(store.length * 2, have + x.value.length)); big.set(store.subarray(0, have)); store = big; }
          store.set(x.value, have); have += x.value.length;
          var at = 0;
          while (have - at >= 12) {
            var size = (store[at + 8] << 24 | store[at + 9] << 16 | store[at + 10] << 8 | store[at + 11]) >>> 0;
            if (size > 8388608) throw new Error('lost');
            if (have - at < 12 + size) break;
            var p = { type: String.fromCharCode(store[at]), whole: (store[at + 1] & 1) === 1, number: store[at + 2] << 8 | store[at + 3],
              time: (store[at + 4] << 24 | store[at + 5] << 16 | store[at + 6] << 8 | store[at + 7]) >>> 0, body: store.slice(at + 12, at + 12 + size) };
            at += 12 + size;
            take(p);
            if (mine !== run) return;
          }
          if (at) { store.copyWithin(0, at, have); have -= at; }
          return more();
        });
      })();
    }).catch(function () { if (mine === run) again(); });
  }

  function take(p) {
    talk.got(p.number);
    if (p.type === 'J') { fedAt = fedAt || Date.now(); photo(new Blob([p.body], { type: 'image/jpeg' })); return; }
    if (p.type !== 'V') return;
    fedAt = fedAt || Date.now();
    var mine = run;
    function broken() { if (mine === run) setTimeout(function () { if (mine === run) down(); }, 0); }
    try {
      if (!player) player = (ways[way] === 'film' ? filmPlayer : tapePlayer)(broken);
      if (player.feed(p) === true) talk.whole();
    } catch (e) { broken(); }
  }

  function ask(mine) {
    fetch('/api/screen?w=' + wide, { credentials: 'same-origin', cache: 'no-store' }).then(function (r) {
      if (!r.ok) throw new Error('no');
      return r.blob();
    }).then(function (b) {
      if (mine !== run) return;
      photo(b);
      timer = setTimeout(function () { if (mine === run) ask(mine); }, blank ? 1000 : 40);
    }).catch(function () { if (mine === run) again(); });
  }

  function close() {
    run++;
    clearTimeout(timer);
    // Said as well as done, because a proxy in between may be slow to pass on that the connection ended.
    if (talk) talk.bye();
    if (cancel) { cancel(); cancel = null; }
    if (player) { player.end(); player = null; }
    talk = null; next = null;
  }
  // The link broke: the same way once more, a little later each time.
  function again() {
    close();
    misses++;
    if (misses >= 6) { live = false; failed = true; on = false; clearInterval(beat); tell(); return; }
    if (misses >= 2) { live = false; tell(); }
    timer = setTimeout(open, Math.min(4000, 300 * Math.pow(2, misses - 1)));
  }
  // This way shows nothing here: on to the next one.
  function down() {
    close();
    if (way >= ways.length - 1) return again();
    useless[ways[way]] = true;
    way++;
    open();
  }

  function tick() {
    look(); tell();
    if (document.hidden || !run || ways[way] === 'ask') return;
    // Frames came in and none was drawn, or nothing came at all.
    if (fedAt && shownAt < startedAt && Date.now() - fedAt > 4000) down();
    else if (!fedAt && cancel && Date.now() - startedAt > 12000) down();
  }
  function hidden() {
    if (!on) return;
    if (document.hidden) { close(); live = false; tell(); } else { misses = 0; open(); }
  }

  function make(tag) {
    var e = document.createElement(tag);
    e.style.cssText = 'position:absolute;inset:0;width:100%;height:100%;object-fit:contain;display:none;pointer-events:none';
    box.appendChild(e);
    return e;
  }
  function start(container, options) {
    stop();
    box = container; box.textContent = '';
    if (getComputedStyle(box).position === 'static') box.style.position = 'relative';
    canvas = make('canvas'); video = make('video'); pen = canvas.getContext('2d', { alpha: false });
    video.muted = true; video.playsInline = true; video.setAttribute('muted', ''); video.setAttribute('playsinline', '');
    ways = able().filter(function (w) { return !useless[w]; });
    // For trying one way out: only that one and the ones after it.
    var first = options && options.way ? ways.indexOf(options.way) : -1;
    if (first > 0) ways = ways.slice(first);
    way = 0; on = true; misses = 0; failed = false; live = false; blank = false; told = ''; times = []; shown = 0; shownAt = 0;
    document.addEventListener('visibilitychange', hidden);
    beat = setInterval(tick, 400);
    open(); tell();
  }
  function stop() {
    if (!box) return;
    on = false; close(); clearInterval(beat);
    document.removeEventListener('visibilitychange', hidden);
    box.textContent = ''; box = null; live = false; blank = false; wide = 640;
  }
  function full(yes) {
    wide = yes ? 1280 : 640;
    if (talk) talk.size();
  }
  return api;
})();
