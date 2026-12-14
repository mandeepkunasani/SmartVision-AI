/* SmartVision+ — real-time face recognition attendance (browser side)
 * Face detection + recognition run fully in the browser with face-api.js (TensorFlow.js).
 * Only the 128-number face descriptors and attendance records go to the Java server.
 */
(() => {
  'use strict';

  const MODEL_URL = '/models';
  const STABLE_FRAMES = 3;          // consecutive recognitions needed before auto-marking
  const MIN_LOOP_MS = 120;          // detection throttle
  const SAMPLES_TO_CAPTURE = 5;

  const $ = (id) => document.getElementById(id);
  const esc = (s) => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

  const video = $('cam');
  const overlay = $('overlay');
  const ctx = overlay.getContext('2d');

  const state = {
    modelsReady: false,
    dbOk: false,
    stream: null,
    running: false,
    matcher: null,
    students: new Map(),        // reg -> name
    markedToday: new Set(),     // regs already marked today
    pending: new Set(),         // regs with a mark request in flight
    streak: new Map(),          // reg -> consecutive frames recognised
    lastFaces: 0,
    lastKnown: 0,
    lastResults: [],
    samples: [],
    capturing: false,
  };

  // ---------------- UI helpers ----------------

  function toast(msg, kind = 'dark') {
    const el = document.createElement('div');
    el.className = `toast show align-items-center text-bg-${kind} border-0 mb-2`;
    el.setAttribute('role', 'status');
    el.innerHTML = `<div class="d-flex"><div class="toast-body">${esc(msg)}</div>
      <button type="button" class="btn-close btn-close-white me-2 m-auto" aria-label="Close"></button></div>`;
    el.querySelector('button').onclick = () => el.remove();
    $('toasts').appendChild(el);
    setTimeout(() => el.remove(), 4000);
  }

  function setPill(el, text, cls) {
    el.textContent = text;
    el.className = 'pill ' + cls;
  }

  async function api(path, opts = {}) {
    const init = { method: opts.method || 'GET', headers: {} };
    if (opts.form) {
      init.method = opts.method || 'POST';
      init.headers['Content-Type'] = 'application/x-www-form-urlencoded;charset=UTF-8';
      init.body = new URLSearchParams(opts.form).toString();
    }
    const res = await fetch(path, init);
    let data = null;
    try { data = await res.json(); } catch (_) { /* non-JSON */ }
    if (!res.ok || (data && data.ok === false)) {
      throw new Error((data && data.error) || `Request failed (${res.status})`);
    }
    return data;
  }

  // ---------------- Tabs & dark mode ----------------

  document.querySelectorAll('[data-tab]').forEach(btn => {
    btn.addEventListener('click', () => {
      document.querySelectorAll('[data-tab]').forEach(b => b.classList.toggle('active', b === btn));
      document.querySelectorAll('.tab-pane-sv').forEach(p => p.classList.toggle('d-none', p.id !== btn.dataset.tab));
    });
  });

  const darkBtn = $('darkBtn');
  function applyDark(on) {
    document.documentElement.classList.toggle('dark', on);
    darkBtn.textContent = on ? 'Light mode' : 'Dark mode';
    try { localStorage.setItem('sv-dark', on ? '1' : '0'); } catch (_) {}
  }
  darkBtn.addEventListener('click', () => applyDark(!document.documentElement.classList.contains('dark')));
  try { applyDark(localStorage.getItem('sv-dark') === '1'); } catch (_) {}

  // ---------------- Settings ----------------

  const thresholdInput = $('threshold');
  function threshold() { return parseFloat(thresholdInput.value); }
  thresholdInput.addEventListener('input', () => {
    $('thresholdVal').textContent = threshold().toFixed(2);
    buildMatcher();
  });

  function detectorOptions() {
    return $('detector').value === 'ssd'
      ? new faceapi.SsdMobilenetv1Options({ minConfidence: 0.5 })
      : new faceapi.TinyFaceDetectorOptions({ inputSize: 416, scoreThreshold: 0.5 });
  }

  // ---------------- Models ----------------

  async function loadModels() {
    try {
      await Promise.all([
        faceapi.nets.tinyFaceDetector.loadFromUri(MODEL_URL),
        faceapi.nets.ssdMobilenetv1.loadFromUri(MODEL_URL),
        faceapi.nets.faceLandmark68Net.loadFromUri(MODEL_URL),
        faceapi.nets.faceRecognitionNet.loadFromUri(MODEL_URL),
      ]);
      await faceapi.tf.ready();
      state.modelsReady = true;
      setPill($('modelStatus'), `AI models: ready (${faceapi.tf.getBackend()})`, 'pill-ok');
    } catch (e) {
      console.error(e);
      setPill($('modelStatus'), 'AI models: failed to load', 'pill-bad');
      toast('Could not load the AI models from /models. ' + e.message, 'danger');
    }
  }

  // ---------------- Data ----------------

  async function checkDb() {
    try {
      const h = await api('/api/health');
      state.dbOk = !!h.db;
    } catch (_) { state.dbOk = false; }
    setPill($('dbStatus'), state.dbOk ? 'Database: connected' : 'Database: offline', state.dbOk ? 'pill-ok' : 'pill-bad');
    $('dbBanner').classList.toggle('d-none', state.dbOk);
    return state.dbOk;
  }

  async function loadDescriptors() {
    if (!state.dbOk) return;
    try {
      const rows = await api('/api/students/descriptors');
      state.students.clear();
      state.labeled = rows
        .filter(r => r.descriptors && r.descriptors.length)
        .map(r => {
          state.students.set(r.reg, r.name);
          return new faceapi.LabeledFaceDescriptors(r.reg, r.descriptors.map(d => new Float32Array(d)));
        });
      buildMatcher();
    } catch (e) {
      toast('Could not load enrolled faces: ' + e.message, 'danger');
    }
  }

  function buildMatcher() {
    state.matcher = state.labeled && state.labeled.length
      ? new faceapi.FaceMatcher(state.labeled, threshold())
      : null;
  }

  async function loadStats() {
    if (!state.dbOk) return;
    try {
      const s = await api('/api/stats');
      $('statStudents').textContent = s.students;
      $('statPresent').textContent = s.presentToday;
      $('statAuto').textContent = s.autoToday;
    } catch (_) {}
  }

  function today() {
    const d = new Date();
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  }

  async function loadMarkedToday() {
    if (!state.dbOk) return;
    try {
      const rows = await api('/api/attendance?date=' + today());
      state.markedToday = new Set(rows.filter(r => r.status === 'Present').map(r => r.reg));
    } catch (_) {}
  }

  async function loadRecords() {
    const tbody = $('recRows');
    if (!state.dbOk) { tbody.innerHTML = '<tr><td colspan="8" class="text-secondary">Database offline</td></tr>'; return; }
    const date = $('recDate').value;
    $('recExport').href = '/api/attendance/export.csv' + (date ? '?date=' + date : '');
    try {
      const rows = await api('/api/attendance' + (date ? '?date=' + date : ''));
      tbody.innerHTML = rows.length ? rows.map(r => `
        <tr>
          <td>${r.id}</td>
          <td>${esc(r.name)}</td>
          <td>${esc(r.reg)}</td>
          <td><span class="badge ${r.status === 'Present' ? 'text-bg-success' : 'text-bg-danger'}">${esc(r.status)}</span></td>
          <td><span class="badge ${r.method === 'auto' ? 'badge-ai' : 'badge-manual'}">${r.method === 'auto' ? 'AI recognition' : 'Manual'}</span></td>
          <td>${r.confidence == null ? '–' : Math.round(r.confidence * 100) + '%'}</td>
          <td class="small">${esc(r.time)}</td>
          <td><button class="btn btn-sm btn-link text-danger p-0" data-del-att="${r.id}">Delete</button></td>
        </tr>`).join('') : '<tr><td colspan="8" class="text-secondary">No records for this view</td></tr>';
    } catch (e) {
      tbody.innerHTML = `<tr><td colspan="8" class="text-danger">${esc(e.message)}</td></tr>`;
    }
  }

  async function loadStudents() {
    const tbody = $('stuRows');
    if (!state.dbOk) { tbody.innerHTML = '<tr><td colspan="6" class="text-secondary">Database offline</td></tr>'; return; }
    try {
      const rows = await api('/api/students');
      tbody.innerHTML = rows.length ? rows.map(s => `
        <tr>
          <td>${esc(s.name)}</td>
          <td>${esc(s.reg)}</td>
          <td>${esc(s.department || '–')}</td>
          <td>${s.samples}</td>
          <td class="small">${esc((s.created || '').slice(0, 10))}</td>
          <td><button class="btn btn-sm btn-link text-danger p-0" data-del-stu="${esc(s.reg)}">Remove</button></td>
        </tr>`).join('') : '<tr><td colspan="6" class="text-secondary">No students yet. Use <b>Enrol student</b>.</td></tr>';
    } catch (e) {
      tbody.innerHTML = `<tr><td colspan="6" class="text-danger">${esc(e.message)}</td></tr>`;
    }
  }

  async function loadFaceLog() {
    const tbody = $('logRows');
    if (!state.dbOk) { tbody.innerHTML = '<tr><td colspan="4" class="text-secondary">Database offline</td></tr>'; return; }
    try {
      const rows = await api('/api/facelog');
      tbody.innerHTML = rows.length ? rows.map(r => `
        <tr><td>${r.id}</td><td>${r.faces}</td><td>${r.recognized}</td><td class="small">${esc(r.time)}</td></tr>`).join('')
        : '<tr><td colspan="4" class="text-secondary">No snapshots yet</td></tr>';
    } catch (e) {
      tbody.innerHTML = `<tr><td colspan="4" class="text-danger">${esc(e.message)}</td></tr>`;
    }
  }

  function refreshAll() {
    loadStats(); loadRecords(); loadStudents(); loadFaceLog();
  }

  // ---------------- Camera ----------------

  async function startCamera() {
    if (!navigator.mediaDevices?.getUserMedia) {
      toast('This browser cannot open the camera. Use Chrome or Edge on http://localhost:8080.', 'danger');
      return;
    }
    try {
      state.stream = await navigator.mediaDevices.getUserMedia({ video: { width: { ideal: 640 }, height: { ideal: 480 }, facingMode: 'user' }, audio: false });
      video.srcObject = state.stream;
      await video.play();
      overlay.width = video.videoWidth;
      overlay.height = video.videoHeight;
      $('camPlaceholder').classList.add('d-none');
      $('camBtn').textContent = 'Stop camera';
      $('camBtn').classList.replace('btn-success', 'btn-outline-danger');
      state.running = true;
      loop();
    } catch (e) {
      console.error(e);
      toast('Camera access was blocked or no camera was found. Allow camera access and try again.', 'danger');
    }
  }

  function stopCamera() {
    state.running = false;
    if (state.stream) state.stream.getTracks().forEach(t => t.stop());
    state.stream = null;
    video.srcObject = null;
    ctx.clearRect(0, 0, overlay.width, overlay.height);
    $('camPlaceholder').classList.remove('d-none');
    $('camBtn').textContent = 'Start camera';
    $('camBtn').classList.replace('btn-outline-danger', 'btn-success');
    $('statFaces').textContent = '0';
    $('statKnown').textContent = '0';
    $('fpsBadge').textContent = '– fps';
    state.streak.clear();
  }

  $('camBtn').addEventListener('click', () => state.running ? stopCamera() : startCamera());

  // ---------------- Recognition loop ----------------

  async function detect() {
    return faceapi
      .detectAllFaces(video, detectorOptions())
      .withFaceLandmarks()
      .withFaceDescriptors();
  }

  function match(results) {
    // Best match per face, then make sure one student is given to at most one face.
    const items = results.map((r, i) => {
      const m = state.matcher ? state.matcher.findBestMatch(r.descriptor) : null;
      return { i, box: r.detection.box, reg: m && m.label !== 'unknown' ? m.label : null, distance: m ? m.distance : 1 };
    });
    const best = new Map();
    for (const it of items) {
      if (!it.reg) continue;
      const cur = best.get(it.reg);
      if (!cur || it.distance < cur.distance) best.set(it.reg, it);
    }
    for (const it of items) {
      if (it.reg && best.get(it.reg) !== it) it.reg = null;
    }
    return items;
  }

  function draw(items) {
    const W = overlay.width;
    ctx.clearRect(0, 0, W, overlay.height);
    ctx.lineWidth = 3;
    ctx.font = '600 15px system-ui, sans-serif';
    for (const it of items) {
      const { x, y, width, height } = it.box;
      const mx = W - x - width;                     // mirror to match the flipped video
      const known = !!it.reg;
      const color = known ? (state.markedToday.has(it.reg) ? '#00d17a' : '#ffd700') : '#ff5c5c';
      ctx.strokeStyle = color;
      ctx.strokeRect(mx, y, width, height);
      const label = known
        ? `${state.students.get(it.reg) || it.reg} · ${Math.round((1 - it.distance) * 100)}%`
        : 'Unknown';
      const tw = ctx.measureText(label).width + 12;
      const ly = y > 26 ? y - 26 : y + height;
      ctx.fillStyle = color;
      ctx.fillRect(mx, ly, tw, 24);
      ctx.fillStyle = known ? '#0b1220' : '#ffffff';
      ctx.fillText(label, mx + 6, ly + 17);
    }
  }

  function renderInView(items) {
    const ul = $('inView');
    if (!items.length) { ul.innerHTML = '<li class="list-group-item text-secondary">No faces in view</li>'; return; }
    ul.innerHTML = items.map(it => {
      if (!it.reg) return '<li class="list-group-item d-flex justify-content-between"><span>Unknown face</span><span class="badge text-bg-danger">Not enrolled</span></li>';
      const marked = state.markedToday.has(it.reg);
      return `<li class="list-group-item d-flex justify-content-between align-items-center">
        <span><b>${esc(state.students.get(it.reg) || it.reg)}</b> <small class="text-secondary">${esc(it.reg)}</small></span>
        <span class="badge ${marked ? 'text-bg-success' : 'text-bg-warning'}">${marked ? 'Present ✓' : Math.round((1 - it.distance) * 100) + '% match'}</span></li>`;
    }).join('');
  }

  function logSession(name, reg, text) {
    const ul = $('sessionLog');
    if (ul.firstElementChild && ul.firstElementChild.classList.contains('text-secondary')) ul.innerHTML = '';
    const li = document.createElement('li');
    li.className = 'list-group-item d-flex justify-content-between';
    li.innerHTML = `<span><b>${esc(name)}</b> <small class="text-secondary">${esc(reg)}</small></span><small>${esc(text)}</small>`;
    ul.prepend(li);
  }

  async function autoMark(it) {
    const reg = it.reg;
    if (state.markedToday.has(reg) || state.pending.has(reg) || !state.dbOk) return;
    state.pending.add(reg);
    try {
      const r = await api('/api/attendance/mark', { form: { reg, method: 'auto', status: 'Present', confidence: (1 - it.distance).toFixed(3) } });
      state.markedToday.add(reg);
      if (r.result === 'marked') {
        logSession(r.name, reg, new Date().toLocaleTimeString());
        toast(`✅ ${r.name} marked present`, 'success');
        loadStats(); loadRecords();
      }
    } catch (e) {
      toast('Could not mark ' + reg + ': ' + e.message, 'danger');
    } finally {
      state.pending.delete(reg);
    }
  }

  let lastRun = 0, frames = 0, fpsT = performance.now();
  async function loop() {
    if (!state.running) return;
    const now = performance.now();
    if (state.modelsReady && !state.capturing && video.readyState >= 2 && now - lastRun >= MIN_LOOP_MS) {
      lastRun = now;
      try {
        if (overlay.width !== video.videoWidth) { overlay.width = video.videoWidth; overlay.height = video.videoHeight; }
        const results = await detect();
        if (!state.running) return;
        const items = match(results);
        state.lastResults = results;
        draw(items);
        renderInView(items);

        const seen = new Set();
        for (const it of items) {
          if (!it.reg) continue;
          seen.add(it.reg);
          const n = (state.streak.get(it.reg) || 0) + 1;
          state.streak.set(it.reg, n);
          if (n >= STABLE_FRAMES && $('autoMark').checked) autoMark(it);
        }
        for (const reg of [...state.streak.keys()]) if (!seen.has(reg)) state.streak.delete(reg);

        state.lastFaces = items.length;
        state.lastKnown = items.filter(i => i.reg).length;
        $('statFaces').textContent = state.lastFaces;
        $('statKnown').textContent = state.lastKnown;

        frames++;
        if (now - fpsT > 1000) {
          $('fpsBadge').textContent = `${(frames * 1000 / (now - fpsT)).toFixed(1)} fps`;
          frames = 0; fpsT = now;
        }
      } catch (e) {
        console.warn('Detection frame skipped:', e);   // keep the loop alive
      }
    }
    requestAnimationFrame(loop);
  }

  // ---------------- Enrolment ----------------

  function resetSamples() {
    state.samples = [];
    $('samples').innerHTML = '';
    $('captureProgress').style.width = '0%';
    $('saveStudentBtn').disabled = true;
  }

  function thumbnail(box) {
    const c = document.createElement('canvas');
    c.width = 96; c.height = 96;
    const pad = 0.2 * Math.max(box.width, box.height);
    c.getContext('2d').drawImage(video, box.x - pad, box.y - pad, box.width + 2 * pad, box.height + 2 * pad, 0, 0, 96, 96);
    $('samples').appendChild(c);
  }

  const sleep = (ms) => new Promise(r => setTimeout(r, ms));

  $('captureBtn').addEventListener('click', async () => {
    if (!state.modelsReady) return toast('AI models are still loading…', 'warning');
    if (!state.running) return toast('Start the camera first.', 'warning');
    if (state.capturing) return;
    state.capturing = true;
    $('captureBtn').disabled = true;
    const msg = $('captureMsg');
    let attempts = 0;
    try {
      while (state.samples.length < SAMPLES_TO_CAPTURE && attempts < 40) {
        attempts++;
        const results = await faceapi
          .detectAllFaces(video, new faceapi.SsdMobilenetv1Options({ minConfidence: 0.6 }))
          .withFaceLandmarks()
          .withFaceDescriptors();
        if (results.length !== 1) {
          msg.textContent = results.length === 0 ? 'No face found. Look at the camera…' : 'More than one face in view. Only the student should be in frame.';
          await sleep(300);
          continue;
        }
        state.samples.push(Array.from(results[0].descriptor));
        thumbnail(results[0].detection.box);
        $('captureProgress').style.width = (100 * state.samples.length / SAMPLES_TO_CAPTURE) + '%';
        msg.textContent = `Sample ${state.samples.length} of ${SAMPLES_TO_CAPTURE} captured. Turn your head slightly…`;
        await sleep(450);
      }
      if (state.samples.length >= SAMPLES_TO_CAPTURE) {
        msg.textContent = 'All samples captured. Check the details and press Save student.';
        $('saveStudentBtn').disabled = false;
      } else {
        msg.textContent = 'Could not capture enough clear samples. Improve the lighting and try again.';
      }
    } catch (e) {
      msg.textContent = 'Capture failed: ' + e.message;
    } finally {
      state.capturing = false;
      $('captureBtn').disabled = false;
    }
  });

  $('resetSamplesBtn').addEventListener('click', resetSamples);

  $('enrolForm').addEventListener('submit', async (ev) => {
    ev.preventDefault();
    if (!state.samples.length) return toast('Capture face samples first.', 'warning');
    const name = $('enName').value.trim();
    const reg = $('enReg').value.trim();
    if (!name || !reg) return toast('Name and register number are required.', 'warning');

    // Warn if this face already looks like a different enrolled student
    if (state.matcher) {
      const m = state.matcher.findBestMatch(new Float32Array(state.samples[0]));
      if (m.label !== 'unknown' && m.label !== reg) {
        const who = state.students.get(m.label) || m.label;
        if (!confirm(`This face looks like ${who} (${m.label}), who is already enrolled. Save anyway?`)) return;
      }
    }

    $('saveStudentBtn').disabled = true;
    try {
      const r = await api('/api/students', {
        form: {
          name, reg, department: $('enDept').value.trim(),
          descriptors: state.samples.map(d => d.map(v => v.toFixed(6)).join(',')).join(';'),
        },
      });
      toast(`🎉 ${name} enrolled with ${r.added} face samples`, 'success');
      $('enrolForm').reset();
      resetSamples();
      $('captureMsg').textContent = 'Saved. Enrol the next student, or switch to Recognition.';
      await loadDescriptors();
      loadStudents(); loadStats();
    } catch (e) {
      toast('Could not enrol: ' + e.message, 'danger');
      $('saveStudentBtn').disabled = false;
    }
  });

  // ---------------- Manual entry ----------------

  $('manualForm').addEventListener('submit', async (ev) => {
    ev.preventDefault();
    const reg = $('mnReg').value.trim();
    const status = $('mnStatus').value;
    try {
      const r = await api('/api/attendance/mark', { form: { name: $('mnName').value.trim(), reg, status, method: 'manual' } });
      if (status === 'Present') state.markedToday.add(reg); else state.markedToday.delete(reg);
      toast(r.result === 'updated' ? `${r.name}’s status updated to ${status}` : r.result === 'already' ? `${r.name} was already ${status} today` : `${r.name} saved as ${status}`, 'success');
      $('manualForm').reset();
      loadStats(); loadRecords();
    } catch (e) {
      toast('Could not save: ' + e.message, 'danger');
    }
  });

  // ---------------- Records, students, logs ----------------

  $('recDate').value = today();
  $('recDate').addEventListener('change', loadRecords);
  $('recAll').addEventListener('click', () => { $('recDate').value = ''; loadRecords(); });
  $('recRefresh').addEventListener('click', loadRecords);
  $('stuRefresh').addEventListener('click', loadStudents);

  $('recRows').addEventListener('click', async (ev) => {
    const id = ev.target.dataset.delAtt;
    if (!id || !confirm('Delete this attendance record?')) return;
    try {
      await api('/api/attendance/delete', { form: { id } });
      await loadMarkedToday();
      loadRecords(); loadStats();
    } catch (e) { toast(e.message, 'danger'); }
  });

  $('stuRows').addEventListener('click', async (ev) => {
    const reg = ev.target.dataset.delStu;
    if (!reg || !confirm(`Remove student ${reg} and their face samples? Attendance history is kept.`)) return;
    try {
      await api('/api/students/delete', { form: { reg } });
      await loadDescriptors();
      loadStudents(); loadStats();
    } catch (e) { toast(e.message, 'danger'); }
  });

  $('saveCountBtn').addEventListener('click', async () => {
    try {
      await api('/api/facelog', { form: { count: state.lastFaces, recognized: state.lastKnown } });
      toast(`Snapshot saved: ${state.lastFaces} faces, ${state.lastKnown} recognised`, 'success');
      loadFaceLog();
    } catch (e) { toast('Could not save: ' + e.message, 'danger'); }
  });

  $('clearLogBtn').addEventListener('click', async () => {
    if (!confirm('Clear all headcount history?')) return;
    try { await api('/api/facelog/clear', { form: {} }); loadFaceLog(); }
    catch (e) { toast(e.message, 'danger'); }
  });

  // ---------------- Start ----------------

  (async function init() {
    if (typeof faceapi === 'undefined') {
      setPill($('modelStatus'), 'AI library missing', 'pill-bad');
      return;
    }
    const modelsP = loadModels();
    if (await checkDb()) {
      await Promise.all([loadDescriptors(), loadMarkedToday()]);
    }
    refreshAll();
    await modelsP;
    setInterval(async () => {
      const wasOk = state.dbOk;
      await checkDb();
      if (state.dbOk && !wasOk) { await loadDescriptors(); await loadMarkedToday(); refreshAll(); }
      else loadStats();
    }, 15000);
  })();
})();
