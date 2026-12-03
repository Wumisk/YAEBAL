'use strict';
const $ = id => document.getElementById(id);
const el = (tag, props = {}, ...kids) => { const n = Object.assign(document.createElement(tag), props); n.append(...kids); return n; };
const icon = d => `<svg viewBox="0 0 24 24" aria-hidden="true"><path d="${d}"/></svg>`;
const P = {
  play: 'M8 5v14l11-7z', pause: 'M6 5h4v14H6zM14 5h4v14h-4z',
  next: 'M6 18l8.5-6L6 6v12zM16 6v12h2V6h-2z', prev: 'M6 6h2v12H6zm3.5 6l8.5 6V6z',
  shuf: 'M10.59 9.17L5.41 4 4 5.41l5.17 5.17 1.42-1.41zM14.5 4l2.04 2.04L4 18.59 5.41 20 17.96 7.46 20 9.5V4h-5.5zm.33 9.41l-1.41 1.41 3.13 3.13L14.5 20H20v-5.5l-2.04 2.04-3.13-3.13z',
  rep: 'M7 7h10v3l4-4-4-4v3H5v6h2V7zm10 10H7v-3l-4 4 4 4v-3h12v-6h-2v4z',
  rep1: 'M7 7h10v3l4-4-4-4v3H5v6h2V7zm10 10H7v-3l-4 4 4 4v-3h12v-6h-2v4zm-4-2V9h-1l-2 1v1h1.5v4H13z',
  home: 'M12 3L3 10.5V21h6v-6h6v6h6V10.5z', search: 'M15.5 14h-.79l-.28-.27A6.5 6.5 0 1 0 14 15.5l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0A4.5 4.5 0 1 1 14 9.5 4.5 4.5 0 0 1 9.5 14z',
  lib: 'M4 4h2v16H4zM8 4h2v16H8zM12.5 4.5l1.9-.5 4.6 15.5-1.9.5z', plus: 'M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6z',
  note: 'M12 3v10.55A4 4 0 1 0 14 17V7h4V3z', back: 'M15.4 7.4L14 6l-6 6 6 6 1.4-1.4L10.8 12z',
  down: 'M7.4 8.6L12 13.2l4.6-4.6L18 10l-6 6-6-6z',
  more: 'M12 8a2 2 0 1 0 0-4 2 2 0 0 0 0 4zm0 2a2 2 0 1 0 0 4 2 2 0 0 0 0-4zm0 6a2 2 0 1 0 0 4 2 2 0 0 0 0-4z'
};
const PLAY = icon(P.play), PAUSE = icon(P.pause);

let db = { tracks: [], lists: [] };
try { db = JSON.parse(Native.load()) || db; } catch (e) { /* first launch */ }
let tab = 'home', open = null, query = '', st = {}, dragging = false;

const save = () => Native.save(JSON.stringify(db));
const byId = id => db.tracks.find(t => t.id === id);
const time = ms => { const s = Math.floor((ms || 0) / 1000); return Math.floor(s / 60) + ':' + String(s % 60).padStart(2, '0'); };
const count = n => n + ' ' + (n % 10 === 1 && n % 100 !== 11 ? 'трек' : n % 10 >= 2 && n % 10 <= 4 && (n % 100 < 10 || n % 100 >= 20) ? 'трека' : 'треков');
const artist = t => t.artist || 'Неизвестный исполнитель';
const hue = s => { let h = 0; for (const c of String(s)) h = (h * 31 + c.charCodeAt(0)) % 360; return h; };
const tint = (n, key) => { const h = hue(key); n.style.setProperty('--h', h); n.style.setProperty('--h2', (h + 35) % 360); return n; };
const cover = (key, size) => tint(el('div', { className: 'cv ' + size, innerHTML: icon(P.note) }), key);
const ibtn = (d, label, fn, cls = '') => el('button', { className: 'icon ' + cls, innerHTML: icon(d), ariaLabel: label, onclick: fn });
const pill = (text, fn, green) => el('button', { className: 'pill' + (green ? ' g' : ''), textContent: text, onclick: fn });

