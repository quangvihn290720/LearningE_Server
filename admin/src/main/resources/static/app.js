'use strict';

// Yêu cầu ghi phải có header này (AdminGuard); trang khác không tự đặt được.
const WRITE = { 'X-Requested-With': 'learninge-admin' };
const COLUMNS = ['term', 'reading', 'pos', 'meaning', 'example', 'example_translation'];
const LABELS = {
  term: 'Từ', reading: 'Phiên âm', pos: 'Từ loại', meaning: 'Nghĩa',
  example: 'Câu ví dụ', example_translation: 'Dịch câu ví dụ',
};
const LEVELS = ['', 'A1', 'A2', 'B1'];
const EXAM_TAGS = ['', 'TOEIC', 'IELTS', 'APTIS'];
// Dấu sửa bản in ở lề trái: thêm, sửa, xóa.
const MARKS = { added: '+', edited: '~', deleted: '−' };

// Đường vẽ lấy từ bộ icon lucide (ISC), cùng cỡ 16 và nét 1.5.
const ICONS = {
  search: '<circle cx="11" cy="11" r="8"/><path d="m21 21-4.3-4.3"/>',
  plus: '<path d="M5 12h14"/><path d="M12 5v14"/>',
  download: '<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><path d="m7 10 5 5 5-5"/><path d="M12 15V3"/>',
  upload: '<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><path d="m17 8-5-5-5 5"/><path d="M12 3v12"/>',
  trash: '<path d="M3 6h18"/><path d="M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6"/><path d="M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2"/>',
  undo: '<path d="M9 14 4 9l5-5"/><path d="M4 9h10.5a5.5 5.5 0 0 1 0 11H11"/>',
  x: '<path d="M18 6 6 18"/><path d="m6 6 12 12"/>',
  up: '<path d="m18 15-6-6-6 6"/>',
  down: '<path d="m6 9 6 6 6-6"/>',
  check: '<path d="M20 6 9 17l-5-5"/>',
};

const view = document.getElementById('view');
const nav = document.getElementById('decks');
const find = document.getElementById('find');
const panel = document.getElementById('panel');
const csvDialog = document.getElementById('csv');

let state = null;        // /api/state: bộ, ngôn ngữ, commit đang đọc
let index = null;        // /api/index: mọi từ, để tìm
let status = null;       // /api/status: PR đang chờ, lần đưa lên gần nhất
let statusTimer = null;
let publishWanted = false;
const drafts = new Map(); // mã bộ → bản đang sửa, giữ khi chuyển qua bộ khác
let editor = null;        // bộ đang mở

class ApiError extends Error {
  constructor(status, errors, body) {
    super(errors.join('\n'));
    this.status = status;
    this.errors = errors;
    this.body = body;
  }
}

async function api(path, options = {}) {
  const response = await fetch('api' + path, options);
  const text = await response.text();
  let body = null;
  try { body = text ? JSON.parse(text) : null; } catch (e) { body = null; }
  if (response.status === 401 && path !== '/login') {
    location.replace('/login.html');
    throw new ApiError(401, ['Phiên đăng nhập đã hết']);
  }
  if (!response.ok) throw new ApiError(response.status, body && body.errors ? body.errors : ['Lỗi ' + response.status], body);
  return body;
}

function icon(name) {
  const box = document.createElement('span');
  box.className = 'icon';
  // Chuỗi cố định trong mã, không phải dữ liệu.
  box.innerHTML = '<svg viewBox="0 0 24 24" aria-hidden="true">' + ICONS[name] + '</svg>';
  return box;
}

// Dữ liệu chỉ đi qua textContent.
function el(tag, attrs = {}, ...children) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(attrs)) {
    if (value === null || value === undefined || value === false) continue;
    if (key.startsWith('on')) node.addEventListener(key.slice(2), value);
    else if (key === 'class') node.className = value;
    else if (key === 'value') node.value = value;
    else if (key === 'checked') node.checked = !!value;
    else node.setAttribute(key, value === true ? '' : value);
  }
  for (const child of children.flat()) {
    if (child === null || child === undefined || child === false) continue;
    node.append(child instanceof Node ? child : document.createTextNode(String(child)));
  }
  return node;
}

const clean = nodes => nodes.flat().filter(n => n !== null && n !== undefined && n !== false);
const show = (...nodes) => view.replaceChildren(...clean(nodes));

