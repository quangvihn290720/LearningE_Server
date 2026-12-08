'use strict';

// Yêu cầu ghi phải có header này (AdminGuard); trang khác không tự đặt được.
const WRITE = { 'X-Requested-With': 'learninge-admin' };
const LEVELS = [['', 'Không'], ['A1', 'A1'], ['A2', 'A2'], ['B1', 'B1']];
const DECK_EXAM_TAGS = [['', 'Không'], ['TOEIC', 'TOEIC'], ['IELTS', 'IELTS'], ['APTIS', 'APTIS']];
const EXAM_TAGS = [['TOEIC', 'TOEIC'], ['IELTS', 'IELTS'], ['APTIS', 'APTIS']];
const LETTERS = ['A', 'B', 'C', 'D'];
const MAX_CSV_BYTES = 250 * 1024;
const MARKS = { '+': '+', '~': '~', '-': '−' };
const KIND_CLASS = { '+': 'add', '~': 'edit', '-': 'del' };
// Tên trường trong thông báo lỗi của server, đổi sang lời thường.
const FIELD_WORDS = {
  example_translation: 'dịch câu ví dụ', term: 'từ', meaning: 'nghĩa', reading: 'phiên âm', pos: 'từ loại',
  example: 'câu ví dụ', name: 'tên', source: 'nguồn', description: 'mô tả', title: 'tên đề', question: 'câu hỏi',
  explanation: 'giải thích', part_label: 'phần', passage: 'đoạn văn', exam_tag: 'kỳ thi',
  duration_sec: 'thời gian (giây)', correct_index: 'đáp án đúng', level: 'cấp độ',
};

// Đường vẽ lấy từ bộ icon lucide (ISC).
const ICONS = {
  search: '<circle cx="11" cy="11" r="8"/><path d="m21 21-4.3-4.3"/>',
  plus: '<path d="M5 12h14"/><path d="M12 5v14"/>',
  download: '<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><path d="m7 10 5 5 5-5"/><path d="M12 15V3"/>',
  upload: '<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><path d="m17 8-5-5-5 5"/><path d="M12 3v12"/>',
  trash: '<path d="M3 6h18"/><path d="M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6"/><path d="M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2"/>',
  edit: '<path d="M12 20h9"/><path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4Z"/>',
  x: '<path d="M18 6 6 18"/><path d="m6 6 12 12"/>',
  back: '<path d="m15 18-6-6 6-6"/>',
  send: '<path d="m22 2-7 20-4-9-9-4Z"/><path d="M22 2 11 13"/>',
  book: '<path d="M4 19.5v-15A2.5 2.5 0 0 1 6.5 2H20v20H6.5a2.5 2.5 0 0 1 0-5H20"/>',
  list: '<path d="M8 6h13"/><path d="M8 12h13"/><path d="M8 18h13"/><path d="M3 6h.01"/><path d="M3 12h.01"/><path d="M3 18h.01"/>',
  settings: '<path d="M12 20a8 8 0 1 0 0-16 8 8 0 0 0 0 16Z"/><path d="M12 14a2 2 0 1 0 0-4 2 2 0 0 0 0 4Z"/>',
};

const view = document.getElementById('view');
const dialog = document.getElementById('dialog');
const confirmBox = document.getElementById('confirm');
const toastBox = document.getElementById('toast');
const publishBox = document.getElementById('publish');

let state = null;          // /api/state: bộ, đề, ngôn ngữ, commit đang đọc
let wordIndex = null;      // /api/index: mọi từ, để tìm
let status = null;         // /api/status: thay đổi đang chờ, lần đưa lên gần nhất
let statusTimer = null;
let publishWanted = false; // đã bấm "Đưa lên app" khi kiểm tra tự động chưa xong
let leaveGuard = null;     // trang tạo mới: hỏi trước khi bỏ dở
let currentHash = null;
let current = null;       // bộ hoặc đề đang mở: { code, sha, file | exam }
let statusAt = 0;

// ---------- Tiện ích ----------

class ApiError extends Error {
  constructor(status, errors, body) {
    super(errors.join('\n'));
    this.status = status;
    this.errors = errors;
    this.body = body;
  }
}

async function api(path, options = {}) {
  let response;
  try {
    response = await fetch('api' + path, options);
  } catch (e) {
    throw new ApiError(0, ['Không kết nối được server. Kiểm tra mạng rồi thử lại.']);
  }
  const text = await response.text();
  let body = null;
  try { body = text ? JSON.parse(text) : null; } catch (e) { body = null; }
  if (response.status === 401 && path !== '/login') {
    location.replace('/login.html');
    throw new ApiError(401, ['Phiên đăng nhập đã hết, đăng nhập lại']);
  }
  if (!response.ok) {
    const errors = body && body.errors ? body.errors : [fallbackError(response.status)];
    throw new ApiError(response.status, errors, body);
  }
  return body;
}

function fallbackError(code) {
  if (code === 413) return 'Tệp lớn quá. Chia thành nhiều tệp nhỏ hơn.';
  if (code === 403) return 'Yêu cầu bị từ chối. Tải lại trang rồi thử lại.';
  if (code >= 500) return 'Server đang bận hoặc đang khởi động lại. Thử lại sau ít phút.';
  return 'Có lỗi (mã ' + code + '). Thử lại hoặc tải lại trang.';
}

const friendly = text => String(text).replace(
  /\b(example_translation|term|meaning|reading|pos|example|name|source|description|title|question|explanation|part_label|passage|exam_tag|duration_sec|correct_index|level)\b/g,
  m => FIELD_WORDS[m]);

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
  for (const child of children.flat(3)) {
    if (child === null || child === undefined || child === false) continue;
    node.append(child instanceof Node ? child : document.createTextNode(String(child)));
  }
  return node;
}

const put = (node, ...kids) => node.replaceChildren(...kids.flat(3).filter(k => k !== null && k !== undefined && k !== false));
const show = (...nodes) => { view.replaceChildren(...nodes.flat().filter(Boolean)); window.scrollTo(0, 0); };
const fold = text => (text || '').normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/đ/g, 'd').toLowerCase();
const blank = v => v === null || v === undefined || String(v).trim() === '';
const clean = v => (blank(v) ? null : String(v).trim());
const languageName = code => ((state.languages.find(l => l.code === code) || {}).name_vi || code);

/** Khung báo lỗi; {@code detail} là chi tiết kỹ thuật, gấp lại. */
function errorNotice(errors, title = 'Chưa lưu được', detail = null, translate = true) {
  return el('div', { class: 'notice error', role: 'alert' }, el('strong', {}, title),
    el('ul', {}, errors.slice(0, 60).map(e => el('li', {}, translate ? friendly(e) : e))),
    errors.length > 60 ? el('p', { class: 'small muted' }, 'và ' + (errors.length - 60) + ' lỗi khác') : null,
    detail ? el('details', {}, el('summary', {}, 'Chi tiết kỹ thuật'), detail) : null);
}

function failure(e, title) {
  const notice = errorNotice(e.errors || [String(e)], title, e.body && e.body.detail);
  if (e.status === 409 && !(e.body && e.body.checks)) {
    notice.append(el('div', { class: 'notice-row', style: 'margin-top:8px' },
      el('button', { type: 'button', onclick: () => { closeDialog(); reloadAll(); } }, 'Tải lại để xem bản mới')));
  }
  return notice;
}

let toastTimer = null;
function toast(message, sub) {
  put(toastBox, el('strong', {}, message), sub ? el('span', { class: 'sub' }, sub) : null);
  toastBox.classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => toastBox.classList.remove('show'), 5000);
}

/** Hộp hỏi lại; trả {@code true} khi người dùng đồng ý. */
function ask(title, text, ok, danger = false) {
  return new Promise(resolve => {
    const done = value => { resolve(value); confirmBox.close(); };
    confirmBox.onclose = () => resolve(false);
    confirmBox.replaceChildren(el('div', { class: 'frame' },
      el('div', { class: 'dialog-head' }, el('h2', {}, title)),
      el('div', { class: 'dialog-body' }, el('p', {}, text)),
      el('div', { class: 'dialog-foot' }, el('span', { class: 'spacer' }),
        el('button', { type: 'button', onclick: () => done(false) }, 'Thôi'),
        el('button', { type: 'button', class: 'primary' + (danger ? ' danger' : ''), onclick: () => done(true) }, ok))));
    confirmBox.showModal();
    confirmBox.querySelector('.primary').focus();
  });
}

function openDialog(content, wide = false) {
  dialog.className = 'dialog' + (wide ? ' wide' : '');
  dialog.replaceChildren(content);
  if (!dialog.open) dialog.showModal();
}
function closeDialog() { if (dialog.open) dialog.close(); }

function dialogFrame(title, body, foot, onsubmit) {
  const head = el('div', { class: 'dialog-head' }, el('h2', {}, title), el('span', { class: 'spacer' }),
    el('button', { type: 'button', class: 'quiet icon-only', 'aria-label': 'Đóng', onclick: closeDialog }, icon('x')));
  if (!onsubmit) return el('div', { class: 'frame' }, head, body, foot);
  return el('form', { novalidate: true, onsubmit: e => { e.preventDefault(); onsubmit(); } }, head, body, foot);
}

