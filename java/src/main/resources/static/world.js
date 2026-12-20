'use strict';

const $ = selector => document.querySelector(selector);
const rooms = {
  lobby: ['MEME WORLD　／　世界大厅', '迷因世界', '把今天的笑点，留给明天的考古学家。', '/api/lobby'],
  public: ['01　／　PUBLIC ARCHIVE', '公共馆藏', '每件原作只入藏一次，每个人都能留下自己的注解。', '/api/holdings'],
  mine: ['02　／　MY COLLECTION', '我的收藏', '悬停复制，点图放大，勾选后按顺序布展。也可以拖入图片，再选仅存本机或公开贡献。', '/api/collection'],
  local: ['LOCAL　／　PRIVATE ALBUM', '本机私藏', '图片和整理信息只留在这个浏览器。要办展，请先另行确认公开贡献。'],
  exhibitions: ['03　／　EXHIBITIONS', '主题展览', '挑几件收藏，写一段序言，让别人也能逛逛你的展墙。', '/api/exhibitions'],
  museums: ['04　／　MUSEUMS', '个人展馆', '从一位馆长的展馆出发，逛逛他们公开的展览。', '/api/museums'],
  feedback: ['POST OFFICE　／　LETTERS', '我的反馈', '使用建议、故障和处理异议只交给馆员。公开作品的问题请在作品旁举报。', '/api/feedback'],
  mail: ['REGISTRAR　／　LETTERS', '会员来信', '逐条回复使用反馈与异议。回复只交给来信人，不会更改原举报记录或作品状态。', '/api/admin/feedback'],
  reports: ['REPORTS　／　RECEIPTS', '我的举报', '仅显示你提交的举报。处理结果记录当时的决定，作品状态以当前馆藏为准。', '/api/reports'],
  review: ['REGISTRAR　／　REVIEW', '举报处理', '待处理的举报排在前面。逐条核对作品，处理理由将显示给这条举报的提交人。', '/api/admin/reports'],
  admin: ['05　／　REGISTRAR', '馆藏管理', '下架后暂停展示与下载，保留收藏和备注，恢复后重新开放。', '/api/admin/holdings'],
};
const works = $('#works');
const login = $('#login');
const upload = $('#upload');
const form = $('#upload-form');
const preview = $('#preview');
const submit = form.querySelector('.primary');
let user = null;
let room = 'public';
let requestId;
let busy = false;
let thumbnailTimer;
let pendingWork;

function askToCollect(item) {
  if (busy) return;
  pendingWork = item.artifactId;
  $('#login-intent').textContent = `登录后收藏《${item.title}》，并在这里继续看展。`;
  $('#login-form .primary').textContent = '登录并收藏';
  login.showModal();
}

function message(text, error = false) {
  const status = $('#message');
  status.classList.toggle('error', error);
  status.textContent = text;
  if (error) status.scrollIntoView({block: 'nearest'});
}

async function api(path, method = 'GET', data, signal) {
  const headers = {};
  if (method !== 'GET') headers['X-World-Client'] = 'java-mvp';
  let body = data;
  if (data && !(data instanceof FormData)) {
    headers['Content-Type'] = 'application/json';
    body = JSON.stringify(data);
  }
  const response = await fetch(path, {method, headers, body, signal, cache: 'no-store'});
  if (response.status === 401 && path === '/api/me') return null;
  const text = await response.text();
  const result = text ? JSON.parse(text) : null;
  if (!response.ok) {
    if (response.status === 401 && user) {
      for (const opened of document.querySelectorAll('dialog[open]')) opened.close();
      setUser(null);
      selectRoom('public');
    }
    const error = new Error(result?.message || `请求失败（${response.status}）`);
    error.status = response.status;
    throw error;
  }
  return result;
}

