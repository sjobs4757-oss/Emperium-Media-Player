// Video Player page agent. Injected into every frame of the embedded browser.
// It finds the page's main video, can stretch it over the whole page ("Fill
// Video"), routes page audio through Web Audio for distance and stereo panning,
// and reports playback state to Minecraft. Frames report their best video to
// their parent with postMessage, so players inside cross-origin iframes work too.
(function () {
  'use strict';
  if (window.__vp) {
    return;
  }

  var FILL = '__vp_fill';
  var ANCESTOR = '__vp_anc';
  var ACTIVE = '__vp_on';
  var STYLE_ID = '__vp_style';
  var CHILD_TIMEOUT_MS = 3000;
  var isTop = window === window.top;
  var settings = { fill: false, gain: 1, pan: 0 };
  var children = new Map();
  var audioContext = null;
  var fillTarget = null;

  function ensureStyle() {
    if (document.getElementById(STYLE_ID) || !document.documentElement) {
      return;
    }
    var on = 'html.' + ACTIVE;
    var style = document.createElement('style');
    style.id = STYLE_ID;
    style.textContent = [
      on + '{overflow:hidden!important;background:#000!important}',
      on + ' body{overflow:hidden!important;background:#000!important}',
      on + ' *{visibility:hidden!important}',
      on + ' .' + FILL + '{visibility:visible!important;position:fixed!important;'
        + 'left:0!important;top:0!important;right:auto!important;bottom:auto!important;'
        + 'width:100vw!important;height:100vh!important;min-width:0!important;min-height:0!important;'
        + 'max-width:none!important;max-height:none!important;margin:0!important;padding:0!important;'
        + 'border:0!important;transform:none!important;opacity:1!important;clip-path:none!important;'
        + 'z-index:2147483647!important;background:#000!important;object-fit:contain!important}',
      on + ' .' + ANCESTOR + '{transform:none!important;filter:none!important;'
        + 'backdrop-filter:none!important;perspective:none!important;contain:none!important;'
        + 'will-change:auto!important;clip-path:none!important;mask:none!important;opacity:1!important}'
    ].join('\n');
    (document.head || document.documentElement).appendChild(style);
  }

  function rectArea(element) {
    try {
      var rect = element.getBoundingClientRect();
      return Math.max(0, rect.width) * Math.max(0, rect.height);
    } catch (ignored) {
      return 0;
    }
  }

  // Seconds of media buffered ahead of the playhead.
  function bufferedAhead(video) {
    try {
      var now = video.currentTime || 0;
      for (var i = 0; i < video.buffered.length; i++) {
        if (video.buffered.start(i) <= now + 0.25 && video.buffered.end(i) >= now) {
          return Math.max(0, video.buffered.end(i) - now);
        }
      }
    } catch (ignored) {
      // Some players swap their source while we look.
    }
    return 0;
  }

  function videoReport(video) {
    var duration = video.duration;
    return {
      paused: video.paused,
      ended: video.ended,
      time: video.currentTime || 0,
      duration: isFinite(duration) ? duration : 0,
      live: duration === Infinity,
      buffered: bufferedAhead(video),
      waiting: video.readyState < 3,
      width: video.videoWidth || 0,
      height: video.videoHeight || 0
    };
  }

  // Prefer big, decoded, playing videos; a filled video covers the page and stays chosen.
  function score(report, area) {
    var value = Math.max(area, 1);
    if (report.width > 0 && report.height > 0) {
      value *= 4;
    }
    if (!report.paused && !report.ended) {
      value *= 4;
    }
    return value;
  }

  function pick() {
    var best = null;
    var videos = document.getElementsByTagName('video');
    for (var i = 0; i < videos.length; i++) {
      var video = videos[i];
      if (!video.currentSrc && !video.srcObject) {
        continue;
      }
      var report = videoReport(video);
      var value = score(report, rectArea(video));
      if (!best || value > best.score) {
        best = { element: video, report: report, score: value };
      }
    }
    var now = Date.now();
    children.forEach(function (entry, frame) {
      if (!frame.isConnected || now - entry.at > CHILD_TIMEOUT_MS) {
        children.delete(frame);
        return;
      }
      var area = Math.min(rectArea(frame), entry.report.area || Infinity);
      var value = score(entry.report, area);
      if (!best || value > best.score) {
        best = { element: frame, report: entry.report, score: value };
      }
    });
    return best;
  }

  function clearFill() {
    var marked = document.querySelectorAll('.' + FILL + ',.' + ANCESTOR);
    for (var i = 0; i < marked.length; i++) {
      marked[i].classList.remove(FILL, ANCESTOR);
    }
    if (document.documentElement) {
      document.documentElement.classList.remove(ACTIVE);
    }
  }

  function applyFill(best) {
    var target = settings.fill && best && best.report.width > 0 ? best.element : null;
    if (target === fillTarget && (!target || target.classList.contains(FILL))) {
      return;
    }
    clearFill();
    fillTarget = target;
    if (!target) {
      return;
    }
    ensureStyle();
    target.classList.add(FILL);
    for (var parent = target.parentElement; parent && parent !== document.documentElement;
         parent = parent.parentElement) {
      parent.classList.add(ANCESTOR);
    }
    document.documentElement.classList.add(ACTIVE);
  }

  function routeAudio(media) {
    if (media.__vpAudio !== undefined) {
      return media.__vpAudio;
    }
    media.__vpAudio = null;
    try {
      if (!audioContext) {
        audioContext = new (window.AudioContext || window.webkitAudioContext)();
      }
      var source = audioContext.createMediaElementSource(media);
      var gain = audioContext.createGain();
      var panner = audioContext.createStereoPanner ? audioContext.createStereoPanner() : null;
      source.connect(gain);
      if (panner) {
        gain.connect(panner);
        panner.connect(audioContext.destination);
      } else {
        gain.connect(audioContext.destination);
      }
      media.__vpAudio = { gain: gain, pan: panner };
    } catch (ignored) {
      media.__vpAudio = null;
    }
    return media.__vpAudio;
  }

  function applyAudio() {
    var media = document.querySelectorAll('video,audio');
    for (var i = 0; i < media.length; i++) {
      var element = media[i];
      var route = routeAudio(element);
      try {
        if (route) {
          route.gain.gain.setTargetAtTime(settings.gain, audioContext.currentTime, 0.05);
          if (route.pan) {
            route.pan.pan.setTargetAtTime(settings.pan, audioContext.currentTime, 0.05);
          }
        } else {
          // Web Audio is unavailable for this element: fall back to its own volume.
          element.volume = Math.max(0, Math.min(1, settings.gain));
        }
      } catch (ignored) {
        // Some elements reject volume changes; leave them alone.
      }
    }
    if (audioContext && audioContext.state === 'suspended') {
      audioContext.resume().catch(function () {});
    }
  }

  function findFrame(source) {
    var frames = document.querySelectorAll('iframe,frame');
    for (var i = 0; i < frames.length; i++) {
      if (frames[i].contentWindow === source) {
        return frames[i];
      }
    }
    return null;
  }

  function command(cmd) {
    var best = pick();
    if (!best) {
      return;
    }
    if (best.element.tagName !== 'VIDEO') {
      try {
        best.element.contentWindow.postMessage({ __vpCmd: cmd }, '*');
      } catch (ignored) {
        // The frame went away.
      }
      return;
    }
    var video = best.element;
    if (cmd.op === 'play') {
      var promise = video.play();
      if (promise && promise.catch) {
        promise.catch(function () {});
      }
    } else if (cmd.op === 'pause') {
      video.pause();
    } else if (cmd.op === 'seek' && isFinite(video.duration)) {
      video.currentTime = Math.max(0, Math.min(video.duration - 0.05, +cmd.time || 0));
    } else if (cmd.op === 'rate') {
      video.playbackRate = Math.max(0.5, Math.min(2, +cmd.rate || 1));
    } else if (cmd.op === 'preload') {
      video.preload = 'auto';
    }
  }

  window.addEventListener('message', function (event) {
    var data = event.data;
    if (!data || typeof data !== 'object') {
      return;
    }
    if (data.__vpReport && typeof data.__vpReport === 'object') {
      var frame = findFrame(event.source);
      if (frame) {
        children.set(frame, { report: data.__vpReport, at: Date.now() });
      }
    } else if (data.__vpCmd && !isTop && event.source === window.parent) {
      command(data.__vpCmd);
    }
  });

  function tick() {
    try {
      applyAudio();
      var best = pick();
      applyFill(best);
      if (fillTarget) {
        ensureStyle();
      }
      if (!isTop && best) {
        var report = best.report;
        window.parent.postMessage({
          __vpReport: {
            paused: report.paused,
            ended: report.ended,
            time: report.time,
            duration: report.duration,
            live: report.live,
            buffered: report.buffered,
            waiting: report.waiting,
            width: report.width,
            height: report.height,
            area: Math.min(rectArea(best.element), window.innerWidth * window.innerHeight)
          }
        }, '*');
      }
    } catch (ignored) {
      // Never let the agent break the page.
    }
  }

  window.__vp = {
    set: function (next) {
      settings.fill = !!next.fill;
      settings.gain = Math.max(0, +next.gain || 0);
      settings.pan = Math.max(-1, Math.min(1, +next.pan || 0));
      tick();
    },
    cmd: command,
    state: function () {
      var best = pick();
      if (!best) {
        return JSON.stringify({ found: false, title: document.title || '' });
      }
      var report = best.report;
      return JSON.stringify({
        found: true,
        paused: report.paused,
        ended: report.ended,
        time: report.time,
        duration: report.duration,
        live: !!report.live,
        buffered: report.buffered || 0,
        waiting: !!report.waiting,
        title: document.title || ''
      });
    }
  };

  setInterval(tick, 500);
  tick();
})();