function busy(button, label) {
  const before = button.textContent;
  button.disabled = true;
  button.classList.add('busy');
  button.textContent = label;
  return () => { button.disabled = false; button.classList.remove('busy'); button.textContent = before; };
}

function field(label, control, { required = false, hint = null, wide = false } = {}) {
  return el('label', { class: 'field' + (wide ? ' wide' : '') }, el('span', { class: required ? 'req' : null }, label),
    control, hint ? el('span', { class: 'hint' }, hint) : null);
}

/** Ô nhập gắn thẳng vào {@code target[key]}. */
function bound(target, key, attrs = {}, onchange = null) {
  const tag = attrs.rows ? 'textarea' : 'input';
  const control = el(tag, { ...attrs, oninput: e => { target[key] = e.target.value; if (onchange) onchange(); } });
  control.value = target[key] ?? '';
  return control;
}

function choose(target, key, options, onchange = null) {
  return el('select', { onchange: e => { target[key] = e.target.value || null; if (onchange) onchange(); } },
    options.map(([value, label]) => el('option', { value, selected: (target[key] || '') === value ? true : null }, label)));
}

function download(name, href, label) {
  return el('a', { class: 'button', href, download: name }, icon('download'), label);
}

// ---------- Đăng xuất, rời trang ----------

document.getElementById('logout').addEventListener('click', async () => {
  if (leaveGuard && leaveGuard() && !confirm('Bạn đang nhập dở. Vẫn đăng xuất?')) return;
  await fetch('api/logout', { method: 'POST', headers: WRITE });
  location.replace('/login.html');
});

window.addEventListener('beforeunload', event => {
  if (leaveGuard && leaveGuard()) { event.preventDefault(); event.returnValue = ''; }
});

// Quay lại tab này (có thể đã đưa lên từ máy khác): xem lại trạng thái, không quá 10 giây một lần.
window.addEventListener('focus', () => { if (Date.now() - statusAt > 10000) refreshStatus(); });

window.addEventListener('hashchange', () => {
  if (leaveGuard && leaveGuard() && !confirm('Bỏ những gì đang nhập ở trang này?')) {
    history.replaceState(null, '', currentHash);
    return;
  }
  route();
});

// ---------- Thanh "Đưa lên app" ----------

async function refreshStatus() {
  clearTimeout(statusTimer);
  statusAt = Date.now();
  try {
    status = await api('/status');
  } catch (e) {
    status = { error: e.errors ? e.errors[0] : String(e) };
  }
  const pending = status.pending;
  if (publishWanted && pending && pending.checks === 'success') {
    publishWanted = false;
    await publishNow();
    return;
  }
  if (publishWanted && (!pending || pending.checks === 'failure')) publishWanted = false;
  renderPublish();
  const waiting = (pending && ['pending', 'none'].includes(pending.checks))
    || (!pending && status.published && status.published.live === false);
  if (waiting) statusTimer = setTimeout(refreshStatus, pending ? 15000 : 30000);
}

function renderPublish() {
  const line = (dot, title, detail, extra) => el('div', { class: 'state' }, el('span', { class: 'dot ' + dot }),
    // Lý do xấu (kiểm tra lỗi, xung đột) luôn hiện, kể cả trên màn hẹp.
    el('div', {}, el('div', { class: 'title' }, title), detail ? el('div', { class: 'detail' + (dot === 'bad' ? ' keep' : '') }, detail) : null, extra));
  const button = el('button', { type: 'button', class: 'primary big', onclick: publish }, icon('send'), 'Đưa lên app');
  if (!status) {
    publishBox.replaceChildren(line('wait', 'Đang xem có gì chờ đưa lên…'), button);
    button.disabled = true;
    return;
  }
  if (status.error) {
    button.disabled = true;
    publishBox.replaceChildren(line('bad', 'Không xem được trạng thái', friendly(status.error)),
      el('button', { type: 'button', onclick: refreshStatus }, 'Thử lại'), button);
    return;
  }
  const pending = status.pending;
  if (pending) {
    const changes = pending.changes || [];
    const title = changes.length ? changes.length + ' lần lưu đang chờ đưa lên app' : 'Có thay đổi đang chờ đưa lên app';
    const list = el('details', {}, el('summary', {}, 'Xem các thay đổi'),
      el('ul', {}, changes.map(c => el('li', {}, c)),
        el('li', {}, el('a', { href: pending.url, target: '_blank', rel: 'noopener' }, 'Mở PR #' + pending.number + ' trên GitHub'))));
    let dot = 'wait';
    let detail = 'Đang kiểm tra tự động, khoảng 3 phút.';
    if (pending.checks === 'success') { dot = 'ready'; detail = 'Đã kiểm tra xong. Bấm "Đưa lên app" để người học nhận được.'; }
    if (pending.checks === 'failure') { dot = 'bad'; detail = 'Kiểm tra tự động báo lỗi nên chưa đưa lên được. Mở PR để xem chi tiết.'; }
    if (pending.mergeable === false) { dot = 'bad'; detail = 'Thay đổi đang xung đột với bản chính, cần người quản trị sửa trên GitHub.'; }
    if (publishWanted) { detail = 'Sẽ tự đưa lên ngay khi kiểm tra xong.'; button.lastChild.textContent = 'Đang chờ kiểm tra…'; }
    button.disabled = pending.checks === 'failure' || pending.mergeable === false || publishWanted;
    publishBox.replaceChildren(line(dot, title, detail, list), button);
    return;
  }
  button.disabled = true;
  button.title = 'Chưa có thay đổi nào để đưa lên';
  const published = status.published;
  if (published && published.live === false) {
    publishBox.replaceChildren(line('wait', 'Đã đưa lên, server đang cập nhật',
      'Khoảng 10 phút nữa người học sẽ nhận được, khi mở lại app.'), button);
  } else {
    publishBox.replaceChildren(line('ok', 'Không có thay đổi nào đang chờ',
      published ? 'Lần đưa lên gần nhất: ' + when(published.merged_at) + '. App nhận nội dung mới khi được mở lại.'
        : 'Mỗi lần bấm Lưu sẽ chờ ở đây, rồi bấm "Đưa lên app" để người học nhận được.'), button);
  }
}

function when(iso) {
  if (!iso) return 'không rõ';
  return new Date(iso).toLocaleString('vi-VN', { dateStyle: 'short', timeStyle: 'short' });
}

async function publish() {
  const pending = status && status.pending;
  if (!pending) return;
  const count = (pending.changes || []).length;
  const ok = await ask('Đưa lên app?', (count ? count + ' lần lưu' : 'Các thay đổi') + ' sẽ được gộp vào bản chính. '
    + 'Server tự cập nhật trong khoảng 10 phút, người học nhận được khi mở lại app.', 'Đưa lên app');
  if (!ok) return;
  if (pending.checks !== 'success') {
    publishWanted = true;
    renderPublish();
    refreshStatus();
    return;
  }
  await publishNow();
}

async function publishNow() {
  try {
    const result = await api('/publish', { method: 'POST', headers: WRITE });
    toast('Đã đưa lên app (PR #' + result.number + ')', 'Server tự cập nhật trong khoảng 10 phút.');
    // Nhánh admin đã gộp và xóa nên nội dung giờ đọc từ bản chính, cùng nội dung nhưng khác mã commit. Chỉ cập nhật
    // mã commit: không vẽ lại trang hay đóng khung đang mở, vì có thể đang nhập dở.
    await syncAfterPublish();
    await refreshStatus();
  } catch (e) {
    if (e.body && e.body.checks && e.body.checks !== 'failure') publishWanted = true;
    else toast('Chưa đưa lên được', friendly((e.errors || [String(e)])[0]));
    await refreshStatus();
  }
}

async function syncAfterPublish() {
  try {
    await loadState();
    wordIndex = null;
    if (current) {
      const data = await api((current.exam ? '/exams/' : '/decks/') + current.code);
      current.sha = data.sha;
    }
  } catch (e) {
    // Lần lưu sau sẽ báo "tải lại" nếu mã commit vẫn cũ.
  }
}

// ---------- Định tuyến ----------

async function loadState() {
  state = await api('/state');
  document.getElementById('user').textContent = state.user || '';
  document.getElementById('count-decks').textContent = state.decks.length;
  document.getElementById('count-exams').textContent = state.exams.length;
}

async function reloadAll() {
  state = null;
  wordIndex = null;
  await route();
  refreshStatus();
}

