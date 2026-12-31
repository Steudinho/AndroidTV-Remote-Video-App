(function () {
  var docs = [document], best = null, bestScore = -1;
  document.querySelectorAll('iframe').forEach(function (f) {
    try { if (f.contentDocument) docs.push(f.contentDocument); } catch (e) {}
  });
  docs.forEach(function (d) {
    d.querySelectorAll('video').forEach(function (v) {
      var r = v.getBoundingClientRect();
      var score = r.width * r.height * (v.paused ? 1 : 4) * (v.currentTime > 0 ? 2 : 1) * (v.muted ? 1 : 3) * (v.duration > 0 && v.duration < 60 ? 0.1 : 1);
      if (score > bestScore) { bestScore = score; best = v; }
    });
  });
  var data = { u: location.href };
  if (best) {
    data.s = best.currentSrc;
    data.t = Math.floor(best.currentTime || 0);
    if (isFinite(best.duration)) data.l = best.duration;
    // Weitere Videoadressen, falls der Player das Video stückweise lädt.
    var media = [].map.call(best.querySelectorAll('source'), function (s) { return s.src; });
    performance.getEntriesByType('resource').forEach(function (e) {
      if (/\.(m3u8|mp4)([?#]|$)/i.test(e.name)) media.push(e.name);
    });
    data.m = media.filter(function (u, i) { return /^http/.test(u) && u !== data.s && media.indexOf(u) === i; }).slice(0, 4);
    best.pause();
  }
  data.a = navigator.userAgent;
  var frames = [].filter.call(document.querySelectorAll('iframe'), function (f) { return /^http/.test(f.src) && f.offsetWidth * f.offsetHeight > 30000; });
  frames.sort(function (a, b) { return b.offsetWidth * b.offsetHeight - a.offsetWidth * a.offsetHeight; });
  if (frames[0]) data.f = frames[0].src;
  // Der Fernseher nimmt nur kurze Anfragen an.
  while (data.m && data.m.length && encodeURIComponent(JSON.stringify(data)).length > 6000) data.m.pop();
  var tvs = {{TVS}}, urls = {}, last;
  tvs.forEach(function (t) {
    urls[t[0]] = last = t[1] + '/play?k=' + t[2] + '&d=' + encodeURIComponent(JSON.stringify(data));
  });
  completion(tvs.length > 1 ? urls : last);
})();
