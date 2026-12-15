/* SmartVision+ face engine — detection and recognition run fully in the browser with face-api.js (TensorFlow.js).
 * Only 128-number face descriptors and attendance marks are sent to the server.
 */
window.SVFace = (() => {
  'use strict';

  const MODEL_URL = '/models';
  const MIN_LOOP_MS = 120;

  const s = {
    modelsP: null,
    ready: false,
    backend: '',
    stream: null,
    running: false,
    busy: false,          // capture in progress: pause the loop
    video: null,
    canvas: null,
    ctx: null,
    placeholder: null,
    labeled: [],
    names: new Map(),     // reg -> name
    matcher: null,
    threshold: 0.5,
    detector: 'tiny',
    onFrame: null,
    colorFor: null,
    fps: 0,
  };

  function loadModels() {
    if (s.modelsP) return s.modelsP;
    s.modelsP = (async () => {
      if (typeof faceapi === 'undefined') throw new Error('face-api.js did not load');
      await Promise.all([
        faceapi.nets.tinyFaceDetector.loadFromUri(MODEL_URL),
        faceapi.nets.ssdMobilenetv1.loadFromUri(MODEL_URL),
        faceapi.nets.faceLandmark68Net.loadFromUri(MODEL_URL),
        faceapi.nets.faceRecognitionNet.loadFromUri(MODEL_URL),
      ]);
      await faceapi.tf.ready();
      s.backend = faceapi.tf.getBackend();
      s.ready = true;
    })();
    s.modelsP.catch(() => { s.modelsP = null; });
    return s.modelsP;
  }

  function attach({ video, canvas, placeholder }) {
    if (s.running) stop();
    s.video = video;
    s.canvas = canvas;
    s.ctx = canvas.getContext('2d');
    s.placeholder = placeholder || null;
  }

  async function start() {
    if (!navigator.mediaDevices?.getUserMedia) throw new Error('This browser cannot open the camera. Use Chrome or Edge over HTTPS.');
    s.stream = await navigator.mediaDevices.getUserMedia({
      video: { width: { ideal: 640 }, height: { ideal: 480 }, facingMode: 'user' }, audio: false,
    });
    s.video.srcObject = s.stream;
    await s.video.play();
    s.canvas.width = s.video.videoWidth;
    s.canvas.height = s.video.videoHeight;
    if (s.placeholder) s.placeholder.classList.add('d-none');
    s.running = true;
    loop();
  }

  function stop() {
    s.running = false;
    if (s.stream) s.stream.getTracks().forEach(t => t.stop());
    s.stream = null;
    if (s.video) s.video.srcObject = null;
    if (s.ctx) s.ctx.clearRect(0, 0, s.canvas.width, s.canvas.height);
    if (s.placeholder) s.placeholder.classList.remove('d-none');
  }

  function setPeople(rows) {
    s.names.clear();
    s.labeled = rows.filter(r => r.descriptors && r.descriptors.length).map(r => {
      s.names.set(r.reg, r.name);
      return new faceapi.LabeledFaceDescriptors(r.reg, r.descriptors.map(d => new Float32Array(d)));
    });
    buildMatcher();
    return s.labeled.length;
  }

  function buildMatcher() {
    s.matcher = s.labeled.length && typeof faceapi !== 'undefined' ? new faceapi.FaceMatcher(s.labeled, s.threshold) : null;
  }

  function setThreshold(v) { s.threshold = v; buildMatcher(); }
  function setDetector(v) { s.detector = v; }

  function options() {
    return s.detector === 'ssd'
      ? new faceapi.SsdMobilenetv1Options({ minConfidence: 0.5 })
      : new faceapi.TinyFaceDetectorOptions({ inputSize: 416, scoreThreshold: 0.5 });
  }

  function match(results) {
    // Best match per face, then give each student to at most one face.
    const items = results.map((r, i) => {
      const m = s.matcher ? s.matcher.findBestMatch(r.descriptor) : null;
      return { i, box: r.detection.box, reg: m && m.label !== 'unknown' ? m.label : null, distance: m ? m.distance : 1 };
    });
    const best = new Map();
    for (const it of items) {
      if (!it.reg) continue;
      const cur = best.get(it.reg);
      if (!cur || it.distance < cur.distance) best.set(it.reg, it);
    }
    for (const it of items) if (it.reg && best.get(it.reg) !== it) it.reg = null;
    for (const it of items) it.name = it.reg ? (s.names.get(it.reg) || it.reg) : null;
    return items;
  }

  function draw(items) {
    const W = s.canvas.width, ctx = s.ctx;
    ctx.clearRect(0, 0, W, s.canvas.height);
    ctx.lineWidth = 3;
    ctx.font = '600 15px system-ui, sans-serif';
    for (const it of items) {
      const { x, y, width, height } = it.box;
      const mx = W - x - width;  // mirror to match the flipped video
      const color = it.reg ? (s.colorFor ? s.colorFor(it.reg) : '#ffd700') : '#ff5c5c';
      ctx.strokeStyle = color;
      ctx.strokeRect(mx, y, width, height);
      const label = it.reg ? `${it.name} · ${Math.round((1 - it.distance) * 100)}%` : 'Unknown';
      const tw = ctx.measureText(label).width + 12;
      const ly = y > 26 ? y - 26 : y + height;
      ctx.fillStyle = color;
      ctx.fillRect(mx, ly, tw, 24);
      ctx.fillStyle = it.reg ? '#0b1220' : '#ffffff';
      ctx.fillText(label, mx + 6, ly + 17);
    }
  }

  let lastRun = 0, frames = 0, fpsT = performance.now();
  async function loop() {
    if (!s.running) return;
    const now = performance.now();
    if (s.ready && !s.busy && s.video.readyState >= 2 && now - lastRun >= MIN_LOOP_MS) {
      lastRun = now;
      try {
        if (s.canvas.width !== s.video.videoWidth) { s.canvas.width = s.video.videoWidth; s.canvas.height = s.video.videoHeight; }
        const results = await faceapi.detectAllFaces(s.video, options()).withFaceLandmarks().withFaceDescriptors();
        if (!s.running) return;
        const items = match(results);
        draw(items);
        frames++;
        if (now - fpsT > 1000) { s.fps = frames * 1000 / (now - fpsT); frames = 0; fpsT = now; }
        if (s.onFrame) s.onFrame(items);
      } catch (e) {
        console.warn('Detection frame skipped:', e);
      }
    }
    requestAnimationFrame(loop);
  }

  const sleep = (ms) => new Promise(r => setTimeout(r, ms));

  /** Capture n clear single-face samples. onStep(msg, count, thumbCanvas) reports progress. */
  async function capture(n, onStep) {
    if (!s.ready) throw new Error('AI models are still loading');
    if (!s.running) throw new Error('Start the camera first');
    s.busy = true;
    const out = [];
    let attempts = 0;
    try {
      while (out.length < n && attempts < 50) {
        attempts++;
        const results = await faceapi.detectAllFaces(s.video, new faceapi.SsdMobilenetv1Options({ minConfidence: 0.6 }))
          .withFaceLandmarks().withFaceDescriptors();
        if (results.length !== 1) {
          onStep(results.length === 0 ? 'No face found — look at the camera…' : 'More than one face — only the student should be in frame.', out.length);
          await sleep(300);
          continue;
        }
        out.push(Array.from(results[0].descriptor));
        onStep(`Sample ${out.length} of ${n} captured. Turn your head slightly…`, out.length, thumbnail(results[0].detection.box));
        await sleep(450);
      }
    } finally {
      s.busy = false;
    }
    return out;
  }

  function thumbnail(box) {
    const c = document.createElement('canvas');
    c.width = 96; c.height = 96;
    const pad = 0.2 * Math.max(box.width, box.height);
    c.getContext('2d').drawImage(s.video, box.x - pad, box.y - pad, box.width + 2 * pad, box.height + 2 * pad, 0, 0, 96, 96);
    return c;
  }

  /** Who an existing descriptor most looks like (for duplicate warnings). */
  function whoIs(descriptor) {
    if (!s.matcher) return null;
    const m = s.matcher.findBestMatch(new Float32Array(descriptor));
    return m.label === 'unknown' ? null : { reg: m.label, name: s.names.get(m.label) };
  }

  return {
    loadModels, attach, start, stop, setPeople, setThreshold, setDetector, capture, whoIs,
    get ready() { return s.ready; },
    get backend() { return s.backend; },
    get running() { return s.running; },
    get fps() { return s.fps; },
    set onFrame(fn) { s.onFrame = fn; },
    set colorFor(fn) { s.colorFor = fn; },
  };
})();