function errorNotice(errors, title = 'Chưa lưu') {
  return el('div', { class: 'notice error', role: 'alert' }, el('strong', {}, title), el('ul', {}, errors.map(e => el('li', {}, e))));
}

document.querySelectorAll('[data-icon]').forEach(box => box.replaceWith(icon(box.dataset.icon)));
document.getElementById('logout').addEventListener('click', async () => {
  if (hasDrafts() && !confirm('Còn thay đổi chưa lưu. Vẫn đăng xuất?')) return;
  drafts.clear();
  await fetch('api/logout', { method: 'POST', headers: WRITE });
  location.replace('/login.html');
});

const hasDrafts = () => [...drafts.values()].some(d => d.changeCount() > 0);
window.addEventListener('beforeunload', event => {
  if (hasDrafts()) { event.preventDefault(); event.returnValue = ''; }
});
window.addEventListener('hashchange', route);

// ---------- Thanh bên: danh sách bộ và ô tìm ----------

find.addEventListener('input', renderNav);
find.addEventListener('keydown', event => {
  if (event.key === 'Escape') { find.value = ''; renderNav(); find.blur(); }
  if (event.key === 'Enter') { const first = nav.querySelector('a'); if (first) first.click(); }
});
document.addEventListener('keydown', event => {
  const typing = /^(INPUT|TEXTAREA|SELECT)$/.test(document.activeElement.tagName);
  if (event.key === '/' && !typing && !csvDialog.open) { event.preventDefault(); find.focus(); find.select(); }
});

function group(code) {
  if (code.startsWith('T')) return 'Chủ đề';
  if (code.startsWith('X')) return 'Luyện thi';
  return 'Ngôn ngữ khác';
}

const fold = text => (text || '').normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/đ/g, 'd').toLowerCase();

function renderNav() {
  if (!state) return;
  const needle = fold(find.value.trim());
  const active = editor ? editor.code : null;
  const decks = [...state.decks].sort((a, b) => a.deck.sort_order - b.deck.sort_order);
  const nodes = [];
  const deckLink = d => {
    const draft = drafts.get(d.deck.code);
    const changed = draft && draft.changeCount() > 0;
    return el('a', {
      class: 'deck-link' + (d.deck.code === active ? ' active' : '') + (d.deck.retired ? ' retired' : ''),
      href: '#/deck/' + d.deck.code, title: changed ? 'Có thay đổi chưa lưu' : d.deck.name_en || d.deck.name,
    }, el('span', { class: 'code' }, d.deck.code), el('span', { class: 'name' }, d.deck.name),
    changed ? el('span', { class: 'count edit' }, '~' + draft.changeCount()) : el('span', { class: 'count' }, d.words));
  };
  if (!needle) {
    let previous = null;
    for (const d of decks) {
      const g = group(d.deck.code);
      if (g !== previous) { nodes.push(el('div', { class: 'group-label' }, g)); previous = g; }
      nodes.push(deckLink(d));
    }
  } else {
    const matched = decks.filter(d => fold(d.deck.code + ' ' + d.deck.name + ' ' + (d.deck.name_en || '')).includes(needle));
    if (matched.length) nodes.push(el('div', { class: 'group-label' }, 'Bộ'), matched.map(deckLink));
    const words = [];
    for (const d of (index ? index.decks : [])) {
      for (const [uid, term, meaning] of d.words) {
        if (fold(term).includes(needle) || fold(meaning).includes(needle)) words.push({ code: d.code, uid, term, meaning });
        if (words.length >= 40) break;
      }
    }
    if (words.length) {
      nodes.push(el('div', { class: 'group-label' }, 'Từ'));
      nodes.push(words.map(w => el('a', { class: 'word-link', href: '#/deck/' + w.code + '/' + w.uid },
        el('span', { class: 'code' }, w.code), el('span', { class: 'name' }, el('strong', {}, w.term), ' ', el('span', { class: 'muted' }, w.meaning)))));
    }
    if (!matched.length && !words.length) nodes.push(el('div', { class: 'group-label' }, index ? 'Không tìm thấy' : 'Đang tải danh sách từ'));
  }
  nav.replaceChildren(...clean(nodes));
}

// ---------- Trạng thái: sửa → đã lưu, chờ đưa lên → đã lên app ----------

const statusBar = el('div', { class: 'steps', role: 'status' });