function toast(text) {
  $('toast').textContent = text; $('toast').className = 'show';
  clearTimeout(toast.t); toast.t = setTimeout(() => $('toast').className = '', 2500);
}
function play(tracks, index, shuffle = !!st.shuffle) {
  if (tracks.length) Native.command('play', JSON.stringify({ tracks, index, shuffle }));
}
/* random start, random order */
function shuffleAll(tracks) {
  if (!tracks.length) return toast('Сначала добавьте треки');
  play(tracks, Math.floor(Math.random() * tracks.length), true);
  toast('Играет вперемешку');
}
const cmd = (c, a = '') => Native.command(c, String(a));

/* bottom sheet */
function sheet(title, ...nodes) {
  $('sheet').replaceChildren(el('h2', { textContent: title }), ...nodes);
  $('veil').hidden = false;
}
const closeSheet = () => $('veil').hidden = true;
const option = (text, fn, cls = '') => el('button', { className: 'opt ' + cls, textContent: text, onclick: () => { closeSheet(); fn(); } });
$('veil').onclick = e => { if (e.target === $('veil')) closeSheet(); };

function askName(title, value, action, done) {
  const input = el('input', { type: 'text', value, placeholder: 'Название плейлиста', maxLength: 60 });
  const ok = () => { const v = input.value.trim(); if (!v) return input.focus(); closeSheet(); done(v); };
  input.onkeydown = e => { if (e.key === 'Enter') ok(); };
  sheet(title, input, pill(action, ok, true));
  input.focus();
}
function newList(first) {
  askName('Новый плейлист', '', 'Создать', name => {
    db.lists.push({ id: Date.now().toString(36), name, ids: first ? [first] : [] });
    save(); render(); toast('Плейлист создан');
  });
}
function addTo(track) {
  sheet('Добавить в плейлист', ...db.lists.map(l => option(l.name, () => {
    if (l.ids.includes(track.id)) return toast('Уже в этом плейлисте');
    l.ids.push(track.id); save(); render(); toast('Добавлено');
  })), option('Новый плейлист', () => newList(track.id)));
}
function trackMenu(track, list) {
  const items = [option('Добавить в плейлист', () => addTo(track))];
  if (list) {
    const i = list.ids.indexOf(track.id);
    const move = d => { list.ids.splice(i, 1); list.ids.splice(i + d, 0, track.id); save(); render(); };
    if (i > 0) items.push(option('Поднять выше', () => move(-1)));
    if (i < list.ids.length - 1) items.push(option('Опустить ниже', () => move(1)));
    items.push(option('Убрать из плейлиста', () => { list.ids.splice(i, 1); save(); render(); }));
  }
  items.push(option('Удалить из приложения', () => sheet('Удалить «' + track.title + '»?',
    el('p', { className: 'note', textContent: 'Оригинальный файл на телефоне останется.' }),
    option('Удалить', () => {
      db.tracks = db.tracks.filter(t => t !== track);
      db.lists.forEach(l => l.ids = l.ids.filter(id => id !== track.id));
      save(); cmd('drop', track.id); Native.remove(track.id); render();
    }, 'danger')), 'danger'));
  sheet(track.title, ...items);
}
function listMenu(list) {
  sheet(list.name,
    option('Переименовать', () => askName('Переименовать', list.name, 'Сохранить', n => { list.name = n; save(); render(); })),
    option('Удалить плейлист', () => { db.lists = db.lists.filter(l => l !== list); open = null; save(); render(); toast('Плейлист удалён'); }, 'danger'));
}

const row = (track, tracks, i, list) => el('div', { className: 'row' + (st.id === track.id ? ' on' : '') },
  el('button', { className: 't', onclick: () => play(tracks, i) }, cover(track.id, 's'),
    el('span', { className: 'tx' }, el('b', { textContent: track.title }),
      el('small', { textContent: artist(track) + (track.dur ? ', ' + time(track.dur) : '') }))),
  ibtn(P.more, 'Действия с треком', () => trackMenu(track, list), 'more'));

/* shuffle + play row, same on every track list */
const actions = (tracks, ...left) => el('div', { className: 'act' }, ...left, el('span', { className: 'sp' }),
  ibtn(P.shuf, 'Перемешать и слушать', () => shuffleAll(tracks), 'shufb'),
  el('button', { className: 'go', innerHTML: PLAY, ariaLabel: 'Слушать по порядку', onclick: () => play(tracks, 0, false) }));

