// The TV's settings on the phone, in the sheet the apps come up in. The TV holds every value and every rule: this page
// draws what it says, names what was tapped, and waits for news, so the phone and the TV always show the same.
// Whatever comes from the TV goes in as text, never as HTML. [r] is what the remote's own page lends: see index.html.
function TvSettings(r) {
  var el = r.el, make = r.make, call = r.call;
  var ICONS = {
    look: '<circle cx="12" cy="12" r="8.5"/><path d="M12 3.5v17M12 8h7.4M12 12h8.5M12 16h7.4"/>', apps: '<rect x="3.5" y="3.5" width="7" height="7" rx="2.2"/><rect x="13.5" y="3.5" width="7" height="7" rx="2.2"/><rect x="3.5" y="13.5" width="7" height="7" rx="2.2"/><rect x="13.5" y="13.5" width="7" height="7" rx="2.2"/>',
    eye: '<path d="M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z"/><circle cx="12" cy="12" r="2.8"/>', tv: '<rect x="2.5" y="4.5" width="19" height="12.5" rx="2.5"/><path d="M8 20.5h8"/>', phone: '<rect x="6.5" y="2.5" width="11" height="19" rx="3"/><path d="M11 18.3h2"/>',
    chev: '<path d="m9 6 6 6-6 6"/>', tick: '<path d="m5 12.5 4.5 4.5L19 7.5"/>', share: '<path d="M12 15V4m0 0L8 8m4-4 4 4"/><path d="M6 12v6a2 2 0 0 0 2 2h8a2 2 0 0 0 2-2v-6"/>', mic: '<rect x="9" y="3" width="6" height="11" rx="3"/><path d="M5.5 11.5a6.5 6.5 0 0 0 13 0M12 18v3"/>',
    report: '<path d="M5 20v-8M12 20V4M19 20v-5"/>', ads: '<path d="M4 10v4h3.5l7 4.5v-13L7.5 10zM18.5 9.5a4 4 0 0 1 0 5"/>', sweep: '<path d="M20 4l-6.5 6.5M10 9l5 5-3.5 6.5L3.5 12.5zM7 10.8l6.2 6.2"/>', shop: '<path d="M4.5 10.5V20h15v-9.5M3 9.5 5.5 4h13L21 9.5a3 3 0 0 1-6 0 3 3 0 0 1-6 0 3 3 0 0 1-6 0z"/>',
    remote: '<rect x="7.5" y="2.5" width="9" height="19" rx="4"/><circle cx="12" cy="7.5" r="1.7"/><path d="M12 13v.01M12 17v.01"/>', play: '<path d="M7 5l12 7-12 7z"/>', plug: '<path d="M9 3v4.5M15 3v4.5M6.5 7.5h11V12a5.5 5.500 0 0 1-11 0zM12 17.5V21"/>',
    cast: '<path d="M3 8V6.5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2h-5M3 12a7.5 7.5 0 0 1 7.5 7.5M3 16a3.500 3.500 0 0 1 3.500 3.500"/>', usb: '<rect x="6.5" y="9" width="11" height="12.5" rx="2.5"/><path d="M8.5 9V3h7v6"/>', moon: '<path d="M20 14.2A8 8 0 1 1 9.800 4a6.400 6.400 0 0 0 10.200 10.200z"/>',
    net: '<path d="M2.5 9.5a14 14 0 0 1 19 0M6 13.3a9 9 0 0 1 12 0M9.3 16.9a4 4 0 0 1 5.4 0M12 20v.01"/>', other: '<circle cx="12" cy="12" r="8.5"/><path d="M9.7 9.7a2.4 2.4 0 1 1 3.4 2.2c-.8.4-1.1.9-1.1 1.6M12 16.5v.01"/>', turn: '<path d="M19.5 12a7.5 7.5 0 1 1-2.4-5.5"/><path d="M19.8 3.5v4.2h-4.2"/>',
    broom: '<path d="M5 7h14M9.5 7V4h5v3M7 7l1 13h8l1-13"/>', speed: '<path d="M4.5 18a9 9 0 1 1 15 0"/><path d="m12 13 4-4.5"/>', gear: '<path d="M4 7h9M19 7h1M4 17h1M11 17h9"/><circle cx="16" cy="7" r="2.7"/><circle cx="8" cy="17" r="2.7"/>', list: '<path d="M8.5 6.5H20M8.5 12H20M8.5 17.5H20M4.500 6.500v.01M4.500 12v.01M4.500 17.500v.01"/>',
    key: '<circle cx="8" cy="15" r="4"/><path d="m11 12 8.5-8.5M16 7l3 3"/>', cut: '<path d="M4 4l16 16M6 12.8a9 9 0 0 1 3.5-2.2M14.5 10.6a9 9 0 0 1 3.5 2.700M9.300 16.900a4 4 0 0 1 5.400 0M12 20v.01"/>', lock: '<rect x="5" y="10.5" width="14" height="10" rx="3"/><path d="M8 10.5V8a4 4 0 0 1 8 0v2.5"/>', grip: '<path d="M5 9.5h14M5 14.5h14"/>',
    star: '<path d="m12 3.8 2.5 5.2 5.7.8-4.1 4 1 5.7-5.1-2.7-5.1 2.7 1-5.7-4.1-4 5.7-.8z"/>', home: '<path d="M4 11l8-7 8 7v8.500H4z"/>', server: '<rect x="3.5" y="4" width="17" height="7" rx="2.5"/><rect x="3.5" y="13" width="17" height="7" rx="2.5"/><path d="M7.5 7.5v.01M7.5 16.5v.01"/>',
    shield: '<path d="M12 3l7.5 2.8v5.7c0 4.6-3.2 8-7.5 9.500-4.300-1.500-7.500-4.900-7.500-9.500V5.800z"/>', off: '<path d="M12 3v8M6.6 6.8a8 8 0 1 0 10.8 0"/>', update: '<path d="M12 4v11m0 0-4-4m4 4 4-4M5 20h14"/>', plus: '<path d="M12 5v14M5 12h14"/>'
  };
  var KINDS = { recognition: 'eye', reporting: 'report', ads: 'ads', demos: 'shop' };
  var AREAS = { buttons: 'remote', cast: 'cast', voice: 'mic', usb: 'usb', network: 'net', picture: 'tv', screensaver: 'moon', home: 'home' };
  var NO_ANSWER = 'The TV does not answer. Trying again.';

  // Where the owner is: pages, one on top of the other. [data] is what the TV said last, by address.
  var trail = [], data = {}, asking = null, sending = 0, lost = false, leftAt = 0, shownAt = 0, kind = '';
  var pick = null, review = null, fault = '', eased = false, asked = false, kept = false, typed = {}, found = null, report = null, dragging = false;
  function here() { return trail[trail.length - 1]; }
  function sign(name) { return r.icon(ICONS[name] || ICONS.other); }
  function count(n) { return n === 1 ? '1 app' : n + ' apps'; }
  function are(n) { return count(n) + (n === 1 ? ' is' : ' are'); }
  function minutes() { var ms = leftAt - Date.now(); return ms <= 0 ? 'Time is up' : ms < 60000 ? 'Under a minute' : Math.min(10, Math.ceil(ms / 60000)) + ' min'; }

  // Pieces of a page. [k] says which thing a row is for, so that news never turns the row under a finger into another one.
  function press(b, go) { b.onclick = function () { if (Date.now() - shownAt < 350) return; r.tap(); go(b); }; return b; }
  function key(e, k) { e.dataset.k = k; return e; }
  function words(name, about, wrap) { var s = el('span', wrap ? 'wrap' : '', make('b', '', name)); if (about) s.appendChild(make('small', '', about)); return s; }
  /** A row that leads somewhere or does something: {k, icon, name, about, value, warn, go, end}. */
  function row(o) {
    var b = key(el(o.go ? 'button' : 'div', (o.go ? '' : 'r') + (o.on ? ' on' : '')), o.k || o.name);
    if (o.picture) b.appendChild(r.picture(o.picture)); else if (o.icon) b.appendChild(sign(o.icon));
    b.appendChild(words(o.name, o.about, o.wrap));
    if (o.value) { var v = make('em', 'val' + (o.warn ? ' warn' : ''), o.value); if (o.closed) v.insertBefore(sign('tick'), v.firstChild); b.appendChild(v); }
    if (o.end) b.appendChild(o.end); else if (o.go && o.end !== false) { var c = sign('chev'); c.setAttribute('class', 'chev'); b.appendChild(c); }
    if (o.go) press(b, o.go); if (o.disabled) b.disabled = true;
    return b;
  }
  function flip(k, name, about, on, go, icon) { var b = row({ k: k, icon: icon, name: name, about: about, on: on, wrap: true, end: el('i', 'flip'), go: function () { go(!on); } }); b.setAttribute('role', 'switch'); b.setAttribute('aria-checked', !!on); return b; }
  /** One of several, with a tick on the one that is chosen, or any of several. */
  function mark(k, name, about, on, go, many) { var t = el('i', 'mark1', sign('tick')), b = row({ k: k, name: name, about: about, on: on, wrap: true, end: t, go: go }); b.setAttribute('role', many ? 'checkbox' : 'radio'); b.setAttribute('aria-checked', !!on); return b; }
  function list(rows, cls) { return el('div', 'list' + (cls ? ' ' + cls : ''), rows.filter(Boolean)); }
  function head(name, right) { var h = el('h3', '', make('span', '', name)); if (right) h.appendChild(make('b', '', right)); return h; }
  function say(text) { return make('p', 'say', text); }
  function top(title, lead) { return [make('h1', 'pageh', title)].concat(lead ? make('p', 'lead', lead) : []); }
  function box(title, inside) { return el('div', 'box1', (title ? [make('h4', '', title)] : []).concat(inside)); }
  function main(text, go) { var b = make('button', 'main', text); b.dataset.k = text; if (go) press(b, go); else b.disabled = true; return b; }
  function quiet(text, go) { return key(press(make('button', 'quiet', text), go), text); }
  function segments(c, cls) {
    return el('div', 'seg ' + (cls || ''), c.options.map(function (o) { var b = make('button', '', o.label); b.dataset.k = o.id; b.setAttribute('aria-pressed', o.id === c.now); return press(b, function () { set(c, o.id); }); }));
  }
  function choice(d, id) { return d.choices.filter(function (c) { return c.id === id; })[0]; }
  function label(c) { var o = c.options.filter(function (x) { return x.id === c.now; })[0]; return o ? o.label : c.label; }

  // What changes at once, and what waits for the TV. A look or a clock shows as chosen straight away and is put right by the answer.
  function set(c, value) { if (c.now === value) return; c.now = value; draw(); send('/api/settings', { do: 'set', id: c.id, value: value }).catch(function () {}); }
  function switched(d, id, about, icon) { var c = choice(d, id); return flip(id, c.title, about === undefined ? c.detail : about, c.now === 'on', function (on) { set(c, on ? 'on' : 'off'); }, icon); }

  /** Something the TV does. What it answers is how things are then. A no comes as a note, and the page is read again. */
  function send(path, body) {
    sending++; drop();
    return call(path, body).then(function (d) { sending--; if (!sending) took(path, d); return d; }, function (e) {
      sending--; if (data[path]) data[path].rev = ''; if (e.lost) lost = true; r.fail(e); draw(); follow(); throw e;
    });
  }
  function quietly(path, body) { send(path, body).catch(function () {}); }

  // One request waits on the TV for news of the page that is open.
  function drop() { var a = asking; asking = null; if (a) { a.mine = true; clearTimeout(a.timer); a.stop.abort(); } }
  function follow(ms) {
    var at = here(); if (!at || asking || sending || document.hidden) return;
    var path = PAGES[at.name].path; if (!path) return;
    var a = asking = { stop: new AbortController() };
    a.timer = setTimeout(function () {
      a.timer = setTimeout(function () { a.stop.abort(); }, 28000);
      call(path + '?rev=' + ((data[path] || {}).rev || ''), undefined, { signal: a.stop.signal, dropped: function () { return !!a.mine; } }).then(function (d) {
        clearTimeout(a.timer); if (asking !== a) return; asking = null; took(path, d);
      }, function (e) {
        clearTimeout(a.timer); if (asking !== a) return; asking = null;
        if (e.lost && !lost) { lost = true; draw(); } if (data[path] && e.lost) data[path].rev = ''; follow(1000);
      });
    }, ms || 0);
  }
  function took(path, d) {
    lost = false; if (d.left !== undefined) leftAt = Date.now() + d.left;
    if (d.trial && d.page === 'trial' && d.left) r.trial({ count: d.trial.count, left: d.left }); // the remote knows of it at once
    data[path] = d; draw(); follow();
  }

  function open(name, arg) {
    var at = here(); if (at) at.top = r.$('setList').scrollTop;
    trail.push({ name: name, arg: arg }); shown();
  }
  function swap(name, arg) { trail.pop(); open(name, arg); }
  function back() { if (trail.length < 2) return false; trail.pop(); shown(here().top); return true; }
  function close() { if (!trail.length) return; trail = []; drop(); pick = review = found = null; typed = {}; kind = ''; r.sheet(false); r.$('setBody').textContent = r.$('setFoot').textContent = ''; }
  function shown(at) {
    var p = PAGES[here().name]; shownAt = Date.now(); drop(); kind = ''; r.sheet(true);
    if (document.activeElement) document.activeElement.blur();
    ['setNow', 'steps', 'assist'].forEach(function (id) { r.$(id).classList.toggle('hidden', p.fixed !== id); });
    r.$('setBody').textContent = r.$('setFoot').textContent = '';
    if (p.start) p.start(here().arg); draw(); r.$('setList').scrollTop = at || 0; follow();
  }

  /** Draws the open page. What is there already is only brought up to date, so nothing moves under a finger. */
  function draw() {
    var at = here(); if (!at || dragging) return;
    var p = PAGES[at.name], d = p.path ? data[p.path] : {}, out;
    if (!d) out = { title: p.title, body: [say(lost ? NO_ANSWER : 'Reading the TV')] };
    else out = p.draw(d, at.arg, at) || null;
    if (!out || here() !== at) return; // it led to another page
    var h = r.$('appsHead'), title = out.title || p.title; if (h.textContent !== title) h.textContent = title; h.parentNode.classList.toggle('step', !!p.step); h.classList.toggle('long', title.length > 17);
    if (lost && d && !out.said) out.body.unshift(key(say(NO_ANSWER), 'lost'));
    same(r.$('setBody'), el('div', '', out.body)); same(r.$('setFoot'), el('div', '', out.foot || []));
    r.$('setFoot').classList.toggle('hidden', !(out.foot && out.foot.length)); var l = r.$('setList'); l.classList.toggle('steps', !!p.step); l.classList.remove('long'); l.classList.toggle('long', !!(out.foot && out.foot.length) && l.scrollHeight > l.clientHeight + 4);
  }
  /** Makes [a] like [b], keeping every part that stays. */
  function same(a, b) {
    var i, now = [].slice.call(a.childNodes), next = [].slice.call(b.childNodes);
    for (i = 0; i < next.length; i++) {
      var x = now[i], y = next[i];
      if (!x) { a.appendChild(y); continue; }
      if (x.nodeName !== y.nodeName || x.nodeType === 1 && (x.dataset.k !== y.dataset.k || x.type !== y.type)) { a.replaceChild(y, x); continue; }
      if (x.nodeType === 3) { if (x.data !== y.data) x.data = y.data; continue; }
      if (x.classList && x.classList.contains('pic')) continue; // the picture in it was loaded, and its row says whose it is
      [].slice.call(x.attributes).forEach(function (t) { if (!y.hasAttribute(t.name)) x.removeAttribute(t.name); });
      [].slice.call(y.attributes).forEach(function (t) { if (x.getAttribute(t.name) !== t.value) x.setAttribute(t.name, t.value); });
      x.onclick = y.onclick; x.oninput = y.oninput; x.onkeydown = y.onkeydown; x.onblur = y.onblur; x.onpointerdown = y.onpointerdown;
      if (x.nodeName === 'INPUT') { if (document.activeElement !== x && x.value !== y.value) x.value = y.value; continue; }
      same(x, y);
    }
    for (; i < now.length; i++) a.removeChild(now[i]);
  }

  // Asked before the TV shows something by surprise, or before something that is hard to take back.
  function sure(title, text, go, act) { r.ask(title, text, go, act); }
  function onTv(title, text, page) { sure(title, text, 'Open on the TV', function () { call('/api/tv', { do: 'open', page: page }).then(function () { close(); r.leave(); }).catch(r.fail); }); }
  function onlyTv(where) { return 'On the TV: Settings, ' + where + '.'; }
  function field(name, placeholder, value, more) {
    var i = make('input'); i.dataset.k = name; i.type = 'text'; i.placeholder = placeholder; i.setAttribute('aria-label', placeholder); i.autocomplete = 'off'; i.setAttribute('autocorrect', 'off'); i.spellcheck = false; i.maxLength = more.max; i.enterKeyHint = more.key;
    if (more.words) i.setAttribute('autocapitalize', 'words');
    i.value = typed[name] === undefined ? value : typed[name];
    i.oninput = function () { typed[name] = this.value; if (more.typed) more.typed(); }; i.onkeydown = function (e) { if (e.key === 'Enter' && !e.isComposing) { e.preventDefault(); this.blur(); more.enter(); } };
    return i;
  }

  var PAGES = {
    // The five groups, under what is wanted at once.
    root: { path: '/api/settings', title: 'Settings', fixed: 'setNow', draw: function (d) {
      var w = d.watch;
      return { body: [head('Settings'), list([
        row({ icon: 'look', name: 'Appearance', go: function () { open('look'); } }), row({ icon: 'apps', name: 'Your apps', go: function () { open('apps'); } }),
        row({ icon: 'eye', name: 'What watches you', value: w.trial ? 'On trial, ' + minutes() : w.cleanup, go: function () { open('watch'); } }),
        row({ icon: 'tv', name: 'This TV', go: function () { open('tv'); } }), row({ icon: 'phone', name: 'Phones and server', go: function () { open('phones'); } })
      ], 'tight')] };
    } },

    look: { path: '/api/settings', title: 'Appearance', draw: function (d) {
      var look = choice(d, 'look'), pages = choice(d, 'pages'), saver = choice(d, 'screensaver');
      var under = pages.now !== 'time' ? pages.detail : d.town ? 'Light by day, dark after sunset in ' + d.town.name : 'Light from 7 to 19, dark after that';
      function wide(id) { var c = choice(d, id); return key(el('div', 'r', [words(c.title), segments(c)]), id); }
      return { body: [say('The TV changes as you tap.'), head('Background', label(look)),
        el('div', 'sw', d.looks.map(function (l) { var b = key(make('button', l.id === look.now ? 'on' : ''), l.id); b.style.background = r.sky(l.colors); b.setAttribute('aria-label', l.name); b.setAttribute('aria-pressed', l.id === look.now); return press(b, function () { set(look, l.id); }); })),
        head('Settings pages'), segments(pages, 'wide'), say(under + '.'),
        list([wide('text'), wide('columns'), wide('clock'), switched(d, 'glow', ''),
          row({ name: 'Greeting', value: choice(d, 'greeting').now === 'on' ? d.name || 'On' : 'Off', go: function () { open('greeting'); } }),
          row({ name: 'Weather', value: d.town ? d.town.name + ', ' + label(choice(d, 'units')) : 'Off', go: function () { open('weather'); } }),
          row({ name: 'Screensaver', value: label(saver), go: function () { open('saver'); } })], 'tight')] };
    } },
    greeting: { path: '/api/settings', title: 'Greeting', draw: function (d) {
      function save() { var v = (typed.name === undefined ? d.name : typed.name).trim(); send('/api/settings', { do: 'name', value: v }).then(function () { delete typed.name; draw(); r.note('Saved'); }).catch(function () {}); }
      return { body: [list([flip('greeting', 'Show a greeting', 'On Home, by the time of day', choice(d, 'greeting').now === 'on', function (on) { set(choice(d, 'greeting'), on ? 'on' : 'off'); })]),
        el('label', 'myname', [make('span', '', 'Your name'), field('name', 'If you like', d.name, { max: 24, key: 'done', words: true, enter: save, typed: draw })])],
      foot: typed.name !== undefined && typed.name.trim() !== d.name ? [main('Save', save)] : [] };
    } },
    weather: { path: '/api/settings', title: 'Weather', start: function () { found = null; delete typed.town; }, draw: function (d) {
      function look() { var t = (typed.town || '').trim(); if (t.length < 2) return; found = { wait: true }; draw(); call('/api/settings', { do: 'search', text: t }).then(function (o) { found = o; draw(); }, function (e) { found = null; draw(); r.fail(e); }); }
      var body = [head('Town', d.town ? '' : 'Off')];
      if (d.town) body.push(list([key(el('div', 'r', words(d.town.name, d.town.region)), 'now')]));
      body.push(el('div', 'line town1', [field('town', d.town ? 'Another town' : 'Find your town', '', { max: 60, key: 'search', words: true, enter: look, typed: draw }), key(press(make('button', 'go', 'Find'), look), 'find')]));
      if (found) body.push(found.wait ? say('Looking') : found.problem ? say(found.problem) : found.towns.length ? list(found.towns.map(function (t) {
        return row({ k: 't' + t.n + t.name, name: t.name, about: t.region, end: false, go: function () { send('/api/settings', { do: 'town', n: t.n }).then(function () { found = null; delete typed.town; draw(); }).catch(function () {}); } });
      })) : say('No town by that name'));
      if (d.town) { body.push(head('Temperature'), segments(choice(d, 'units'), 'wide two')); }
      body.push(say('Only the town is sent, to open-meteo.com. Weather data by Open-Meteo.com.'));
      return { body: body, foot: d.town ? [quiet('Turn off', function () { quietly('/api/settings', { do: 'noTown' }); })] : [] };
    } },
    saver: { path: '/api/settings', title: 'Screensaver', draw: function (d) {
      var c = choice(d, 'screensaver');
      return { body: [list(c.options.map(function (o) { return mark(o.id, o.label, o.id === 'photos' && !d.photos ? 'Pick them on the TV first' : '', o.id === c.now, function () { set(c, o.id); }); }), 'tight'),
        head('On top of it'), list([switched(d, 'screensaver_time', ''), switched(d, 'screensaver_weather', '')], 'tight')],
      foot: [quiet('Start it now', function () { r.start('screensaver'); })] };
    } },

    apps: { path: '/api/apps', title: 'Your apps', draw: function (d) {
      var up = (data['/api/settings'] || {}).updates, body = [list([row({ icon: 'update', name: 'Updates', value: up ? up.says : '', go: function () { open('updates'); } })], 'tight')];
      function one(a, favorite, grip, hidden) {
        var b = key(el('div', 'r app'), a.id), open1 = key(el('button', 'open', [r.picture(a), words(a.name, a.about)]), a.id);
        if (grip) { var g = make('button', 'grip'); g.setAttribute('aria-label', 'Move ' + a.name); g.appendChild(sign('grip')); g.onpointerdown = function (e) { carry(e, b, d); }; b.appendChild(g); }
        b.appendChild(press(open1, function () { one1(a, favorite, hidden); }));
        if (!hidden) { var s = make('button', 'star' + (favorite ? ' on' : '')); s.setAttribute('aria-label', favorite ? 'Take ' + a.name + ' out of favorites' : 'Add ' + a.name + ' to favorites'); s.setAttribute('aria-pressed', favorite); s.appendChild(sign('star')); b.appendChild(press(s, function () { quietly('/api/apps', { do: 'favorite', id: a.id, on: !favorite }); })); }
        return b;
      }
      body.push(head('Favorites')); body.push(d.favorites.length ? list(d.favorites.map(function (a) { return one(a, true, true); }), 'favs') : say('Press a star to put an app in the top row of Home.'));
      if (d.rest.length) body.push(head('More apps'), list(d.rest.map(function (a) { return one(a, false); })));
      if (d.hidden.length) body.push(head('Not on Home'), list(d.hidden.map(function (a) { return one(a, false, false, true); })));
      return { body: body };
    } },
    updates: { path: '/api/settings', title: 'Updates', draw: function (d) {
      var u = d.updates;
      return { body: u.list.length ? [list(u.list.map(function (a) { return row({ k: a.id, picture: a, name: a.name, about: a.state || a.from + ' to ' + a.to, value: a.state ? '' : 'Update', end: false, go: function () { quietly('/api/apps', { do: 'update', id: a.id }); } }); })), say('Newer versions of the apps that came from Get apps.')]
        : [say(u.checking ? 'Checking' : (u.says || 'Not checked yet') + '.')],
      foot: (u.list.length > 1 ? [main('Update all', function () { quietly('/api/apps', { do: 'updateAll' }); })] : []).concat(u.checking ? [main('Checking')] : [quiet('Check again', function () { quietly('/api/apps', { do: 'check' }); })]) };
    } },

    watch: { path: '/api/settings', title: 'What watches you', draw: function (d) {
      var w = d.watch, ads = w.ads;
      return { body: [head('Apps that came with the TV'), list([
        row({ icon: 'sweep', name: 'Clean up this TV', about: 'Reporting and ads', value: w.trial ? 'On trial, ' + minutes() : w.cleanup, go: function () { open('clean'); } }),
        row({ icon: 'off', name: 'What is off', about: 'Turn on, or find a fault', value: w.off, go: function () { open('off'); } })
      ]), head('What it sends'), list([
        row({ icon: 'shield', name: 'Block ads and trackers', about: ads.busy ? 'Checking' : ads.network ? 'On, through your own network' : ads.now === 'Off' ? 'Off' : 'On, through ' + (ads.now === 'Your own' ? 'your own server' : ads.now), go: function () { open('ads'); } }),
        row({ icon: 'eye', name: 'What you watch', about: 'The TV\u2019s own switch for viewing data', go: function () { open('part', 'watching'); } }),
        row({ icon: 'cut', name: 'Cut off apps', about: 'No internet for the ones you pick', value: w.cutoff ? String(w.cutoff) : '', go: function () { open('cut'); } })
      ]), head('What may change it'), list([
        row({ icon: 'key', name: 'What apps may do', about: 'See who may listen or install', go: function () { open('part', 'rights'); } }),
        row({ icon: 'update', name: 'System updates', about: 'Ask first, or stop them', go: function () { open('part', 'updates'); } }),
        row({ icon: 'lock', name: 'Lock down this TV', about: 'All of this page, one review', go: function () { open('lock'); } })
      ])] };
    } },
    ads: { path: '/api/settings', title: 'Block ads and trackers', draw: function (d) {
      var a = d.watch.ads, own = a.options.indexOf(a.now) < 0;
      return { body: [say('A filter that stops known ad and tracking addresses in every app.')].concat(
        a.problem ? say(a.problem.replace(/\.?$/, '.')) : [], a.network ? say('Your own network does this already, for every app.') : [], a.can ? [] : say('One step is left on the TV: open Control of this TV.'),
        list((own ? [a.now] : []).concat(a.options).map(function (n) { return mark(n, n, n === a.now && a.busy ? 'Checking' : '', n === a.now, function () { if (n === a.now || a.busy || own && n === a.now) return; quietly('/api/settings', { do: 'ads', value: n }); }); }), 'tight')) };
    } },
    cut: { path: '/api/cutoff', title: 'Cut off apps', draw: function (d) {
      function one(c) {
        var b = flip(c.id, c.name, [c.about, c.blocker].filter(Boolean).join('. '), c.on, function (on) {
          call('/api/cutoff', { id: c.id, on: on }).then(function (n) { took('/api/cutoff', n); }, function (e) { if (/on the TV/.test(e.message)) onTv('Android asks once', 'Whether this app may hold others back. The question comes up on the TV when you pick the app there.', 'CutOff'); else r.fail(e); data['/api/cutoff'].rev = ''; drop(); follow(); });
        });
        if (c.blocker && !c.on) b.disabled = true; return b;
      }
      return { body: [say('A cut-off app reaches no server at all. Everything else is untouched.')].concat(
        d.vpn ? say('A VPN is connected. Android runs one at a time, so nothing can be cut off while it is on.') : d.chosen && !d.running ? say('Chosen, but not cut off right now.') : [],
        d.found.length ? [head('Tracking found on this TV'), list(d.found.map(one))] : [], d.own.length ? [head('Your apps'), list(d.own.map(one))] : []) };
    } },

    // Lock down, as a whole or one part of it.
    lock: { path: '/api/lock', title: 'Lock down this TV', draw: function (d) { return { body: locked(d, d.parts) }; } },
    part: { path: '/api/lock', title: 'What watches you', draw: function (d, id) { var p = (d.parts || []).filter(function (x) { return x.id === id; })[0]; return { title: p && p.title, body: locked(d, p && [p], true) }; } },
    lockall: { path: '/api/lock', title: 'Lock down this TV', step: true, draw: function (d) {
      if (d.busy || !d.does) { back(); return null; }
      function lines(l) { return l.map(function (t) { return make('p', '', t); }); }
      return { body: top('Stop this TV watching and reporting?', 'Your apps, the phone remote and the Home and mic buttons stay as they are.').concat(box('What it does', lines(d.does)), box('What may stop working', lines(d.risks))),
        foot: [main('Do it', function () { send('/api/lock', { key: 'all', sure: true }).then(function () { if (here() && here().name === 'lockall') back(); }).catch(function () {}); }), quiet('Not now', back)] };
    } },

    // The clean-up. The TV says which page it is at, so two phones and the TV can never be in two places.
    clean: { path: '/api/cleanup', title: 'Clean up', step: true, start: function () { pick = review = null; }, draw: function (d) {
      if (kind !== d.page) { if (kind) shownAt = Date.now(); kind = d.page; }
      if (kept && d.page !== 'busy' && d.page !== 'trial') { kept = false; if (d.page !== 'notice' && d.page !== 'asking') { swap('off'); return null; } }
      return STATES[d.page](d);
    } },
    choose: { path: '/api/cleanup', title: 'Clean up', step: true, draw: function (d) {
      if (elsewhere(d)) return null;
      if (!pick) { pick = {}; d.shelves.forEach(function (s) { s.apps.forEach(function (a) { if (a.on) pick[a.id] = true; }); }); }
      var body = top('Choose what goes off', 'Press an app to change it.'), loud = null;
      d.shelves.forEach(function (s) {
        if (loud !== s.mayStop) { loud = s.mayStop; body.push(make('h2', 'part', loud ? 'Something may stop' : 'No known side effect')); }
        body.push(head(s.title), list(s.apps.map(function (a) { return a.later ? key(el('div', 'r', words(a.name, a.later, true)), a.id) : mark(a.id, a.name, a.effect || a.note, !!pick[a.id], function () { if (pick[a.id]) delete pick[a.id]; else pick[a.id] = true; draw(); }, true); })));
      });
      var n = d.shelves.reduce(function (t, s) { return t.concat(s.apps); }, []).filter(function (a) { return pick[a.id] && !a.later; }).length;
      return { body: body, foot: [n ? main('See what changes', function () { open('review'); }) : main('Choose at least one app')] };
    } },
    review: { path: '/api/cleanup', title: 'Clean up', step: true, start: function () {
      review = null; var d = data['/api/cleanup'], ids = [];
      d.shelves.forEach(function (s) { s.apps.forEach(function (a) { if (!a.later && (pick ? pick[a.id] : a.on)) ids.push(a.id); }); });
      call('/api/cleanup', { do: 'review', ids: ids }).then(function (o) { review = o; draw(); }, function (e) { r.fail(e); if (here() && here().name === 'review') back(); });
    }, draw: function (d) {
      if (elsewhere(d)) return null;
      if (!review) return { body: [say('Reading the TV')] };
      var one = review.count === 1, stop = [];
      review.stops.forEach(function (s) { stop.push(el('div', 'stops', [sign(AREAS[s.area]), el('div', '', [make('b', '', s.what), make('small', '', s.because)])])); });
      var goes = el('dl'); review.goes.forEach(function (g) { goes.appendChild(make('dt', '', g.title)); goes.appendChild(make('dd', '', g.names)); });
      return { body: top('Turn off ' + review.apps + '?', 'For ten minutes, to try. Keeping ' + (one ? 'it' : 'them') + ' off is a separate step.').concat(box('May stop working', stop.concat(make('p', '', review.rest))), box('Goes off', goes), box('Stays on', make('p', '', review.stays))),
        foot: [main('Turn off for ten minutes', function () {
          var ids = review.ids; review.sent = true; draw();
          send('/api/cleanup', { do: 'try', ids: ids }).then(function () { home(); }, function () { if (review) { review.sent = false; draw(); } });
        })].map(function (b) { return review.sent ? main('Turning off') : b; }) };
    } },
    off: { path: '/api/cleanup', title: 'What is off', step: true, start: function () { asked = false; }, draw: function (d) {
      // The list can be read while the TV asks. The question takes over once something was asked for here.
      if (d.page === 'notice' && here().name === 'off' && d.notice.id !== 'nothing' || d.page === 'asking' && asked) { swap('clean'); return null; }
      var free = d.page !== 'busy' && d.page !== 'trial' && !lost, body, n = d.off || 0;
      if (d.page === 'looking') return { body: top('What is off').concat(say('Reading the TV')) };
      body = d.page === 'busy' ? progress(d) : top(n ? are(n) + ' off' : (d.days || []).length ? d.before : 'Nothing is off', d.said ? d.said + '.' : n ? 'Nothing was deleted. Press an app to turn it on again.' : 'Apps you turn off are listed here with the date.');
      if (d.page === 'trial') body.push(list([row({ name: 'Does everything still work?', about: 'On trial', value: minutes(), go: function () { swap('clean'); } })]));
      (d.days || []).forEach(function (day) { body.push(head(day.title), list(day.apps.map(function (a) { return row({ k: a.id, name: a.name, about: a.note, wrap: true, value: free ? 'Turn on' : '', end: false, go: free ? function () { asked = true; quietly('/api/cleanup', { do: 'back', ids: [a.id] }); } : null }); }))); });
      if (d.uninstall && free) body.push(say(d.uninstall));
      return { body: body, foot: free && d.off ? [main('Something stopped working', function () { fault = ''; eased = false; open('broke'); }), quiet('Turn all of them on', function () { all(d.off); })] : [] };
    } },
    broke: { path: '/api/cleanup', title: 'Clean up', step: true, draw: function (d) {
      if (d.page === 'notice' && d.notice.id !== 'nothing' || d.page === 'asking' || d.page === 'trial') { home(); return null; }
      if (d.page === 'busy') return { body: progress(d) };
      if (!d.off) { back(); return null; }
      var s = d.symptoms.filter(function (x) { return x.id === fault; })[0];
      var body = top('What stopped working?', eased && d.said ? d.said + '.' : 'This finds the likely app among those you turned off.');
      body.push(el('div', 'fault', d.symptoms.map(function (x) { var b = key(el('button', x.id === fault ? 'on' : '', [sign(AREAS[x.id]), make('span', '', x.title)]), x.id); b.setAttribute('aria-pressed', x.id === fault); return press(b, function () { fault = x.id; draw(); }); })));
      if (s && s.apps.length) body.push(box('', [make('p', '', 'Known for this')].concat(s.apps.map(function (a) { return key(el('div', 'known', [make('h4', '', a.name), make('p', '', [a.effect ? a.effect + '.' : '', a.since].filter(Boolean).join(' '))]), a.id); }))), say('Still not working after this? Turn all of them on and try once more.'));
      else if (s) body.push(say('Nothing we turned off is known for this. Turn all of them on to be sure.'));
      var some = s && s.apps.length;
      return { body: body, foot: (some ? [main(some === 1 ? 'Turn it on again' : 'Turn on these ' + some, function () { send('/api/cleanup', { do: 'back', ids: s.apps.map(function (a) { return a.id; }) }).then(function () { fault = ''; eased = true; draw(); }).catch(function () {}); })] : []).concat(quiet('Turn all of them on', function () { all(d.off); })) };
    } },

    tv: { path: '/api/settings', title: 'This TV', draw: function (d) {
      var t = d.tv;
      return { body: [head('When it is slow'), list([
        row({ icon: 'turn', name: 'Restart the TV', about: t.since, go: function () { sure('Restart the TV?', 'Whatever is playing stops. The remote comes back by itself when the TV is on again.' + (d.watch.trial ? ' The trial ends too, and the apps turn on again.' : ''), 'Restart', function () { call('/api/tv', { do: 'restart' }).then(function () { close(); r.leave(); r.note('The TV is restarting'); }).catch(r.fail); }); } }),
        row({ icon: 'broom', name: 'Clear temporary files', about: t.cleared || 'Your apps and sign-ins stay', go: function () { if (!t.clearing) call('/api/tv', { do: 'clear' }).catch(r.fail); } }),
        row({ icon: 'speed', name: 'Speed test', about: 'The TV\u2019s own internet', value: t.down, go: function () { open('speed'); } })
      ]), head('Buttons and control'), list([
        row({ icon: 'remote', name: 'Buttons on the remote', about: 'Choose what the extra buttons open', go: function () { open('buttons'); } }),
        row({ icon: 'key', name: 'Control of this TV', value: t.control, go: function () { open('control'); } })
      ]), head('More'), list([
        row({ icon: 'gear', name: 'Android\u2019s own settings', about: 'Opens on the TV', go: function () { onTv('Android\u2019s own settings', 'They open on the TV now, over what it shows.', 'android'); } }),
        row({ icon: 'list', name: 'What\u2019s on this TV', about: 'A list of what came with it', go: function () { open('report'); } }),
        row({ icon: 'home', name: 'Run setup again', about: 'Nothing is lost', go: function () { onTv('Run setup again?', 'It starts on the TV and here. Your apps and choices stay as they are.', 'setup'); } })
      ])] };
    } },
    speed: { path: '/api/tv', title: 'Speed test', step: true, draw: function (d) {
      var s = d.speed, big = s.running ? s.live : s.down;
      var body = top(s.running ? s.phase || 'Starting' : s.down === null ? 'How fast is the internet?' : 'Done', s.problem || (s.running || s.down !== null ? '' : 'The TV measures its own connection. It takes less than a minute.'));
      if (s.running || s.down !== null) body.push(box('', [el('div', 'left', [make('span', 'big', String(big || 0)), make('p', '', 'Mbps')])].concat(s.running ? bar(s.progress) : [])));
      if (!s.running && s.down !== null) body.push(list([row({ name: 'Download', value: s.down + ' Mbps' }), s.up === null ? null : row({ name: 'Upload', value: s.up + ' Mbps' }), s.ping === null ? null : row({ name: 'Response time', value: s.ping + ' ms' })], 'tight'));
      return { body: body, foot: [s.running ? quiet('Stop', function () { quietly('/api/tv', { do: 'stopSpeed' }); }) : main(s.down === null ? 'Start' : 'Test again', function () { quietly('/api/tv', { do: 'speed' }); })] };
    } },
    buttons: { path: '/api/tv', title: 'Buttons on the remote', draw: function (d) {
      var b = d.buttons; if (b.heard) { swap('button', b.heard); return null; }
      if (!b.can) return { body: [say('One step is left on the TV: open Control of this TV.')], foot: [main('Control of this TV', function () { swap('control'); })] };
      return { body: (b.waiting ? [box('Press the button', make('p', '', 'On the TV\u2019s own remote, now. The phone is waiting for it.'))] : [say('Give an extra button of the TV\u2019s remote an app of your own.')])
        .concat(b.list.length ? list(b.list.map(function (x) { return row({ k: x.id, name: x.name, value: x.label, go: function () { open('button', x); } }); }), 'tight') : []),
      foot: [b.waiting ? quiet('Stop waiting', function () { quietly('/api/tv', { do: 'deaf' }); }) : main('Add a button', function () { quietly('/api/tv', { do: 'hear' }); })] };
    } },
    button: { path: '/api/tv', title: 'Buttons on the remote', draw: function (d, b) {
      function choose(opens) { send('/api/tv', { do: 'button', id: b.id, opens: opens }).then(function () { if (here() && here().name === 'button') { trail.pop(); if (here() && here().name === 'buttons') shown(); else open('buttons'); } }).catch(function () {}); }
      function one(id, name, a) { var o = mark(id, name, '', id === b.opens, function () { choose(id); }); if (a) o.insertBefore(r.picture(a), o.firstChild); return o; }
      return { title: b.name, body: [head('What it opens'), list([one('settings', 'TV settings'), one('tv', 'Left to the TV')], 'tight'), head('Apps'), list(r.mine().map(function (a) { return one(a.id, a.name, a); }))],
        foot: b.opens ? [quiet('Forget this button', function () { choose(''); })] : [] };
    } },
    control: { path: '/api/tv', title: 'Control of this TV', step: true, draw: function (d) {
      var steps = function () { call('/api/tv', { do: 'open', page: 'Control' }).then(function () { r.note('Look at the TV'); }).catch(r.fail); };
      var c = d.control, n = c.names, closed = c.refused || c.question === 'Closed' || c.question === 'Missing';
      if (c.stage === 'Done') return { body: top('Connected', 'The phone remote, the clean-up and quiet updates work.').concat(list(c.list.map(function (x) { return row({ name: x.title, value: x.on ? 'On' : 'Off', closed: x.on }); }), 'tight')) };
      if (c.stage === 'Allow' && c.waiting) return { body: top('Look at the TV', 'Android is asking there, and only the TV can answer. Use the TV\u2019s own remote.').concat(r.dialog('Allow ' + n.debugging + '?', 'Always allow from this computer', ['Cancel', 'Allow'], 'Allow'),
        r.steps(['Tick \u201CAlways allow from this computer\u201D. The computer it means is this app.', 'Move to Allow and press OK. Cancel may light up first.'])), foot: [main('Waiting for the TV'), quiet('Not now', function () { if (!back()) close(); })] };
      // A question that went away unanswered keeps the next one from showing. The TV's page says what helps.
      if (c.stage === 'Allow' && c.question === 'Missing') return { body: top('Android did not ask', 'That happens after a question went away without an answer. The TV shows what to do. Have its own remote at hand.'), foot: [main('Show the steps on the TV', steps)] };
      if (c.stage === 'Allow') return { body: top(closed ? 'The TV got no yes' : 'Connect to the TV', closed ? 'Ask again, and choose Allow this time.' : 'Android asks on the TV whether this app may control it. Have the TV\u2019s own remote at hand.'),
        foot: [main(closed ? 'Ask again' : 'Connect', function () { quietly('/api/tv', { do: c.question === 'None' ? 'allow' : 'askAgain' }); })].concat(closed ? quiet('Show the steps on the TV', steps) : []) };
      return { body: top('One step comes first', 'The TV has to allow it, once. That is done with the TV\u2019s own remote, and the TV shows the steps one at a time.'), foot: [main('Show the steps on the TV', steps)] };
    } },
    report: { title: 'What\u2019s on this TV', start: function () { report = null; call('/api/tv?report').then(function (o) { report = o; draw(); }).catch(r.fail); }, draw: function () {
      if (!report) return { body: [say('Reading the TV')] };
      return { body: [el('div', 'figures', report.figures.map(function (f) { return el('div', '', [make('b', '', String(f.n)), make('span', '', f.what)]); })), say('Handy for adding a new TV to the catalog. Not in it: the serial number, your accounts, your network, or which apps you installed.'), el('pre', '', report.text)],
        foot: [main('Copy the list', function (b) { r.copy(report.text) ? r.note('Copied') : r.note('Hold the list to copy it'); })] };
    } },

    phones: { path: '/api/settings', title: 'Phones and server', draw: function (d) {
      var p = d.phones;
      return { body: [head('Phones'), list([
        row({ icon: 'phone', name: 'Paired phones', about: 'Add or forget on the TV', value: String(p.paired), go: function () { onTv('Paired phones', 'The code for another phone shows only on the TV, and phones are forgotten there too.', 'Remote'); } }),
        row({ icon: 'share', name: 'Send links from any app', about: 'With the Share button of your phone', go: function () { open('share'); } }), switched(d, 'wake', undefined, 'off')
      ]), head('Your own server'), list([
        row({ icon: 'mic', name: 'Your assistant', about: 'The microphone button', value: r.assistant() || (p.assistant ? 'Connected' : 'Not connected'), go: function () { open('assist'); } }),
        row({ icon: 'server', name: 'Your services', about: 'Shown only on the TV', go: function () { onTv('Your services', 'Their addresses stay on the TV, so they are set there.', 'Services'); } }),
        row({ icon: 'apps', name: 'Apps for your server', about: 'Jellyfin, Immich and more', go: function () { close(); r.getApps(); } }),
        row({ icon: 'lock', name: p.vpn.name, value: p.vpn.on ? 'Connected' : 'Not connected', go: p.vpn.id ? function () { sure(p.vpn.name, 'It opens on the TV, where you connect or change it.', 'Open on the TV', function () { call('/api/launch', { id: p.vpn.id }).then(function () { close(); r.leave(); }).catch(r.fail); }); } : null })
      ])] };
    } },
    share: { title: 'Send links from any app', fixed: 'steps', start: r.shareSteps, draw: function () { return { body: [] }; } },
    assist: { title: 'Your assistant', fixed: 'assist', start: r.assistLook, draw: function () { return { body: [] }; } }
  };

  function bar(part) { var i = make('i'); i.style.width = Math.max(0, Math.min(100, part)) + '%'; return el('div', 'barl', i); }
  function progress(d) { var n = d.of || 0; return top(d.doing || 'One moment').concat(n ? box('', [make('p', '', (d.done || 0) + ' of ' + n), bar((d.done || 0) / n * 100)]) : []); }
  /** Back to the clean-up's own page, whatever was open on top of it. */
  function home() { while (trail.length && ['choose', 'review', 'broke', 'off', 'clean'].indexOf(here().name) >= 0) trail.pop(); open('clean'); }
  /** True, and off to that page, when the TV is no longer where a choice can be made. */
  function elsewhere(d) { if (d.page === 'found' || d.page === 'nothing') return false; if (review && review.sent) return false; home(); return true; }
  function all(n) { sure('Turn on ' + (n === 1 ? 'the 1 app' : 'all ' + n + ' apps') + '?', 'Everything tv-freedom turned off comes back, reporting and ads too.', 'Turn all of them on', function () { asked = true; quietly('/api/cleanup', { do: 'backAll' }); }); }
  function way(d, w) {
    switch (w.id) {
      case 'Steps': quietly('/api/cleanup', { do: 'seen' }); swap('control'); break;
      case 'Connect': case 'Ask': case 'Reconnect': quietly('/api/cleanup', { do: 'retry', id: d.notice.id }); break;
      case 'Again': quietly('/api/cleanup', d.notice.id === 'timeup' || d.notice.id === 'restart' ? { do: 'seen' } : { do: 'retry', id: d.notice.id }); break;
      case 'Home': quietly('/api/cleanup', { do: 'seen' }); close(); r.leave(); break;
      case 'WhatIsOff': open('off'); break;
      case 'Scan': quietly('/api/cleanup', { do: 'scan' }); break;
      case 'Choose': pick = null; open('choose'); break;
      default: quietly('/api/cleanup', { do: 'seen' });
    }
  }
  var STATES = {
    looking: function () { return { body: top('Clean up', 'Looking at what came with this TV.'), foot: [main('One moment')] }; },
    busy: function (d) { return { said: lost, body: lost ? top('The TV does not answer', 'What it was doing goes on without this phone.') : progress(d) }; },
    asking: function () { return PAGES.control.draw({ control: { stage: 'Allow', waiting: true, names: { debugging: 'USB debugging' }, question: 'None' } }); },
    notice: function (d) {
      var n = d.notice;
      return { body: top(n.title, n.line).concat(n.head || n.body ? box(n.head, n.body ? make('p', '', n.body) : []) : []), foot: n.ways.map(function (w, i) { return i ? quiet(w.label, function () { way(d, w); }) : main(w.label, function () { way(d, w); }); }) };
    },
    nothing: function (d) {
      var n = d.nothing, more = d.extra;
      return { body: top(n.title, d.said ? d.said + '.' : n.line).concat(box(n.head, make('p', '', n.body)), more ? list([row({ name: more === 1 ? '1 more does something you may use' : more + ' more do something you may use', about: 'They stay on, unless you choose them yourself', wrap: true, go: function () { pick = null; open('choose'); } })]) : []),
        foot: (d.off ? [main('See what is off', function () { open('off'); })] : []).concat(quiet('Scan again', function () { quietly('/api/cleanup', { do: 'scan' }); })) };
    },
    returned: function (d) {
      var l = d.returned, one = l.length === 1;
      return { body: top(are(l.length) + ' on again', 'You had turned ' + (one ? 'it' : 'them') + ' off. An update of the TV can switch ' + (one ? 'it' : 'them') + ' back on.').concat(list(l.map(function (a) { return row({ k: a.id, name: a.name, about: a.since }); })), say('Turning them off again is a new trial of ten minutes.')),
        foot: [main('Turn off again', function () { quietly('/api/cleanup', { do: 'offAgain' }); }), quiet(one ? 'Leave it on' : 'Leave them on', function () { quietly('/api/cleanup', { do: 'leaveOn' }); })] };
    },
    found: function (d) {
      var one = d.can === 1, more = d.mayStop;
      var body = top(count(d.can) + ' can go', d.said ? d.said + '.' : (one ? 'It' : 'They') + ' came with this TV. No side effect is known for ' + (one ? 'it' : 'any of them') + '.');
      body.push(list(d.groups.map(function (g) { return key(el('div', 'r kind', [sign(KINDS[g.id]), words(g.title, g.names, true), make('em', 'num', String(g.count))]), g.id); })));
      if (more) body.push(list([row({ name: more + ' more ' + (more === 1 ? 'does' : 'do') + ' something you may use', about: more === 1 ? 'It stays on, unless you choose it yourself' : 'They stay on, unless you choose them yourself', wrap: true, go: function () { pick = null; open('choose'); } })]));
      body.push(say('Nothing is deleted. The TV turns them on again after ten minutes, unless you keep them off.'), list([row({ name: 'Scan again', about: d.checked, end: false, go: function () { quietly('/api/cleanup', { do: 'scan' }); } })]));
      return { body: body, foot: [main('See what changes', function () { pick = null; open('review'); }), quiet('Choose myself', function () { pick = null; open('choose'); })] };
    },
    trial: function (d) {
      var t = d.trial, one = t.count === 1;
      if (lost) return { said: true, body: top('The TV does not answer', 'At ' + t.at + ' it turns the ' + (one ? 'app' : 'apps') + ' on again by itself.') };
      function act(what) { return function () { kept = what === 'keep'; send('/api/cleanup', { do: what, trial: t.id }).catch(function () { kept = false; }); }; }
      var tries = [['play', 'Play something, with sound'], ['remote', 'Use the TV\u2019s own remote'], ['plug', 'Switch to a box, and back'], ['cast', 'Cast from your phone']];
      return { body: top('Does everything still work?', d.said ? d.said + '.' : are(t.count) + ' off, on trial.' + (t.expected.length ? ' Expected: ' + t.expected.join('. ') + '.' : '')).concat(
        box('', [el('div', 'left', [make('span', /^\d/.test(minutes()) ? 'big' : 'big words', minutes()), make('p', '', 'At ' + t.at + ' the TV turns ' + (one ? 'it' : 'them') + ' on again, unless you keep ' + (one ? 'it' : 'them') + ' off.')]), bar((leftAt - Date.now()) / 6000)]),
        el('div', 'box1 tries', tries.map(function (x) { return el('div', 'try1', [sign(x[0]), make('span', '', x[1])]); }))),
      foot: [main('Go and try the TV', function () { close(); r.leave(); }), el('div', 'two', [quiet(one ? 'Keep it off' : 'Keep them off', act('keep')), quiet('Turn on again', act('end'))])] };
    }
  };

  function locked(d, parts, one) {
    if (d.looking || !parts) return [say('Reading this TV')];
    function line(l) {
      var busy = d.busy === l.key, does = l.leads !== 'Nowhere' && !d.busy;
      return row({ k: l.key, name: l.title, about: l.detail, wrap: true, value: busy ? 'Working' : l.status, warn: !busy && l.found === 'Open', closed: !busy && l.found === 'Closed', end: false, go: does ? function () { pressed(l); } : null });
    }
    function lines(l) { var e = list(l.map(line)); e.classList.add('said'); return e; }
    var body = one ? (d.note ? [say(d.note + '.')] : []) : [say(d.note ? d.note + '.' : d.summary + '. Read from this TV.')], up = d.top.filter(function (l) { return !one || l.key === 'link' || l.key === 'trial'; });
    if (up.length) body.push(lines(up));
    parts.forEach(function (p) { if (!one) body.push(make('h2', 'part', p.title)); body.push(say(p.about), lines(p.rows)); });
    return body;
  }
  function pressed(l) {
    if (!l.phone) { sure(l.title, 'This is how the phone reaches the TV, so it can only be closed on the TV itself. ' + onlyTv('What watches you, Lock down this TV'), 'Close', function () {}); return; }
    if (l.leads === 'Cleanup') { open(l.key === 'link' ? 'control' : 'clean'); return; }
    if (l.leads === 'CutOff') { open('cut'); return; }
    if (l.leads === 'OnTv') { sure(l.title, l.detail + '. No app can see or change this switch, so it opens on the TV and you use it there.', 'Open on the TV', function () { call('/api/lock', { do: 'open', key: l.key }).then(function () { close(); r.leave(); }).catch(r.fail); }); return; }
    if (l.ask === 'review') { open('lockall'); return; }
    function go() { quietly('/api/lock', { key: l.key, sure: true }); }
    if (l.ask) sure(l.title, l.ask, 'Go on', go); else go();
  }

  // One app up close: the same card as everywhere, with what else can be done with it.
  function one1(a, favorite, hidden) {
    var more = [];
    function add(name, body) { more.push({ name: name, go: function () { r.shut(); quietly('/api/apps', body); } }); }
    if (!hidden) add(favorite ? 'Take out of favorites' : 'Add to favorites', { do: 'favorite', id: a.id, on: !favorite });
    add(hidden ? 'Show on Home' : 'Hide from Home', { do: 'hide', id: a.id, on: !hidden });
    r.card(a, more);
  }
  // A favorite carried by its handle. All rows are the same height, so its place follows from how far it went.
  function carry(e, item, d) {
    if (e.button || dragging) return; e.preventDefault(); r.tap(22);
    // The rows on the page may be older than the ones this was drawn with, so they are looked up by what they stand for.
    var all = [].slice.call(r.$('setBody').querySelectorAll('.favs > .app')), row1 = all.filter(function (x) { return x.dataset.k === item.dataset.k; })[0], from = all.indexOf(row1), at = from, high = row1.offsetHeight, y = e.clientY, body = r.$('setList'), top0 = body.scrollTop, grip = row1.querySelector('.grip');
    dragging = true; row1.classList.add('lifted'); try { grip.setPointerCapture(e.pointerId); } catch (x) {}
    function move(n) {
      var by = Math.max(-from * high, Math.min((all.length - 1 - from) * high, n.clientY - y + body.scrollTop - top0)), to = from + Math.round(by / high);
      row1.style.transform = 'translateY(' + by + 'px)';
      if (to !== at) { at = to; r.tap(); }
      all.forEach(function (x, i) { if (x !== row1) x.style.transform = i > from && i <= at ? 'translateY(-' + high + 'px)' : i < from && i >= at ? 'translateY(' + high + 'px)' : ''; });
    }
    function done(n) {
      grip.removeEventListener('pointermove', move); grip.removeEventListener('pointerup', done); grip.removeEventListener('pointercancel', done);
      all.forEach(function (x) { x.style.transform = ''; }); row1.classList.remove('lifted'); dragging = false;
      if (n.type === 'pointerup' && at !== from) {
        d.favorites.splice(at, 0, d.favorites.splice(from, 1)[0]); draw(); drop(); sending++;
        function ids(l) { return l.map(function (a) { return a.id; }); }
        call('/api/order', { favorites: ids(d.favorites), rest: ids(d.rest) }).catch(r.fail).then(function () { sending--; if (data['/api/apps']) data['/api/apps'].rev = ''; follow(); });
      } else draw();
    }
    grip.addEventListener('pointermove', move); grip.addEventListener('pointerup', done); grip.addEventListener('pointercancel', done);
  }

  // The time that is left runs on by itself.
  setInterval(function () { if (!document.hidden && here() && leftAt && /root|watch|clean|off/.test(here().name)) draw(); }, 1000);
  document.addEventListener('visibilitychange', function () { if (document.hidden) drop(); else if (here()) follow(); });

  return {
    open: function (name, arg) { trail = []; open(name || 'root', arg); }, back: back, close: close, redraw: draw,
    on: function () { return trail.length > 0; }
  };
}