async function refreshStatus() {
  clearTimeout(statusTimer);
  try {
    status = await api('/status');
  } catch (e) {
    status = { error: e.errors ? e.errors[0] : String(e) };
  }
  if (publishWanted && status.pending && status.pending.checks === 'success') {
    publishWanted = false;
    await publish();
    return;
  }
  if (publishWanted && (!status.pending || status.pending.checks === 'failure')) publishWanted = false;
  renderStatus();
  const waiting = (status.pending && ['pending', 'none'].includes(status.pending.checks))
    || (!status.pending && status.published && status.published.live === false);
  if (waiting) statusTimer = setTimeout(refreshStatus, 15000);
}

function renderStatus() {
  const unsaved = editor ? editor.changeCount() : 0;
  const pending = status && status.pending;
  const published = status && status.published;
  const step = (title, detail, cls) => el('div', { class: 'step ' + cls },
    el('span', { class: 'step-title' }, title), detail ? el('span', { class: 'step-detail' }, detail) : null);

  const first = unsaved
    ? step(unsaved + ' thay đổi chưa lưu', 'bấm Lưu để giữ', 'now')
    : step('Không có thay đổi chưa lưu', null, 'done');

  let second;
  let action = null;
  if (pending) {
    const checks = { success: 'CI đã kiểm xong', pending: 'CI đang kiểm, khoảng 3 phút', none: 'CI sắp bắt đầu', failure: 'CI báo lỗi' }[pending.checks];
    second = step('Đã lưu, chờ đưa lên', [checks, ' · ', el('a', { href: pending.url, target: '_blank', rel: 'noopener' }, 'PR #' + pending.number)],
      pending.checks === 'failure' ? 'bad' : 'now');
    action = el('button', { class: 'primary step-action', disabled: pending.checks === 'failure' || publishWanted ? true : null,
      onclick: () => { if (pending.checks === 'success') publish(); else { publishWanted = true; renderStatus(); refreshStatus(); } } },
    publishWanted ? 'Sẽ đưa lên khi CI xong' : 'Đưa lên app');
  } else {
    second = step('Không có gì chờ đưa lên', null, 'done');
  }

  let third;
  if (!pending && published && published.live === false) third = step('Server đang cập nhật', 'khoảng 10 phút sau khi đưa lên', 'now');
  else if (!pending && published) third = step('Đã lên app', 'app tải nội dung mới khi mở lại', 'done');
  else third = step('Lên app', 'sau khi đưa lên', 'later');

  statusBar.replaceChildren(...clean([first, second, third, action]));
}

async function publish() {
  try {
    const result = await api('/publish', { method: 'POST', headers: WRITE });
    flash('Đã đưa lên (PR #' + result.number + '). Server sẽ tự cập nhật trong khoảng 10 phút.');
  } catch (e) {
    if (e.body && e.body.checks && e.body.checks !== 'failure') { publishWanted = true; }
    else flash(null, e.errors || [String(e)]);
  }
  await refreshStatus();
}

const flashBox = el('div');
function flash(message, errors) {
  flashBox.replaceChildren(errors ? errorNotice(errors, 'Chưa đưa lên được') : el('div', { class: 'notice' }, message));
}

// ---------- Định tuyến ----------