const empty = (title, text, action, fn) => el('div', { className: 'empty' },
  el('h2', { textContent: title }), el('p', { textContent: text }), ...(action ? [pill(action, fn, true)] : []));

function renderRows(box) {
  const q = query.toLowerCase();
  const found = db.tracks.filter(t => (t.title + ' ' + t.artist).toLowerCase().includes(q));
  box.replaceChildren(...found.map((t, i) => row(t, found, i)));
  if (!found.length) box.append(empty('Ничего не нашлось', 'Попробуйте другое название или исполнителя.'));
}
const hello = () => { const h = new Date().getHours(); return h < 5 ? 'Доброй ночи' : h < 12 ? 'Доброе утро' : h < 18 ? 'Добрый день' : 'Добрый вечер'; };
const listRow = l => el('div', { className: 'row' },
  el('button', { className: 't', onclick: () => { open = l.id; render(); } }, cover(l.id, 'm'),
    el('span', { className: 'tx' }, el('b', { textContent: l.name }), el('small', { textContent: 'Плейлист, ' + count(l.ids.length) }))));

function render() {
  const main = $('main');
  const list = db.lists.find(l => l.id === open);
  renderNav();
  if (list) {
    const tracks = list.ids.map(byId).filter(Boolean);
    const head = tint(el('div', { className: 'phead' }, ibtn(P.back, 'Назад', goBack, 'back'), cover(list.id, 'xl'),
      el('h1', { textContent: list.name }), el('div', { className: 'note', textContent: 'Плейлист, ' + count(tracks.length) })), list.id);
    main.replaceChildren(head, actions(tracks, ibtn(P.plus, 'Добавить треки', () => chooseTracks(list)), ibtn(P.more, 'Ещё', () => listMenu(list))),
      ...tracks.map((t, i) => row(t, tracks, i, list)));
    if (!tracks.length) main.append(empty('Плейлист пуст', 'Добавьте в него треки из своей музыки.', 'Добавить треки', () => chooseTracks(list)));
    return;
  }
  if (tab === 'lib') {
    main.replaceChildren(el('div', { className: 'top' }, el('h1', { textContent: 'Моя медиатека' }), ibtn(P.plus, 'Новый плейлист', () => newList())),
      ...db.lists.map(listRow));
    if (!db.lists.length) main.append(empty('Плейлистов пока нет', 'Соберите первую подборку из своих треков.', 'Создать плейлист', () => newList()));
  } else if (tab === 'search') {
    const box = el('div');
    const input = el('input', { type: 'search', value: query, placeholder: 'Название или исполнитель', ariaLabel: 'Поиск', oninput: () => { query = input.value; renderRows(box); } });
    main.replaceChildren(el('div', { className: 'top' }, el('h1', { textContent: 'Поиск' })),
      el('div', { className: 'find', innerHTML: icon(P.search) }, input), box);
    renderRows(box);
  } else {
    main.replaceChildren(el('div', { className: 'top' }, el('h1', { textContent: hello() }), ibtn(P.plus, 'Добавить музыку', () => Native.pick())));
    if (!db.tracks.length) return main.append(empty('Здесь пока тихо', 'Выберите файлы MP3 или WAV на телефоне.', 'Добавить музыку', () => Native.pick()));
    if (db.lists.length) main.append(el('div', { className: 'tiles' }, ...db.lists.slice(0, 6).map(l =>
      el('button', { className: 'tile', onclick: () => { tab = 'lib'; open = l.id; render(); } }, cover(l.id, 'm'), el('b', { textContent: l.name })))));
    main.append(el('div', { className: 'sec', textContent: 'Все треки' }), actions(db.tracks),
      ...db.tracks.map((t, i) => row(t, db.tracks, i)));
  }
}
function renderNav() {
  const b = (id, d, text) => el('button', { innerHTML: icon(d) + text, ariaSelected: String(tab === id && !open), onclick: () => { tab = id; open = null; render(); } });
  $('nav').replaceChildren(b('home', P.home, 'Главная'), b('search', P.search, 'Поиск'), b('lib', P.lib, 'Медиатека'));
}
function chooseTracks(list) {
  const rest = db.tracks.filter(t => !list.ids.includes(t.id));
  if (!rest.length) return toast(db.tracks.length ? 'Все треки уже здесь' : 'Сначала добавьте музыку на главной');
  const boxes = rest.map(t => el('input', { type: 'checkbox', value: t.id }));
  sheet('Добавить треки', ...rest.map((t, i) => el('label', { className: 'opt' }, boxes[i], cover(t.id, 's'), el('span', { className: 'tx' }, el('b', { textContent: t.title })))),
    pill('Добавить выбранные', () => {
      list.ids.push(...boxes.filter(b => b.checked).map(b => b.value)); save(); closeSheet(); render();
    }, true));
}

