/**
 * MillToDo ⇄ Google Naptár híd
 * 1. Másold a MillToDo-ból kapott kulcsot a BEALLITAS idézőjelei közé.
 * 2. Mentés, majd futtasd egyszer a „telepites” függvényt (engedélyezd a naptár elérését).
 * 3. Azonnali szinkronhoz: Üzembe helyezés → Új üzembe helyezés → Webalkalmazás (végrehajtás: Én, hozzáférés: Bárki),
 *    majd futtasd újra a „telepites”-t.
 * Utána magától fut: a naptár minden változásakor azonnal, az app minden változásakor azonnal,
 * és biztonsági tartalékként 5 percenként.
 */
const BEALLITAS = '';

const TAG = 'milltodo';
const ABLAK_MULT = 7;    // ennyi napra visszamenőleg tükrözi a naptárat
const ABLAK_JOVO = 60;   // ennyi napra előre

function telepites() {
  ScriptApp.getProjectTriggers().forEach(t => ScriptApp.deleteTrigger(t));
  ScriptApp.newTrigger('szinkron').timeBased().everyMinutes(5).create();
  // a naptár bármely változása azonnal elindítja
  ScriptApp.newTrigger('szinkron').forUserCalendar(Session.getEffectiveUser().getEmail()).onEventUpdated().create();
  szinkron();
  Logger.log(ScriptApp.getService().getUrl() ? 'Kész: azonnali szinkron bekapcsolva.' : 'Kész. Az azonnali módhoz helyezd üzembe webalkalmazásként, és futtasd újra.');
}

/** Az app ezt hívja meg minden változás után (webalkalmazás-cím + titkos kulcs). */
function doGet(e) {
  const k = PropertiesService.getScriptProperties().getProperty('hookKey');
  if (!e || !e.parameter || !k || e.parameter.k !== k) return ContentService.createTextOutput('no');
  szinkron();
  return ContentService.createTextOutput('ok');
}

/** A webalkalmazás címét (titkos kulccsal) feltölti, hogy az app azonnal szólni tudjon. */
function horog_(c, tok) {
  let u = '';
  try { u = ScriptApp.getService().getUrl() || ''; } catch (e) {}
  if (!u) return;
  const props = PropertiesService.getScriptProperties();
  let k = props.getProperty('hookKey');
  if (!k) { k = Utilities.getUuid().replace(/-/g, ''); props.setProperty('hookKey', k); }
  const full = u + '?k=' + k;
  if (props.getProperty('hookSent') === full) return;
  fb_(c, tok, 'todo/meta/gcalHook', 'put', full);
  props.setProperty('hookSent', full);
}