async function route() {
  leaveGuard = null;
  current = null;
  closeDialog();
  const hash = location.hash || '#/decks';
  currentHash = hash;
  const exams = hash.startsWith('#/exams');
  document.getElementById('tab-decks').classList.toggle('active', !exams);
  document.getElementById('tab-exams').classList.toggle('active', exams);
  let match;
  try {
    if (!state) await loadState();
    if (hash === '#/decks/new') newDeckPage();
    else if ((match = hash.match(/^#\/decks\/([A-Z][0-9]{2,3})(?:\/([A-Z][0-9]{2,3}-[0-9]{4}))?$/))) await deckPage(match[1], match[2]);
    else if (hash === '#/exams') examsPage();
    else if (hash === '#/exams/new') newExamPage();
    else if ((match = hash.match(/^#\/exams\/([A-Z][0-9]{2,3})$/))) await examPage(match[1]);
    else decksPage();
  } catch (e) {
    if (e.status === 401) return;
    show(failure(e, e.status === 404 ? 'Không tìm thấy' : 'Không tải được trang'),
      el('div', { class: 'actions' }, el('button', { type: 'button', onclick: reloadAll }, 'Thử lại'),
        el('a', { class: 'button', href: exams ? '#/exams' : '#/decks' }, exams ? 'Về danh sách đề' : 'Về danh sách bộ')));
  }
}

function pageHead({ back = null, title, code = null, badges = [], meta = null, lead = null, actions = [] }) {
  return el('div', { class: 'page-head' },
    el('div', { class: 'text' },
      back ? el('a', { class: 'back', href: back.href }, icon('back'), back.label) : null,
      el('div', { class: 'title-row' }, code ? el('span', { class: 'code' }, code) : null, el('h1', {}, title), badges),
      meta ? el('div', { class: 'meta' }, meta) : null,
      lead ? el('p', { class: 'lead' }, lead) : null),
    actions.length ? el('div', { class: 'actions' }, actions) : null);
}

function empty(iconName, title, text, ...actions) {
  return el('div', { class: 'empty' }, el('div', { class: 'big-icon' }, icon(iconName)), el('h2', {}, title),
    el('p', { class: 'muted' }, text), actions.length ? el('div', { class: 'actions' }, actions) : null);
}

function searchBox(placeholder, oninput) {
  const input = el('input', { type: 'search', placeholder, 'aria-label': placeholder, autocomplete: 'off', oninput });
  return [el('label', { class: 'search' }, icon('search'), input), input];
}

// ---------- Bộ từ: danh sách ----------

function deckGroup(code) {
  if (code.startsWith('T')) return 'Chủ đề';
  if (code.startsWith('X')) return 'Luyện thi';
  return 'Ngôn ngữ khác';
}

function decksPage() {
  const decks = [...state.decks].sort((a, b) => a.deck.sort_order - b.deck.sort_order);
  const list = el('div');
  const [box, input] = searchBox('Tìm bộ, từ hoặc nghĩa', () => render());
  const render = () => {
    const needle = fold(input.value.trim());
    const matched = decks.filter(d => !needle || fold(d.deck.code + ' ' + d.deck.name + ' ' + (d.deck.name_en || '')).includes(needle));
    const nodes = [];
    let previous = null;
    let cards = null;
    for (const d of matched) {
      const g = deckGroup(d.deck.code);
      if (g !== previous) { nodes.push(el('div', { class: 'group-label' }, g)); cards = el('div', { class: 'cards' }); nodes.push(cards); previous = g; }
      cards.append(deckCard(d));
    }
    if (needle) {
      if (!wordIndex) {
        api('/index').then(i => { wordIndex = i; render(); }).catch(() => {});
      } else {
        const hits = [];
        for (const d of wordIndex.decks) {
          for (const [uid, term, meaning] of d.words) {
            if (hits.length < 30 && (fold(term).includes(needle) || fold(meaning).includes(needle))) hits.push({ code: d.code, uid, term, meaning });
          }
        }
        if (hits.length) {
          nodes.push(el('div', { class: 'group-label' }, 'Từ khớp'), el('div', { class: 'word-hits' }, hits.map(h =>
            el('a', { href: '#/decks/' + h.code + '/' + h.uid }, el('span', { class: 'code' }, h.code),
              el('span', {}, el('strong', {}, h.term), ' ', el('span', { class: 'muted' }, h.meaning))))));
        }
      }
    }
    if (!nodes.length) {
      nodes.push(decks.length ? empty('search', 'Không tìm thấy', 'Thử gõ từ khác, không cần dấu.')
        : empty('book', 'Chưa có bộ từ nào', 'Tạo bộ đầu tiên, rồi thêm từ bằng biểu mẫu hoặc tệp CSV.',
          el('a', { class: 'button primary big', href: '#/decks/new' }, icon('plus'), 'Thêm bộ mới')));
    }
    list.replaceChildren(...nodes);
  };
  show(pageHead({
    title: 'Bộ từ',
    lead: 'Mỗi bộ là một bài học trong app. Thẻ ghi nhớ và câu đố của app được tạo từ các từ trong bộ.',
    actions: [el('a', { class: 'button primary big', href: '#/decks/new' }, icon('plus'), 'Thêm bộ mới')],
  }), el('div', { class: 'toolbar' }, box), list);
  render();
}

function deckCard(d) {
  const deck = d.deck;
  return el('a', { class: 'card' + (deck.retired ? ' retired' : ''), href: '#/decks/' + deck.code },
    el('div', { class: 'title-row' }, el('span', { class: 'code' }, deck.code)),
    el('div', { class: 'name' }, deck.name),
    el('div', { class: 'sub' }, [d.words + ' từ', languageName(deck.language), deck.exam_tag || deck.level].filter(Boolean).join(' · ')),
    el('div', { class: 'badges' }, d.sample ? el('span', { class: 'badge warn' }, 'Dữ liệu mẫu') : null,
      deck.retired ? el('span', { class: 'badge off' }, 'Đang ẩn') : null));
}

// ---------- Bộ từ: một bộ ----------

async function deckPage(code, focusUid) {
  const data = await api('/decks/' + code);
  const ctx = { code, sha: data.sha, file: data.deck };
  renderDeck(ctx, focusUid);
  if (focusUid) {
    const word = ctx.file.words.find(w => w.uid === focusUid);
    if (word) wordDialog(ctx, word);
  }
}

function renderDeck(ctx, flashUid = null, notice = null) {
  current = ctx;
  const { deck, words } = ctx.file;
  const summary = state.decks.find(d => d.deck.code === ctx.code);
  const tbody = el('tbody');
  const [box, input] = searchBox('Tìm trong bộ này', () => rows());
  const rows = () => {
    const needle = fold(input.value.trim());
    const shown = words.filter(w => !needle || fold(w.term + ' ' + w.meaning + ' ' + (w.reading || '')).includes(needle));
    tbody.replaceChildren(...shown.map(w => el('tr', {
      class: w.uid === flashUid ? 'flash' : null, tabindex: 0, title: 'Bấm để sửa',
      onclick: () => wordDialog(ctx, w), onkeydown: e => { if (e.key === 'Enter') wordDialog(ctx, w); },
    },
    el('td', {}, el('div', { class: 'term' }, w.term), w.reading ? el('div', { class: 'reading' }, w.reading) : null),
    el('td', {}, w.meaning, w.pos ? el('div', { class: 'small muted' }, w.pos) : null),
    el('td', { class: 'col-example example' }, w.example || '', w.example_translation ? el('span', { class: 'tr' }, w.example_translation) : null),
    el('td', { class: 'row-actions' },
      el('button', { type: 'button', class: 'quiet icon-only', title: 'Sửa', 'aria-label': 'Sửa ' + w.term,
        onclick: e => { e.stopPropagation(); wordDialog(ctx, w); } }, icon('edit')),
      el('button', { type: 'button', class: 'quiet icon-only danger', title: 'Xóa', 'aria-label': 'Xóa ' + w.term,
        onclick: e => { e.stopPropagation(); deleteWord(ctx, w); } }, icon('trash'))))));
    if (!shown.length && words.length) tbody.replaceChildren(el('tr', {}, el('td', { colspan: 4, class: 'muted' }, 'Không có từ nào khớp.')));
  };
  show(
    pageHead({
      back: { href: '#/decks', label: 'Bộ từ' }, code: deck.code, title: deck.name,
      badges: [summary && summary.sample ? el('span', { class: 'badge warn' }, 'Dữ liệu mẫu') : null,
        deck.retired ? el('span', { class: 'badge off' }, 'Đang ẩn trong app') : null],
      meta: [words.length + ' từ', languageName(deck.language), deck.exam_tag || deck.level, 'phiên bản ' + deck.version].filter(Boolean).join(' · '),
      actions: [
        el('button', { type: 'button', class: 'primary big', onclick: () => wordDialog(ctx, null) }, icon('plus'), 'Thêm từ'),
        el('button', { type: 'button', class: 'big', onclick: () => csvDialog({ kind: 'deck', ctx }) }, icon('upload'), 'Nhập từ CSV'),
        download(deck.code + '.csv', 'api/decks/' + deck.code + '/csv', 'Tải CSV'),
        el('button', { type: 'button', onclick: () => deckInfoDialog(ctx) }, icon('settings'), 'Thông tin bộ'),
      ],
    }),
    notice,
    summary && summary.sample ? el('div', { class: 'notice info' }, 'Bộ này đang là dữ liệu mẫu, chờ bản chính thức. Khi thay bằng bản thật, nhớ đổi "Nguồn" trong Thông tin bộ.') : null,
    words.length ? [el('div', { class: 'toolbar' }, box),
      el('div', { class: 'sheet' }, el('table', { class: 'words' },
        el('thead', {}, el('tr', {}, el('th', {}, 'Từ'), el('th', {}, 'Nghĩa'), el('th', { class: 'col-example' }, 'Câu ví dụ'), el('th', {}))),
        tbody))]
      : empty('book', 'Bộ này chưa có từ nào', 'Thêm từng từ bằng biểu mẫu, hoặc nhập cả danh sách từ tệp CSV.',
        el('button', { type: 'button', class: 'primary', onclick: () => wordDialog(ctx, null) }, icon('plus'), 'Thêm từ'),
        el('button', { type: 'button', onclick: () => csvDialog({ kind: 'deck', ctx }) }, icon('upload'), 'Nhập từ CSV')));
  rows();
  const flashed = tbody.querySelector('.flash');
  if (flashed) flashed.scrollIntoView({ block: 'center' });
}

/** Lưu cả bộ (thông tin + danh sách từ) rồi tải lại trang bộ. */
async function saveDeck(ctx, deck, source, words, what) {
  const result = await api('/decks/' + ctx.code, {
    method: 'PUT', headers: { ...WRITE, 'Content-Type': 'application/json' },
    body: JSON.stringify({ sha: ctx.sha, deck, source, words }),
  });
  await afterSave(result, what);
  return result;
}

async function afterSave(result, what) {
  toast('Đã lưu ' + what, 'Thay đổi đang chờ ở thanh "Đưa lên app" (phiên bản ' + result.version + ').');
  await loadState();
  wordIndex = null;
  refreshStatus();
}

function warnings(result) {
  return result.warnings && result.warnings.length
    ? el('div', { class: 'notice warn' }, el('strong', {}, 'Đã lưu, nhưng nên xem lại'), el('ul', {}, result.warnings.map(w => el('li', {}, friendly(w)))))
    : null;
}

async function reloadDeck(ctx, result) {
  const data = await api('/decks/' + ctx.code);
  ctx.sha = data.sha;
  ctx.file = data.deck;
  const added = (result.changes || []).find(c => c.startsWith('+') || c.startsWith('~'));
  renderDeck(ctx, added ? added.split(' ')[1] : null, warnings(result));
}

function wordDialog(ctx, word) {
  const isNew = !word;
  const draft = { term: '', reading: '', pos: '', meaning: '', example: '', example_translation: '', ...(word || {}) };
  const language = state.languages.find(l => l.code === ctx.file.deck.language);
  const posList = [...new Set(ctx.file.words.map(w => w.pos).filter(Boolean))];
  const messages = el('div');
  const term = bound(draft, 'term', { class: 'big', autocomplete: 'off' });
  const body = el('div', { class: 'dialog-body' }, messages, el('div', { class: 'form' },
    field('Từ', term, { required: true }),
    field(language ? language.reading_label : 'Phiên âm', bound(draft, 'reading', { autocomplete: 'off' })),
    field('Nghĩa', bound(draft, 'meaning', { autocomplete: 'off' }), { required: true, wide: true }),
    field('Từ loại', bound(draft, 'pos', { list: 'pos-list', placeholder: 'ví dụ: danh từ' })),
    el('datalist', { id: 'pos-list' }, posList.map(p => el('option', { value: p }))),
    field('Câu ví dụ', bound(draft, 'example', { rows: 2 }), { wide: true }),
    field('Dịch câu ví dụ', bound(draft, 'example_translation', { rows: 2 }), { wide: true })));
  const save = el('button', { type: 'submit', class: 'primary' }, isNew ? 'Thêm vào bộ' : 'Lưu');
  const foot = el('div', { class: 'dialog-foot' },
    isNew ? null : el('button', { type: 'button', class: 'quiet danger', onclick: () => deleteWord(ctx, word) }, icon('trash'), 'Xóa từ'),
    el('span', { class: 'spacer' }), el('button', { type: 'button', onclick: closeDialog }, 'Hủy'), save);
  openDialog(dialogFrame(isNew ? 'Thêm từ vào ' + ctx.code : 'Sửa từ', body, foot, async () => {
    const missing = [blank(draft.term) ? 'Chưa nhập từ' : null, blank(draft.meaning) ? 'Chưa nhập nghĩa' : null].filter(Boolean);
    if (missing.length) { messages.replaceChildren(errorNotice(missing, 'Còn thiếu', null, false)); return; }
    const edited = {
      uid: word ? word.uid : null, term: clean(draft.term), reading: clean(draft.reading), pos: clean(draft.pos),
      meaning: clean(draft.meaning), example: clean(draft.example), example_translation: clean(draft.example_translation),
    };
    const words = isNew ? [...ctx.file.words, edited] : ctx.file.words.map(w => (w.uid === word.uid ? edited : w));
    const done = busy(save, 'Đang lưu…');
    try {
      const result = await saveDeck(ctx, ctx.file.deck, ctx.file.source, words, (isNew ? 'từ mới "' : 'từ "') + edited.term + '"');
      closeDialog();
      await reloadDeck(ctx, result);
    } catch (e) {
      done();
      messages.replaceChildren(failure(e));
    }
  }));
  term.focus();
}

async function deleteWord(ctx, word) {
  closeDialog();
  const ok = await ask('Xóa từ "' + word.term + '"?', 'Từ sẽ không còn trong bộ ' + ctx.code
    + '. Tiến độ cũ của người học vẫn được giữ; muốn có lại thì thêm từ mới.', 'Xóa từ', true);
  if (!ok) return;
  try {
    const result = await saveDeck(ctx, ctx.file.deck, ctx.file.source, ctx.file.words.filter(w => w.uid !== word.uid),
      'việc xóa "' + word.term + '"');
    await reloadDeck(ctx, result);
  } catch (e) {
    renderDeck(ctx, null, failure(e, 'Chưa xóa được'));
  }
}

/** Các ô thông tin bộ, gắn thẳng vào {@code meta}; {@code holder.source} là nguồn. */
function deckInfoForm(meta, holder, isNew) {
  return el('div', {},
    el('div', { class: 'form' },
      isNew ? field('Mã bộ', bound(meta, 'code', { maxlength: 4, autocomplete: 'off' }), { required: true, hint: 'Một chữ hoa và 2–3 chữ số, ví dụ ' + state.next_deck_code + '. Không đổi được sau khi tạo.' }) : null,
      field('Tên bộ', bound(meta, 'name', { maxlength: 50 }), { required: true, hint: 'Tên người học thấy trong app' }),
      field('Tên tiếng Anh', bound(meta, 'name_en', { maxlength: 50 })),
      field('Ngôn ngữ', choose(meta, 'language', state.languages.map(l => [l.code, l.name_vi]))),
      field('Cấp độ', choose(meta, 'level', LEVELS)),
      field('Kỳ thi', choose(meta, 'exam_tag', DECK_EXAM_TAGS), { hint: 'Chỉ chọn nếu là bộ luyện thi' }),
      field('Mô tả', bound(meta, 'description', { maxlength: 200 }), { wide: true })),
    el('details', { class: 'more' }, el('summary', {}, 'Tùy chọn khác'),
      el('div', { class: 'form' },
        field('Nguồn', bound(holder, 'source', { maxlength: 200 }), { required: true, hint: 'Nội dung lấy từ đâu, ví dụ: Tự soạn' }),
        field('Hình trong app', bound(meta, 'icon', { maxlength: 40 }), { hint: 'Tên hình; để trống thì app dùng hình quyển sách' }),
        field('Thứ tự', el('input', { type: 'number', value: meta.sort_order, oninput: e => { meta.sort_order = Number(e.target.value); } }),
          { hint: 'Số nhỏ đứng trước' }))),
    isNew ? null : el('label', { class: 'check', style: 'margin-top:16px' },
      el('input', { type: 'checkbox', checked: meta.retired, onchange: e => { meta.retired = e.target.checked || null; } }),
      'Ẩn bộ này trong app (vẫn giữ tiến độ của người học)'));
}

function cleanDeck(meta) {
  return {
    ...meta, name: clean(meta.name), name_en: clean(meta.name_en), description: clean(meta.description),
    icon: clean(meta.icon), level: meta.level || null, exam_tag: meta.exam_tag || null,
  };
}

function deckInfoDialog(ctx) {
  const meta = { ...ctx.file.deck };
  const holder = { source: ctx.file.source || '' };
  const messages = el('div');
  const save = el('button', { type: 'submit', class: 'primary' }, 'Lưu thông tin');
  openDialog(dialogFrame('Thông tin bộ ' + ctx.code, el('div', { class: 'dialog-body' }, messages, deckInfoForm(meta, holder, false)),
    el('div', { class: 'dialog-foot' }, el('span', { class: 'spacer' }), el('button', { type: 'button', onclick: closeDialog }, 'Hủy'), save),
    async () => {
      const done = busy(save, 'Đang lưu…');
      try {
        const result = await saveDeck(ctx, cleanDeck(meta), clean(holder.source), ctx.file.words, 'thông tin bộ ' + ctx.code);
        closeDialog();
        await reloadDeck(ctx, result);
      } catch (e) {
        done();
        messages.replaceChildren(failure(e));
      }
    }));
}

// ---------- Bộ từ: tạo mới ----------

function newDeckPage() {
  const meta = {
    code: state.next_deck_code, version: 1, name: '', name_en: '', description: null, language: 'en', icon: null,
    level: 'A1', exam_tag: null, sort_order: Math.max(0, ...state.decks.map(d => d.deck.sort_order)) + 1, retired: null,
  };
  const holder = { source: 'Tự soạn' };
  let rows = [{}, {}, {}];
  const grid = el('div', { class: 'grid-rows' });
  const messages = el('div');
  const filled = () => rows.filter(r => !blank(r.term) || !blank(r.meaning));
  leaveGuard = () => !blank(meta.name) || filled().length > 0;
  const renderRows = () => {
    put(grid,
      el('div', { class: 'grid-row grid-head' }, el('span', { class: 'req' }, 'Từ'), el('span', { class: 'req' }, 'Nghĩa'), el('span', { class: 'opt' }, 'Phiên âm'), el('span')),
      rows.map((row, i) => el('div', { class: 'grid-row' },
        bound(row, 'term', { 'aria-label': 'Từ dòng ' + (i + 1), autocomplete: 'off' }),
        bound(row, 'meaning', { 'aria-label': 'Nghĩa dòng ' + (i + 1), autocomplete: 'off' }),
        el('span', { class: 'opt' }, bound(row, 'reading', { 'aria-label': 'Phiên âm dòng ' + (i + 1), autocomplete: 'off' })),
        el('button', { type: 'button', class: 'quiet icon-only', 'aria-label': 'Bỏ dòng ' + (i + 1), onclick: () => { rows.splice(i, 1); renderRows(); } }, icon('x')))));
  };
  const create = el('button', { type: 'button', class: 'primary big', onclick: async () => {
    const code = (meta.code || '').trim().toUpperCase();
    const words = filled();
    const problems = [];
    if (!/^[A-Z][0-9]{2,3}$/.test(code)) problems.push('Mã bộ có dạng một chữ hoa và 2–3 chữ số, ví dụ ' + state.next_deck_code);
    else if (state.decks.some(d => d.deck.code === code) || state.exams.some(e => e.exam.code === code)) problems.push('Mã ' + code + ' đã có, chọn mã khác (ví dụ ' + state.next_deck_code + ')');
    if (blank(meta.name)) problems.push('Chưa nhập tên bộ');
    if (blank(holder.source)) problems.push('Chưa nhập nguồn (trong Tùy chọn khác)');
    if (!words.length) problems.push('Bộ cần ít nhất một từ');
    rows.forEach((r, i) => {
      if (blank(r.term) !== blank(r.meaning)) problems.push('Dòng ' + (i + 1) + ': cần cả từ và nghĩa');
    });
    if (problems.length) { messages.replaceChildren(errorNotice(problems, 'Còn thiếu', null, false)); messages.scrollIntoView({ block: 'center' }); return; }
    const done = busy(create, 'Đang tạo…');
    try {
      const payload = words.map(r => ({
        uid: null, term: clean(r.term), reading: clean(r.reading), pos: clean(r.pos), meaning: clean(r.meaning),
        example: clean(r.example), example_translation: clean(r.example_translation),
      }));
      const ctx = { code, sha: state.sha };
      const result = await saveDeck(ctx, { ...cleanDeck(meta), code }, clean(holder.source), payload, 'bộ mới ' + code);
      leaveGuard = null;
      history.replaceState(null, '', '#/decks/' + code);
      currentHash = '#/decks/' + code;
      const data = await api('/decks/' + code);
      renderDeck({ code, sha: data.sha, file: data.deck }, null, warnings(result));
    } catch (e) {
      done();
      messages.replaceChildren(failure(e, 'Chưa tạo được bộ'));
      messages.scrollIntoView({ block: 'center' });
    }
  } }, 'Tạo bộ');
  show(
    pageHead({ back: { href: '#/decks', label: 'Bộ từ' }, title: 'Thêm bộ mới', lead: 'Điền thông tin bộ và vài từ đầu tiên. Sau khi tạo, bạn thêm, sửa từ hoặc nhập CSV như mọi bộ khác.' }),
    messages,
    el('section', { class: 'panel' }, el('h2', {}, '1. Thông tin bộ'), el('p', { class: 'lead' }, 'Ô có dấu * là bắt buộc.'), deckInfoForm(meta, holder, true)),
    el('section', { class: 'panel' }, el('h2', {}, '2. Từ vựng'),
      el('p', { class: 'lead' }, 'Gõ từng từ, hoặc nhập cả danh sách từ tệp CSV. Câu ví dụ thêm được sau.'),
      grid,
      el('div', { class: 'actions', style: 'margin-top:12px' },
        el('button', { type: 'button', onclick: () => { rows.push({}); renderRows(); grid.lastChild.querySelector('input').focus(); } }, icon('plus'), 'Thêm dòng'),
        el('button', { type: 'button', onclick: () => csvDialog({
          kind: 'deck', ctx: { code: state.next_deck_code, language: meta.language },
          apply: items => { rows = filled().concat(items.map(w => ({ ...w }))); renderRows(); },
        }) }, icon('upload'), 'Nhập từ CSV'))),
    el('div', { class: 'actions' }, create, el('a', { class: 'button big', href: '#/decks' }, 'Hủy'),
      el('span', { class: 'muted small' }, 'Bộ mới sẽ chờ ở thanh "Đưa lên app" như mọi thay đổi khác.')));
  renderRows();
}

// ---------- Đề thi: danh sách ----------

function examsPage() {
  const exams = [...state.exams].sort((a, b) => a.exam.sort_order - b.exam.sort_order);
  show(pageHead({
    title: 'Đề thi',
    lead: 'Đề luyện thi trắc nghiệm trong app. Mỗi câu có 4 lựa chọn và một đáp án đúng.',
    actions: [el('a', { class: 'button primary big', href: '#/exams/new' }, icon('plus'), 'Thêm đề mới')],
  }), exams.length
    ? el('div', { class: 'cards' }, exams.map(examCard))
    : empty('list', 'Chưa có đề nào', 'Tạo đề đầu tiên, rồi thêm câu hỏi bằng biểu mẫu hoặc tệp CSV.',
      el('a', { class: 'button primary big', href: '#/exams/new' }, icon('plus'), 'Thêm đề mới')));
}

const minutes = seconds => Math.round(seconds / 60) + ' phút';

function examCard(e) {
  const exam = e.exam;
  return el('a', { class: 'card' + (exam.retired ? ' retired' : ''), href: '#/exams/' + exam.code },
    el('div', { class: 'title-row' }, el('span', { class: 'code' }, exam.code)),
    el('div', { class: 'name' }, exam.title),
    el('div', { class: 'sub' }, [e.questions + ' câu', minutes(exam.duration_sec), exam.exam_tag, exam.part_label].filter(Boolean).join(' · ')),
    el('div', { class: 'badges' }, e.sample ? el('span', { class: 'badge warn' }, 'Dữ liệu mẫu') : null,
      exam.retired ? el('span', { class: 'badge off' }, 'Đang ẩn') : null));
}

// ---------- Đề thi: một đề ----------

async function examPage(code) {
  const data = await api('/exams/' + code);
  renderExam({ code, sha: data.sha, exam: data.exam });
}

function questionCards(questions, onEdit, onDelete, flash = null) {
  return el('div', { class: 'questions' }, questions.map((q, i) => el('article', { class: 'question' + (i + 1 === flash ? ' flash' : '') },
    el('div', { class: 'num' }, 'Câu ' + (i + 1)),
    el('div', {},
      q.passage ? el('div', { class: 'passage' }, q.passage) : null,
      el('div', { class: 'text' }, q.question),
      el('ul', { class: 'options' }, (q.options || []).map((o, k) => el('li', { class: k === q.correct_index ? 'right' : null },
        el('span', { class: 'letter' }, LETTERS[k]), el('span', {}, o), k === q.correct_index ? el('span', { class: 'small' }, '✓ đúng') : null))),
      q.explanation ? el('div', { class: 'explain' }, 'Giải thích: ' + q.explanation) : null),
    el('div', { class: 'q-actions' },
      el('button', { type: 'button', class: 'quiet icon-only', title: 'Sửa câu ' + (i + 1), 'aria-label': 'Sửa câu ' + (i + 1), onclick: () => onEdit(i) }, icon('edit')),
      el('button', { type: 'button', class: 'quiet icon-only danger', title: 'Xóa câu ' + (i + 1), 'aria-label': 'Xóa câu ' + (i + 1), onclick: () => onDelete(i) }, icon('trash'))))));
}

function renderExam(ctx, flash = null, notice = null) {
  current = ctx;
  const exam = ctx.exam;
  const summary = state.exams.find(e => e.exam.code === ctx.code);
  const questions = exam.questions;
  show(
    pageHead({
      back: { href: '#/exams', label: 'Đề thi' }, code: exam.code, title: exam.title,
      badges: [summary && summary.sample ? el('span', { class: 'badge warn' }, 'Dữ liệu mẫu') : null,
        exam.retired ? el('span', { class: 'badge off' }, 'Đang ẩn trong app') : null],
      meta: [questions.length + ' câu', minutes(exam.duration_sec), exam.exam_tag, exam.part_label, 'phiên bản ' + exam.version].filter(Boolean).join(' · '),
      actions: [
        el('button', { type: 'button', class: 'primary big', onclick: () => editQuestion(ctx, null) }, icon('plus'), 'Thêm câu hỏi'),
        el('button', { type: 'button', class: 'big', onclick: () => csvDialog({ kind: 'exam', ctx }) }, icon('upload'), 'Nhập từ CSV'),
        download(exam.code + '.csv', 'api/exams/' + exam.code + '/csv', 'Tải CSV'),
        el('button', { type: 'button', onclick: () => examInfoDialog(ctx) }, icon('settings'), 'Thông tin đề'),
      ],
    }),
    notice,
    el('div', { class: 'notice info' }, 'Đề đã có người làm thì nên chỉ sửa lỗi chính tả hoặc đáp án. Muốn đổi hẳn câu hỏi, hãy tạo đề mới rồi ẩn đề này.'),
    questions.length ? questionCards(questions, i => editQuestion(ctx, i), i => deleteQuestion(ctx, i), flash)
      : empty('list', 'Đề này chưa có câu hỏi', 'Thêm từng câu bằng biểu mẫu, hoặc nhập nhiều câu từ tệp CSV.',
        el('button', { type: 'button', class: 'primary', onclick: () => editQuestion(ctx, null) }, icon('plus'), 'Thêm câu hỏi')));
  const flashed = view.querySelector('.question.flash');
  if (flashed) flashed.scrollIntoView({ block: 'center' });
}

async function saveExam(ctx, exam, questions, what) {
  const body = { ...exam, questions: questions.map((q, i) => ({ ...q, number: i + 1 })) };
  const result = await api('/exams/' + ctx.code, {
    method: 'PUT', headers: { ...WRITE, 'Content-Type': 'application/json' },
    body: JSON.stringify({ sha: ctx.sha, exam: body }),
  });
  await afterSave(result, what);
  return result;
}

async function reloadExam(ctx, result, flash) {
  const data = await api('/exams/' + ctx.code);
  ctx.sha = data.sha;
  ctx.exam = data.exam;
  renderExam(ctx, flash, warnings(result));
}

function editQuestion(ctx, index) {
  const questions = ctx.exam.questions;
  questionDialog(index === null ? null : questions[index], index === null ? questions.length + 1 : index + 1, async q => {
    const list = index === null ? [...questions, q] : questions.map((old, i) => (i === index ? q : old));
    const result = await saveExam(ctx, ctx.exam, list, 'câu ' + (index === null ? list.length : index + 1));
    closeDialog();
    await reloadExam(ctx, result, index === null ? list.length : index + 1);
  }, index === null ? null : () => deleteQuestion(ctx, index));
}

async function deleteQuestion(ctx, index) {
  closeDialog();
  const q = ctx.exam.questions[index];
  const last = index === ctx.exam.questions.length - 1;
  // App giữ câu trả lời theo số câu: xóa câu giữa đề làm các câu sau lùi số.
  const ok = await ask('Xóa câu ' + (index + 1) + '?', '"' + q.question + '" sẽ bị xóa khỏi đề ' + ctx.code + '. '
    + (last ? 'Người đã làm đề này sẽ mất câu trả lời của câu này.'
      : 'Các câu sau lùi lên một số, nên người đã làm đề này sẽ thấy câu trả lời cũ của mình nằm cạnh câu hỏi khác. '
        + 'Nếu đề đã có người làm, nên tạo đề mới rồi ẩn đề này thay vì xóa.'), 'Xóa câu', true);
  if (!ok) return;
  try {
    const result = await saveExam(ctx, ctx.exam, ctx.exam.questions.filter((_, i) => i !== index), 'việc xóa câu ' + (index + 1));
    await reloadExam(ctx, result, null);
  } catch (e) {
    renderExam(ctx, null, failure(e, 'Chưa xóa được'));
  }
}

/** Khung sửa một câu hỏi; {@code onSave(câu)} lưu và đóng khung, ném lỗi nếu không được. */
function questionDialog(question, number, onSave, onDelete) {
  const draft = {
    passage: '', question: '', explanation: '', correct_index: -1, deck_code: null, term: null,
    ...(question || {}),
  };
  draft.options = [...(question && question.options ? question.options : ['', '', '', ''])];
  const messages = el('div');
  const choices = el('div', { class: 'choices', role: 'radiogroup', 'aria-label': 'Các lựa chọn' });
  const renderChoices = () => choices.replaceChildren(...LETTERS.map((letter, k) => el('div', { class: 'choice' + (draft.correct_index === k ? ' right' : '') },
    el('span', { class: 'letter' }, letter),
    el('input', { type: 'text', value: draft.options[k], 'aria-label': 'Lựa chọn ' + letter, autocomplete: 'off', oninput: e => { draft.options[k] = e.target.value; } }),
    el('label', {}, el('input', { type: 'radio', name: 'correct', checked: draft.correct_index === k, onchange: () => { draft.correct_index = k; renderChoices(); } }), 'Đúng'))));
  renderChoices();
  const text = bound(draft, 'question', { rows: 3 });
  // Câu gắn với một từ trong bộ luyện thi: chỉ hiện để biết, sửa câu vẫn giữ liên kết.
  const link = draft.deck_code && draft.term
    ? el('div', { class: 'notice info small' }, 'Câu này gắn với từ "' + draft.term + '" trong bộ ' + draft.deck_code
      + '. Liên kết được giữ nguyên khi sửa câu.')
    : null;
  const body = el('div', { class: 'dialog-body' }, messages, link,
    field('Câu hỏi', text, { required: true, hint: 'Dùng ___ cho chỗ trống, ví dụ: Please submit the report before the ___.' }),
    el('div', { class: 'field' }, el('span', { class: 'req' }, 'Các lựa chọn (chọn một đáp án đúng)'), choices),
    field('Giải thích', bound(draft, 'explanation', { rows: 2 }), { hint: 'Hiện cho người học sau khi trả lời' }),
    el('details', { class: 'more', open: draft.passage ? true : null }, el('summary', {}, 'Đoạn văn (nếu câu hỏi dựa trên một đoạn văn)'),
      el('div', { style: 'margin-top:8px' }, bound(draft, 'passage', { rows: 4, 'aria-label': 'Đoạn văn' }))));
  const save = el('button', { type: 'submit', class: 'primary' }, question ? 'Lưu câu hỏi' : 'Thêm câu hỏi');
  const foot = el('div', { class: 'dialog-foot' },
    onDelete ? el('button', { type: 'button', class: 'quiet danger', onclick: onDelete }, icon('trash'), 'Xóa câu') : null,
    el('span', { class: 'spacer' }), el('button', { type: 'button', onclick: closeDialog }, 'Hủy'), save);
  openDialog(dialogFrame((question ? 'Sửa câu ' : 'Thêm câu ') + number, body, foot, async () => {
    const options = draft.options.map(o => (o || '').trim());
    const problems = [];
    if (blank(draft.question)) problems.push('Chưa nhập câu hỏi');
    options.forEach((o, k) => { if (!o) problems.push('Chưa nhập lựa chọn ' + LETTERS[k]); });
    if (options.every(Boolean) && new Set(options).size < 4) problems.push('4 lựa chọn phải khác nhau');
    if (draft.correct_index < 0) problems.push('Chưa chọn đáp án đúng (bấm "Đúng" cạnh lựa chọn)');
    if (problems.length) { messages.replaceChildren(errorNotice(problems, 'Còn thiếu', null, false)); return; }
    const q = {
      number, passage: clean(draft.passage), question: clean(draft.question), options, correct_index: draft.correct_index,
      explanation: clean(draft.explanation), deck_code: draft.deck_code || null, term: draft.term || null,
    };
    const done = busy(save, 'Đang lưu…');
    try {
      await onSave(q);
    } catch (e) {
      done();
      messages.replaceChildren(failure(e));
    }
  }));
  text.focus();
}

function examInfoForm(meta, isNew) {
  const duration = { minutes: meta.duration_sec ? String(Math.round(meta.duration_sec / 60)) : '' };
  return el('div', {},
    el('div', { class: 'form' },
      isNew ? field('Mã đề', bound(meta, 'code', { maxlength: 4, autocomplete: 'off' }), { required: true, hint: 'Chữ E và 2–3 chữ số, ví dụ ' + state.next_exam_code + '. Không đổi được sau khi tạo.' }) : null,
      field('Tên đề', bound(meta, 'title', { maxlength: 100 }), { required: true, wide: !isNew }),
      field('Kỳ thi', choose(meta, 'exam_tag', EXAM_TAGS), { required: true }),
      field('Phần', bound(meta, 'part_label', { maxlength: 40, placeholder: 'ví dụ: Part 5' })),
      field('Thời gian làm bài (phút)', bound(duration, 'minutes', { type: 'number', min: 1, max: 180 }, () => { meta.duration_sec = Math.round(Number(duration.minutes) * 60); }), { required: true }),
      field('Mô tả', bound(meta, 'description', { maxlength: 300 }), { wide: true })),
    el('details', { class: 'more' }, el('summary', {}, 'Tùy chọn khác'),
      el('div', { class: 'form' }, field('Thứ tự', el('input', { type: 'number', value: meta.sort_order, oninput: e => { meta.sort_order = Number(e.target.value); } }), { hint: 'Số nhỏ đứng trước' }))),
    isNew ? null : el('label', { class: 'check', style: 'margin-top:16px' },
      el('input', { type: 'checkbox', checked: meta.retired, onchange: e => { meta.retired = e.target.checked || null; } }),
      'Ẩn đề này trong app (vẫn giữ lịch sử làm bài)'));
}

const cleanExam = meta => ({ ...meta, title: clean(meta.title), part_label: clean(meta.part_label), description: clean(meta.description) });

function examInfoDialog(ctx) {
  const meta = { ...ctx.exam };
  delete meta.questions;
  const messages = el('div');
  const save = el('button', { type: 'submit', class: 'primary' }, 'Lưu thông tin');
  openDialog(dialogFrame('Thông tin đề ' + ctx.code, el('div', { class: 'dialog-body' }, messages, examInfoForm(meta, false)),
    el('div', { class: 'dialog-foot' }, el('span', { class: 'spacer' }), el('button', { type: 'button', onclick: closeDialog }, 'Hủy'), save),
    async () => {
      const done = busy(save, 'Đang lưu…');
      try {
        const result = await saveExam(ctx, cleanExam(meta), ctx.exam.questions, 'thông tin đề ' + ctx.code);
        closeDialog();
        await reloadExam(ctx, result, null);
      } catch (e) {
        done();
        messages.replaceChildren(failure(e));
      }
    }));
}

// ---------- Đề thi: tạo mới ----------

function newExamPage() {
  const meta = {
    code: state.next_exam_code, version: 1, exam_tag: 'TOEIC', title: '', part_label: null, duration_sec: 600,
    description: null, sort_order: Math.max(0, ...state.exams.map(e => e.exam.sort_order)) + 1, retired: null,
  };
  let questions = [];
  const list = el('div');
  const messages = el('div');
  leaveGuard = () => !blank(meta.title) || questions.length > 0;
  const renderList = () => list.replaceChildren(questions.length
    ? questionCards(questions, i => edit(i), i => { questions.splice(i, 1); renderList(); })
    : el('p', { class: 'muted' }, 'Chưa có câu hỏi nào.'));
  const edit = index => questionDialog(index === null ? null : questions[index], index === null ? questions.length + 1 : index + 1, async q => {
    if (index === null) questions.push(q); else questions[index] = q;
    closeDialog();
    renderList();
  }, index === null ? null : () => { closeDialog(); questions.splice(index, 1); renderList(); });
  const create = el('button', { type: 'button', class: 'primary big', onclick: async () => {
    const code = (meta.code || '').trim().toUpperCase();
    const problems = [];
    if (!/^E[0-9]{2,3}$/.test(code)) problems.push('Mã đề có dạng chữ E và 2–3 chữ số, ví dụ ' + state.next_exam_code);
    else if (state.exams.some(e => e.exam.code === code)) problems.push('Mã ' + code + ' đã có, chọn mã khác (ví dụ ' + state.next_exam_code + ')');
    if (blank(meta.title)) problems.push('Chưa nhập tên đề');
    if (!(meta.duration_sec >= 60)) problems.push('Thời gian làm bài ít nhất 1 phút');
    if (!questions.length) problems.push('Đề cần ít nhất một câu hỏi');
    if (problems.length) { messages.replaceChildren(errorNotice(problems, 'Còn thiếu', null, false)); messages.scrollIntoView({ block: 'center' }); return; }
    const done = busy(create, 'Đang tạo…');
    try {
      const ctx = { code, sha: state.sha };
      const result = await saveExam(ctx, { ...cleanExam(meta), code }, questions, 'đề mới ' + code);
      leaveGuard = null;
      history.replaceState(null, '', '#/exams/' + code);
      currentHash = '#/exams/' + code;
      const data = await api('/exams/' + code);
      renderExam({ code, sha: data.sha, exam: data.exam }, null, warnings(result));
    } catch (e) {
      done();
      messages.replaceChildren(failure(e, 'Chưa tạo được đề'));
      messages.scrollIntoView({ block: 'center' });
    }
  } }, 'Tạo đề');
  show(
    pageHead({ back: { href: '#/exams', label: 'Đề thi' }, title: 'Thêm đề mới', lead: 'Điền thông tin đề rồi thêm câu hỏi. Có thể nhập nhiều câu cùng lúc từ tệp CSV.' }),
    messages,
    el('section', { class: 'panel' }, el('h2', {}, '1. Thông tin đề'), el('p', { class: 'lead' }, 'Ô có dấu * là bắt buộc.'), examInfoForm(meta, true)),
    el('section', { class: 'panel' }, el('h2', {}, '2. Câu hỏi'),
      el('p', { class: 'lead' }, 'Mỗi câu có 4 lựa chọn A–D và một đáp án đúng.'),
      list,
      el('div', { class: 'actions', style: 'margin-top:12px' },
        el('button', { type: 'button', class: 'primary', onclick: () => edit(null) }, icon('plus'), 'Thêm câu hỏi'),
        el('button', { type: 'button', onclick: () => csvDialog({
          kind: 'exam', ctx: { code: state.next_exam_code },
          apply: items => { questions = questions.concat(items); renderList(); },
        }) }, icon('upload'), 'Nhập từ CSV'))),
    el('div', { class: 'actions' }, create, el('a', { class: 'button big', href: '#/exams' }, 'Hủy'),
      el('span', { class: 'muted small' }, 'Đề mới sẽ chờ ở thanh "Đưa lên app" như mọi thay đổi khác.')));
  renderList();
}

// ---------- Nhập CSV ----------

const CSV_HELP = {
  deck: {
    unit: 'từ',
    sample: ['mau-bo-tu.csv', 'Tải tệp mẫu'],
    intro: 'Mỗi dòng là một từ. Từ đã có trong bộ (giống chữ, không kể hoa thường và dấu) sẽ được cập nhật; từ chưa có sẽ được thêm.',
    rules: [
      ['Các cột, giống tệp xuất từ app: ', el('code', {}, 'term,reading,meaning,example,example_translation'),
        ' (từ, phiên âm, nghĩa, câu ví dụ, dịch câu ví dụ). Chỉ từ và nghĩa là bắt buộc.'],
      ['Không có dòng tiêu đề thì 2 cột đầu là ', el('strong', {}, 'từ, nghĩa'), '.'],
      ['Ngăn cột bằng dấu phẩy, chấm phẩy hoặc tab. Trong Excel chọn lưu kiểu ', el('strong', {}, 'CSV UTF-8'), '.'],
    ],
    modes: [['add', 'Thêm và sửa', 'Giữ nguyên các từ không có trong tệp.'], ['replace', 'Thay cả bộ', 'Xóa các từ không có trong tệp.']],
  },
  exam: {
    unit: 'câu',
    sample: ['mau-de-thi.csv', 'Tải tệp mẫu'],
    intro: 'Mỗi dòng là một câu hỏi trắc nghiệm 4 lựa chọn. Câu đã có (giống nội dung câu hỏi) sẽ được cập nhật; câu mới được thêm vào cuối đề.',
    rules: [
      ['Các cột: ', el('code', {}, 'question,option_a,option_b,option_c,option_d,correct,explanation'), '.'],
      [el('code', {}, 'correct'), ' là đáp án đúng: A, B, C hoặc D (hoặc 1–4). ', el('code', {}, 'explanation'), ' (giải thích) có thể để trống.'],
      ['Câu hỏi dựa trên đoạn văn: thêm cột ', el('code', {}, 'passage'), '. Dòng tiêu đề không bắt buộc.'],
      ['Ngăn cột bằng dấu phẩy, chấm phẩy hoặc tab. Trong Excel chọn lưu kiểu ', el('strong', {}, 'CSV UTF-8'), '.'],
    ],
    modes: [['add', 'Thêm và sửa', 'Giữ nguyên các câu không có trong tệp.'], ['replace', 'Thay cả đề', 'Xóa các câu không có trong tệp.']],
  },
};

/**
 * {@code options.ctx} là bộ/đề đang mở (có {@code sha}); {@code options.apply} có nghĩa là trang tạo mới: kết quả đưa
 * vào danh sách đang nhập thay vì lưu.
 */
function csvDialog({ kind, ctx, apply = null }) {
  const help = CSV_HELP[kind];
  const code = ctx.code;
  const exists = !apply;
  const path = (kind === 'deck' ? '/decks/' : '/exams/') + code + '/csv';
  const choice = { mode: 'add', file: null, text: null };
  const body = el('div', { class: 'dialog-body' });
  const foot = el('div', { class: 'dialog-foot' });
  const chooser = el('input', { type: 'file', accept: '.csv,.tsv,.txt,text/csv', hidden: true, onchange: e => { pick(e.target.files[0]); e.target.value = ''; } });

  const modeRadios = () => exists ? el('div', { class: 'modes', role: 'radiogroup', 'aria-label': 'Cách nhập' }, help.modes.map(([value, title, text]) =>
    el('label', { class: 'mode' }, el('input', { type: 'radio', name: 'mode', value, checked: choice.mode === value,
      onchange: () => { choice.mode = value; if (choice.text) preview(); } }), el('div', {}, el('strong', {}, title), el('span', {}, text))))) : null;

  const intro = (problem = null) => {
    // Chọn lại từ đầu: quên tệp cũ để đổi cách nhập không xem trước tệp cũ nữa.
    choice.file = null;
    choice.text = null;
    const drop = el('div', { class: 'drop' }, icon('upload'), el('div', {}, 'Kéo thả tệp CSV vào đây'),
      el('button', { type: 'button', class: 'primary big', onclick: () => chooser.click() }, 'Chọn tệp CSV'));
    drop.addEventListener('dragover', e => { e.preventDefault(); drop.classList.add('over'); });
    drop.addEventListener('dragleave', () => drop.classList.remove('over'));
    drop.addEventListener('drop', e => { e.preventDefault(); drop.classList.remove('over'); pick(e.dataTransfer.files[0]); });
    put(body, problem,
      el('p', {}, help.intro),
      el('ul', { class: 'formats' }, help.rules.map(r => el('li', {}, r))),
      el('div', { class: 'actions' }, download(help.sample[0], help.sample[0], help.sample[1]),
        exists ? download(code + '.csv', 'api' + path, 'Tải CSV hiện tại của ' + code) : null),
      modeRadios(), drop, chooser);
    foot.replaceChildren(el('span', { class: 'spacer' }), el('button', { type: 'button', onclick: closeDialog }, 'Đóng'));
  };

  const pick = async file => {
    if (!file) return;
    if (file.size > MAX_CSV_BYTES) { intro(errorNotice(['Tệp lớn quá (tối đa 250 KB). Chia thành nhiều tệp nhỏ hơn.'], 'Không đọc được ' + file.name, null, false)); return; }
    const text = await file.text();
    if (text.includes('�')) {
      intro(errorNotice(['Tệp không phải UTF-8 nên chữ có dấu bị hỏng. Trong Excel chọn Lưu thành → "CSV UTF-8 (Comma delimited)" rồi chọn lại.'], 'Không đọc được ' + file.name, null, false));
      return;
    }
    choice.file = file;
    choice.text = text;
    preview();
  };

  const preview = async () => {
    body.replaceChildren(el('p', { class: 'muted' }, 'Đang đọc ' + choice.file.name + '…'));
    foot.replaceChildren();
    let result;
    try {
      const query = '?mode=' + (exists ? choice.mode : 'add') + (kind === 'deck' && ctx.language ? '&language=' + encodeURIComponent(ctx.language) : '');
      result = await api(path + '/preview' + query, { method: 'POST', headers: { ...WRITE, 'Content-Type': 'text/csv; charset=utf-8' }, body: choice.text });
    } catch (e) {
      intro(failure(e, 'Không đọc được ' + choice.file.name));
      return;
    }
    showPreview(result);
  };

  const showPreview = result => {
    const c = result.counts;
    const changes = c.added + c.changed + c.removed;
    // Chỉ đổi thứ tự câu: không có dòng thêm, sửa, xóa nhưng vẫn là một thay đổi.
    const reorder = !changes && result.changed;
    const blocked = result.row_errors.length > 0 || result.errors.length > 0;
    const table = kind === 'deck' ? wordPreview(result.rows) : questionPreview(result.rows);
    put(body,
      el('div', { class: 'notice-row' }, el('strong', {}, choice.file.name), el('span', { class: 'chips' },
        el('span', { class: 'chip add' }, '+' + c.added + ' thêm'), el('span', { class: 'chip edit' }, '~' + c.changed + ' sửa'),
        exists ? el('span', { class: 'chip del' }, '−' + c.removed + ' xóa') : null,
        exists ? el('span', { class: 'chip' }, c.unchanged + ' giữ nguyên') : null)),
      result.row_errors.length ? errorNotice(result.row_errors, result.row_errors.length + ' dòng lỗi. Sửa trong tệp rồi chọn lại.', null, false) : null,
      result.errors.length ? errorNotice(result.errors, 'Chưa lưu được vì vi phạm luật nội dung') : null,
      result.notes.length || result.warnings.length ? el('div', { class: 'notice warn' }, el('ul', {}, result.notes.concat(result.warnings).map(n => el('li', {}, friendly(n))))) : null,
      !changes && !reorder && !blocked ? el('div', { class: 'notice info' }, 'Tệp giống hệt nội dung hiện tại, không có gì thay đổi.') : null,
      reorder && !blocked ? el('div', { class: 'notice info' }, 'Tệp chỉ đổi thứ tự ' + (kind === 'deck' ? 'từ' : 'câu hỏi') + '.') : null,
      modeRadios(),
      result.rows.length ? el('div', { class: 'sheet preview' }, table) : null,
      el('p', { class: 'small muted' }, exists ? 'Chưa có gì được lưu. Bấm nút bên dưới để lưu tất cả thay đổi trên.' : 'Chưa có gì được lưu.'));
    const action = el('button', { type: 'button', class: 'primary', disabled: blocked || !(changes || reorder) ? true : null }, exists
      ? (reorder ? 'Lưu thứ tự mới' : 'Lưu ' + changes + ' thay đổi') : 'Đưa ' + c.added + ' ' + help.unit + ' vào danh sách');
    action.addEventListener('click', async () => {
      if (!exists) { apply(result.items); closeDialog(); toast('Đã đưa ' + c.added + ' ' + help.unit + ' vào danh sách', 'Bấm "Tạo" để lưu.'); return; }
      const done = busy(action, 'Đang lưu…');
      try {
        const saved = await api(path + '/import?mode=' + choice.mode + '&sha=' + encodeURIComponent(ctx.sha), {
          method: 'POST', headers: { ...WRITE, 'Content-Type': 'text/csv; charset=utf-8' }, body: choice.text,
        });
        closeDialog();
        await afterSave(saved, 'tệp ' + choice.file.name + (saved.summary ? ' (' + saved.summary + ')' : ''));
        if (kind === 'deck') await reloadDeck(ctx, saved); else await reloadExam(ctx, saved, null);
      } catch (e) {
        done();
        body.prepend(failure(e));
      }
    });
    foot.replaceChildren(el('button', { type: 'button', onclick: () => intro() }, 'Chọn tệp khác'), el('span', { class: 'spacer' }),
      el('button', { type: 'button', onclick: closeDialog }, 'Hủy'), action);
  };

  openDialog(dialogFrame('Nhập ' + (kind === 'deck' ? 'từ vựng' : 'câu hỏi') + ' từ CSV · ' + code, body, foot), true);
  intro();
}

function diffCell(row, key) {
  const now = row.item ? row.item[key] || '' : '';
  const was = row.before ? row.before[key] || '' : '';
  if (row.kind === '~' && now !== was) return el('td', {}, el('del', {}, was || '(trống)'), el('ins', {}, now || '(trống)'));
  return el('td', {}, now);
}

function lineCell(row) {
  return el('td', { class: 'mono muted' }, row.line ? row.line : '—');
}

function wordPreview(rows) {
  return el('table', {},
    el('thead', {}, el('tr', {}, el('th', {}), el('th', {}, 'Dòng'), el('th', {}, 'Từ'), el('th', {}, 'Nghĩa'), el('th', {}, 'Phiên âm'), el('th', {}, 'Câu ví dụ'))),
    el('tbody', {}, rows.slice(0, 300).map(r => el('tr', { class: KIND_CLASS[r.kind] }, el('td', { class: 'kind' }, MARKS[r.kind]), lineCell(r),
      diffCell(r, 'term'), diffCell(r, 'meaning'), diffCell(r, 'reading'), diffCell(r, 'example')))));
}

function questionPreview(rows) {
  const answers = q => (q ? q.options.map((o, k) => (k === q.correct_index ? '✓ ' : '') + LETTERS[k] + '. ' + o).join('   ') : '');
  return el('table', {},
    el('thead', {}, el('tr', {}, el('th', {}), el('th', {}, 'Dòng'), el('th', {}, 'Câu hỏi'), el('th', {}, 'Lựa chọn (✓ là đáp án đúng)'), el('th', {}, 'Giải thích'))),
    el('tbody', {}, rows.slice(0, 300).map(r => {
      const now = answers(r.item);
      const was = answers(r.before);
      return el('tr', { class: KIND_CLASS[r.kind] }, el('td', { class: 'kind' }, MARKS[r.kind]), lineCell(r), diffCell(r, 'question'),
        r.kind === '~' && now !== was ? el('td', {}, el('del', {}, was), el('ins', {}, now)) : el('td', {}, now),
        diffCell(r, 'explanation'));
    })));
}

route();
refreshStatus();
