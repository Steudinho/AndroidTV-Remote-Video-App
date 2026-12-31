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
    best.pause();
  }
  var tvs = {{TVS}}, urls = {}, last;
  tvs.forEach(function (t) {
    urls[t[0]] = last = t[1] + '/play?k=' + t[2] + '&d=' + encodeURIComponent(JSON.stringify(data));
  });
  completion(tvs.length > 1 ? urls : last);
})();