// Keep navigation, identity changes and mutations in the same sequence.
async function run(button, action) {
  if (busy) return;
  busy = true;
  button.disabled = true;
  message('');
  const dialog = button.closest('dialog[open]');
  if (dialog) dialog.querySelector('[role=alert]').textContent = '';
  try {
    await action();
  } catch (error) {
    const reason = error instanceof TypeError ? `无法完成请求，请检查本地服务。${error.message}` : error.message;
    if (dialog?.open) dialog.querySelector('[role=alert]').textContent = reason;
    else message(reason, true);
  } finally {
    busy = false;
    button.disabled = false;
  }
}

function setUser(current) {
  resetDesk();
  clearReceipt();
  closeCuration();
  $('#open-curation').hidden = true;
  user = current;
  $('#study-link').hidden = true;
  const identity = $('#identity');
  identity.textContent = user?.username || '';
  const recovery = $('#recovery-notice');
  recovery.hidden = !user?.recovery;
  recovery.textContent = user?.recovery ? `恢复副本 · ${user.recovery}　这里的修改不会写回原馆。` : '';
  identity.hidden = !user;
  identity.disabled = !!user?.admin;
  identity.title = user && !user.admin ? `进入 ${user.username} 的展馆` : '';
  $('#session').textContent = user ? '退出' : '登录';
  $('#session').disabled = false;
  $('[data-room=mine]').hidden = $('[data-room=local]').hidden = !user || user.admin;
  $('[data-room=admin]').hidden = !user?.admin;
  $('#contribute').textContent = user ? '＋　贡献作品' : '登录后贡献作品';
  $('#contribute').disabled = false;
}

function selectRoom(next) {
  clearTimeout(thumbnailTimer);
  if (room === 'local') leaveLocal();
  if (room === 'mine') leaveDesk();
  clearReceipt();
  room = next;
  $('main').classList.toggle('world-lobby', room === 'lobby');
  $('#lobby-actions').hidden = room !== 'lobby';
  $('#start-collecting').textContent = user && !user.admin ? '继续我的收藏　→' : '逛公共馆藏　→';
  $('#surprise').disabled = true;
  $('main').classList.toggle('local-shelf', room === 'local');
  $('#local-add').hidden = room !== 'local';
  document.querySelector('main').classList.toggle('my-desk', room === 'mine');
  $('#shelves').hidden = room !== 'mine';
  for (const id of ['shelves','desk-filters','pages','selection']) $('#'+id).replaceChildren();
  works.replaceChildren();
  $('#queue').hidden = room !== 'admin';
  $('#manage-invites').hidden = room !== 'admin' || $('#gallery-mode').dataset.pilot !== 'true';
  const inbox = $('#report-inbox');
  inbox.hidden = !user || room !== (user.admin ? 'admin' : 'public');
  inbox.textContent = user?.admin ? '举报处理' : '我的举报';
  $('#feedback-inbox').hidden = !user || !(user.admin ? ['admin','review'] : ['public','reports']).includes(room);
  $('#feedback-inbox').textContent = user?.admin ? '会员来信' : '我的反馈';
  $('#write-feedback').hidden = room !== 'feedback';
  $('#tasks').replaceChildren();
  const [code, name, summary] = rooms[room];
  document.title = room === 'lobby' ? '世界大厅 · 迷因世界' : `${name} · 迷因世界`;
  $('#eyebrow').textContent = code;
  $('#title').textContent = name;
  $('#summary').textContent = summary;
  galleryMode(false);
  if (location.search || location.hash) history.replaceState(null, '', '/');
  $('#new-exhibition').hidden = room !== 'exhibitions' || !user || user.admin;
  $('#open-curation').hidden = $('#new-exhibition').hidden || location.protocol === 'https:';
  $('#contribute').hidden = !!user?.admin || !['public','mine'].includes(room);
  for (const button of document.querySelectorAll('nav button')) {
    if (button.dataset.room === room) button.setAttribute('aria-current', 'page');
    else button.removeAttribute('aria-current');
  }
  $('#count').textContent = '正在读取…';
}

function createCard(template, item) {
  const card = $(template).content.firstElementChild.cloneNode(true);
  card.dataset.id = item.id;
  card.querySelector('h3').textContent = item.title;
  card.querySelector('.number').textContent = `NO. ${String(item.id).padStart(4, '0')}`;
  return card;
}