function cfg_() {
  if (!BEALLITAS) throw new Error('Hiányzik a kulcs: másold be a MillToDo-ból a BEALLITAS idézőjelei közé.');
  return JSON.parse(BEALLITAS);
}
function token_(c) {
  const cache = CacheService.getScriptCache(), hit = cache.get('tok');
  if (hit) return hit;
  const props = PropertiesService.getScriptProperties();
  const refresh = props.getProperty('refresh') || c.refresh;
  const r = UrlFetchApp.fetch('https://securetoken.googleapis.com/v1/token?key=' + c.apiKey, {
    method: 'post', contentType: 'application/x-www-form-urlencoded',
    payload: 'grant_type=refresh_token&refresh_token=' + encodeURIComponent(refresh), muteHttpExceptions: true
  });
  if (r.getResponseCode() !== 200) throw new Error('Belépés sikertelen: ' + r.getContentText());
  const j = JSON.parse(r.getContentText());
  props.setProperty('refresh', j.refresh_token);
  cache.put('tok', j.id_token, 3000);
  return j.id_token;
}
function fb_(c, tok, path, method, body) {
  const o = { method: method || 'get', muteHttpExceptions: true, contentType: 'application/json' };
  if (body !== undefined) o.payload = JSON.stringify(body);
  const r = UrlFetchApp.fetch(c.db.replace(/\/$/, '') + '/users/' + c.uid + '/' + path + '.json?auth=' + tok, o);
  if (r.getResponseCode() >= 300) throw new Error('Firebase ' + r.getResponseCode() + ': ' + r.getContentText());
  return JSON.parse(r.getContentText() || 'null');
}
const key_ = ev => (ev.getId() + '_' + ev.getStartTime().getTime()).replace(/[.#$\[\]\/@]/g, '_');
const p2_ = n => (n < 10 ? '0' : '') + n;
const ds_ = d => d.getFullYear() + '-' + p2_(d.getMonth() + 1) + '-' + p2_(d.getDate());
const pd_ = s => { const a = s.split('-').map(Number); return new Date(a[0], a[1] - 1, a[2]); };
const cim_ = t => (t.prio === 1 ? '‼ ' : '') + '☐ ' + t.title;
const tisztaCim_ = s => String(s || '').replace(/^‼\s*/, '').replace(/^☐\s*/, '').trim();

function idok_(t) {
  if (!t.time) return { all: true, s: pd_(t.due) };
  const s = pd_(t.due), hm = t.time.split(':').map(Number);
  s.setHours(hm[0], hm[1], 0, 0);
  return { all: false, s: s, e: new Date(s.getTime() + (t.dur || 30) * 60000) };
}
function keresEsemeny_(cal, id, s0) {
  if (s0) {
    const s = new Date(s0);
    const list = cal.getEvents(new Date(s.getTime() - 864e5), new Date(s.getTime() + 864e5));
    for (const ev of list) if (ev.getId() === id && Math.abs(ev.getStartTime().getTime() - s0) < 60000) return ev;
  }
  try { return id ? cal.getEventById(id) : null; } catch (e) { return null; }
}

function szinkron() {
  const lock = LockService.getScriptLock();
  if (!lock.tryLock(20000)) return;
  try {
    const c = cfg_(), tok = token_(c), cal = CalendarApp.getDefaultCalendar();
    const now = new Date(), from = new Date(now.getTime() - ABLAK_MULT * 864e5), to = new Date(now.getTime() + ABLAK_JOVO * 864e5);

    // 1) az appban szerkesztett naptáresemények
    const edits = fb_(c, tok, 'todo/calEdits') || {};
    for (const k in edits) {
      const e = edits[k];
      try {
        if (e.new && !e.del) {
          if (e.a) cal.createAllDayEvent(e.t, new Date(e.s), new Date(e.e));
          else cal.createEvent(e.t, new Date(e.s), new Date(e.e));
        } else {
          const ev = keresEsemeny_(cal, e.id, e.s0);
          if (ev) {
            if (e.del) ev.deleteEvent();
            else {
              if (e.t !== undefined && e.t !== ev.getTitle()) ev.setTitle(e.t);
              if (e.a) ev.setAllDayDates(new Date(e.s), new Date(e.e)); else ev.setTime(new Date(e.s), new Date(e.e));
            }
          }
        }
      } catch (err) { Logger.log('Esemény hiba: ' + err); }
      fb_(c, tok, 'todo/calEdits/' + k, 'delete');
    }

    // 2) feladatok ⇄ naptár
    const tasks = fb_(c, tok, 'todo/tasks') || {};
    const evs = cal.getEvents(from, to);
    const byTask = {};
    for (const ev of evs) { const t = ev.getTag(TAG); if (t) byTask[t] = ev; }
    for (const id in tasks) {
      const t = tasks[id]; if (!t) continue;
      const want = !t.done && !t.trashedAt && t.due;
      let ev = byTask[id] || null;
      if (!ev && t.gcal) { try { ev = cal.getEventById(t.gcal); } catch (e) { ev = null; } }
      if (!want) {
        if (ev) { try { ev.deleteEvent(); } catch (e) {} }
        if (t.gcal) fb_(c, tok, 'todo/tasks/' + id, 'patch', { gcal: null, gsync: Date.now() });
        delete byTask[id];
        continue;
      }
      const w = idok_(t);
      if (!ev) {
        ev = w.all ? cal.createAllDayEvent(cim_(t), w.s) : cal.createEvent(cim_(t), w.s, w.e);
        ev.setTag(TAG, id);
        if (t.note) ev.setDescription(t.note);
        fb_(c, tok, 'todo/tasks/' + id, 'patch', { gcal: ev.getId(), gsync: Math.max(Date.now(), (t.modified || 0) + 1) });
      } else if ((t.modified || 0) > (t.gsync || 0)) {
        if (ev.getTitle() !== cim_(t)) ev.setTitle(cim_(t));
        if (w.all) { if (!ev.isAllDayEvent() || ds_(ev.getAllDayStartDate()) !== t.due) ev.setAllDayDate(w.s); }
        else if (ev.isAllDayEvent() || ev.getStartTime().getTime() !== w.s.getTime() || ev.getEndTime().getTime() !== w.e.getTime()) ev.setTime(w.s, w.e);
        fb_(c, tok, 'todo/tasks/' + id, 'patch', { gcal: ev.getId(), gsync: Math.max(Date.now(), (t.modified || 0) + 1) });
      } else if (ev.getLastUpdated().getTime() > (t.gsync || 0) + 5000) {
        const p = { title: tisztaCim_(ev.getTitle()) || t.title };
        if (ev.isAllDayEvent()) { p.due = ds_(ev.getAllDayStartDate()); p.time = null; }
        else { const s = ev.getStartTime(); p.due = ds_(s); p.time = p2_(s.getHours()) + ':' + p2_(s.getMinutes()); }
        const nowMs = Date.now();
        p.modified = nowMs; p.gsync = nowMs + 1;
        fb_(c, tok, 'todo/tasks/' + id, 'patch', p);
      }
      delete byTask[id];
    }
    for (const id in byTask) { try { byTask[id].deleteEvent(); } catch (e) {} }   // a törölt feladatok eseményei

    // 3) a naptár tükre az appnak (a feladatokból lett események nélkül)
    const out = {};
    for (const ev of evs) {
      if (ev.getTag(TAG)) continue;
      const k = key_(ev), all = ev.isAllDayEvent();
      out[k] = { k: k, id: ev.getId(), t: ev.getTitle(), s: (all ? ev.getAllDayStartDate() : ev.getStartTime()).getTime(), e: (all ? ev.getAllDayEndDate() : ev.getEndTime()).getTime(), a: all, loc: ev.getLocation() || '' };
    }
    fb_(c, tok, 'todo/cal', 'put', out);
    fb_(c, tok, 'todo/meta/gcal', 'put', Date.now());
    horog_(c, tok);
  } finally {
    lock.releaseLock();
  }
}
