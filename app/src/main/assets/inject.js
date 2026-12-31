// Läuft in jedem Frame der Seite: meldet Videos an die App und steuert das ausgewählte.
(function () {
  'use strict';
  if (window.__tvsendLoaded) return;
  Object.defineProperty(window, '__tvsendLoaded', { value: true });
  var bridge = window.tvBridge;
  if (!bridge) return;

  var frame = Math.random().toString(36).slice(2);
  var roots = [];                // Shadow-Roots, auch geschlossene
  var nextId = 1, ids = new WeakMap(), elements = {};
  var selected = null, pending = null, quiet = false, hadVideos = false;
  var expanded = null, saved = new Map(), drm = false;

  var attach = Element.prototype.attachShadow;
  Element.prototype.attachShadow = function (init) {
    var root = attach.call(this, init);
    roots.push(root);
    return root;
  };

  function send(message) {
    message.frame = frame;
    bridge.postMessage(JSON.stringify(message));
  }

  function all(selector) {
    var out = Array.prototype.slice.call(document.querySelectorAll(selector));
    roots.forEach(function (r) { if (r.host.isConnected) out.push.apply(out, r.querySelectorAll(selector)); });
    return out;
  }

  function finite(n) { return n === Infinity ? 'live' : (isFinite(n) && n > 0 ? n : -1); }

  function areaOf(v) {
    var r = v.getBoundingClientRect();
    var visible = getComputedStyle(v).visibility !== 'hidden';
    return visible ? (r.width * r.height) / (screen.width * screen.height) : 0;
  }

  function signature(v) {
    var parts = [], e = v;
    for (var i = 0; e && i < 3; i++, e = e.parentElement) {
      parts.push(e.tagName + (e.id && !/\d{3}/.test(e.id) ? '#' + e.id : ''));
    }
    return location.host + '|' + parts.join('<');
  }

  function describe(v) {
    if (!v.currentSrc && !v.srcObject && v.readyState === 0) return null;
    if (v.preload === 'none') v.preload = 'metadata';
    var area = areaOf(v);
    if (area < 0.005 && !(v.duration >= 60)) return null;
    if (!ids.has(v)) { ids.set(v, nextId); elements[nextId++] = v; }
    return {
      id: ids.get(v), src: v.currentSrc, duration: finite(v.duration), area: area,
      muted: v.muted || v.volume === 0, loop: v.loop, playing: !v.paused && !v.ended,
      height: v.videoHeight, signature: signature(v)
    };
  }

  // ---- Vollbild per CSS: funktioniert ohne Nutzergeste und auch durch fremde iframes hindurch ----
  function style(el, rules) {
    if (!saved.has(el)) saved.set(el, el.getAttribute('style'));
    for (var k in rules) {
      if (el.style.getPropertyValue(k) !== rules[k] || el.style.getPropertyPriority(k) !== 'important') {
        el.style.setProperty(k, rules[k], 'important');
      }
    }
  }

  var FULL = {
    position: 'fixed', top: '0px', left: '0px', right: 'auto', bottom: 'auto', width: '100vw', height: '100vh',
    'max-width': 'none', 'max-height': 'none', 'min-width': '0px', 'min-height': '0px', margin: '0px', padding: '0px',
    border: '0px', transform: 'none', opacity: '1', visibility: 'visible', display: 'block',
    'z-index': '2147483647', 'object-fit': 'contain', 'background-color': 'rgb(0, 0, 0)'
  };
  // Alles, was für position:fixed einen eigenen Bezugsrahmen aufmacht oder abschneidet.
  var ANCESTOR = {
    transform: 'none', filter: 'none', perspective: 'none', contain: 'none', 'container-type': 'normal',
    'backdrop-filter': 'none', 'will-change': 'auto', 'clip-path': 'none', opacity: '1', overflow: 'visible',
    translate: 'none', scale: 'none', rotate: 'none', 'content-visibility': 'visible', 'z-index': '2147483647'
  };

  function expand(el) {
    expanded = el;
    style(el, FULL);
    var child = el, parent = el.parentNode;
    while (parent && parent !== document) {
      if (parent instanceof ShadowRoot) { hideSiblings(parent, child); child = parent.host; }
      else {
        hideSiblings(parent, child);
        style(parent, ANCESTOR);
        if (getComputedStyle(parent).display === 'none') style(parent, { display: 'block' });
        child = parent;
      }
      parent = child.parentNode;
    }
    style(document.documentElement, { 'background-color': 'rgb(0, 0, 0)' });
    if (window !== window.parent) window.parent.postMessage({ __tvsend: 'expand' }, '*');
  }

  function hideSiblings(parent, keep) {
    Array.prototype.forEach.call(parent.children, function (s) {
      if (s === keep || !s.style || /^(SCRIPT|STYLE|LINK|HEAD|SOURCE|TRACK)$/.test(s.tagName)) return;
      style(s, { visibility: 'hidden', 'pointer-events': 'none' });
      // Kinder können visibility überschreiben, deshalb zusätzlich durchsichtig.
      style(s, { opacity: '0' });
    });
  }

  function collapse() {
    if (!expanded) return;
    expanded = null;
    saved.forEach(function (value, el) {
      if (value === null) el.removeAttribute('style'); else el.setAttribute('style', value);
    });
    saved.clear();
    if (window !== window.parent) window.parent.postMessage({ __tvsend: 'collapse' }, '*');
  }

  window.addEventListener('message', function (e) {
    if (!e.data || !e.data.__tvsend || e.source === window) return;
    e.stopImmediatePropagation();
    if (e.data.__tvsend === 'collapse') return collapse();
    var f = all('iframe').filter(function (x) { return x.contentWindow === e.source; })[0];
    if (f) expand(f);
  }, true);

  document.addEventListener('encrypted', function () { drm = true; }, true);

  // ---- Steuerung ----
  function play(v) {
    var p = v.play();
    if (p && p.catch) p.catch(function () {});
  }

  function pauseOthers() {
    all('video').forEach(function (v) { if (v !== selected && !v.paused) v.pause(); });
  }

  function trySeek() {
    if (!pending || !selected || selected.readyState < 1 || !isFinite(selected.duration)) return;
    var d = selected.duration;
    // Läuft im selben Player erst Werbung, passt die Dauer noch nicht. Dann warten.
    var fits = pending.duration > 0 ? Math.abs(d - pending.duration) <= 5 : d > pending.position + 5;
    if (!fits) return;
    selected.currentTime = pending.position;
    pending = null;
  }

  function clickPlay() {
    var selectors = ['.vjs-big-play-button', '.jw-icon-display', '.plyr__control--overlaid', '.fp-play', '.mejs__overlay-button',
      '.ytp-large-play-button', 'button[class*="play" i]', '[role="button"][class*="play" i]', 'div[class*="play-button" i]',
      'div[class*="playbutton" i]', 'button[aria-label*="play" i]', 'button[aria-label*="abspielen" i]',
      'button[title*="play" i]'];
    for (var i = 0; i < selectors.length; i++) {
      var hit = all(selectors[i]).map(function (e) { return { e: e, r: e.getBoundingClientRect() }; })
        .filter(function (x) { return x.r.width >= 24 && x.r.height >= 24 && !x.e.closest('a[href]'); })
        .sort(function (a, b) { return b.r.width * b.r.height - a.r.width * a.r.height; })[0];
      if (hit) { hit.e.click(); return; }
    }
    var v = all('video').sort(function (a, b) { return areaOf(b) - areaOf(a); })[0];
    if (v && areaOf(v) > 0.05) play(v);
  }

  var commands = {
    select: function (c) {
      var v = elements[c.id];
      if (!v || !v.isConnected) return send({ type: 'lost' });
      if (selected && selected !== v) { selected.pause(); collapse(); }
      selected = v; quiet = true;
      pending = c.position > 0 ? { position: c.position, duration: c.duration } : null;
      pauseOthers();
      v.controls = false; v.muted = false; v.volume = 1;
      expand(v); trySeek(); play(v); state();
    },
    quiet: function () { quiet = true; if (selected) { selected = null; } pauseOthers(); },
    release: function () { selected = null; pending = null; quiet = false; collapse(); },
    toggle: function () { if (selected) { if (selected.paused) play(selected); else selected.pause(); state(); } },
    pause: function () { if (selected) { selected.pause(); state(); } },
    play: function () { if (selected) { play(selected); state(); } },
    seek: function (c) {
      if (!selected) return;
      pending = null;
      var end = isFinite(selected.duration) ? selected.duration - 1 : Infinity;
      selected.currentTime = Math.max(0, Math.min(end, selected.currentTime + c.by));
      state();
    },
    clickPlay: clickPlay
  };

  bridge.onmessage = function (e) {
    var c = JSON.parse(e.data);
    if (commands[c.cmd]) commands[c.cmd](c);
  };

  function state() {
    var v = selected;
    send({
      type: 'state', position: v.currentTime || 0, duration: finite(v.duration), paused: v.paused,
      waiting: v.readyState < 3 && !v.paused, ended: v.ended, error: v.error ? v.error.code : 0, drm: drm
    });
  }

  function tick() {
    if (selected) {
      if (!selected.isConnected) {
        selected = null; collapse();
        send({ type: 'lost' });
      } else {
        expand(selected);
        trySeek();
        state();
      }
    } else if (expanded) {
      if (expanded.isConnected) expand(expanded); else collapse();
    }
    if (quiet) pauseOthers();
    for (var k in elements) if (!elements[k].isConnected && elements[k] !== selected) { ids.delete(elements[k]); delete elements[k]; }
    var videos = all('video').map(describe).filter(Boolean);
    if (videos.length || hadVideos) send({ type: 'videos', videos: videos });
    hadVideos = videos.length > 0;
  }

  send({ type: 'hello' });
  setInterval(tick, 700);
})();