function management(item) {
  const card = createCard('#management', item);
  const button = card.querySelector('button');
  const command = item.active ? '下架' : '恢复';
  card.querySelector('span').textContent = item.active ? '在架' : '已下架';
  button.textContent = command;
  button.classList.toggle('danger', item.active);
  button.onclick = () => openDecision(item,item.active ? 'SUSPENDED' : 'RESTORED');
  return card;
}

function editor(item, onRemove) {
  const noteForm = $('#editor').content.firstElementChild.cloneNode(true);
  const note = noteForm.elements.note;
  const save = noteForm.querySelector('[type=submit]');
  const remove = noteForm.querySelector('.remove');
  const path = `/api/collection/${item.id}`;
  note.value = item.note ?? '';
  note.oninput = () => { save.textContent = '保存备注'; };
  noteForm.onsubmit = event => {
    event.preventDefault();
    run(save, async () => {
      const value = note.value;
      await api(path, 'PUT', {note: value});
      item.note = value;
      if (note.value === value) save.textContent = '已保存';
    });
  };
  remove.onclick = () => {
    if (!confirm(`移除《${item.title}》、我的标签、备注、感想和策展资料？它也会从我的收藏夹和展览中移出。公共作品和其他人的收藏不受影响。`)) return;
    run(remove, async () => {
      await api(path, 'DELETE');
      onRemove(item.id);
      message('已移除你的收藏，公共作品仍在馆内。');
    });
  };
  return noteForm;
}

function thumbnail(card, item) {
  const img = card.querySelector('img');
  const label = card.querySelector('.frame span');
  img.hidden = !item.thumbnailReady;
  label.hidden = item.thumbnailReady;
  if (!item.thumbnailReady) {
    label.textContent = '缩略图制作中 · 查看原图 ↗';
    return;
  }
  img.alt = item.title;
  img.onerror = () => {
    img.hidden = true;
    label.hidden = false;
    label.textContent = '预览不可用，请刷新馆藏';
  };
  img.src = `/media/${item.id}/thumbnail`;
}

function artwork(item, collected) {
  const card = createCard('#artwork', item);
  card.querySelector('.size').textContent = `${item.width} × ${item.height}`;
  card.querySelector('.credit').textContent = `贡献者　${item.contributor}`;
  card.querySelector('.frame').href = card.querySelector('.original').href = `/media/${item.id}/original`;
  card.querySelector('.download').href = `/media/${item.id}/download`;
  thumbnail(card, item);
  const archive = document.createElement('button');
  archive.className = 'text history-button';
  archive.textContent = '藏品档案';
  archive.onclick = () => openHistory(archive,item);
  card.querySelector('.collect').before(archive);
  if (room === 'public' && user && !user.admin) {
    addReportButton(card,item.id,item.title);
    const button = card.querySelector('.collect');
    button.hidden = false;
    if (collected) {
      button.textContent = '已收藏';
      button.disabled = true;
    }
    button.onclick = () => run(button, async () => {
      await api(`/api/collection/${item.id}`, 'POST');
      resetDesk(true);
      await show('mine');
      celebrate('已入藏',item.title);
      message(`作品 #${item.id} 已加入我的收藏。`);
    });
  }
  return card;
}

function updateCount() {
  const count = works.childElementCount;
  $('#count').textContent = `作品目录　·　${count} 件`;
  if (!count) {
    const empty = document.createElement('div');
    empty.className = 'empty';
    const title = document.createElement('h3');
    const tip = document.createElement('p');
    title.textContent = '暂无作品';
    tip.textContent = '第一幅画的位置，还空着。';
    empty.append(title, tip);
    works.append(empty);
  }
}

