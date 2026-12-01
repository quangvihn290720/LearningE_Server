'use strict';

// Yêu cầu ghi phải có header này (AdminGuard); trang khác không tự đặt được.
const WRITE = { 'X-Requested-With': 'learninge-admin' };
const COLUMNS = ['term', 'reading', 'pos', 'meaning', 'example', 'example_translation'];
const LABELS = {
  term: 'Từ', reading: 'Phiên âm', pos: 'Từ loại', meaning: 'Nghĩa',
  example: 'Ví dụ', example_translation: 'Dịch ví dụ',
};
const LEVELS = ['', 'A1', 'A2', 'B1'];
const EXAM_TAGS = ['', 'TOEIC', 'IELTS', 'APTIS'];
// Dấu sửa bản in ở lề trái của mỗi dòng.
const MARKS = { added: '+', edited: '~', deleted: '−' };

// Đường vẽ lấy từ bộ icon lucide (ISC), cùng cỡ 16 và nét 1.5.
const ICONS = {
  search: '<circle cx="11" cy="11" r="8"/><path d="m21 21-4.3-4.3"/>',
  plus: '<path d="M5 12h14"/><path d="M12 5v14"/>',
  download: '<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><path d="m7 10 5 5 5-5"/><path d="M12 15V3"/>',
  upload: '<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><path d="m17 8-5-5-5 5"/><path d="M12 3v12"/>',
  pr: '<circle cx="18" cy="18" r="3"/><circle cx="6" cy="6" r="3"/><path d="M13 6h3a2 2 0 0 1 2 2v7"/><path d="M6 9v12"/>',
  trash: '<path d="M3 6h18"/><path d="M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6"/><path d="M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2"/>',
  undo: '<path d="M9 14 4 9l5-5"/><path d="M4 9h10.5a5.5 5.5 0 0 1 0 11H11"/>',
};

const view = document.getElementById('view');
// replaceChildren biến null thành chữ "null"; bỏ các phần không có.
const show = (...nodes) => view.replaceChildren(...nodes.flat().filter(n => n !== null && n !== undefined && n !== false));
const deckNav = document.getElementById('decks');
const deckFilter = document.getElementById('deck-filter');
let dirty = false;
let currentHash = location.hash;
let lastState = null;

class ApiError extends Error {
  constructor(status, errors) {
    super(errors.join('\n'));
    this.status = status;
    this.errors = errors;
  }
}

