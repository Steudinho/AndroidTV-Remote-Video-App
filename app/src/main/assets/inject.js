// Läuft in jedem Frame der Seite: meldet Videos an die App und steuert das ausgewählte.
(function () {
  'use strict';
  // Die Prüfung „Ich bin ein Mensch“ bleibt unangetastet.
  if (location.hostname === 'challenges.cloudflare.com') return;
  if (window.__tvsendLoaded) return;
  Object.defineProperty(window, '__tvsendLoaded', { value: true });
  var bridge = window.tvBridge;
  if (!bridge) return;

  // Setzt die App für Seiten mit so einer Prüfung: dann keine Funktionen des Browsers verändern.
  var PLAIN = false;

  var frame = Math.random().toString(36).slice(2);
  var roots = [];                // Shadow-Roots, auch geschlossene
  var nextId = 1, ids = new WeakMap(), elements = {};
  var selected = null, pending = null, quiet = false, hadVideos = false;
  var expanded = null, saved = new Map(), drm = false;

  var attach = Element.prototype.attachShadow;
  if (!PLAIN) Element.prototype.attachShadow = function (init) {
    var root = attach.call(this, init);
    roots.push(root);
    return root;
  };

  // ---- Qualität: so hoch, wie der Bildschirm sie zeigen kann ----
  function target() { return Math.max(1080, Math.round(Math.min(screen.width, screen.height) * devicePixelRatio)); }

  function bestHeight(heights) {
    var fits = heights.filter(function (h) { return h <= target(); });
    return fits.length ? Math.max.apply(null, fits) : Math.min.apply(null, heights);
  }

  // HLS: Aus der Übersicht aller Stufen die kleinen streichen. Ab 720p darf der Player weiter selbst wählen.
  function filterPlaylist(text) {
    if (typeof text !== 'string' || text.slice(0, 7) !== '#EXTM3U' || text.indexOf('#EXT-X-STREAM-INF') < 0) return text;
    var lines = text.split('\n'), heights = [];
    function heightOf(line) {
      var m = /RESOLUTION=(\d+)x(\d+)/.exec(line);
      return m ? Math.min(+m[1], +m[2]) : 0;
    }
    lines.forEach(function (l) { if (l.indexOf('#EXT-X-STREAM-INF') === 0 && heightOf(l)) heights.push(heightOf(l)); });
    if (heights.length < 2) return text;
    var best = bestHeight(heights), least = Math.min(best, 700), out = [];
    for (var i = 0; i < lines.length; i++) {
      if (lines[i].indexOf('#EXT-X-STREAM-INF') === 0) {
        var h = heightOf(lines[i]);
        if (h < least || h > best) {
          do { i++; } while (i < lines.length && (!lines[i].trim() || lines[i][0] === '#'));
          continue;
        }
      }
      out.push(lines[i]);
    }
    return out.join('\n');
  }

  if (!PLAIN) ['responseText', 'response'].forEach(function (name) {
    var d = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, name);
    Object.defineProperty(XMLHttpRequest.prototype, name, {
      configurable: true, enumerable: d.enumerable, get: function () { return filterPlaylist(d.get.call(this)); }
    });
  });
  var responseText = Response.prototype.text;
  if (!PLAIN) Response.prototype.text = function () { return responseText.call(this).then(filterPlaylist); };

  var levelCache = [], ticks = 0, lastGate = false;
  var quality = null;            // { tries, menu, stalls, cap } für das ausgewählte Video
  var YT = { highres: 4320, hd2880: 2880, hd2160: 2160, hd1440: 1440, hd1080: 1080, hd720: 720, large: 480, medium: 360, small: 240, tiny: 144 };

  function shortSide(v) { return Math.min(v.videoWidth, v.videoHeight); }

  function youtube() {
    var p = document.getElementById('movie_player');
    return p && p.setPlaybackQualityRange && p.getAvailableQualityLevels ? p : null;
  }

  function raiseQuality() {
    var v = selected;
    if (!quality || !v || v.readyState < 2 || v.paused || quality.tries >= 6) return;
    quality.tries++;
    var p = youtube();
    if (p) {
      var levels = p.getAvailableQualityLevels().filter(function (l) { return YT[l] && YT[l] <= quality.cap; });
      if (!levels.length) return;
      var best = bestHeight(levels.map(function (l) { return YT[l]; }));
      var name = levels.filter(function (l) { return YT[l] === best; })[0];
      p.setPlaybackQualityRange(name, name);
      return;
    }
    if (!quality.menu && quality.tries >= 3) { quality.menu = true; clickQualityMenu(v); }
  }

  // Viele Player haben ein Menü mit „1080p“, „720p“ usw. Gesucht wird im nächsten Umfeld des Videos.
  function menuLevels(v) {
    for (var box = v.parentElement, i = 0; box && box !== document.body && i < 6; box = box.parentElement, i++) {
      var found = {};
      box.querySelectorAll('li,button,a,div,span,[role^="menuitem"]').forEach(function (e) {
        if (e.childElementCount > 3) return;
        var m = /^\s*(?:(?:4K|UHD|FHD|Full HD|HD)\s*)?\(?(2160|1440|1080|720|480|360|240)\s*p?(?:60)?\)?\s*(?:HD|FHD|UHD|Full HD|4K)?\s*$/i.exec(e.textContent) ||
          (/^\s*(4K|UHD)\s*$/i.test(e.textContent) && [0, 2160]);
        if (!m) return;
        var link = e.closest('a[href]');
        if (link && !/^(#|javascript:)/i.test(link.getAttribute('href'))) return;
        found[m[1]] = e;   // Das innerste Element kommt zuletzt.
      });
      if (Object.keys(found).length > 1) return found;
    }
    return {};
  }

  // Andere Player hinterlegen je Stufe eine eigene Datei: <source title="1080p" src="…">.
  function sourceLevels(v) {
    var found = {};
    v.querySelectorAll('source[src]').forEach(function (s) {
      if (s.type && !v.canPlayType(s.type)) return;
      var names = ['size', 'res', 'label', 'title', 'data-quality', 'data-res'].map(function (n) { return s.getAttribute(n) || ''; });
      var file = s.src.split(/[?#]/)[0].split('/').pop();
      var h = names.map(heightIn).filter(Boolean)[0] || heightIn((/(?:^|[_.-])(2160|1440|1080|720|480|360|240)p?(?=[_.-]|$)/i.exec(file) || [])[1]);
      if (h) found[h] = s.src;
    });
    return Object.keys(found).length > 1 ? found : {};
  }

  function heightIn(text) {
    if (/\b(4k|uhd)\b/i.test(text || '')) return 2160;
    var m = /(?:^|\D)(2160|1440|1080|720|480|360|240)(?!\d)/.exec(text || '');
    return m ? +m[1] : 0;
  }

  function chooseSource(v, src) {
    var old = v.currentSrc, at = v.currentTime, length = v.duration;
    if (src === old) return;
    function load(url) {
      pending = at > 0 ? { position: at, duration: length } : null;
      v.src = url;
      play(v);
    }
    function stop() { v.removeEventListener('error', back); v.removeEventListener('loadeddata', stop); }
    function back() { stop(); load(old); }
    v.addEventListener('error', back);
    v.addEventListener('loadeddata', stop);
    load(src);
  }

  function levels() {
    if (!selected) return [];
    var p = youtube();
    var list = p ? p.getAvailableQualityLevels().map(function (l) { return YT[l]; }).filter(Boolean)
      : Object.keys(Object.assign({}, menuLevels(selected), sourceLevels(selected))).map(Number);
    return list.sort(function (a, b) { return b - a; });
  }

  function chooseMenu(height) {
    var item = menuLevels(selected)[height], src = sourceLevels(selected)[height];
    if (!item && src) return chooseSource(selected, src);
    if (!item) return;
    var at = selected.currentTime, length = selected.duration;
    item.click();
    setTimeout(function () {
      if (!selected) return;
      if (selected.currentTime < at - 5 && !pending) pending = { position: at, duration: length };
      play(selected);
    }, 2500);
  }

  function clickQualityMenu(v) {
    var heights = levels();
    if (heights.length < 2) return;
    var best = bestHeight(heights);
    if (best > shortSide(v) + 40) chooseMenu(best);
  }

  // Kommt das Internet nicht hinterher, auf YouTube eine Stufe zurück. Andere Player regeln das selbst.
  document.addEventListener('waiting', function (e) {
    var p = youtube(), now = Date.now();
    if (!p || !quality || quality.manual || e.target !== selected || selected.seeking) return;
    quality.stalls = quality.stalls.filter(function (t) { return now - t < 60000; }).concat(now);
    if (quality.stalls.length < 4 || shortSide(selected) <= 360) return;
    quality = { tries: 0, menu: true, stalls: [], cap: shortSide(selected) - 1 };
  }, true);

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
      height: shortSide(v), signature: signature(v), linked: !!v.closest('a[href]')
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

  function layoutArea(e) {
    var r = e.getBoundingClientRect();
    return r.width * r.height / (screen.width * screen.height);
  }

  function largest(list) {
    return list.filter(function (e) { return layoutArea(e) > 0.05; })
      .sort(function (a, b) { return layoutArea(b) - layoutArea(a); })[0];
  }

  /** Das Videoelement, auch wenn es noch leer ist, sonst ein eingebetteter Player oder dessen Kasten. */
  function playerBox() {
    // Videos in Links sind Vorschauen anderer Videos.
    var videos = all('video').filter(function (v) { return !v.closest('a[href]'); });
    // Ein kurzer Clip ist meist Werbung. Das eigentliche Video ist dann oft noch leer.
    return largest(videos.filter(function (v) { return !(v.duration > 0 && v.duration < 60); })) || largest(videos) || largest(all('iframe')) || largest(all('[id*="player" i],[class*="player" i]').filter(function (e) { return layoutArea(e) < 1; }));
  }

  /** Cloudflare-Prüfseite „Ich bin ein Mensch“. */
  function human() {
    return !!(window._cf_chl_opt || document.querySelector('#challenge-form, #challenge-running, #challenge-stage') ||
      /^(Just a moment|Nur einen Moment|Einen Moment)/.test(document.title));
  }

  /** Liegt eine Abfrage (Alter, Cookies, Anmeldung) über der Seite? Bestätigen muss sie der Nutzer selbst. */
  function gate() {
    if (window !== window.top || selected || expanded) return false;
    if (human()) return true;
    var box = playerBox();
    for (var e = document.elementFromPoint(innerWidth / 2, innerHeight / 2); e && e !== document.body && e !== document.documentElement; e = e.parentElement) {
      if (box && (e.contains(box) || box.contains(e))) return false;
      var r = e.getBoundingClientRect();
      if (getComputedStyle(e).position === 'fixed' && r.width * r.height > innerWidth * innerHeight * 0.2) return true;
    }
    return false;
  }

  /** Viele Player laden das Video erst nach einem echten Antippen. Im Hauptframe tippt deshalb die App selbst. */
  function tapPlayer() {
    var box = playerBox();
    if (!box || (box.tagName === 'VIDEO' && !box.paused && box.readyState > 0)) return false;
    box.scrollIntoView({ block: 'center', behavior: 'instant' });
    var r = box.getBoundingClientRect(), x = r.left + r.width / 2, y = r.top + r.height / 2;
    var hit = document.elementFromPoint(x, y);
    if (!hit) return false;
    // Nur tippen, wenn dort der Player liegt und nicht etwas Fremdes darüber.
    var home = box;
    for (var i = 0; i < 3 && home.parentElement && layoutArea(home.parentElement) < layoutArea(box) * 1.6; i++) home = home.parentElement;
    if (!home.contains(hit) && !(hit.shadowRoot && hit.shadowRoot.contains(box))) return false;
    var link = hit.closest('a[href]');
    if (link && !/^(#|javascript:)/i.test(link.getAttribute('href'))) return false;
    var vv = window.visualViewport;
    send({ type: 'tap', x: (x - vv.offsetLeft) / vv.width, y: (y - vv.offsetTop) / vv.height });
    return true;
  }

  function diag() {
    var lines = all('video').map(function (v) {
      var r = v.getBoundingClientRect();
      return 'Video ' + Math.round(r.width) + 'x' + Math.round(r.height) + ' Quelle:' + (v.currentSrc ? v.currentSrc.split(':')[0] : 'keine') +
        ' Dauer:' + Math.round(v.duration) + ' Status:' + v.readyState + '/' + v.networkState + (v.paused ? ' steht' : ' läuft') +
        ' Bild:' + shortSide(v) + 'p Stufen:' + (Object.keys(Object.assign({}, menuLevels(v), sourceLevels(v))).join('/') || 'keine') + ' Dateien:' + v.querySelectorAll('source').length +
        (v.error ? ' Fehler:' + v.error.code : '');
    });
    var box = playerBox();
    all('iframe').forEach(function (f) {
      if (layoutArea(f) > 0.05) lines.push('eingebettet: ' + (f.src || f.dataset.src || 'leer').replace(/^(\w+:\/\/[^\/?#]+).*/, '$1'));
    });
    if (!lines.length) lines.push('kein Video, Player: ' + (box ? box.tagName + ' ' + (box.id || String(box.className).slice(0, 40)) : 'keiner'));
    send({ type: 'diag', text: location.host + '\n  ' + lines.slice(0, 6).join('\n  ') + (window === window.top ? '\n  Abfrage: ' + (gate() ? 'ja' : 'nein') : '') });
  }

  function clickPlay(c) {
    if (gate()) return;
    // Erster Versuch: Mitte des Players antippen. Zweiter Versuch: bekannte Startknöpfe.
    // Ein Antippen von oben erreicht auch eingebettete Player, deshalb halten sich die Frames dort zurück.
    if (!(c && c.buttons) && (window !== window.top || tapPlayer())) return;
    if (all('video').some(function (v) { return !v.paused && v.readyState > 0 && layoutArea(v) > 0.05; })) return;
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
      levelCache = []; ticks = 0;
      quality = { tries: 0, menu: false, stalls: [], cap: Infinity };
      expand(v); trySeek(); play(v); state();
      // Player, die sich nach ihrer Größe richten, sollen das Vollbild bemerken.
      setTimeout(function () { window.dispatchEvent(new Event('resize')); }, 300);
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
      selected.currentTime = Math.max(0, Math.min(end, c.to >= 0 ? c.to : selected.currentTime + c.by));
      state();
    },
    quality: function (c) {
      if (!selected || !quality) return;
      quality.tries = 99;   // Ab jetzt gilt die Wahl des Nutzers.
      quality.manual = true;
      var p = youtube();
      if (!p) return chooseMenu(c.height);
      for (var name in YT) if (YT[name] === c.height) p.setPlaybackQualityRange(name, name);
    },
    clickPlay: clickPlay,
    diag: diag
  };

  bridge.onmessage = function (e) {
    var c = JSON.parse(e.data);
    if (commands[c.cmd]) commands[c.cmd](c);
  };

  function state() {
    var v = selected;
    send({
      type: 'state', position: v.currentTime || 0, duration: finite(v.duration), paused: v.paused,
      levels: levelCache, height: shortSide(v), waiting: v.readyState < 3 && !v.paused, ended: v.ended, error: v.error ? v.error.code : 0, drm: drm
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
        raiseQuality();
        if (ticks++ % 6 === 0) levelCache = levels();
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
    // Eingebettete Player weiter unten laden sonst erst beim Scrollen.
    all('iframe[loading="lazy"]').forEach(function (f) { f.loading = 'eager'; });
    var g = gate();
    if (g !== lastGate) { lastGate = g; send({ type: 'gate', on: g, human: g && human() }); }
  }

  send({ type: 'hello' });
  setInterval(tick, 700);
})();