// Only replace pending images, never an in-progress note, when the worker finishes.
// 240 works can require 15 or more worker ticks. Give a busy queue time without polling indefinitely.
function watchThumbnails(pending, attempts = 20) {
  if (!pending.size || !attempts) return;
  const endpoint = rooms[room][3];
  thumbnailTimer = setTimeout(async () => {
    try {
      const items = await api(endpoint);
      for (const item of items) {
        const card = pending.get(item.id);
        if (card?.isConnected && item.thumbnailReady) {
          thumbnail(card, item);
          pending.delete(item.id);
        }
      }
      if ([...pending.values()].some(card => card.isConnected)) watchThumbnails(pending, attempts - 1);
    } catch (error) {
      message(`缩略图更新失败，请刷新。${error.message}`, true);
    }
  }, 1500);
}

async function showJobs() {
  const tasks = await api('/api/admin/jobs');
  const labels = {PENDING: '排队中', RUNNING: '执行中', SUCCEEDED: '已完成', RETRY_WAIT: '等待重试', MANUAL: '待人工处理'};
  for (const job of tasks) {
    const row = document.createElement('div');
    row.className = 'row';
    const kind = job.kind === 'THUMB' ? '生成缩略图' : '清理副本';
    row.textContent = `#${job.id}　${kind} · ${labels[job.state]} · 已执行 ${job.attempts} 次 ${job.error || ''}`;
    if (job.state === 'MANUAL') {
      const button = document.createElement('button');
      button.textContent = '重新排队';
      button.onclick = () => run(button, async () => {
        await api(`/api/admin/jobs/${job.id}/retry`, 'POST');
        await show('admin');
      });
      row.append(button);
    }
    $('#tasks').append(row);
  }
}

async function show(next) {
  selectRoom(next);
  try {
    if (room === 'local') return await openLocal();
    const items = await api(rooms[room][3]);
    if (room === 'lobby') return displayLobby(items);
    if (room === 'exhibitions') return exhibitionList(items);
    if (room === 'museums') return museumList(items);
    if (room === 'reports' || room === 'review') return await showReports(items);
    if (room === 'feedback' || room === 'mail') return showFeedback(items);
    if (room === 'admin') await showJobs();
    if (room === 'mine') return openDesk(items, await api('/api/collection/organization'));
    const ids = new Set(room === 'public' && user && !user.admin ? await api('/api/collection/ids') : []);
    const pending = new Map();
    for (const item of items) {
      const card = room === 'admin' ? management(item) : artwork(item, ids.has(item.id));
      if (item.thumbnailReady === false) pending.set(item.id, card);
      works.append(card);
    }
    updateCount();
    watchThumbnails(pending);
  } catch (error) {
    $('#count').textContent = '读取失败';
    throw error;
  }
}

const invites = $('#invites');
const invitationApi = '/api/admin/invitations';
function forgetInvite() {
  $('#new-invite').hidden = true;
  $('#new-invite code').textContent = '';
  $('#issue-invite').hidden = false;
}
function renderInvites(list) {
  const rows = $('#pending-invites');
  rows.replaceChildren();
  if (!list.length) rows.textContent = '暂无待用邀请。';
  for (const item of list) {
    const row = document.createElement('div');
    row.className = 'row';
    const revoke = document.createElement('button');
    revoke.textContent = '撤销';
    revoke.onclick = () => run(revoke,async () => {
      await api(`${invitationApi}/${item.id}`,'DELETE');
      await refreshInvites();
    });
    const time = new Date(item.expiresAt).toLocaleTimeString('zh-CN');
    row.append(`#${item.id.slice(0,8)} · ${time} 到期`,revoke);
    rows.append(row);
  }
}
async function refreshInvites() {
  forgetInvite();
  renderInvites(await api(invitationApi));
}
$('#manage-invites').onclick = event => run(event.currentTarget,async () => {
  await refreshInvites();
  invites.showModal();
});
$('#refresh-invites').onclick = event => run(event.currentTarget,refreshInvites);
$('#issue-invite').onclick = event => run(event.currentTarget,async () => {
  const issued = await api(invitationApi,'POST');
  $('#new-invite strong').textContent = `邀请 #${issued.id.slice(0,8)} · 仅显示这一次`;
  $('#new-invite code').textContent = issued.code;
  $('#new-invite').hidden = false;
  $('#issue-invite').hidden = true;
  renderInvites(await api(invitationApi));
});
invites.querySelector('.close').onclick = () => { if (!busy) invites.close(); };
invites.oncancel = event => { if (busy) event.preventDefault(); };
invites.onclose = () => {
  forgetInvite();
  $('#pending-invites').replaceChildren();
  invites.querySelector('[role=alert]').textContent = '';
};
window.addEventListener('pagehide',forgetInvite);