async function api(path, options = {}) {
  const response = await fetch('api' + path, options);
  const text = await response.text();
  let body = null;
  try { body = text ? JSON.parse(text) : null; } catch (e) { body = null; }
  if (!response.ok) {
    const errors = body && body.errors ? body.errors : ['Lỗi ' + response.status];
    throw new ApiError(response.status, errors);
  }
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

document.querySelectorAll('[data-icon]').forEach(box => box.replaceWith(icon(box.dataset.icon)));

function errorNotice(errors) {
  return el('div', { class: 'notice error', role: 'alert' },
    el('strong', {}, 'Chưa lưu'), el('ul', {}, errors.map(e => el('li', {}, e))));
}

window.addEventListener('beforeunload', event => {
  if (dirty) { event.preventDefault(); event.returnValue = ''; }
});

window.addEventListener('hashchange', () => {
  if (dirty && !confirm('Có thay đổi chưa lưu. Bỏ đi?')) {
    history.replaceState(null, '', currentHash || '#/');
    return;
  }
  dirty = false;
  route();
});

deckFilter.addEventListener('input', () => renderNav());

function group(code) {
  if (code.startsWith('T')) return 'Chủ đề';
  if (code.startsWith('X')) return 'Luyện thi';
  return 'Ngôn ngữ khác';
}

function renderNav() {
  if (!lastState) return;
  const needle = deckFilter.value.trim().toLowerCase();
  const active = (location.hash.match(/^#\/deck\/(\w+)$/) || [])[1];
  const decks = [...lastState.decks]
    .sort((a, b) => a.deck.sort_order - b.deck.sort_order)
    .filter(d => !needle || (d.deck.code + ' ' + d.deck.name + ' ' + (d.deck.name_en || '')).toLowerCase().includes(needle));
  const nodes = [];
  let previous = null;
  for (const d of decks) {
    const g = group(d.deck.code);
    if (g !== previous) { nodes.push(el('div', { class: 'group-label' }, g)); previous = g; }
    nodes.push(el('a', {
      class: 'deck-link' + (d.deck.code === active ? ' active' : '') + (d.deck.retired ? ' retired' : ''),
      href: '#/deck/' + d.deck.code, title: d.deck.name_en || d.deck.name,
    }, el('span', { class: 'code' }, d.deck.code), el('span', { class: 'name' }, d.deck.name), el('span', { class: 'count' }, d.words)));
  }
  if (!nodes.length) nodes.push(el('div', { class: 'group-label' }, 'Không có bộ nào khớp'));
  deckNav.replaceChildren(...nodes);
}

function prStrip(url) {
  if (!url) return null;
  const number = (url.match(/\/pull\/(\d+)/) || [])[1];
  return el('div', { class: 'pr' }, icon('pr'),
    el('span', {}, 'Các lần lưu đang chờ trong '), el('a', { href: url, target: '_blank', rel: 'noopener' }, 'PR #' + number),
    el('span', { class: 'muted' }, '· merge xong khoảng 10 phút sau app có nội dung mới'));
}

async function loadState() {
  lastState = await api('/state');
  document.getElementById('user').textContent = lastState.user ? 'Đăng nhập: ' + lastState.user : '';
  renderNav();
  return lastState;
}

async function route() {
  currentHash = location.hash;
  const match = location.hash.match(/^#\/deck\/([A-Z][0-9]{2,3})$/);
  try {
    if (match) await deckPage(match[1]);
    else if (location.hash === '#/new') await deckPage(null);
    else await overview();
  } catch (e) {
    show(errorNotice(e.errors || [String(e)]), el('div', { class: 'pad' }, el('button', { onclick: route }, 'Thử lại')));
  }
}

async function overview() {
  const state = await loadState();
  const decks = [...state.decks].sort((a, b) => a.deck.sort_order - b.deck.sort_order);
  const words = decks.reduce((sum, d) => sum + d.words, 0);
  const rows = decks.map(d => el('tr', { class: 'click', onclick: () => { location.hash = '#/deck/' + d.deck.code; } },
    el('td', { class: 'code' }, d.deck.code),
    el('td', {}, d.deck.name, ' ', el('span', { class: 'muted' }, d.deck.name_en || '')),
    el('td', { class: 'muted' }, d.deck.language),
    el('td', { class: 'muted' }, d.deck.exam_tag || d.deck.level || '—'),
    el('td', { class: 'num' }, d.words),
    el('td', { class: 'num muted' }, 'v' + d.deck.version),
    el('td', {}, d.sample ? el('span', { class: 'tag warn' }, 'dữ liệu mẫu') : null,
      d.deck.retired ? el('span', { class: 'tag' }, 'đang ẩn') : null)));
  show(
    el('div', { class: 'head' }, el('h1', {}, 'Tất cả bộ từ'), el('span', { class: 'meta' }, decks.length + ' bộ · ' + words + ' từ')),
    prStrip(state.pull_request),
    el('div', { class: 'body' },
      el('div', { class: 'sheet overview' }, el('table', {},
        el('thead', {}, el('tr', {}, ['Mã', 'Tên', 'Ngôn ngữ', 'Cấp độ', 'Số từ', 'Phiên bản', ''].map((h, i) => el('th', { class: i === 4 || i === 5 ? 'num' : null }, h)))),
        el('tbody', {}, rows))),
      el('p', { class: 'hint' }, 'Đề thi chưa sửa được ở đây, vẫn sửa content-data/exams.json như cũ')));
}

async function deckPage(code) {
  show(el('p', { class: 'muted pad' }, 'Đang tải'));
  const state = await loadState();
  let sha = state.sha;
  let file;
  if (code) {
    const data = await api('/decks/' + code);
    sha = data.sha;
    file = data.deck;
  } else {
    const order = Math.max(0, ...state.decks.map(d => d.deck.sort_order)) + 1;
    file = {
      deck: { code: '', version: 1, name: '', name_en: '', description: null, language: 'en', icon: null,
        level: 'A1', exam_tag: null, sort_order: order, retired: null },
      source: '', words: [],
    };
  }
  renderEditor(code, sha, file, state, null);
}

function renderEditor(code, sha, file, state, saved) {
  const meta = { ...file.deck };
  let source = file.source || '';
  const originals = new Map(file.words.map(w => [w.uid, w]));
  let rows = file.words.map(w => ({ word: { ...w }, deleted: false }));
  let filter = '';
  let metaChanged = false;

  const status = row => {
    if (row.deleted) return 'deleted';
    if (!row.word.uid) return 'added';
    const before = originals.get(row.word.uid);
    return COLUMNS.some(c => (before[c] || '') !== (row.word[c] || '')) ? 'edited' : '';
  };

  const counts = el('div', { class: 'counts' });
  const saveButton = el('button', { class: 'primary', onclick: () => save() }, 'Lưu');
  const refresh = () => {
    const c = { added: 0, edited: 0, deleted: 0 };
    rows.forEach(r => { const s = status(r); if (s) c[s]++; });
    const total = c.added + c.edited + c.deleted;
    counts.replaceChildren(...[el('span', {}, rows.filter(r => !r.deleted).length + ' từ'),
      c.added ? el('span', { class: 'add' }, '+' + c.added) : null,
      c.edited ? el('span', { class: 'edit' }, '~' + c.edited) : null,
      c.deleted ? el('span', { class: 'del' }, '−' + c.deleted) : null].filter(Boolean));
    dirty = total > 0 || metaChanged;
    saveButton.disabled = !dirty;
    saveButton.textContent = !dirty ? 'Lưu' : total ? 'Lưu ' + total + ' thay đổi' : 'Lưu thông tin bộ';
  };
  const touchMeta = () => { metaChanged = true; refresh(); };

  // Thông tin bộ
  const input = (key, attrs = {}) => el('input', { value: meta[key] ?? '', ...attrs,
    oninput: e => { meta[key] = e.target.value || null; touchMeta(); } });
  const select = (key, options) => el('select', { onchange: e => { meta[key] = e.target.value || null; touchMeta(); } },
    options.map(([value, label]) => el('option', { value, selected: (meta[key] || '') === value ? true : null }, label)));
  const fields = el('div', { class: 'fields' },
    code ? null : el('label', {}, 'Mã bộ', input('code', { placeholder: 'T16', maxlength: 4 })),
    el('label', {}, 'Tên', input('name')),
    el('label', {}, 'Tên tiếng Anh', input('name_en')),
    el('label', { class: 'wide' }, 'Mô tả', input('description')),
    el('label', {}, 'Ngôn ngữ', select('language', state.languages.map(l => [l.code, l.name_vi]))),
    el('label', {}, 'Cấp độ', select('level', LEVELS.map(l => [l, l || 'Không']))),
    el('label', {}, 'Kỳ thi', select('exam_tag', EXAM_TAGS.map(t => [t, t || 'Không']))),
    el('label', {}, 'Icon trong app', input('icon', { placeholder: 'tên trong TopicArt' })),
    el('label', {}, 'Thứ tự', el('input', { type: 'number', value: meta.sort_order,
      oninput: e => { meta.sort_order = Number(e.target.value); touchMeta(); } })),
    el('label', { class: 'wide' }, 'Nguồn', el('input', { value: source, oninput: e => { source = e.target.value; touchMeta(); } })),
    el('label', { class: 'check' }, el('input', { type: 'checkbox', checked: meta.retired,
      onchange: e => { meta.retired = e.target.checked || null; touchMeta(); } }), 'Ẩn bộ này trong app'));

  // Bảng từ
  const tbody = el('tbody');
  const renderRows = () => {
    const needle = filter.trim().toLowerCase();
    tbody.replaceChildren(...rows
      .filter(r => !needle || [r.word.uid, ...COLUMNS.map(c => r.word[c])].some(v => (v || '').toLowerCase().includes(needle)))
      .map(row => {
        const mark = el('td', { class: 'mark', 'aria-label': status(row) || 'không đổi' }, MARKS[status(row)] || '');
        const tr = el('tr', { class: status(row) },
          mark,
          el('td', { class: 'uid' }, row.word.uid || 'mới'),
          COLUMNS.map(c => el('td', { class: c }, el('input', {
            value: row.word[c] ?? '', disabled: row.deleted, 'aria-label': LABELS[c],
            oninput: e => { row.word[c] = e.target.value; tr.className = status(row); mark.textContent = MARKS[status(row)] || ''; refresh(); },
          }))),
          el('td', { class: 'act' }, el('button', {
            class: 'quiet', title: row.deleted ? 'Hoàn tác' : 'Xóa từ', 'aria-label': row.deleted ? 'Hoàn tác' : 'Xóa từ',
            onclick: () => {
              if (!row.word.uid) rows = rows.filter(r => r !== row); else row.deleted = !row.deleted;
              renderRows();
            },
          }, icon(row.deleted ? 'undo' : 'trash'))));
        return tr;
      }));
    refresh();
  };

  const notices = el('div');
  if (saved) notices.append(savedNotice(saved));

  const fileInput = el('input', { type: 'file', accept: '.csv,text/csv', hidden: true, onchange: async e => {
    const chosen = e.target.files[0];
    e.target.value = '';
    if (!chosen) return;
    try {
      const parsed = await api('/csv', { method: 'POST', headers: { ...WRITE, 'Content-Type': 'text/csv' }, body: await chosen.text() });
      const kept = new Set(parsed.words.filter(w => w.uid).map(w => w.uid));
      const unknown = parsed.words.filter(w => w.uid && !originals.has(w.uid)).map(w => w.uid);
      if (unknown.length) throw new ApiError(400, ['CSV có uid không thuộc bộ này: ' + unknown.slice(0, 10).join(', ')]);
      rows = parsed.words.map(w => ({ word: { ...w }, deleted: false }))
        .concat(file.words.filter(w => !kept.has(w.uid)).map(w => ({ word: { ...w }, deleted: true })));
      notices.replaceChildren(el('div', { class: 'notice' }, 'Đã đọc ' + chosen.name + ', chưa lưu gì. Xem các dòng có dấu ở lề trái rồi bấm Lưu.'));
      renderRows();
    } catch (err) {
      notices.replaceChildren(errorNotice(err.errors || [String(err)]));
    }
  } });

  async function save() {
    const deckCode = code || (meta.code || '').trim().toUpperCase();
    if (!/^[A-Z][0-9]{2,3}$/.test(deckCode)) {
      notices.replaceChildren(errorNotice(['Mã bộ có dạng một chữ hoa và 2–3 chữ số, ví dụ T16']));
      return;
    }
    saveButton.disabled = true;
    saveButton.textContent = 'Đang lưu';
    const words = rows.filter(r => !r.deleted).map(r => {
      const w = { uid: r.word.uid || null };
      COLUMNS.forEach(c => { w[c] = r.word[c] || null; });
      return w;
    });
    try {
      const result = await api('/decks/' + deckCode, {
        method: 'PUT', headers: { ...WRITE, 'Content-Type': 'application/json' },
        body: JSON.stringify({ sha, deck: { ...meta, code: deckCode }, source, words }),
      });
      dirty = false;
      if (!code) history.replaceState(null, '', '#/deck/' + deckCode);
      currentHash = location.hash;
      const fresh = await loadState();
      const data = await api('/decks/' + deckCode);
      renderEditor(deckCode, data.sha, data.deck, fresh, result);
    } catch (err) {
      notices.replaceChildren(errorNotice(err.errors || [String(err)]));
      if (err.status === 409) {
        notices.append(el('div', { class: 'notice notice-row' }, 'Trang này cũ hơn bản trên GitHub',
          el('button', { onclick: () => { dirty = false; route(); } }, 'Tải lại, bỏ thay đổi')));
      }
      refresh();
    }
  }

  show(
    el('div', { class: 'head' },
      el('h1', {}, code ? code + ' · ' + (file.deck.name || '') : 'Bộ mới'),
      code ? el('span', { class: 'meta' }, 'v' + file.deck.version + ' · ' + file.deck.language + (file.deck.level ? ' · ' + file.deck.level : '')) : null,
      el('span', { class: 'spacer' }),
      code ? el('a', { class: 'button', href: 'api/decks/' + code + '/csv' }, icon('download'), 'Xuất CSV') : null,
      el('button', { onclick: () => fileInput.click() }, icon('upload'), 'Nhập CSV'), fileInput,
      saveButton),
    prStrip(state.pull_request),
    notices,
    el('div', { class: 'body' },
      el('section', { class: 'section' }, el('div', { class: 'section-head' }, el('h2', {}, 'Thông tin bộ')), fields),
      el('section', { class: 'section' },
        el('div', { class: 'section-head' }, el('h2', {}, 'Từ vựng'), counts, el('span', { class: 'spacer' }),
          el('label', { class: 'search', style: 'width:240px' }, icon('search'),
            el('input', { placeholder: 'Tìm từ', 'aria-label': 'Tìm từ', oninput: e => { filter = e.target.value; renderRows(); } })),
          el('button', { onclick: () => {
            rows.push({ word: { uid: null }, deleted: false });
            filter = '';
            renderRows();
            const first = tbody.querySelector('tr:last-child td.term input');
            if (first) first.focus();
          } }, icon('plus'), 'Thêm từ')),
        el('div', { class: 'sheet' }, el('table', { class: 'words' },
          el('colgroup', {}, el('col', { class: 'c-mark' }), el('col', { class: 'c-uid' }), COLUMNS.map(c => el('col', { class: 'c-' + c })), el('col', { class: 'c-act' })),
          el('thead', {}, el('tr', {}, el('th', { class: 'mark' }), el('th', {}, 'uid'), COLUMNS.map(c => el('th', {}, LABELS[c])), el('th'))),
          tbody)),
        el('p', { class: 'hint' }, 'CSV cần đủ cột uid, term, reading, pos, meaning, example, example_translation. ',
          'Từ mới để trống uid; dòng không có trong CSV sẽ bị xóa. Lưu từ Excel bằng kiểu CSV UTF-8.'))));
  renderRows();
}

function savedNotice(result) {
  const number = (result.pull_request.match(/\/pull\/(\d+)/) || [])[1];
  const kind = line => ({ '+': 'add', '~': 'edit', '-': 'del' }[line[0]] || '');
  return el('div', { class: 'notice' },
    el('div', { class: 'notice-row' }, el('strong', {}, 'Đã lưu, phiên bản ' + result.version),
      el('a', { href: result.pull_request, target: '_blank', rel: 'noopener' }, 'Xem PR #' + number)),
    result.changes.length
      ? el('ul', { class: 'marks' }, result.changes.map(c => el('li', { class: kind(c) }, c.replace(/^-/, '−'))))
      : el('div', { class: 'muted' }, 'Chỉ đổi thông tin bộ'),
    result.warnings.length ? el('ul', {}, result.warnings.map(w => el('li', { class: 'muted' }, 'Xem lại: ' + w))) : null);
}

route();