async function route() {
  const match = location.hash.match(/^#\/deck\/([A-Z][0-9]{2,3})(?:\/([A-Z][0-9]{2,3}-[0-9]{4}))?$/);
  try {
    if (!state) {
      state = await api('/state');
      document.getElementById('user').textContent = state.user || '';
      api('/index').then(i => { index = i; renderNav(); }).catch(() => {});
    }
    if (match) await openDeck(match[1], match[2]);
    else if (location.hash === '#/new') openNew();
    else overview();
  } catch (e) {
    if (e.status !== 401) show(errorNotice(e.errors || [String(e)], 'Không tải được'), el('div', { class: 'pad' }, el('button', { onclick: () => { state = null; route(); } }, 'Thử lại')));
  }
  renderNav();
}

async function reloadState() {
  state = await api('/state');
  api('/index').then(i => { index = i; renderNav(); }).catch(() => {});
}

function overview() {
  editor = null;
  closePanel();
  const decks = [...state.decks].sort((a, b) => a.deck.sort_order - b.deck.sort_order);
  const total = decks.reduce((sum, d) => sum + d.words, 0);
  show(
    el('div', { class: 'head' }, el('h1', {}, 'Tất cả bộ từ'), el('span', { class: 'meta' }, decks.length + ' bộ · ' + total + ' từ')),
    statusBar, flashBox,
    el('div', { class: 'body' },
      el('div', { class: 'sheet overview' }, el('table', {},
        el('thead', {}, el('tr', {}, ['Mã', 'Tên', 'Ngôn ngữ', 'Cấp độ', 'Số từ', 'Phiên bản', ''].map((h, i) => el('th', { class: i === 4 || i === 5 ? 'num' : null }, h)))),
        el('tbody', {}, decks.map(d => el('tr', { class: 'click', onclick: () => { location.hash = '#/deck/' + d.deck.code; } },
          el('td', { class: 'code' }, d.deck.code),
          el('td', {}, d.deck.name, ' ', el('span', { class: 'muted' }, d.deck.name_en || '')),
          el('td', { class: 'muted' }, d.deck.language),
          el('td', { class: 'muted' }, d.deck.exam_tag || d.deck.level || '—'),
          el('td', { class: 'num' }, d.words),
          el('td', { class: 'num muted' }, 'v' + d.deck.version),
          el('td', {}, d.sample ? el('span', { class: 'tag warn' }, 'dữ liệu mẫu') : null, d.deck.retired ? el('span', { class: 'tag' }, 'đang ẩn') : null)))))),
      el('p', { class: 'hint' }, 'Đề thi chưa sửa được ở đây, vẫn sửa content-data/exams.json như cũ')));
  renderStatus();
  refreshStatus();
}

// ---------- Bản đang sửa của một bộ ----------

function makeDraft(code, sha, file) {
  const draft = {
    code, sha, isNew: !code,
    meta: { ...file.deck }, source: file.source || '',
    original: { meta: { ...file.deck }, source: file.source || '' },
    originals: new Map(file.words.map(w => [w.uid, w])),
    rows: file.words.map(w => ({ word: { ...w }, deleted: false })),
  };
  draft.status = row => {
    if (row.deleted) return 'deleted';
    if (!row.word.uid) return 'added';
    const before = draft.originals.get(row.word.uid);
    return COLUMNS.some(c => (before[c] || '') !== (row.word[c] || '')) ? 'edited' : '';
  };
  draft.metaChanged = () => JSON.stringify(draft.meta) !== JSON.stringify(draft.original.meta) || draft.source !== draft.original.source;
  draft.changeCount = () => draft.rows.filter(r => draft.status(r)).length + (draft.metaChanged() && !draft.isNew ? 1 : 0)
    + (draft.isNew && draft.rows.length === 0 && draft.metaChanged() ? 1 : 0);
  return draft;
}

async function openDeck(code, uid) {
  let draft = drafts.get(code);
  if (!draft || draft.changeCount() === 0) {
    if (!editor || editor.code !== code) show(el('p', { class: 'muted pad' }, 'Đang tải'));
    const data = await api('/decks/' + code);
    draft = makeDraft(code, data.sha, data.deck);
    drafts.set(code, draft);
  }
  renderEditor(draft);
  if (uid) {
    const row = draft.rows.find(r => r.word.uid === uid);
    if (row) openPanel(row);
  }
}

function openNew() {
  const order = Math.max(0, ...state.decks.map(d => d.deck.sort_order)) + 1;
  const draft = makeDraft(null, state.sha, {
    deck: { code: '', version: 1, name: '', name_en: '', description: null, language: 'en', icon: null,
      level: 'A1', exam_tag: null, sort_order: order, retired: null },
    source: '', words: [],
  });
  renderEditor(draft);
}

let tbody = null;
let selected = null;
const counts = el('div', { class: 'counts' });
const saveButton = el('button', { class: 'primary', onclick: () => save() }, 'Lưu');
const messages = el('div');

function refresh() {
  if (!editor) return;
  const c = { added: 0, edited: 0, deleted: 0 };
  editor.rows.forEach(r => { const s = editor.status(r); if (s) c[s]++; });
  counts.replaceChildren(...clean([el('span', {}, editor.rows.filter(r => !r.deleted).length + ' từ'),
    c.added ? el('span', { class: 'add' }, '+' + c.added) : null,
    c.edited ? el('span', { class: 'edit' }, '~' + c.edited) : null,
    c.deleted ? el('span', { class: 'del' }, '−' + c.deleted) : null]));
  const n = editor.changeCount();
  saveButton.disabled = n === 0 && !editor.isNew;
  saveButton.textContent = n ? 'Lưu ' + n + ' thay đổi' : 'Lưu';
  renderStatus();
  renderNav();
}

function renderEditor(draft) {
  editor = draft;
  selected = null;
  closePanel();
  messages.replaceChildren();
  const meta = draft.meta;
  const touch = () => refresh();
  const input = (key, attrs = {}) => el('input', { value: meta[key] ?? '', ...attrs, oninput: e => { meta[key] = e.target.value || null; touch(); } });
  const select = (key, options) => el('select', { onchange: e => { meta[key] = e.target.value || null; touch(); } },
    options.map(([value, label]) => el('option', { value, selected: (meta[key] || '') === value ? true : null }, label)));

  const fields = el('div', { class: 'fields' },
    draft.isNew ? el('label', {}, 'Mã bộ', input('code', { placeholder: 'T16', maxlength: 4 })) : null,
    el('label', {}, 'Tên', input('name')),
    el('label', {}, 'Tên tiếng Anh', input('name_en')),
    el('label', { class: 'wide' }, 'Mô tả', input('description')),
    el('label', {}, 'Ngôn ngữ', select('language', state.languages.map(l => [l.code, l.name_vi]))),
    el('label', {}, 'Cấp độ', select('level', LEVELS.map(l => [l, l || 'Không']))),
    el('label', {}, 'Kỳ thi', select('exam_tag', EXAM_TAGS.map(t => [t, t || 'Không']))),
    el('label', {}, 'Icon trong app', input('icon', { placeholder: 'tên trong TopicArt' })),
    el('label', {}, 'Thứ tự', el('input', { type: 'number', value: meta.sort_order, oninput: e => { meta.sort_order = Number(e.target.value); touch(); } })),
    el('label', { class: 'wide' }, 'Nguồn', el('input', { value: draft.source, oninput: e => { draft.source = e.target.value; touch(); } })),
    el('label', { class: 'check' }, el('input', { type: 'checkbox', checked: meta.retired, onchange: e => { meta.retired = e.target.checked || null; touch(); } }), 'Ẩn bộ này trong app'));

  tbody = el('tbody');
  const info = el('details', { class: 'section info', open: draft.isNew ? true : null },
    el('summary', {}, el('h2', {}, 'Thông tin bộ'), el('span', { class: 'muted' }, draft.isNew ? '' : [meta.name_en, meta.level || meta.exam_tag, meta.retired ? 'đang ẩn' : null].filter(Boolean).join(' · '))),
    fields);

  show(
    el('div', { class: 'head' },
      el('h1', {}, draft.isNew ? 'Bộ mới' : draft.code + ' · ' + (draft.original.meta.name || '')),
      draft.isNew ? null : el('span', { class: 'meta' }, 'v' + draft.original.meta.version + ' · ' + draft.original.meta.language),
      el('span', { class: 'spacer' }),
      el('button', { onclick: () => openCsv() }, icon('upload'), 'CSV'),
      saveButton),
    statusBar, flashBox, messages,
    el('div', { class: 'body' },
      info,
      el('section', { class: 'section' },
        el('div', { class: 'section-head' }, el('h2', {}, 'Từ vựng'), counts, el('span', { class: 'spacer' }),
          el('button', { onclick: () => addWord() }, icon('plus'), 'Thêm từ')),
        el('div', { class: 'sheet' }, el('table', { class: 'words' },
          el('colgroup', {}, el('col', { class: 'c-mark' }), el('col', { class: 'c-term' }), el('col', { class: 'c-pos' }), el('col', { class: 'c-meaning' }), el('col', { class: 'c-example' })),
          el('thead', {}, el('tr', {}, el('th'), el('th', {}, 'Từ'), el('th', {}, 'Từ loại'), el('th', {}, 'Nghĩa'), el('th', {}, 'Câu ví dụ'))),
          tbody)),
        el('p', { class: 'hint' }, 'Bấm một dòng để sửa. Trong khung sửa: ↑↓ sang từ khác, Esc đóng'))));
  renderRows();
  refresh();
  refreshStatus();
}

function renderRows() {
  tbody.replaceChildren(...editor.rows.map(row => {
    const st = editor.status(row);
    return el('tr', { class: ['row', st, row === selected ? 'selected' : ''].join(' '), tabindex: 0,
      onclick: () => openPanel(row), onkeydown: e => { if (e.key === 'Enter') openPanel(row); } },
    el('td', { class: 'mark', 'aria-label': st || 'không đổi' }, MARKS[st] || ''),
    el('td', { class: 'term-cell' }, el('div', { class: 'term' }, row.word.term || el('span', { class: 'muted' }, 'Từ mới')),
      el('div', { class: 'reading' }, [row.word.reading, row.word.uid].filter(Boolean).join('  ·  '))),
    el('td', { class: 'muted' }, row.word.pos || ''),
    el('td', {}, row.word.meaning || ''),
    el('td', { class: 'example' }, row.word.example || ''));
  }));
}

function addWord() {
  const row = { word: { uid: null }, deleted: false };
  editor.rows.push(row);
  renderRows();
  refresh();
  openPanel(row);
}

// ---------- Khung sửa một từ ----------

function closePanel() {
  panel.hidden = true;
  document.body.classList.remove('with-panel');
  if (selected && tbody) { selected = null; renderRows(); }
}

function openPanel(row) {
  selected = row;
  renderRows();
  const rows = editor.rows;
  const at = rows.indexOf(row);
  const st = () => editor.status(row);
  const mark = el('span', { class: 'panel-mark ' + st() }, MARKS[st()] || '');
  const update = () => {
    mark.className = 'panel-mark ' + st();
    mark.textContent = MARKS[st()] || '';
    const tr = tbody.children[rows.indexOf(row)];
    if (tr) tr.replaceWith(rowNode(row));
    refresh();
  };
  const posOptions = [...new Set(rows.map(r => r.word.pos).filter(Boolean))];
  const field = (key, multiline) => {
    const attrs = { value: row.word[key] ?? '', disabled: row.deleted, id: 'f-' + key,
      oninput: e => { row.word[key] = e.target.value; update(); } };
    const control = multiline ? el('textarea', { rows: 3, ...attrs }) : el('input', { ...attrs, list: key === 'pos' ? 'pos-list' : null });
    if (multiline) control.value = row.word[key] ?? '';
    return el('label', { class: key === 'term' ? 'big' : null, for: 'f-' + key }, LABELS[key], control);
  };
  const go = delta => { const next = rows[at + delta]; if (next) openPanel(next); };
  panel.replaceChildren(
    el('div', { class: 'panel-head' }, mark,
      el('span', { class: 'mono muted' }, row.word.uid || 'Từ mới, uid cấp khi lưu'),
      el('span', { class: 'spacer' }),
      el('button', { class: 'quiet', title: 'Từ trước (↑)', 'aria-label': 'Từ trước', disabled: at === 0 ? true : null, onclick: () => go(-1) }, icon('up')),
      el('button', { class: 'quiet', title: 'Từ sau (↓)', 'aria-label': 'Từ sau', disabled: at === rows.length - 1 ? true : null, onclick: () => go(1) }, icon('down')),
      el('button', { class: 'quiet', title: 'Đóng (Esc)', 'aria-label': 'Đóng', onclick: closePanel }, icon('x'))),
    el('div', { class: 'panel-body' },
      field('term'), field('reading'), field('pos'), field('meaning'), field('example', true), field('example_translation', true),
      el('datalist', { id: 'pos-list' }, posOptions.map(p => el('option', { value: p })))),
    el('div', { class: 'panel-foot' },
      row.deleted
        ? el('button', { onclick: () => { row.deleted = false; openPanel(row); update(); } }, icon('undo'), 'Hoàn tác xóa')
        : el('button', { class: 'danger', onclick: () => {
          if (!row.word.uid) { editor.rows.splice(rows.indexOf(row), 1); closePanel(); renderRows(); refresh(); return; }
          row.deleted = true; openPanel(row); update();
        } }, icon('trash'), row.word.uid ? 'Xóa từ' : 'Bỏ từ mới'),
      el('span', { class: 'spacer' }),
      el('span', { class: 'muted small' }, st() ? 'Chưa lưu' : 'Không đổi')));
  panel.hidden = false;
  document.body.classList.add('with-panel');
  const tr = tbody.children[at];
  if (tr) tr.scrollIntoView({ block: 'nearest' });
  const first = panel.querySelector('#f-term');
  if (first && !row.word.term) first.focus();
}

function rowNode(row) {
  const holder = el('tbody');
  const saved = tbody;
  tbody = holder;
  const rows = editor.rows;
  editor.rows = [row];
  renderRows();
  editor.rows = rows;
  tbody = saved;
  return holder.firstChild;
}

panel.addEventListener('keydown', event => {
  if (event.key === 'Escape') { closePanel(); return; }
  const inText = event.target.tagName === 'TEXTAREA';
  if ((event.key === 'ArrowDown' || event.key === 'ArrowUp') && !inText && selected) {
    event.preventDefault();
    const next = editor.rows[editor.rows.indexOf(selected) + (event.key === 'ArrowDown' ? 1 : -1)];
    if (next) openPanel(next);
  }
});

// ---------- Lưu ----------

async function save() {
  const draft = editor;
  const code = draft.code || (draft.meta.code || '').trim().toUpperCase();
  if (!/^[A-Z][0-9]{2,3}$/.test(code)) {
    messages.replaceChildren(errorNotice(['Mã bộ có dạng một chữ hoa và 2–3 chữ số, ví dụ T16']));
    return;
  }
  saveButton.disabled = true;
  saveButton.textContent = 'Đang lưu';
  const words = draft.rows.filter(r => !r.deleted).map(r => {
    const w = { uid: r.word.uid || null };
    COLUMNS.forEach(c => { w[c] = r.word[c] || null; });
    return w;
  });
  try {
    const result = await api('/decks/' + code, {
      method: 'PUT', headers: { ...WRITE, 'Content-Type': 'application/json' },
      body: JSON.stringify({ sha: draft.sha, deck: { ...draft.meta, code }, source: draft.source, words }),
    });
    drafts.delete(code);
    await reloadState();
    const data = await api('/decks/' + code);
    const fresh = makeDraft(code, data.sha, data.deck);
    drafts.set(code, fresh);
    if (draft.isNew) history.replaceState(null, '', '#/deck/' + code);
    renderEditor(fresh);
    messages.replaceChildren(savedNotice(result));
    // Bản khác đang sửa dở dựa trên commit cũ: lần lưu sau của chúng sẽ bị từ chối, nên cập nhật mã commit.
    drafts.forEach(d => { if (d !== fresh) d.sha = data.sha; });
  } catch (err) {
    messages.replaceChildren(errorNotice(err.errors || [String(err)]));
    if (err.status === 409) {
      messages.append(el('div', { class: 'notice notice-row' }, 'Có người vừa lưu trước bạn',
        el('button', { onclick: () => { drafts.delete(code); state = null; route(); } }, 'Tải lại bộ này, bỏ thay đổi')));
    }
    refresh();
  }
}

function savedNotice(result) {
  const kind = line => ({ '+': 'add', '~': 'edit', '-': 'del' }[line[0]] || '');
  return el('div', { class: 'notice' },
    el('div', { class: 'notice-row' }, el('strong', {}, 'Đã lưu (phiên bản ' + result.version + ')'),
      el('span', { class: 'muted' }, 'Bấm "Đưa lên app" ở thanh trên khi muốn người học thấy')),
    result.changes.length ? el('ul', { class: 'marks' }, result.changes.map(c => el('li', { class: kind(c) }, c.replace(/^-/, '−'))))
      : el('div', { class: 'muted' }, 'Chỉ đổi thông tin bộ'),
    result.warnings.length ? el('ul', {}, result.warnings.map(w => el('li', { class: 'muted' }, 'Xem lại: ' + w))) : null);
}

// ---------- Nhập CSV ----------

function csvCell(v) {
  if (v === null || v === undefined) return '';
  return /[",;\t\n]/.test(v) ? '"' + String(v).replace(/"/g, '""') + '"' : String(v);
}

function download(name, text) {
  const link = el('a', { href: URL.createObjectURL(new Blob(['﻿' + text], { type: 'text/csv' })), download: name });
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 1000);
}

function openCsv() {
  const draft = editor;
  const header = ['uid', ...COLUMNS].join(',');
  const body = el('div', { class: 'dialog-body' });
  const intro = () => body.replaceChildren(
    el('p', {}, 'Tệp CSV thay ', el('strong', {}, 'toàn bộ'), ' danh sách từ của bộ này. Cách an toàn: tải CSV hiện tại, sửa trong Excel hoặc Google Sheets, rồi nhập lại.'),
    el('ul', { class: 'rules' },
      el('li', {}, 'Đủ 7 cột: ', el('code', {}, header)),
      el('li', {}, 'Từ mới: để trống ô uid. Sửa: giữ nguyên uid. Xóa: xóa cả dòng'),
      el('li', {}, 'Excel: lưu bằng kiểu "CSV UTF-8"')),
    el('div', { class: 'row-actions' },
      draft.code ? el('button', { onclick: () => location.assign('api/decks/' + draft.code + '/csv') }, icon('download'), 'Tải CSV của ' + draft.code) : null,
      el('button', { onclick: () => download('mau.csv', header + '\r\n,apple,/ˈæp.əl/,danh từ,quả táo,I eat an apple.,Tôi ăn một quả táo.\r\n') }, icon('download'), 'Tải tệp mẫu'),
      el('span', { class: 'spacer' }),
      el('button', { class: 'primary', onclick: () => chooser.click() }, icon('upload'), 'Chọn tệp CSV')));
  const chooser = el('input', { type: 'file', accept: '.csv,text/csv', hidden: true, onchange: async e => {
    const file = e.target.files[0];
    e.target.value = '';
    if (!file) return;
    try {
      const parsed = await api('/csv', { method: 'POST', headers: { ...WRITE, 'Content-Type': 'text/csv' }, body: await file.text() });
      preview(file.name, parsed.words);
    } catch (err) {
      body.prepend(errorNotice(err.errors || [String(err)], 'Không đọc được ' + file.name));
    }
  } });
  const preview = (name, words) => {
    const current = new Map(draft.rows.filter(r => !r.deleted).map(r => [r.word.uid, r.word]).filter(([uid]) => uid));
    const unknown = words.filter(w => w.uid && !draft.originals.has(w.uid)).map(w => w.uid);
    if (unknown.length) {
      body.prepend(errorNotice(['Có uid không thuộc bộ này: ' + unknown.slice(0, 8).join(', ')], 'Không nhập được ' + name));
      return;
    }
    const kept = new Set(words.filter(w => w.uid).map(w => w.uid));
    const changes = [];
    for (const w of words) {
      if (!w.uid) { changes.push({ kind: 'added', word: w, before: null }); continue; }
      const before = current.get(w.uid) || draft.originals.get(w.uid);
      if (COLUMNS.some(c => (before[c] || '') !== (w[c] || ''))) changes.push({ kind: 'edited', word: w, before });
    }
    for (const [uid, w] of current) if (!kept.has(uid)) changes.push({ kind: 'deleted', word: w, before: w });
    const n = k => changes.filter(c => c.kind === k).length;
    const cell = (change, key) => {
      const now = change.word[key] || '';
      const was = change.before ? change.before[key] || '' : '';
      if (change.kind === 'edited' && now !== was) return el('td', { class: 'diff' }, el('del', {}, was), el('ins', {}, now));
      return el('td', { class: change.kind === 'deleted' ? 'gone' : null }, now);
    };
    body.replaceChildren(
      el('p', {}, el('strong', {}, name), ': ', words.length + ' từ. So với bảng hiện tại: ',
        el('span', { class: 'add' }, '+' + n('added') + ' thêm'), ', ', el('span', { class: 'edit' }, '~' + n('edited') + ' sửa'), ', ',
        el('span', { class: 'del' }, '−' + n('deleted') + ' xóa'), '. Chưa có gì được lưu.'),
      changes.length ? el('div', { class: 'sheet preview' }, el('table', {},
        el('thead', {}, el('tr', {}, el('th'), el('th', {}, 'uid'), COLUMNS.map(c => el('th', {}, LABELS[c])))),
        el('tbody', {}, changes.map(c => el('tr', { class: c.kind }, el('td', { class: 'mark' }, MARKS[c.kind]),
          el('td', { class: 'mono muted' }, c.word.uid || 'mới'), COLUMNS.map(k => cell(c, k)))))))
        : el('p', { class: 'muted' }, 'Tệp giống hệt bảng hiện tại.'),
      el('div', { class: 'row-actions' },
        el('button', { onclick: intro }, 'Chọn tệp khác'), el('span', { class: 'spacer' }),
        el('button', { class: 'primary', disabled: changes.length ? null : true, onclick: () => {
          draft.rows = words.map(w => ({ word: { ...w }, deleted: false }))
            .concat([...draft.originals.values()].filter(w => !kept.has(w.uid)).map(w => ({ word: { ...w }, deleted: true })));
          csvDialog.close();
          renderEditor(draft);
          messages.replaceChildren(el('div', { class: 'notice' }, 'Đã áp dụng ' + name + ' vào bảng. Xem các dòng có dấu ở lề trái rồi bấm Lưu.'));
        } }, 'Áp dụng vào bảng')));
  };
  csvDialog.replaceChildren(
    el('div', { class: 'dialog-head' }, el('h2', {}, 'Nhập CSV' + (draft.code ? ' cho ' + draft.code : '')), el('span', { class: 'spacer' }),
      el('button', { class: 'quiet', 'aria-label': 'Đóng', onclick: () => csvDialog.close() }, icon('x'))),
    body, chooser);
  intro();
  csvDialog.showModal();
}

route();