for (const button of document.querySelectorAll('nav button,#brand-home')) {
  button.onclick = () => {
    if (!busy && confirmLeaveStudio()) run(button, () => show(button.dataset.room || 'lobby'));
  };
}
$('#refresh').onclick = event => run(event.currentTarget, () => show(room));
$('#session').onclick = event => {
  if (busy) return;
  if (!user) return login.showModal();
  if (!confirmLeaveStudio()) return;
  run(event.currentTarget, async () => {
    await api('/api/logout', 'POST');
    galleryMode(false);
    curationSession?.postMessage('changed');
    if (location.protocol === 'https:') return location.reload();
    setUser(null);
    await show('lobby');
  });
};
for (const dialog of [login, upload]) {
  dialog.querySelector('.close').onclick = () => { if (!busy) dialog.close(); };
  dialog.oncancel = event => { if (busy) event.preventDefault(); };
  dialog.onclose = () => {
    dialog.querySelector('form').reset();
    dialog.querySelector('[role=alert]').textContent = '';
    if (dialog === upload) clearPreview();
    else {
      pendingWork = null;
      $('#login-intent').textContent = '';
      $('#login-form .primary').textContent = '登录';
    }
  };
}
const account = accountForm($('#login-form'),() => !!pendingWork);
$('#login-form').onsubmit = event => {
  event.preventDefault();
  run(event.submitter, async () => {
    const {path,body} = account();
    const current = await api(path, 'POST', body);
    const exhibit = $('#exhibition-view')?.dataset.id;
    const museum = $('#museum-title') && new URLSearchParams(location.search).get('museum');
    const target = pendingWork;
    const scroll = window.scrollY;
    curationSession?.postMessage('changed');
    login.close();
    setUser(current);
    if (museum) return visitMuseum(museum);
    if (path === '/api/register' && !exhibit) {
      await myMuseum();
      message('欢迎入住！先给展馆起个名字，或去公共馆藏挑一幅喜欢的作品。展馆默认不开放。');
      return;
    }
    if (!exhibit) return show(user.admin ? 'admin' : room === 'lobby' ? 'lobby' : 'public');
    // Re-read the current wall after login; do not turn a withdrawn placement into a catalogue save.
    await visit(exhibit);
    window.scrollTo(0, scroll);
    if (!target) return;
    if (user.admin) return message('馆员账号不参与收藏，请使用普通账号。',true);
    const card = document.getElementById(`work-${target}`);
    if (!card || $('#exhibition-link').hidden) throw new Error('展览已撤回或作品不再展出。');
    card.scrollIntoView({block:'nearest'});
    const button = card.querySelector('.collect');
    if (!button.disabled) await collectOnWall(button,exhibit,target);
  });
};