window.onImported = (added, failed) => {
  db.tracks.push(...added); save(); render();
  toast('Добавлено: ' + added.length + (failed ? '. Не удалось: ' + failed + ' (нужен MP3 или WAV)' : ''));
};
window.goBack = () => {
  if (!$('veil').hidden) closeSheet();
  else if (!$('full').hidden) $('full').hidden = true;
  else if (open) { open = null; render(); }
  else return false;
  return true;
};

/* player */
const pct = (v, max) => (max ? Math.min(100, v / max * 100) : 0) + '%';
function update() {
  let next = {};
  try { next = JSON.parse(Native.state()); } catch (e) { /* service not ready */ }
  const changed = next.id !== st.id;
  st = next;
  const t = byId(st.id);
  if (changed && document.activeElement?.tagName !== 'INPUT') render();
  $('mini').hidden = !t;
  if (!t) { $('full').hidden = true; return; }
  if ($('mt').dataset.id !== t.id) {
    $('mt').dataset.id = t.id;
    $('mt').replaceChildren(cover(t.id, 's'), el('span', { className: 'tx' }, el('b', { textContent: t.title }), el('small', { textContent: artist(t) })));
    tint($('mini'), t.id); tint($('full'), t.id); tint($('art'), t.id);
    $('ft').textContent = t.title; $('fa').textContent = artist(t);
  }
  const toggle = st.playing ? PAUSE : PLAY;
  for (const b of [$('mp'), $('pp')]) if (b.dataset.s !== String(st.playing)) { b.innerHTML = toggle; b.dataset.s = String(st.playing); }
  $('mini').style.setProperty('--p', pct(st.time, st.dur));
  $('len').textContent = time(st.dur);
  if (!dragging) { $('seek').max = st.dur || 1; $('seek').value = st.time; $('seek').style.setProperty('--p', pct(st.time, st.dur)); $('now').textContent = time(st.time); }
  $('shuf').className = 'icon' + (st.shuffle ? ' on' : '');
  $('rep').className = 'icon' + (st.repeat ? ' on' : '');
  const r = st.repeat === 2 ? P.rep1 : P.rep;
  if ($('rep').dataset.r !== r) { $('rep').innerHTML = icon(r); $('rep').dataset.r = r; }
}
$('mn').innerHTML = $('next').innerHTML = icon(P.next); $('prev').innerHTML = icon(P.prev); $('close').innerHTML = icon(P.down);
$('art').innerHTML = icon(P.note); $('shuf').innerHTML = icon(P.shuf); $('padd').innerHTML = icon(P.plus);
$('mt').onclick = () => $('full').hidden = false;
$('close').onclick = () => $('full').hidden = true;
$('padd').onclick = () => { const t = byId(st.id); if (t) addTo(t); };
$('mp').onclick = $('pp').onclick = () => cmd('toggle');
$('mn').onclick = $('next').onclick = () => cmd('next');
$('prev').onclick = () => cmd('prev');
$('shuf').onclick = () => cmd('shuffle');
$('rep').onclick = () => cmd('repeat');
$('seek').oninput = () => { dragging = true; $('now').textContent = time(+$('seek').value); $('seek').style.setProperty('--p', pct(+$('seek').value, +$('seek').max)); };
$('seek').onchange = () => { cmd('seek', $('seek').value); setTimeout(() => dragging = false, 600); };
render(); update(); setInterval(update, 400);
