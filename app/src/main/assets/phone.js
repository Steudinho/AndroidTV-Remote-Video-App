(function () {
  var docs = [document], best = null, bestScore = -1;
  document.querySelectorAll('iframe').forEach(function (f) {
    try { if (f.contentDocument) docs.push(f.contentDocument); } catch (e) {}
  });
  docs.forEach(function (d) {
    d.querySelectorAll('video').forEach(function (v) {
      var r = v.getBoundingClientRect();
      var score = r.width * r.height * (v.paused ? 1 : 4) * (v.currentTime > 0 ? 2 : 1) * (v.muted ? 1 : 3);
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
  completion('{{BASE}}/play?k={{KEY}}&d=' + encodeURIComponent(JSON.stringify(data)));
})();