$('#contribute').onclick = () => {
  if (!busy) (user ? upload : login).showModal();
};
// Private fields never enter the contribution form. A new public title and explicit consent are required.
let localOffer;
function offerLocal(picture, owner) {
  clearPreview();
  form.reset();
  localOffer = {picture,owner};
  $('#local-origin').hidden = false;
  $('#public-picker').hidden = form.elements.image.disabled = true;
  preview.src = URL.createObjectURL(picture);
  preview.hidden = submit.disabled = false;
  upload.showModal();
}
function clearPreview() {
  localOffer = null;
  $('#local-origin').hidden = true;
  $('#public-picker').hidden = form.elements.image.disabled = false;
  preview.onload = preview.onerror = null;
  if (preview.src) URL.revokeObjectURL(preview.src);
  preview.removeAttribute('src');
  preview.hidden = true;
  submit.disabled = true;
  form.elements.consent.checked = false;
  requestId = null;
}
form.elements.title.oninput = () => {
  requestId = null;
  if (localOffer) form.elements.consent.checked = false;
};
form.elements.image.onchange = () => {
  clearPreview();
  const file = form.elements.image.files[0];
  const error = form.querySelector('[role=alert]');
  error.textContent = '';
  if (!file) return;
  if (!['image/jpeg', 'image/png', 'image/gif'].includes(file.type) || file.size > 8 * 1024 * 1024) {
    error.textContent = '请选择不超过 8 MiB 的 PNG、JPEG 或 GIF 图片。';
    return;
  }
  preview.onerror = () => { error.textContent = '无法读取图片，请重新选择。'; };
  preview.onload = () => {
    if (preview.naturalWidth * preview.naturalHeight > 12000000) {
      error.textContent = '图片超出 1200 万像素，请缩小后再试。';
      return;
    }
    preview.hidden = false;
    submit.disabled = false;
  };
  preview.src = URL.createObjectURL(file);
};
form.onsubmit = event => {
  event.preventDefault();
  if (submit.disabled || !form.elements.consent.checked) return;
  run(submit, async () => {
    const title = form.elements.title.value.trim();
    if (!title) throw new Error('请填写作品标题。');
    const body = new FormData();
    body.set('title', title);
    const source = localOffer;
    if (source) {
      const current = await api('/api/me');
      if (current?.username !== source.owner || current.admin) {
        upload.close();
        setUser(current);
        selectRoom('public');
        throw new Error('登录状态已改变，未上传。请刷新后重新确认。');
      }
      if (!form.elements.consent.checked || form.elements.title.value.trim() !== title) return;
      body.set('image', source.picture, source.picture.type === 'image/png' ? 'artwork.png' : 'artwork.jpg');
    } else body.set('image', form.elements.image.files[0]);
    body.set('destination', 'public');
    // A retry after a lost response must reuse the same key and original data.
    requestId ??= crypto.randomUUID();
    body.set('requestId', requestId);
    const {artifactId, matched} = await api('/api/contributions', 'POST', body);
    upload.close();
    if (!source) {
      resetDesk(true);
      await show('mine');
    }
    celebrate('已入藏', matched ? `公共馆藏 #${artifactId}` : title);
    message(`${matched ? '已匹配馆藏' : '公开入藏成功'} #${artifactId}，已加入我的收藏。${source ? '本机副本与整理信息仍保留在这里。' : ''}`);
  });
};

document.addEventListener('DOMContentLoaded', () => run($('#refresh'), async () => {
  const mode = await api('/api/gallery-mode');
  $('#gallery-mode').textContent = mode.pilot ? '独立内测馆 · ' : '本机演示馆 · ';
  $('#gallery-mode').dataset.pilot = String(mode.pilot);
  if (mode.hint) {
    $('[data-demos] small').textContent = mode.hint;
    $('[data-demos]').hidden = $('#login-form [data-registration]').hidden === false;
    $('#demo-warning').hidden = false;
  }
  setUser(await api('/api/me'));
  const params = new URLSearchParams(location.search);
  const id = params.get('exhibition');
  const museum = params.get('museum');
  const focus = location.hash;
  $('#study-link').hidden = !(await api('/study/status')).available;
  if (/^[1-9]\d*$/.test(id)) {
    selectRoom('exhibitions');
    await visit(id);
    if (/^#work-\d+$/.test(focus)) {
      const piece = document.getElementById(focus.slice(1));
      if (piece) { history.replaceState(null, '', focus); piece.scrollIntoView({block:'center'}); }
    }
  } else if (museum && /^[a-z0-9_-]+$/.test(museum)) {
    selectRoom('museums');
    await visitMuseum(museum);
  } else await show('lobby');
}));
