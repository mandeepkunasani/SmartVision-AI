/* SmartVision+ — college attendance web app (single page).
 * Roles: admin (runs the college), faculty (takes attendance), student (views own attendance).
 */
(() => {
  'use strict';

  const CREDIT = 'Made by <b>Mandeep</b> · 📞 <a href="tel:+919573462444">9573462444</a> · ✉ <a href="mailto:mandeepkunasani@gmail.com">mandeepkunasani@gmail.com</a>';
  const STABLE_FRAMES = 3;
  const SAMPLES_TO_CAPTURE = 5;

  const $ = (id) => document.getElementById(id);
  const esc = (v) => String(v ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const S = { me: null, profile: null, college: null, depts: [], pending: 0, info: null };

  document.querySelectorAll('[data-credit]').forEach(el => { el.innerHTML = CREDIT; });

  // =====================================================================
  // Helpers
  // =====================================================================

  async function api(path, opts = {}) {
    const init = { method: opts.method || 'GET', headers: {}, credentials: 'same-origin' };
    if (opts.form) {
      init.method = 'POST';
      init.headers['Content-Type'] = 'application/x-www-form-urlencoded;charset=UTF-8';
      const clean = {};
      for (const [k, v] of Object.entries(opts.form)) if (v !== undefined && v !== null) clean[k] = v;
      init.body = new URLSearchParams(clean).toString();
    }
    const res = await fetch(path, init);
    let data = null;
    try { data = await res.json(); } catch (_) { /* not JSON */ }
    if (res.status === 401 && !opts.quiet401) { showAuth(); throw new Error('Please sign in'); }
    if (!res.ok || (data && data.ok === false)) throw new Error((data && data.error) || `Request failed (${res.status})`);
    return data;
  }

  function toast(msg, kind = 'dark') {
    const el = document.createElement('div');
    el.className = `toast show align-items-center text-bg-${kind} border-0 mb-2`;
    el.setAttribute('role', 'status');
    el.innerHTML = `<div class="d-flex"><div class="toast-body">${esc(msg)}</div>
      <button type="button" class="btn-close btn-close-white me-2 m-auto" aria-label="Close"></button></div>`;
    el.querySelector('button').onclick = () => el.remove();
    $('toasts').appendChild(el);
    setTimeout(() => el.remove(), 4500);
  }

  function openModal(title, html) {
    $('modalTitle').textContent = title;
    $('modalBody').innerHTML = html;
    $('modal').classList.remove('d-none');
    return $('modalBody');
  }
  function closeModal() { $('modal').classList.add('d-none'); $('modalBody').innerHTML = ''; }
  $('modalClose').onclick = closeModal;
  $('modal').addEventListener('click', (e) => { if (e.target.id === 'modal') closeModal(); });

  function confirmBox(text, okLabel = 'Confirm', danger = true) {
    return new Promise(resolve => {
      const body = openModal('Please confirm', `<p>${esc(text)}</p>
        <div class="d-flex justify-content-end gap-2"><button class="btn btn-light" data-x="no">Cancel</button>
        <button class="btn ${danger ? 'btn-danger' : 'btn-primary'}" data-x="yes">${esc(okLabel)}</button></div>`);
      body.onclick = (e) => {
        const x = e.target.dataset.x;
        if (!x) return;
        closeModal();
        resolve(x === 'yes');
      };
    });
  }

  const today = () => {
    const d = new Date();
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  };
  const fmtDate = (s) => {
    if (!s) return '–';
    const d = new Date(String(s).slice(0, 10) + 'T00:00:00');
    return isNaN(d) ? s : d.toLocaleDateString('en-IN', { day: '2-digit', month: 'short', year: 'numeric' });
  };
  const minPct = () => (S.college && S.college.minAttendance) || 75;
  const classLabel = (r) => `${r.deptCode || ''} ${r.year ? romanYear(r.year) : ''}${r.section ? ' – ' + r.section : ''}`.trim();
  const romanYear = (y) => ['', 'I', 'II', 'III', 'IV', 'V'][y] || y;

  function pctBadge(p) {
    if (p === null || p === undefined) return '<span class="text-secondary">–</span>';
    const v = Number(p);
    const cls = v >= minPct() ? 'pct-ok' : v >= minPct() - 10 ? 'pct-warn' : 'pct-bad';
    return `<span class="pct ${cls}">${v.toFixed(v % 1 ? 1 : 0)}%</span>`;
  }

  function pctBar(p) {
    if (p === null || p === undefined) return '<span class="text-secondary small">No classes yet</span>';
    const v = Math.max(0, Math.min(100, Number(p)));
    const cls = v >= minPct() ? 'bg-ok' : v >= minPct() - 10 ? 'bg-warn' : 'bg-bad';
    return `<div class="bar"><div class="bar-fill ${cls}" style="width:${v}%"></div><div class="bar-mark" style="left:${minPct()}%"></div></div>`;
  }

  const statusBadge = (st) => {
    if (!st) return '<span class="badge text-bg-light">Not marked</span>';
    const cls = st === 'Present' ? 'text-bg-success' : st === 'OD' ? 'text-bg-info' : 'text-bg-danger';
    return `<span class="badge ${cls}">${esc(st)}</span>`;
  };

  const deptOptions = (sel, blank = 'All departments') =>
    `<option value="">${esc(blank)}</option>` + S.depts.map(d => `<option value="${d.id}" ${String(sel) === String(d.id) ? 'selected' : ''}>${esc(d.code)} — ${esc(d.name)}</option>`).join('');
  const yearOptions = (sel, blank = 'All years') =>
    `<option value="">${esc(blank)}</option>` + [1, 2, 3, 4, 5].map(y => `<option value="${y}" ${String(sel) === String(y) ? 'selected' : ''}>Year ${romanYear(y)}</option>`).join('');

  function formData(form) {
    const o = {};
    new FormData(form).forEach((v, k) => { o[k] = typeof v === 'string' ? v.trim() : v; });
    return o;
  }

  function stat(num, label, sub = '', cls = '') {
    return `<div class="col-6 col-md-4 col-xl"><div class="stat ${cls}"><div class="stat-num">${num ?? '–'}</div><div class="stat-label">${esc(label)}</div>${sub ? `<div class="stat-sub">${sub}</div>` : ''}</div></div>`;
  }

  function emptyRow(cols, text) { return `<tr><td colspan="${cols}" class="text-secondary text-center py-4">${text}</td></tr>`; }

  // =====================================================================
  // Dark mode & menus
  // =====================================================================

  function applyDark(on) {
    document.documentElement.classList.toggle('dark', on);
    $('darkBtn').textContent = on ? '☀️' : '🌙';
    try { localStorage.setItem('sv-dark', on ? '1' : '0'); } catch (_) {}
  }
  $('darkBtn').onclick = () => applyDark(!document.documentElement.classList.contains('dark'));
  try { applyDark(localStorage.getItem('sv-dark') === '1'); } catch (_) {}

  $('userChip').onclick = (e) => { e.stopPropagation(); $('userMenu').classList.toggle('d-none'); };
  document.addEventListener('click', () => $('userMenu').classList.add('d-none'));
  $('menuBtn').onclick = () => document.body.classList.toggle('side-open');
  $('sideBackdrop').onclick = () => document.body.classList.remove('side-open');

  $('logoutBtn').onclick = async () => {
    try { await api('/api/auth/logout', { form: {} }); } catch (_) {}
    SVFace.stop();
    S.me = null;
    location.hash = '';
    showAuth();
  };

  // =====================================================================
  // Sign in / sign up
  // =====================================================================

  async function loadPublicInfo() {
    try { S.info = await api('/api/public/info', { quiet401: true }); } catch (_) { S.info = null; }
    const c = S.info && S.info.college;
    $('authCollege').textContent = c ? c.name : 'SmartVision+';
    $('authCollegeSub').textContent = c ? [c.city, c.academicYear && 'Academic year ' + c.academicYear].filter(Boolean).join(' · ') : '';
    $('demoBox').classList.toggle('d-none', !(S.info && S.info.demo));
    $('suDept').innerHTML = '<option value="">Department</option>' +
      ((S.info && S.info.departments) || []).map(d => `<option value="${d.id}">${esc(d.code)} — ${esc(d.name)}</option>`).join('');
    if (S.info && S.info.setupNeeded) showSignup(true);
  }

  function showAuth() {
    SVFace.stop();
    $('appView').classList.add('d-none');
    $('authView').classList.remove('d-none');
    loadPublicInfo();
  }

  function showSignup(setup) {
    $('loginBox').classList.add('d-none');
    $('signupBox').classList.remove('d-none');
    $('setupCollege').classList.toggle('d-none', !setup);
    $('signupTitle').textContent = setup ? 'Set up SmartVision+' : 'Faculty sign up';
    $('signupHint').textContent = setup
      ? 'No accounts exist yet. The account you create now becomes the college admin.'
      : 'An admin will approve your account before you can sign in.';
    $('backToLoginP').classList.toggle('d-none', !!setup);
    if (setup && S.info && S.info.college) $('suCollege').value = S.info.college.name || '';
    $('signupForm').dataset.setup = setup ? '1' : '';
  }
  function showLogin() {
    $('signupBox').classList.add('d-none');
    $('loginBox').classList.remove('d-none');
  }
  $('toSignup').onclick = (e) => { e.preventDefault(); showSignup(false); };
  $('toLogin').onclick = (e) => { e.preventDefault(); showLogin(); };

  async function doLogin(username, password) {
    const r = await api('/api/auth/login', { form: { username, password }, quiet401: true });
    toast(`Welcome, ${r.user.name}`, 'success');
    await boot();
  }

  $('loginForm').onsubmit = async (e) => {
    e.preventDefault();
    try { await doLogin($('lgUser').value.trim(), $('lgPass').value); }
    catch (err) { toast(err.message, 'danger'); }
  };
  $('demoBox').onclick = async (e) => {
    const d = e.target.dataset.demo;
    if (!d) return;
    const [u, p] = d.split('|');
    $('lgUser').value = u; $('lgPass').value = p;
    try { await doLogin(u, p); } catch (err) { toast(err.message, 'danger'); }
  };

  $('signupForm').onsubmit = async (e) => {
    e.preventDefault();
    if ($('suPass').value !== $('suPass2').value) return toast('Passwords do not match', 'warning');
    $('signupBtn').disabled = true;
    try {
      const r = await api('/api/auth/signup', {
        quiet401: true,
        form: {
          name: $('suName').value.trim(), empId: $('suEmp').value.trim(), email: $('suEmail').value.trim(),
          phone: $('suPhone').value.trim(), deptId: $('suDept').value, designation: $('suDesig').value,
          password: $('suPass').value, collegeName: $('signupForm').dataset.setup ? $('suCollege').value.trim() : undefined,
        },
      });
      $('signupForm').reset();
      if (r.status === 'active') { toast('Your admin account is ready', 'success'); await boot(); }
      else {
        showLogin();
        openModal('Account created', `<p>Thanks! Your account is <b>waiting for approval</b> by the college admin.</p>
          <p class="mb-0 text-secondary small">You can sign in with your email once it is approved.</p>`);
      }
    } catch (err) { toast(err.message, 'danger'); }
    finally { $('signupBtn').disabled = false; }
  };

  // =====================================================================
  // App shell & router
  // =====================================================================

  const ROUTES = {
    dashboard:   { title: 'Dashboard',          icon: '📊', roles: ['admin', 'faculty'], render: pageDashboard },
    take:        { title: 'Take attendance',    icon: '📷', roles: ['admin', 'faculty'], render: pageTake },
    sessions:    { title: 'Class sessions',     icon: '🗓️', roles: ['admin', 'faculty'], render: pageSessions },
    students:    { title: 'Students',           icon: '🎓', roles: ['admin', 'faculty'], render: pageStudents },
    enrol:       { title: 'Enrol student',      icon: '➕', roles: ['admin', 'faculty'], render: pageEnrol },
    reports:     { title: 'Reports',            icon: '📈', roles: ['admin', 'faculty'], render: pageReports },
    subjects:    { title: 'Subjects',           icon: '📚', roles: ['admin'], render: pageSubjects },
    faculty:     { title: 'Faculty',            icon: '👩‍🏫', roles: ['admin'], render: pageFaculty },
    departments: { title: 'Departments',        icon: '🏛️', roles: ['admin'], render: pageDepartments },
    accounts:    { title: 'Staff accounts',     icon: '🔐', roles: ['admin'], render: pageAccounts },
    settings:    { title: 'College settings',   icon: '⚙️', roles: ['admin'], render: pageSettings },
    my:          { title: 'My attendance',      icon: '✅', roles: ['student'], render: pageMy },
    account:     { title: 'My account',         icon: '👤', roles: ['admin', 'faculty', 'student'], render: pageAccount },
  };

  function parseHash() {
    const h = location.hash.replace(/^#\/?/, '');
    const [pathPart, query = ''] = h.split('?');
    const [route, arg] = pathPart.split('/');
    return { route, arg, params: new URLSearchParams(query) };
  }

  function homeRoute() { return S.me.role === 'student' ? 'my' : 'dashboard'; }

  function renderNav() {
    const role = S.me.role;
    const cur = parseHash().route || homeRoute();
    $('sideNav').innerHTML = Object.entries(ROUTES)
      .filter(([, r]) => r.roles.includes(role))
      .map(([key, r]) => {
        const badge = key === 'accounts' && S.pending ? `<span class="nav-badge">${S.pending}</span>` : '';
        return `<a href="#/${key}" class="side-link ${key === cur ? 'active' : ''}"><span class="side-ic">${r.icon}</span>${esc(r.title)}${badge}</a>`;
      }).join('');
  }

  async function route() {
    if (!S.me) return;
    let { route: name, arg, params } = parseHash();
    if (!name || !ROUTES[name] || !ROUTES[name].roles.includes(S.me.role)) {
      location.replace('#/' + homeRoute());
      return;
    }
    if (name !== 'take' && name !== 'enrol') SVFace.stop();
    document.body.classList.remove('side-open');
    const r = ROUTES[name];
    $('pageTitle').textContent = r.title;
    document.title = `${r.title} · SmartVision+`;
    renderNav();
    const el = $('page');
    el.innerHTML = '<div class="text-secondary p-4">Loading…</div>';
    try { await r.render(el, arg, params); }
    catch (e) { el.innerHTML = `<div class="alert alert-danger">${esc(e.message)}</div>`; }
  }
  window.addEventListener('hashchange', route);

  async function boot() {
    let me;
    try { me = await api('/api/auth/me', { quiet401: true }); }
    catch (_) { showAuth(); return; }
    S.me = me.user;
    S.profile = me.profile;
    S.college = me.college;
    S.pending = me.pendingApprovals || 0;
    try { S.depts = await api('/api/departments'); } catch (_) { S.depts = []; }

    $('authView').classList.add('d-none');
    $('appView').classList.remove('d-none');
    $('sideCollege').innerHTML = `<div class="fw-semibold">${esc(S.college?.shortName || S.college?.name || '')}</div>
      <div class="small opacity-75">${esc([S.college?.academicYear && 'AY ' + S.college.academicYear, S.college?.currentSemester && S.college.currentSemester + ' semester'].filter(Boolean).join(' · '))}</div>`;
    $('userName').textContent = S.me.name;
    $('userAvatar').textContent = S.me.name.replace(/^(dr|mr|ms|mrs|prof)\.?\s+/i, '').trim().charAt(0).toUpperCase();
    $('menuName').textContent = S.me.name;
    $('menuRole').textContent = { admin: 'Administrator', faculty: 'Faculty', student: 'Student' }[S.me.role] +
      (S.profile?.deptCode ? ' · ' + S.profile.deptCode : '');
    $('pwBanner').classList.toggle('d-none', !S.me.mustChangePassword);
    checkDb();
    if (S.me.role !== 'student') SVFace.loadModels().catch(() => {});
    route();
  }

  async function checkDb() {
    try {
      const h = await api('/api/health');
      $('dbStatus').textContent = h.db ? 'Database connected' : 'Database offline';
      $('dbStatus').className = 'pill d-none d-sm-inline ' + (h.db ? 'pill-ok' : 'pill-bad');
    } catch (_) {}
  }
  setInterval(() => { if (S.me) checkDb(); }, 30000);

  // =====================================================================
  // Dashboard
  // =====================================================================

  async function pageDashboard(el) {
    const [d, subjects] = await Promise.all([api('/api/dashboard'), api('/api/subjects')]);
    const admin = S.me.role === 'admin';
    const greet = new Date().getHours() < 12 ? 'Good morning' : new Date().getHours() < 17 ? 'Good afternoon' : 'Good evening';
    const cards = admin
      ? stat(d.students, 'Students') + stat(d.faculty, 'Faculty') + stat(d.departments, 'Departments') +
        stat(d.subjects, 'Subjects') + stat(d.enrolledFaces, 'Faces enrolled', `${d.students ? Math.round(100 * d.enrolledFaces / d.students) : 0}% of students`)
      : stat(d.subjects, 'My subjects') + stat(d.students, 'My students');
    const live = stat(d.classesToday, 'Classes today', '', 'stat-live') + stat(d.presentToday, 'Present marks today', '', 'stat-live') +
      stat(d.aiMarkedToday, 'Marked by AI today', '', 'stat-live') +
      stat(d.overallPercent == null ? '–' : d.overallPercent + '%', 'Overall attendance', `Minimum ${d.minAttendance}%`, d.overallPercent != null && d.overallPercent < d.minAttendance ? 'stat-bad' : '');

    const maxBars = (rows, key) => rows.length ? rows.map(r => `
      <div class="hbar"><span class="hbar-label">${esc(key(r))}</span>${pctBar(r.percent)}<span class="hbar-val">${pctBadge(r.percent)}</span></div>`).join('')
      : '<p class="text-secondary small mb-0">No closed classes yet.</p>';

    el.innerHTML = `
      <div class="d-flex flex-wrap justify-content-between align-items-center gap-2 mb-3">
        <div><h4 class="m-0">${greet}, ${esc(S.me.name.split(' ').slice(0, 2).join(' '))}</h4>
        <div class="text-secondary small">${new Date().toLocaleDateString('en-IN', { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' })}</div></div>
        <div class="d-flex gap-2">
          ${admin && d.pendingApprovals ? `<a href="#/accounts" class="btn btn-warning btn-sm">${d.pendingApprovals} account${d.pendingApprovals > 1 ? 's' : ''} to approve</a>` : ''}
          <a href="#/take" class="btn btn-primary btn-sm">📷 Take attendance</a>
        </div>
      </div>
      <div class="row g-3 mb-3">${cards}</div>
      <div class="row g-3 mb-4">${live}</div>
      <div class="row g-4">
        <div class="col-xl-7">
          <div class="card sv-card p-3 mb-4">
            <div class="d-flex justify-content-between align-items-center mb-2"><h6 class="m-0">Today's classes</h6><a href="#/sessions" class="small">All sessions →</a></div>
            <div class="table-responsive"><table class="table table-sm align-middle mb-0">
              <thead><tr><th>Period</th><th>Subject</th><th>Class</th>${admin ? '<th>Faculty</th>' : ''}<th>Present</th><th>Status</th><th></th></tr></thead>
              <tbody>${d.todaySessions.length ? d.todaySessions.map(s => `<tr>
                <td>P${s.period}</td><td><b>${esc(s.subjectCode)}</b> <span class="small text-secondary">${esc(s.subjectName)}</span></td>
                <td>${esc(classLabel(s))}</td>${admin ? `<td class="small">${esc(s.facultyName || '–')}</td>` : ''}
                <td>${s.present}/${s.strength}</td>
                <td>${s.status === 'open' ? '<span class="badge text-bg-warning">In progress</span>' : '<span class="badge text-bg-secondary">Closed</span>'}</td>
                <td><a href="#/take/${s.id}" class="small">Open</a></td></tr>`).join('') : emptyRow(admin ? 7 : 6, 'No classes taken yet today.')}</tbody>
            </table></div>
          </div>
          <div class="card sv-card p-3">
            <h6>${admin ? 'All subjects' : 'My subjects'}</h6>
            <div class="table-responsive"><table class="table table-sm align-middle mb-0">
              <thead><tr><th>Code</th><th>Subject</th><th>Class</th><th>Strength</th><th>Classes taken</th><th></th></tr></thead>
              <tbody>${subjects.length ? subjects.slice(0, 12).map(s => `<tr><td><b>${esc(s.code)}</b></td><td>${esc(s.name)} <span class="badge text-bg-light">${esc(s.type)}</span></td>
                <td>${esc(classLabel(s))}</td><td>${s.strength}</td><td>${s.classesTaken}</td>
                <td><a class="small" href="#/take?subject=${s.id}">Take</a></td></tr>`).join('')
                : emptyRow(6, admin ? 'No subjects yet. <a href="#/subjects">Add subjects</a>.' : 'No subjects are assigned to you yet. Ask the admin to assign them.')}</tbody>
            </table></div>
          </div>
        </div>
        <div class="col-xl-5">
          ${admin ? `<div class="card sv-card p-3 mb-4"><h6>Department-wise attendance</h6>${maxBars(d.departmentPercent, r => r.code)}</div>` : ''}
          <div class="card sv-card p-3 mb-4"><h6>Last 7 days</h6>${maxBars(d.last7Days, r => fmtDate(r.date).slice(0, 6))}</div>
          <div class="card sv-card p-3">
            <div class="d-flex justify-content-between align-items-center mb-2"><h6 class="m-0">Below ${d.minAttendance}% <span class="badge text-bg-danger">${d.shortageCount}</span></h6>
              <a href="#/reports?shortage=1" class="small">Full list →</a></div>
            ${d.shortage.length ? `<ul class="list-group list-group-flush">${d.shortage.map(s => `<li class="list-group-item px-0 d-flex justify-content-between">
              <span><b>${esc(s.name)}</b><br><span class="small text-secondary">${esc(s.reg)} · ${esc(classLabel(s))}</span></span>${pctBadge(s.percent)}</li>`).join('')}</ul>`
              : '<p class="text-secondary small mb-0">Nobody is below the minimum. 🎉</p>'}
          </div>
        </div>
      </div>`;
  }

  // =====================================================================
  // Take attendance (start a period, then live recognition + roster)
  // =====================================================================

  async function pageTake(el, sessionId, params) {
    if (sessionId) return liveSession(el, Number(sessionId));
    const [subjects, open] = await Promise.all([api('/api/subjects'), api('/api/sessions?status=open')]);
    const periods = (S.college && S.college.periodsPerDay) || 7;
    const pre = params.get('subject');
    el.innerHTML = `
      <div class="row g-4">
        <div class="col-lg-6">
          <div class="card sv-card p-4">
            <h5 class="mb-1">Start a class</h5>
            <p class="text-secondary small">Pick the subject and period. Students in that class are recognised and marked present; when you close the class, everyone not marked is recorded absent.</p>
            ${subjects.length ? `<form id="startForm">
              <label class="form-label small">Subject & class</label>
              <select class="form-select mb-3" name="subjectId" required>
                ${subjects.map(s => `<option value="${s.id}" ${String(pre) === String(s.id) ? 'selected' : ''}>${esc(s.code)} · ${esc(s.name)} — ${esc(classLabel(s))} (${s.strength} students)</option>`).join('')}
              </select>
              <div class="row g-2 mb-3">
                <div class="col-4"><label class="form-label small">Period</label>
                  <select class="form-select" name="period">${Array.from({ length: periods }, (_, i) => `<option value="${i + 1}">Period ${i + 1}</option>`).join('')}</select></div>
                <div class="col-8"><label class="form-label small">Topic (optional)</label><input class="form-control" name="topic" maxlength="200" placeholder="e.g. Unit 2 — Lexical analysis"></div>
              </div>
              <button class="btn btn-primary w-100">Start class & open camera</button>
            </form>` : `<div class="alert alert-info mb-0">${S.me.role === 'admin' ? 'Add subjects first in <a href="#/subjects">Subjects</a>.' : 'No subjects are assigned to you yet. Ask the admin to assign your subjects.'}</div>`}
          </div>
        </div>
        <div class="col-lg-6">
          <div class="card sv-card p-4">
            <h6>Classes in progress</h6>
            ${open.length ? `<ul class="list-group list-group-flush">${open.map(s => `<li class="list-group-item px-0 d-flex justify-content-between align-items-center">
              <span><b>${esc(s.subjectCode)}</b> · P${s.period} · ${esc(classLabel(s))}<br><span class="small text-secondary">${fmtDate(s.date)} · ${s.present}/${s.strength} present</span></span>
              <a class="btn btn-sm btn-outline-primary" href="#/take/${s.id}">Resume</a></li>`).join('')}</ul>`
              : '<p class="text-secondary small mb-0">No open classes.</p>'}
          </div>
        </div>
      </div>`;
    const form = $('startForm');
    if (form) form.onsubmit = async (e) => {
      e.preventDefault();
      try {
        const r = await api('/api/sessions/start', { form: formData(form) });
        location.hash = '#/take/' + r.session.id;
      } catch (err) { toast(err.message, 'danger'); }
    };
  }

  async function liveSession(el, id) {
    let data = await api('/api/sessions/roster?id=' + id);
    const st = { marks: new Map(), pending: new Set(), streak: new Map(), lastFaces: 0, lastKnown: 0, filter: '' };
    const setMarks = () => { st.marks = new Map(data.students.map(s => [s.reg, s.status || null])); };
    setMarks();
    const sess = data.session;
    const open = () => sess.status === 'open';

    el.innerHTML = `
      <div class="session-head card sv-card p-3 mb-3">
        <div class="d-flex flex-wrap justify-content-between align-items-center gap-2">
          <div>
            <div class="small text-secondary">${fmtDate(sess.date)} · Period ${sess.period}${sess.topic ? ' · ' + esc(sess.topic) : ''}</div>
            <h5 class="m-0">${esc(sess.subjectCode)} — ${esc(sess.subjectName)} <span class="badge text-bg-light">${esc(classLabel(sess))}</span></h5>
          </div>
          <div class="d-flex gap-2 align-items-center flex-wrap">
            <span id="sessStatus"></span>
            <a href="#/take" class="btn btn-sm btn-light">← Back</a>
            <button id="closeBtn" class="btn btn-sm btn-danger"></button>
          </div>
        </div>
        <div class="row g-2 mt-2 text-center">
          <div class="col"><div class="mini"><b id="cPresent">0</b><span>Present</span></div></div>
          <div class="col"><div class="mini"><b id="cAbsent">0</b><span>Absent</span></div></div>
          <div class="col"><div class="mini"><b id="cUnmarked">0</b><span>Not marked</span></div></div>
          <div class="col"><div class="mini"><b id="cFaces">0</b><span>Faces in view</span></div></div>
          <div class="col"><div class="mini"><b id="cKnown">0</b><span>Recognised</span></div></div>
        </div>
      </div>
      <div class="row g-3">
        <div class="col-lg-7">
          <div class="card sv-card p-3">
            <div class="d-flex justify-content-between align-items-center mb-2 flex-wrap gap-2">
              <div class="d-flex align-items-center gap-2"><h6 class="m-0">Live camera</h6><span id="modelPill" class="pill pill-wait">AI models loading…</span></div>
              <div class="d-flex gap-2 align-items-center"><span id="fps" class="badge text-bg-secondary">– fps</span>
                <button id="camBtn" class="btn btn-sm btn-success">Start camera</button></div>
            </div>
            <div class="camera-wrap">
              <video id="cam" autoplay playsinline muted></video><canvas id="overlay"></canvas>
              <div id="camPh" class="cam-placeholder"><div>Camera is off</div><small>Press <b>Start camera</b> and allow access.</small></div>
            </div>
            <div class="row g-3 mt-1 align-items-end">
              <div class="col-sm-4"><label class="form-label small mb-1">Detector</label>
                <select id="detector" class="form-select form-select-sm"><option value="tiny">Fast</option><option value="ssd">Accurate</option></select></div>
              <div class="col-sm-5"><label class="form-label small mb-1">Match strictness: <b id="thrVal">0.50</b></label>
                <input id="thr" type="range" class="form-range" min="0.35" max="0.65" step="0.01" value="0.50">
                <div class="d-flex justify-content-between small text-secondary"><span>Stricter</span><span>Looser</span></div></div>
              <div class="col-sm-3"><div class="form-check form-switch"><input class="form-check-input" type="checkbox" id="autoMark" checked>
                <label class="form-check-label small" for="autoMark">Auto-mark</label></div></div>
            </div>
            <p class="small text-secondary mb-0 mt-2">Only students of this class are matched. A student is marked after <b>${STABLE_FRAMES} frames in a row</b>.
              <span id="faceInfo"></span></p>
          </div>
        </div>
        <div class="col-lg-5">
          <div class="card sv-card p-3 h-100">
            <div class="d-flex gap-2 mb-2">
              <input id="rosterQ" class="form-control form-control-sm" placeholder="Search name or register no">
              <button id="allPresent" class="btn btn-sm btn-outline-success text-nowrap">All present</button>
            </div>
            <div class="roster" id="roster"></div>
          </div>
        </div>
      </div>`;

    function renderHead() {
      $('sessStatus').innerHTML = open() ? '<span class="badge text-bg-warning">In progress</span>' : '<span class="badge text-bg-secondary">Closed</span>';
      $('closeBtn').textContent = open() ? 'Close class' : 'Reopen class';
      $('closeBtn').className = 'btn btn-sm ' + (open() ? 'btn-danger' : 'btn-outline-primary');
      const vals = [...st.marks.values()];
      $('cPresent').textContent = vals.filter(v => v === 'Present' || v === 'OD').length;
      $('cAbsent').textContent = vals.filter(v => v === 'Absent').length;
      $('cUnmarked').textContent = vals.filter(v => !v).length;
      $('allPresent').disabled = !open();
    }

    function renderRoster() {
      const q = st.filter.toLowerCase();
      const list = data.students.filter(s => !q || s.name.toLowerCase().includes(q) || s.reg.toLowerCase().includes(q));
      $('roster').innerHTML = list.length ? list.map(s => {
        const m = st.marks.get(s.reg);
        return `<div class="roster-row ${m ? 'm-' + m.toLowerCase() : ''}">
          <div class="flex-grow-1 min-w-0"><div class="fw-semibold text-truncate">${esc(s.name)}</div>
            <div class="small text-secondary">${esc(s.reg)}${s.samples ? '' : ' · <span class="text-warning">no face</span>'}</div></div>
          <div class="btn-group btn-group-sm" role="group">
            ${['Present', 'Absent', 'OD'].map(v => `<button class="btn ${m === v ? (v === 'Present' ? 'btn-success' : v === 'Absent' ? 'btn-danger' : 'btn-info') : 'btn-outline-secondary'}"
              data-reg="${esc(s.reg)}" data-st="${v}" ${open() ? '' : 'disabled'}>${v === 'Present' ? 'P' : v === 'Absent' ? 'A' : 'OD'}</button>`).join('')}
          </div></div>`;
      }).join('') : '<p class="text-secondary small p-2">No students in this class. Enrol students with this department, year and section.</p>';
    }

    async function markOne(reg, status, method = 'manual', confidence) {
      if (st.pending.has(reg)) return;
      st.pending.add(reg);
      try {
        const r = await api('/api/attendance/mark', { form: { sessionId: id, reg, status, method, confidence } });
        if (method === 'auto' && r.result === 'already') return;
        st.marks.set(reg, r.status);
        if (method === 'auto' && r.result === 'marked') toast(`✅ ${r.name} marked present`, 'success');
        renderRoster(); renderHead();
      } catch (e) { toast(e.message, 'danger'); }
      finally { st.pending.delete(reg); }
    }

    $('roster').onclick = (e) => {
      const b = e.target.closest('button[data-reg]');
      if (b) markOne(b.dataset.reg, b.dataset.st);
    };
    $('rosterQ').oninput = (e) => { st.filter = e.target.value; renderRoster(); };
    $('allPresent').onclick = async () => {
      const left = data.students.filter(s => !st.marks.get(s.reg));
      if (!left.length) return toast('Everyone is already marked');
      if (!await confirmBox(`Mark ${left.length} unmarked student(s) present?`, 'Mark present', false)) return;
      for (const s of left) await markOne(s.reg, 'Present');
    };
    $('closeBtn').onclick = async () => {
      try {
        if (open()) {
          const un = [...st.marks.values()].filter(v => !v).length;
          if (!await confirmBox(`Close this class? ${un} student(s) not marked will be recorded absent.`, 'Close class')) return;
          const r = await api('/api/sessions/close', { form: { id } });
          toast(`Class closed: ${r.present} present, ${r.markedAbsent} marked absent`, 'success');
          SVFace.stop();
        } else {
          await api('/api/sessions/reopen', { form: { id } });
          toast('Class reopened', 'success');
        }
        data = await api('/api/sessions/roster?id=' + id);
        Object.assign(sess, data.session);
        setMarks(); renderHead(); renderRoster();
      } catch (e) { toast(e.message, 'danger'); }
    };

    renderHead(); renderRoster();

    // ---- camera & recognition ----
    SVFace.attach({ video: $('cam'), canvas: $('overlay'), placeholder: $('camPh') });
    SVFace.colorFor = (reg) => (st.marks.get(reg) === 'Present' || st.marks.get(reg) === 'OD') ? '#00d17a' : '#ffd700';
    SVFace.onFrame = (items) => {
      if (!document.body.contains($('cFaces'))) return;
      $('cFaces').textContent = items.length;
      $('cKnown').textContent = items.filter(i => i.reg).length;
      $('fps').textContent = SVFace.fps ? SVFace.fps.toFixed(1) + ' fps' : '– fps';
      const seen = new Set();
      for (const it of items) {
        if (!it.reg) continue;
        seen.add(it.reg);
        const n = (st.streak.get(it.reg) || 0) + 1;
        st.streak.set(it.reg, n);
        if (n >= STABLE_FRAMES && open() && $('autoMark').checked && !st.marks.get(it.reg))
          markOne(it.reg, 'Present', 'auto', (1 - it.distance).toFixed(3));
      }
      for (const reg of [...st.streak.keys()]) if (!seen.has(reg)) st.streak.delete(reg);
    };

    $('thr').oninput = (e) => { $('thrVal').textContent = Number(e.target.value).toFixed(2); SVFace.setThreshold(Number(e.target.value)); };
    $('detector').onchange = (e) => SVFace.setDetector(e.target.value);
    $('camBtn').onclick = async () => {
      if (SVFace.running) { SVFace.stop(); $('camBtn').textContent = 'Start camera'; $('camBtn').className = 'btn btn-sm btn-success'; return; }
      try {
        await SVFace.start();
        $('camBtn').textContent = 'Stop camera'; $('camBtn').className = 'btn btn-sm btn-outline-danger';
      } catch (e) { toast(e.message || 'Camera access was blocked. Allow camera access and try again.', 'danger'); }
    };

    try {
      await SVFace.loadModels();
      $('modelPill').textContent = 'AI ready (' + SVFace.backend + ')';
      $('modelPill').className = 'pill pill-ok';
      const rows = await api('/api/students/descriptors?sessionId=' + id);
      SVFace.setThreshold(Number($('thr').value));
      const n = SVFace.setPeople(rows);
      $('faceInfo').textContent = `${n} of ${data.students.length} students have faces enrolled.`;
    } catch (e) {
      $('modelPill').textContent = 'AI models failed';
      $('modelPill').className = 'pill pill-bad';
      toast('Could not load face recognition: ' + e.message, 'danger');
    }
  }

  // =====================================================================
  // Class sessions list
  // =====================================================================

  async function pageSessions(el, _a, params) {
    const date = params.get('date') || '';
    el.innerHTML = `<div class="card sv-card p-3">
      <div class="d-flex flex-wrap gap-2 align-items-center mb-3">
        <input type="date" id="sDate" class="form-control form-control-sm" style="width:auto" value="${esc(date)}">
        <button id="sAll" class="btn btn-sm btn-outline-secondary">All dates</button>
        <button id="sToday" class="btn btn-sm btn-outline-secondary">Today</button>
        <a href="#/take" class="btn btn-sm btn-primary ms-auto">Start a class</a>
      </div>
      <div class="table-responsive"><table class="table table-hover align-middle mb-0">
        <thead><tr><th>Date</th><th>Period</th><th>Subject</th><th>Class</th><th>Faculty</th><th>Present</th><th>Absent</th><th>Status</th><th></th></tr></thead>
        <tbody id="sRows">${emptyRow(9, 'Loading…')}</tbody></table></div></div>`;
    const load = async () => {
      const d = $('sDate').value;
      const rows = await api('/api/sessions' + (d ? '?date=' + d : ''));
      $('sRows').innerHTML = rows.length ? rows.map(s => `<tr>
        <td class="text-nowrap">${fmtDate(s.date)}</td><td>P${s.period}</td>
        <td><b>${esc(s.subjectCode)}</b> <span class="small text-secondary">${esc(s.subjectName)}</span>${s.topic ? `<div class="small text-secondary">${esc(s.topic)}</div>` : ''}</td>
        <td>${esc(classLabel(s))}</td><td class="small">${esc(s.facultyName || '–')}</td>
        <td>${s.present}/${s.strength}</td><td>${s.absent}</td>
        <td>${s.status === 'open' ? '<span class="badge text-bg-warning">In progress</span>' : '<span class="badge text-bg-secondary">Closed</span>'}</td>
        <td class="text-nowrap"><a href="#/take/${s.id}" class="btn btn-sm btn-link p-0 me-2">Open</a>
          <button class="btn btn-sm btn-link text-danger p-0" data-del="${s.id}">Delete</button></td></tr>`).join('')
        : emptyRow(9, 'No classes for this view.');
    };
    $('sDate').onchange = load;
    $('sAll').onclick = () => { $('sDate').value = ''; load(); };
    $('sToday').onclick = () => { $('sDate').value = today(); load(); };
    $('sRows').onclick = async (e) => {
      const id = e.target.dataset.del;
      if (!id || !await confirmBox('Delete this class and all its attendance marks? This cannot be undone.', 'Delete')) return;
      try { await api('/api/sessions/delete', { form: { id } }); toast('Class deleted'); load(); }
      catch (err) { toast(err.message, 'danger'); }
    };
    await load();
  }

  // =====================================================================
  // Students
  // =====================================================================

  function studentForm(s = {}) {
    return `<form id="stuForm" class="row g-2" autocomplete="off">
      <div class="col-sm-6"><label class="form-label small">Register number *</label><input class="form-control" name="reg" value="${esc(s.reg)}" maxlength="50" required ${s.reg ? 'readonly' : ''}></div>
      <div class="col-sm-6"><label class="form-label small">Full name *</label><input class="form-control" name="name" value="${esc(s.name)}" maxlength="100" required></div>
      <div class="col-sm-6"><label class="form-label small">Department *</label><select class="form-select" name="deptId" required>${deptOptions(s.deptId, 'Select department')}</select></div>
      <div class="col-sm-3"><label class="form-label small">Year *</label><select class="form-select" name="year" required>${yearOptions(s.year, 'Year')}</select></div>
      <div class="col-sm-3"><label class="form-label small">Section</label><input class="form-control" name="section" value="${esc(s.section)}" maxlength="10" placeholder="A"></div>
      <div class="col-sm-4"><label class="form-label small">Batch</label><input class="form-control" name="batch" value="${esc(s.batch)}" maxlength="20" placeholder="2023-2027"></div>
      <div class="col-sm-4"><label class="form-label small">Gender</label><select class="form-select" name="gender">
        ${['', 'Male', 'Female', 'Other'].map(g => `<option ${s.gender === g ? 'selected' : ''} value="${g}">${g || '—'}</option>`).join('')}</select></div>
      <div class="col-sm-4"><label class="form-label small">Phone</label><input class="form-control" name="phone" value="${esc(s.phone)}" maxlength="30"></div>
      <div class="col-sm-6"><label class="form-label small">Email</label><input class="form-control" type="email" name="email" value="${esc(s.email)}" maxlength="150"></div>
      <div class="col-sm-6"><label class="form-label small">Parent phone</label><input class="form-control" name="parentPhone" value="${esc(s.parentPhone)}" maxlength="30"></div>
    </form>`;
  }

  async function pageStudents(el, _a, params) {
    const admin = S.me.role === 'admin';
    el.innerHTML = `<div class="card sv-card p-3">
      <div class="row g-2 mb-3">
        <div class="col-md-3"><select id="fDept" class="form-select form-select-sm">${deptOptions(params.get('dept'))}</select></div>
        <div class="col-md-2"><select id="fYear" class="form-select form-select-sm">${yearOptions(params.get('year'))}</select></div>
        <div class="col-md-2"><input id="fSec" class="form-control form-control-sm" placeholder="Section" maxlength="10"></div>
        <div class="col-md-3"><input id="fQ" class="form-control form-control-sm" placeholder="Search name or register no"></div>
        <div class="col-md-2 d-grid"><a href="#/enrol" class="btn btn-sm btn-primary">➕ Enrol student</a></div>
      </div>
      <div class="small text-secondary mb-2" id="stuCount"></div>
      <div class="table-responsive"><table class="table table-hover align-middle mb-0">
        <thead><tr><th>Register no</th><th>Name</th><th>Class</th><th>Batch</th><th>Phone</th><th>Face</th><th></th></tr></thead>
        <tbody id="stuRows">${emptyRow(7, 'Loading…')}</tbody></table></div></div>`;
    let rows = [];
    const load = async () => {
      const qs = new URLSearchParams();
      if ($('fDept').value) qs.set('deptId', $('fDept').value);
      if ($('fYear').value) qs.set('year', $('fYear').value);
      if ($('fSec').value.trim()) qs.set('section', $('fSec').value.trim().toUpperCase());
      if ($('fQ').value.trim()) qs.set('q', $('fQ').value.trim());
      rows = await api('/api/students?' + qs);
      $('stuCount').textContent = `${rows.length} student${rows.length === 1 ? '' : 's'} · ${rows.filter(r => r.samples).length} with face enrolled`;
      $('stuRows').innerHTML = rows.length ? rows.map(s => `<tr>
        <td><b>${esc(s.reg)}</b></td><td>${esc(s.name)}</td><td>${esc(classLabel(s)) || '–'}</td><td class="small">${esc(s.batch || '–')}</td>
        <td class="small">${esc(s.phone || '–')}</td>
        <td>${s.samples ? `<span class="badge badge-ai">✓ ${s.samples} samples</span>` : '<span class="badge text-bg-warning">Not enrolled</span>'}</td>
        <td class="text-nowrap">
          <button class="btn btn-sm btn-link p-0 me-2" data-act="edit" data-reg="${esc(s.reg)}">Edit</button>
          <a class="btn btn-sm btn-link p-0 me-2" href="#/enrol?reg=${encodeURIComponent(s.reg)}">${s.samples ? 'Add face' : 'Enrol face'}</a>
          ${admin ? `<button class="btn btn-sm btn-link p-0 me-2" data-act="pw" data-reg="${esc(s.reg)}">Reset login</button>
          <button class="btn btn-sm btn-link text-danger p-0" data-act="del" data-reg="${esc(s.reg)}">Remove</button>` : ''}
        </td></tr>`).join('') : emptyRow(7, 'No students match. <a href="#/enrol">Enrol a student</a>.');
    };
    let t;
    ['fDept', 'fYear'].forEach(id => { $(id).onchange = load; });
    ['fSec', 'fQ'].forEach(id => { $(id).oninput = () => { clearTimeout(t); t = setTimeout(load, 300); }; });

    $('stuRows').onclick = async (e) => {
      const b = e.target.closest('[data-act]');
      if (!b) return;
      const s = rows.find(r => r.reg === b.dataset.reg);
      if (b.dataset.act === 'edit') {
        const body = openModal('Edit student', studentForm(s) + `<div class="d-flex justify-content-between mt-3">
          ${s.samples ? '<button class="btn btn-outline-warning btn-sm" id="clrFace">Clear face samples</button>' : '<span></span>'}
          <button class="btn btn-primary" id="saveStu">Save changes</button></div>`);
        body.querySelector('#saveStu').onclick = async () => {
          const form = body.querySelector('#stuForm');
          if (!form.reportValidity()) return;
          try { await api('/api/students', { form: formData(form) }); closeModal(); toast('Student updated', 'success'); load(); }
          catch (err) { toast(err.message, 'danger'); }
        };
        const clr = body.querySelector('#clrFace');
        if (clr) clr.onclick = async () => {
          try { await api('/api/students/clear-faces', { form: { id: s.id } }); closeModal(); toast('Face samples cleared'); load(); }
          catch (err) { toast(err.message, 'danger'); }
        };
      } else if (b.dataset.act === 'del') {
        if (!await confirmBox(`Remove ${s.name} (${s.reg})? Their face samples and login are deleted; past attendance stays in the records.`, 'Remove')) return;
        try { await api('/api/students/delete', { form: { reg: s.reg } }); toast('Student removed'); load(); }
        catch (err) { toast(err.message, 'danger'); }
      } else if (b.dataset.act === 'pw') {
        if (!s.userId) return toast('This student has no login yet. Save the student once to create it.', 'warning');
        if (!await confirmBox(`Reset ${s.name}'s portal password to their register number (${s.reg})?`, 'Reset', false)) return;
        try { await api('/api/users/reset-password', { form: { id: s.userId, password: s.reg } }); toast('Password reset to the register number', 'success'); }
        catch (err) { toast(err.message, 'danger'); }
      }
    };
    await load();
  }

  // =====================================================================
  // Enrol (details + face capture)
  // =====================================================================

  async function pageEnrol(el, _a, params) {
    const reg = params.get('reg');
    let existing = {};
    if (reg) {
      const found = await api('/api/students?q=' + encodeURIComponent(reg));
      existing = found.find(s => s.reg === reg.toUpperCase()) || { reg };
    }
    el.innerHTML = `<div class="row g-4">
      <div class="col-lg-6">
        <div class="card sv-card p-3">
          <div class="d-flex justify-content-between align-items-center mb-2"><h6 class="m-0">Face samples</h6>
            <div class="d-flex gap-2 align-items-center"><span id="modelPill" class="pill pill-wait">AI models loading…</span>
            <button id="camBtn" class="btn btn-sm btn-success">Start camera</button></div></div>
          <div class="camera-wrap">
            <video id="cam" autoplay playsinline muted></video><canvas id="overlay"></canvas>
            <div id="camPh" class="cam-placeholder"><div>Camera is off</div><small>Start the camera, then capture ${SAMPLES_TO_CAPTURE} samples.</small></div>
          </div>
          <div class="d-grid gap-2 mt-3"><button id="capBtn" class="btn btn-warning">Capture ${SAMPLES_TO_CAPTURE} face samples</button></div>
          <div class="progress my-2" style="height:8px"><div id="capProg" class="progress-bar bg-warning" style="width:0%"></div></div>
          <div id="samples" class="samples mb-2"></div>
          <p id="capMsg" class="small text-secondary mb-0">The student should face the camera alone in good light and turn the head slightly between samples.</p>
        </div>
      </div>
      <div class="col-lg-6">
        <div class="card sv-card p-3">
          <h6>${existing.name ? 'Update ' + esc(existing.name) : 'Student details'}</h6>
          ${studentForm(existing)}
          <div class="d-flex gap-2 mt-3">
            <button id="saveWithFace" class="btn btn-primary flex-grow-1" disabled>Save with face</button>
            <button id="saveNoFace" class="btn btn-outline-secondary">Save details only</button>
          </div>
          <p class="small text-secondary mt-2 mb-0">New students get a portal login: <b>username and password = register number</b> (they must change it on first sign-in).</p>
        </div>
      </div></div>`;

    let samples = [];
    const resetSamples = () => { samples = []; $('samples').innerHTML = ''; $('capProg').style.width = '0%'; $('saveWithFace').disabled = true; };

    SVFace.attach({ video: $('cam'), canvas: $('overlay'), placeholder: $('camPh') });
    SVFace.onFrame = null;
    SVFace.colorFor = () => '#ffd700';
    $('camBtn').onclick = async () => {
      if (SVFace.running) { SVFace.stop(); $('camBtn').textContent = 'Start camera'; $('camBtn').className = 'btn btn-sm btn-success'; return; }
      try { await SVFace.start(); $('camBtn').textContent = 'Stop camera'; $('camBtn').className = 'btn btn-sm btn-outline-danger'; }
      catch (e) { toast(e.message || 'Camera access was blocked', 'danger'); }
    };
    $('capBtn').onclick = async () => {
      resetSamples();
      $('capBtn').disabled = true;
      try {
        samples = await SVFace.capture(SAMPLES_TO_CAPTURE, (msg, n, thumb) => {
          $('capMsg').textContent = msg;
          $('capProg').style.width = (100 * n / SAMPLES_TO_CAPTURE) + '%';
          if (thumb) $('samples').appendChild(thumb);
        });
        if (samples.length >= SAMPLES_TO_CAPTURE) { $('capMsg').textContent = 'All samples captured. Check the details and save.'; $('saveWithFace').disabled = false; }
        else $('capMsg').textContent = 'Could not capture enough clear samples. Improve the lighting and try again.';
      } catch (e) { $('capMsg').textContent = e.message; }
      finally { $('capBtn').disabled = false; }
    };

    const save = async (withFace) => {
      const form = $('stuForm');
      if (!form.reportValidity()) return;
      const data = formData(form);
      if (withFace) {
        const who = SVFace.whoIs(samples[0]);
        if (who && who.reg !== data.reg.toUpperCase() &&
            !await confirmBox(`This face looks like ${who.name} (${who.reg}), who is already enrolled. Save anyway?`, 'Save anyway')) return;
        data.descriptors = samples.map(d => d.map(v => v.toFixed(6)).join(',')).join(';');
      }
      try {
        const r = await api('/api/students', { form: data });
        toast(`${data.name} ${r.created ? 'enrolled' : 'updated'}${r.added ? ` with ${r.added} face samples` : ''}`, 'success');
        resetSamples();
        if (!reg) { form.reset(); form.querySelector('[name=reg]').focus(); }
        loadFaces();
      } catch (e) { toast(e.message, 'danger'); }
    };
    $('saveWithFace').onclick = () => save(true);
    $('saveNoFace').onclick = () => save(false);

    async function loadFaces() {
      try { SVFace.setPeople(await api('/api/students/descriptors')); } catch (_) {}
    }
    try {
      await SVFace.loadModels();
      $('modelPill').textContent = 'AI ready (' + SVFace.backend + ')';
      $('modelPill').className = 'pill pill-ok';
      loadFaces();
    } catch (e) {
      $('modelPill').textContent = 'AI models failed';
      $('modelPill').className = 'pill pill-bad';
    }
  }

  // =====================================================================
  // Reports
  // =====================================================================

  async function pageReports(el, _a, params) {
    const subjects = await api('/api/subjects');
    el.innerHTML = `
      <ul class="nav nav-pills mb-3"><li class="nav-item"><button class="nav-link active" data-tab="stu">Students</button></li>
        <li class="nav-item"><button class="nav-link" data-tab="sub">Subjects</button></li></ul>
      <div id="tabStu" class="card sv-card p-3">
        <div class="row g-2 mb-3">
          <div class="col-md-3"><select id="rSub" class="form-select form-select-sm"><option value="">All subjects</option>
            ${subjects.map(s => `<option value="${s.id}">${esc(s.code)} · ${esc(s.name)} (${esc(classLabel(s))})</option>`).join('')}</select></div>
          <div class="col-md-2"><select id="rDept" class="form-select form-select-sm">${deptOptions('')}</select></div>
          <div class="col-md-2"><select id="rYear" class="form-select form-select-sm">${yearOptions('')}</select></div>
          <div class="col-md-1"><input id="rSec" class="form-control form-control-sm" placeholder="Sec" maxlength="10"></div>
          <div class="col-md-2"><input id="rFrom" type="date" class="form-control form-control-sm" title="From"></div>
          <div class="col-md-2"><input id="rTo" type="date" class="form-control form-control-sm" title="To"></div>
        </div>
        <div class="d-flex flex-wrap gap-2 align-items-center mb-2">
          <div class="form-check form-switch m-0"><input class="form-check-input" type="checkbox" id="rShort" ${params.get('shortage') ? 'checked' : ''}>
            <label class="form-check-label small" for="rShort">Only below <span id="rMin">${minPct()}</span>%</label></div>
          <span class="small text-secondary" id="rCount"></span>
          <a id="rCsv" class="btn btn-sm btn-success ms-auto" href="#">⬇ Export CSV</a>
        </div>
        <div class="table-responsive"><table class="table table-hover align-middle mb-0">
          <thead><tr><th>Register no</th><th>Name</th><th>Class</th><th>Classes</th><th>Present</th><th>OD</th><th>Absent</th><th style="min-width:160px">Attendance</th><th>%</th></tr></thead>
          <tbody id="rRows">${emptyRow(9, 'Loading…')}</tbody></table></div>
        <p class="small text-secondary mt-2 mb-0">Only closed classes count. OD (on duty) counts as present.</p>
      </div>
      <div id="tabSub" class="card sv-card p-3 d-none"><div class="table-responsive"><table class="table table-hover align-middle mb-0">
        <thead><tr><th>Code</th><th>Subject</th><th>Class</th><th>Faculty</th><th>Classes</th><th style="min-width:160px">Average</th><th>%</th></tr></thead>
        <tbody id="subRows">${emptyRow(7, 'Loading…')}</tbody></table></div></div>`;

    el.querySelectorAll('[data-tab]').forEach(b => b.onclick = async () => {
      el.querySelectorAll('[data-tab]').forEach(x => x.classList.toggle('active', x === b));
      $('tabStu').classList.toggle('d-none', b.dataset.tab !== 'stu');
      $('tabSub').classList.toggle('d-none', b.dataset.tab !== 'sub');
      if (b.dataset.tab === 'sub') {
        const rows = await api('/api/reports/subjects');
        $('subRows').innerHTML = rows.length ? rows.map(s => `<tr><td><b>${esc(s.code)}</b></td><td>${esc(s.name)}</td><td>${esc(classLabel(s))}</td>
          <td class="small">${esc(s.facultyName || '–')}</td><td>${s.classes}</td><td>${pctBar(s.percent)}</td><td>${pctBadge(s.percent)}</td></tr>`).join('')
          : emptyRow(7, 'No subjects yet.');
      }
    });

    const qs = () => {
      const p = new URLSearchParams();
      const map = { rSub: 'subjectId', rDept: 'deptId', rYear: 'year', rFrom: 'from', rTo: 'to' };
      for (const [id, k] of Object.entries(map)) if ($(id).value) p.set(k, $(id).value);
      if ($('rSec').value.trim()) p.set('section', $('rSec').value.trim().toUpperCase());
      if ($('rShort').checked) p.set('shortage', '1');
      return p;
    };
    const load = async () => {
      const p = qs();
      $('rCsv').href = '/api/reports/export.csv?' + p;
      const r = await api('/api/reports/students?' + p);
      $('rMin').textContent = r.minAttendance;
      const rows = r.rows;
      const below = rows.filter(x => x.percent != null && Number(x.percent) < r.minAttendance).length;
      $('rCount').textContent = `${rows.length} students · ${below} below ${r.minAttendance}%`;
      $('rRows').innerHTML = rows.length ? rows.map(s => `<tr><td><b>${esc(s.reg)}</b></td><td>${esc(s.name)}</td><td>${esc(classLabel(s))}</td>
        <td>${s.total}</td><td>${s.present}</td><td>${s.od}</td><td>${s.absent}</td><td>${pctBar(s.percent)}</td><td>${pctBadge(s.percent)}</td></tr>`).join('')
        : emptyRow(9, 'No students match these filters.');
    };
    ['rSub', 'rDept', 'rYear', 'rFrom', 'rTo', 'rShort'].forEach(id => { $(id).onchange = load; });
    let t; $('rSec').oninput = () => { clearTimeout(t); t = setTimeout(load, 300); };
    await load();
  }

  // =====================================================================
  // Subjects (admin)
  // =====================================================================

  async function pageSubjects(el) {
    let faculty = await api('/api/faculty');
    el.innerHTML = `<div class="card sv-card p-3">
      <div class="d-flex justify-content-between align-items-center mb-3"><div class="small text-secondary">Each subject is taught to one class (department + year, optionally one section). Leave the section empty for all sections.</div>
        <button class="btn btn-sm btn-primary" id="addSub">➕ Add subject</button></div>
      <div class="table-responsive"><table class="table table-hover align-middle mb-0">
        <thead><tr><th>Code</th><th>Subject</th><th>Type</th><th>Class</th><th>Semester</th><th>Credits</th><th>Faculty</th><th>Strength</th><th></th></tr></thead>
        <tbody id="subRows"></tbody></table></div></div>`;
    let rows = [];
    const load = async () => {
      rows = await api('/api/subjects');
      $('subRows').innerHTML = rows.length ? rows.map(s => `<tr><td><b>${esc(s.code)}</b></td><td>${esc(s.name)}</td><td><span class="badge text-bg-light">${esc(s.type)}</span></td>
        <td>${esc(classLabel(s))}${s.section ? '' : ' <span class="small text-secondary">(all sections)</span>'}</td><td>${esc(s.semester || '–')}</td><td>${s.credits ?? '–'}</td>
        <td>${s.facultyName ? esc(s.facultyName) : '<span class="badge text-bg-warning">Not assigned</span>'}</td><td>${s.strength}</td>
        <td class="text-nowrap"><button class="btn btn-sm btn-link p-0 me-2" data-edit="${s.id}">Edit</button>
          <button class="btn btn-sm btn-link text-danger p-0" data-del="${s.id}">Delete</button></td></tr>`).join('')
        : emptyRow(9, 'No subjects yet. Add the subjects each class studies this semester.');
    };
    const edit = (s = {}) => {
      const body = openModal(s.id ? 'Edit subject' : 'Add subject', `<form id="subForm" class="row g-2">
        <input type="hidden" name="id" value="${s.id || ''}">
        <div class="col-sm-4"><label class="form-label small">Code *</label><input class="form-control" name="code" value="${esc(s.code)}" required maxlength="30" placeholder="21CSC301T"></div>
        <div class="col-sm-8"><label class="form-label small">Name *</label><input class="form-control" name="name" value="${esc(s.name)}" required maxlength="150"></div>
        <div class="col-sm-6"><label class="form-label small">Department *</label><select class="form-select" name="deptId" required>${deptOptions(s.deptId, 'Select')}</select></div>
        <div class="col-sm-3"><label class="form-label small">Year *</label><select class="form-select" name="year" required>${yearOptions(s.year, 'Year')}</select></div>
        <div class="col-sm-3"><label class="form-label small">Section</label><input class="form-control" name="section" value="${esc(s.section)}" maxlength="10" placeholder="All"></div>
        <div class="col-sm-4"><label class="form-label small">Semester</label><input class="form-control" name="semester" value="${esc(s.semester)}" maxlength="20" placeholder="Sem 5"></div>
        <div class="col-sm-4"><label class="form-label small">Credits</label><input class="form-control" name="credits" type="number" min="0" max="10" value="${s.credits ?? ''}"></div>
        <div class="col-sm-4"><label class="form-label small">Type</label><select class="form-select" name="type">${['Theory', 'Lab'].map(t => `<option ${s.type === t ? 'selected' : ''}>${t}</option>`).join('')}</select></div>
        <div class="col-12"><label class="form-label small">Faculty</label><select class="form-select" name="facultyId"><option value="">Not assigned</option>
          ${faculty.map(f => `<option value="${f.id}" ${String(s.facultyId) === String(f.id) ? 'selected' : ''}>${esc(f.name)} (${esc(f.empId)}${f.deptCode ? ', ' + esc(f.deptCode) : ''})</option>`).join('')}</select></div>
        <div class="col-12 d-grid mt-2"><button class="btn btn-primary">Save subject</button></div></form>`);
      body.querySelector('#subForm').onsubmit = async (e) => {
        e.preventDefault();
        try { await api('/api/subjects', { form: formData(e.target) }); closeModal(); toast('Subject saved', 'success'); load(); }
        catch (err) { toast(err.message, 'danger'); }
      };
    };
    $('addSub').onclick = () => edit();
    $('subRows').onclick = async (e) => {
      if (e.target.dataset.edit) edit(rows.find(r => String(r.id) === e.target.dataset.edit));
      if (e.target.dataset.del) {
        if (!await confirmBox('Delete this subject?', 'Delete')) return;
        try { await api('/api/subjects/delete', { form: { id: e.target.dataset.del } }); toast('Subject deleted'); load(); }
        catch (err) { toast(err.message, 'danger'); }
      }
    };
    await load();
  }

  // =====================================================================
  // Faculty (admin)
  // =====================================================================

  async function pageFaculty(el) {
    el.innerHTML = `<div class="card sv-card p-3">
      <div class="d-flex justify-content-between align-items-center mb-3"><div class="small text-secondary">Faculty can also sign up themselves; approve them in <a href="#/accounts">Staff accounts</a>.</div>
        <button class="btn btn-sm btn-primary" id="addFac">➕ Add faculty</button></div>
      <div class="table-responsive"><table class="table table-hover align-middle mb-0">
        <thead><tr><th>Emp ID</th><th>Name</th><th>Designation</th><th>Dept</th><th>Contact</th><th>Subjects</th><th>Login</th><th></th></tr></thead>
        <tbody id="facRows"></tbody></table></div></div>`;
    let rows = [];
    const load = async () => {
      rows = await api('/api/faculty');
      $('facRows').innerHTML = rows.length ? rows.map(f => `<tr><td><b>${esc(f.empId)}</b></td><td>${esc(f.name)}<div class="small text-secondary">${esc(f.qualification || '')}</div></td>
        <td class="small">${esc(f.designation || '–')}</td><td>${esc(f.deptCode || '–')}</td>
        <td class="small">${esc(f.email || '')}<br>${esc(f.phone || '')}</td><td>${f.subjects}</td>
        <td>${f.userId ? `<span class="badge ${f.accountStatus === 'active' ? 'text-bg-success' : f.accountStatus === 'pending' ? 'text-bg-warning' : 'text-bg-secondary'}">${esc(f.role === 'admin' ? 'admin' : f.accountStatus)}</span>` : '<span class="badge text-bg-light">No login</span>'}</td>
        <td class="text-nowrap"><button class="btn btn-sm btn-link p-0 me-2" data-edit="${f.id}">Edit</button>
          <button class="btn btn-sm btn-link text-danger p-0" data-del="${f.id}">Remove</button></td></tr>`).join('')
        : emptyRow(8, 'No faculty yet.');
    };
    const edit = (f = {}) => {
      const body = openModal(f.id ? 'Edit faculty' : 'Add faculty', `<form id="facForm" class="row g-2" autocomplete="off">
        <input type="hidden" name="id" value="${f.id || ''}">
        <div class="col-sm-4"><label class="form-label small">Employee ID *</label><input class="form-control" name="empId" value="${esc(f.empId)}" required maxlength="50"></div>
        <div class="col-sm-8"><label class="form-label small">Full name *</label><input class="form-control" name="name" value="${esc(f.name)}" required maxlength="100"></div>
        <div class="col-sm-6"><label class="form-label small">Department</label><select class="form-select" name="deptId">${deptOptions(f.deptId, '—')}</select></div>
        <div class="col-sm-6"><label class="form-label small">Designation</label><input class="form-control" name="designation" value="${esc(f.designation)}" maxlength="100" placeholder="Assistant Professor"></div>
        <div class="col-sm-6"><label class="form-label small">Email</label><input class="form-control" type="email" name="email" value="${esc(f.email)}" maxlength="150"></div>
        <div class="col-sm-6"><label class="form-label small">Phone</label><input class="form-control" name="phone" value="${esc(f.phone)}" maxlength="30"></div>
        <div class="col-sm-6"><label class="form-label small">Qualification</label><input class="form-control" name="qualification" value="${esc(f.qualification)}" maxlength="150" placeholder="Ph.D. (CSE)"></div>
        <div class="col-sm-6"><label class="form-label small">Joined on</label><input class="form-control" type="date" name="joinedOn" value="${esc((f.joinedOn || '').slice(0, 10))}"></div>
        ${f.userId ? '' : `<div class="col-12"><label class="form-label small">Login password (optional — creates a sign-in with the email)</label>
          <input class="form-control" type="password" name="password" minlength="6" autocomplete="new-password"></div>`}
        <div class="col-12 d-grid mt-2"><button class="btn btn-primary">Save faculty</button></div></form>`);
      body.querySelector('#facForm').onsubmit = async (e) => {
        e.preventDefault();
        try { await api('/api/faculty', { form: formData(e.target) }); closeModal(); toast('Faculty saved', 'success'); load(); }
        catch (err) { toast(err.message, 'danger'); }
      };
    };
    $('addFac').onclick = () => edit();
    $('facRows').onclick = async (e) => {
      if (e.target.dataset.edit) edit(rows.find(r => String(r.id) === e.target.dataset.edit));
      if (e.target.dataset.del) {
        const f = rows.find(r => String(r.id) === e.target.dataset.del);
        if (!await confirmBox(`Remove ${f.name}? Their subjects become unassigned and their login is deleted.`, 'Remove')) return;
        try { await api('/api/faculty/delete', { form: { id: f.id } }); toast('Faculty removed'); load(); }
        catch (err) { toast(err.message, 'danger'); }
      }
    };
    await load();
  }

  // =====================================================================
  // Departments (admin)
  // =====================================================================

  async function pageDepartments(el) {
    const faculty = await api('/api/faculty');
    el.innerHTML = `<div class="card sv-card p-3">
      <div class="d-flex justify-content-end mb-3"><button class="btn btn-sm btn-primary" id="addDept">➕ Add department</button></div>
      <div class="table-responsive"><table class="table table-hover align-middle mb-0">
        <thead><tr><th>Code</th><th>Department</th><th>Head (HOD)</th><th>Students</th><th>Faculty</th><th>Subjects</th><th></th></tr></thead>
        <tbody id="dRows"></tbody></table></div></div>`;
    let rows = [];
    const load = async () => {
      rows = await api('/api/departments');
      S.depts = rows;
      $('dRows').innerHTML = rows.map(d => `<tr><td><b>${esc(d.code)}</b></td><td>${esc(d.name)}</td><td>${esc(d.hodName || '–')}</td>
        <td><a href="#/students?dept=${d.id}">${d.students}</a></td><td>${d.faculty}</td><td>${d.subjects}</td>
        <td class="text-nowrap"><button class="btn btn-sm btn-link p-0 me-2" data-edit="${d.id}">Edit</button>
          <button class="btn btn-sm btn-link text-danger p-0" data-del="${d.id}">Delete</button></td></tr>`).join('') || emptyRow(7, 'No departments yet.');
    };
    const edit = (d = {}) => {
      const body = openModal(d.id ? 'Edit department' : 'Add department', `<form id="dForm" class="row g-2">
        <input type="hidden" name="id" value="${d.id || ''}">
        <div class="col-sm-4"><label class="form-label small">Code *</label><input class="form-control" name="code" value="${esc(d.code)}" required maxlength="20" placeholder="CSE"></div>
        <div class="col-sm-8"><label class="form-label small">Name *</label><input class="form-control" name="name" value="${esc(d.name)}" required maxlength="150"></div>
        <div class="col-12"><label class="form-label small">Head of department</label><select class="form-select" name="hodId"><option value="">—</option>
          ${faculty.map(f => `<option value="${f.id}" ${String(d.hodId) === String(f.id) ? 'selected' : ''}>${esc(f.name)} (${esc(f.empId)})</option>`).join('')}</select></div>
        <div class="col-12 d-grid mt-2"><button class="btn btn-primary">Save department</button></div></form>`);
      body.querySelector('#dForm').onsubmit = async (e) => {
        e.preventDefault();
        try { await api('/api/departments', { form: formData(e.target) }); closeModal(); toast('Department saved', 'success'); load(); }
        catch (err) { toast(err.message, 'danger'); }
      };
    };
    $('addDept').onclick = () => edit();
    $('dRows').onclick = async (e) => {
      if (e.target.dataset.edit) edit(rows.find(r => String(r.id) === e.target.dataset.edit));
      if (e.target.dataset.del) {
        if (!await confirmBox('Delete this department?', 'Delete')) return;
        try { await api('/api/departments/delete', { form: { id: e.target.dataset.del } }); toast('Department deleted'); load(); }
        catch (err) { toast(err.message, 'danger'); }
      }
    };
    await load();
  }

  // =====================================================================
  // Staff accounts & approvals (admin)
  // =====================================================================

  async function pageAccounts(el) {
    el.innerHTML = `<div class="card sv-card p-3 mb-4"><h6>Waiting for approval</h6><div id="pend"></div></div>
      <div class="card sv-card p-3"><h6>All staff accounts</h6><div class="table-responsive"><table class="table table-hover align-middle mb-0">
        <thead><tr><th>Name</th><th>Email</th><th>Emp ID</th><th>Dept</th><th>Role</th><th>Status</th><th>Last sign-in</th><th></th></tr></thead>
        <tbody id="accRows"></tbody></table></div></div>`;
    const load = async () => {
      const all = await api('/api/users');
      const pending = all.filter(u => u.status === 'pending');
      S.pending = pending.length; renderNav();
      $('pend').innerHTML = pending.length ? `<div class="table-responsive"><table class="table align-middle mb-0"><tbody>${pending.map(u => `<tr>
        <td><b>${esc(u.name)}</b><div class="small text-secondary">${esc(u.designation || '')}${u.deptCode ? ' · ' + esc(u.deptCode) : ''}</div></td>
        <td class="small">${esc(u.email)}<br>${esc(u.phone || '')}</td><td>${esc(u.empId || '')}</td><td class="small">Signed up ${fmtDate(u.createdAt)}</td>
        <td class="text-end text-nowrap"><button class="btn btn-sm btn-success" data-act="approve" data-id="${u.id}">Approve</button>
          <button class="btn btn-sm btn-outline-danger" data-act="reject" data-id="${u.id}">Reject</button></td></tr>`).join('')}</tbody></table></div>`
        : '<p class="text-secondary small mb-0">No pending sign-ups.</p>';
      $('accRows').innerHTML = all.filter(u => u.status !== 'pending').map(u => `<tr>
        <td><b>${esc(u.name)}</b>${u.id === S.me.id ? ' <span class="badge text-bg-light">you</span>' : ''}</td><td class="small">${esc(u.email || u.username)}</td>
        <td>${esc(u.empId || '–')}</td><td>${esc(u.deptCode || '–')}</td>
        <td><span class="badge ${u.role === 'admin' ? 'text-bg-primary' : 'text-bg-light'}">${esc(u.role)}</span></td>
        <td><span class="badge ${u.status === 'active' ? 'text-bg-success' : 'text-bg-secondary'}">${esc(u.status)}</span></td>
        <td class="small">${u.lastLogin ? esc(String(u.lastLogin).slice(0, 16)) : 'Never'}</td>
        <td class="text-nowrap">${u.id === S.me.id ? '' : `
          <button class="btn btn-sm btn-link p-0 me-2" data-act="role" data-id="${u.id}" data-role="${u.role === 'admin' ? 'faculty' : 'admin'}">${u.role === 'admin' ? 'Make faculty' : 'Make admin'}</button>
          <button class="btn btn-sm btn-link p-0 me-2" data-act="${u.status === 'active' ? 'disable' : 'approve'}" data-id="${u.id}">${u.status === 'active' ? 'Disable' : 'Enable'}</button>
          <button class="btn btn-sm btn-link p-0" data-act="pw" data-id="${u.id}">Reset password</button>`}</td></tr>`).join('') || emptyRow(8, 'No accounts.');
    };
    el.onclick = async (e) => {
      const b = e.target.closest('[data-act]');
      if (!b) return;
      const id = b.dataset.id;
      try {
        if (b.dataset.act === 'approve') { await api('/api/users/approve', { form: { id } }); toast('Account approved', 'success'); }
        if (b.dataset.act === 'reject') { if (!await confirmBox('Reject and delete this sign-up?', 'Reject')) return; await api('/api/users/reject', { form: { id } }); toast('Sign-up rejected'); }
        if (b.dataset.act === 'disable') { await api('/api/users/disable', { form: { id } }); toast('Account disabled'); }
        if (b.dataset.act === 'role') { await api('/api/users/role', { form: { id, role: b.dataset.role } }); toast('Role changed', 'success'); }
        if (b.dataset.act === 'pw') {
          const body = openModal('Reset password', `<form id="pwF"><label class="form-label small">New temporary password</label>
            <input class="form-control mb-3" name="password" minlength="6" required><button class="btn btn-primary w-100">Reset</button></form>`);
          body.querySelector('#pwF').onsubmit = async (ev) => {
            ev.preventDefault();
            try { await api('/api/users/reset-password', { form: { id, password: ev.target.password.value } }); closeModal(); toast('Password reset. They will be asked to change it.', 'success'); }
            catch (err) { toast(err.message, 'danger'); }
          };
          return;
        }
        load();
      } catch (err) { toast(err.message, 'danger'); }
    };
    await load();
  }

  // =====================================================================
  // College settings (admin)
  // =====================================================================

  async function pageSettings(el) {
    const c = await api('/api/college');
    const f = (name, label, col = 6, attrs = '') => `<div class="col-md-${col}"><label class="form-label small">${label}</label>
      <input class="form-control" name="${name}" value="${esc(c[name])}" ${attrs}></div>`;
    el.innerHTML = `<div class="card sv-card p-4" style="max-width:900px"><form id="colForm" class="row g-3">
      <h6 class="col-12 m-0">Institution</h6>
      ${f('name', 'College name *', 8, 'required maxlength="200"')}${f('short_name', 'Short name', 4, 'maxlength="50"')}
      ${f('code', 'College code', 4, 'maxlength="50"')}${f('university', 'University / affiliation', 8, 'maxlength="200"')}
      ${f('address', 'Address', 8, 'maxlength="300"')}${f('city', 'City', 4, 'maxlength="100"')}
      ${f('phone', 'Phone', 4, 'maxlength="30"')}${f('email', 'Email', 4, 'type="email" maxlength="150"')}${f('website', 'Website', 4, 'maxlength="150"')}
      <h6 class="col-12 mt-4 mb-0">Academic settings</h6>
      ${f('academic_year', 'Academic year', 3, 'maxlength="20" placeholder="2026-27"')}
      <div class="col-md-3"><label class="form-label small">Current semester</label><select class="form-select" name="current_semester">
        ${['Odd', 'Even'].map(s => `<option ${c.current_semester === s ? 'selected' : ''}>${s}</option>`).join('')}</select></div>
      ${f('min_attendance', 'Minimum attendance %', 3, 'type="number" min="1" max="100"')}
      ${f('periods_per_day', 'Periods per day', 3, 'type="number" min="1" max="12"')}
      <div class="col-12"><button class="btn btn-primary">Save settings</button></div></form></div>`;
    $('colForm').onsubmit = async (e) => {
      e.preventDefault();
      try {
        await api('/api/college', { form: formData(e.target) });
        toast('Settings saved', 'success');
        const me = await api('/api/auth/me'); S.college = me.college;
        $('sideCollege').querySelector('.fw-semibold').textContent = S.college.shortName || S.college.name;
      } catch (err) { toast(err.message, 'danger'); }
    };
  }

  // =====================================================================
  // Student portal
  // =====================================================================

  async function pageMy(el) {
    const d = await api('/api/me/attendance');
    const p = S.profile || {};
    const m = d.minAttendance;
    const advice = (s) => {
      const t = Number(s.total), pr = Number(s.present) + Number(s.od);
      if (!t) return '<span class="text-secondary">No classes yet</span>';
      if (100 * pr / t >= m) {
        const skip = Math.floor((100 * pr - m * t) / m);
        return skip > 0 ? `You can miss <b>${skip}</b> more class${skip > 1 ? 'es' : ''} and stay above ${m}%` : `Right at the limit — don't miss the next class`;
      }
      const need = Math.ceil((m * t - 100 * pr) / (100 - m));
      return `<span class="text-danger">Attend the next <b>${need}</b> class${need > 1 ? 'es' : ''} to reach ${m}%</span>`;
    };
    el.innerHTML = `
      <div class="row g-3 mb-4">
        <div class="col-lg-4"><div class="card sv-card p-4 h-100 text-center">
          <div class="ring ${d.overall == null ? '' : d.overall >= m ? 'ring-ok' : 'ring-bad'}" style="--p:${d.overall ?? 0}">
            <span>${d.overall == null ? '–' : d.overall + '%'}</span></div>
          <div class="mt-2 fw-semibold">Overall attendance</div><div class="small text-secondary">Minimum required: ${m}%</div>
        </div></div>
        <div class="col-lg-8"><div class="card sv-card p-4 h-100">
          <h5 class="mb-1">${esc(p.name || S.me.name)}</h5>
          <div class="text-secondary mb-3">${esc(p.reg || S.me.username)} · ${esc(p.deptName || p.deptCode || '')}</div>
          <div class="row g-2 small">
            <div class="col-6 col-md-3"><div class="text-secondary">Year</div><b>${p.year ? romanYear(p.year) : '–'}</b></div>
            <div class="col-6 col-md-3"><div class="text-secondary">Section</div><b>${esc(p.section || '–')}</b></div>
            <div class="col-6 col-md-3"><div class="text-secondary">Batch</div><b>${esc(p.batch || '–')}</b></div>
            <div class="col-6 col-md-3"><div class="text-secondary">College</div><b>${esc(S.college?.shortName || '')}</b></div>
          </div>
        </div></div>
      </div>
      <h6>Subject-wise attendance</h6>
      <div class="row g-3 mb-4">${d.subjects.length ? d.subjects.map(s => `<div class="col-md-6 col-xl-4"><div class="card sv-card p-3 h-100">
        <div class="d-flex justify-content-between"><div><b>${esc(s.code)}</b> <span class="badge text-bg-light">${esc(s.type)}</span><div>${esc(s.name)}</div>
          <div class="small text-secondary">${esc(s.facultyName || '')}</div></div><div>${pctBadge(s.percent)}</div></div>
        <div class="my-2">${pctBar(s.percent)}</div>
        <div class="small text-secondary">${s.present} present · ${s.od} OD · ${s.absent} absent · ${s.total} classes</div>
        <div class="small mt-1">${advice(s)}</div></div></div>`).join('') : '<p class="text-secondary">No subjects are mapped to your class yet.</p>'}</div>
      <div class="card sv-card p-3"><h6>Recent classes</h6><div class="table-responsive"><table class="table table-sm align-middle mb-0">
        <thead><tr><th>Date</th><th>Subject</th><th>Status</th><th class="d-none d-md-table-cell">Marked by</th></tr></thead>
        <tbody>${d.recent.length ? d.recent.map(r => `<tr><td class="text-nowrap small">${fmtDate(r.date).slice(0, 6)} · P${r.period}</td>
          <td><b>${esc(r.subjectCode)}</b><span class="d-none d-md-inline"> · ${esc(r.subjectName)}</span></td>
          <td>${statusBadge(r.status)}</td><td class="small d-none d-md-table-cell">${r.method === 'auto' ? '🤖 Face recognition' : r.method === 'auto-close' ? 'Not present at roll call' : 'Faculty'}</td></tr>`).join('')
          : emptyRow(4, 'No attendance yet.')}</tbody></table></div></div>`;
  }

  // =====================================================================
  // Account
  // =====================================================================

  async function pageAccount(el) {
    const p = S.profile || {};
    const rows = S.me.role === 'student'
      ? [['Register number', p.reg], ['Department', p.deptName], ['Year / Section', `${p.year ? romanYear(p.year) : '–'} / ${p.section || '–'}`], ['Email', p.email], ['Phone', p.phone]]
      : [['Employee ID', p.empId], ['Designation', p.designation], ['Department', p.deptName], ['Email', p.email || S.me.email], ['Phone', p.phone]];
    el.innerHTML = `<div class="row g-4">
      <div class="col-lg-6"><div class="card sv-card p-4">
        <div class="d-flex align-items-center gap-3 mb-3"><span class="avatar avatar-lg">${esc($('userAvatar').textContent)}</span>
          <div><h5 class="m-0">${esc(S.me.name)}</h5><div class="text-secondary small">${esc($('menuRole').textContent)}</div></div></div>
        <table class="table table-sm mb-0">${rows.map(([k, v]) => `<tr><th class="text-secondary fw-normal">${k}</th><td>${esc(v || '–')}</td></tr>`).join('')}
          <tr><th class="text-secondary fw-normal">Sign-in</th><td>${esc(S.me.username)}</td></tr></table>
      </div></div>
      <div class="col-lg-6"><div class="card sv-card p-4"><h6>Change password</h6>
        <form id="pwForm"><input class="form-control mb-2" type="password" name="current" placeholder="Current password" required autocomplete="current-password">
          <input class="form-control mb-2" type="password" name="next" placeholder="New password (min 6)" minlength="6" required autocomplete="new-password">
          <input class="form-control mb-3" type="password" name="confirm" placeholder="Confirm new password" minlength="6" required autocomplete="new-password">
          <button class="btn btn-primary">Update password</button></form></div></div></div>`;
    $('pwForm').onsubmit = async (e) => {
      e.preventDefault();
      const f = formData(e.target);
      if (f.next !== f.confirm) return toast('New passwords do not match', 'warning');
      try {
        await api('/api/auth/password', { form: { current: f.current, next: f.next } });
        toast('Password updated', 'success');
        e.target.reset();
        S.me.mustChangePassword = false;
        $('pwBanner').classList.add('d-none');
      } catch (err) { toast(err.message, 'danger'); }
    };
  }

  // =====================================================================
  // Start
  // =====================================================================
  boot();
})();
