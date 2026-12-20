'use strict';

function curationEditor(item) {
  const details = clone('#curation-editor');
  const form = details.querySelector('.curation-form');
  const save = form.querySelector('.save-curation');
  for (const name of ['description', 'scene', 'mood']) form.elements[name].value = item[name];
  form.oninput = () => { save.textContent = '保存策展资料'; };
  form.onsubmit = event => {
    event.preventDefault();
    run(save, async () => {
      const data = Object.fromEntries(new FormData(form));
      await api(`/api/collection/${item.id}/curation`, 'PUT', data);
      if (Object.keys(data).every(name => form.elements[name].value === data[name])) save.textContent = '已保存';
    });
  };
  return details;
}

const curationSession = 'BroadcastChannel' in window ? new BroadcastChannel('world-session') : null;
const curationDialog = $('#curation-dialog');
const grantForm = $('#curation-form');
const grantStatus = $('#curation-status');
const grantWritable = $('#curation-writable');
const grantConsent = $('#curation-confirm');
const grantIssue = $('#curation-issue');
const grantRevoke = $('#curation-revoke');
const grantToken = $('#curation-token');
const grantError = grantForm.querySelector('[role=alert]');
let grantRequest;
let grantExpiry;

function clearGrantToken() {
  grantToken.value = '';
  $('#curation-issued').hidden = true;
  $('#curation-copy-result').textContent = '';
}

function closeCuration() {
  grantRequest?.abort();
  clearTimeout(grantExpiry);
  clearGrantToken();
  grantForm.reset();
  curationDialog.close();
}

curationDialog.querySelector('.close').onclick = closeCuration;
curationDialog.oncancel = closeCuration;
curationDialog.onclose = () => { if (!curationDialog.open) closeCuration(); };
window.addEventListener('pagehide', closeCuration);

function curationSessionChanged() {
  if (!curationDialog.open) return;
  closeCuration();
  message('登录状态已变化，请刷新页面后再授权。', true);
}
if (curationSession) curationSession.onmessage = () => {
  curationSessionChanged();
  // A session change is not a cancellable navigation: never keep a different account's draft on screen.
  window.removeEventListener('beforeunload', warnAboutStudio);
  location.reload();
};
window.addEventListener('pageshow', event => { if (event.persisted) location.reload(); });

function renderGrant(grant, inactiveText) {
  grantRevoke.hidden = !grant.active;
  grantIssue.textContent = grant.active ? '重新签发令牌' : '签发令牌';
  if (!grant.active) {
    grantStatus.textContent = inactiveText;
    return;
  }
  const expiry = new Date(grant.expiresAt);
  grantStatus.textContent = `已授权 · ${grant.writable ? '可写私人草稿' : '只读'} · ${expiry.toLocaleString('zh-CN')} 到期`;
  grantExpiry = setTimeout(() => {
    clearGrantToken();
    renderGrant({active: false}, '授权已过期');
  }, expiry - Date.now());
}

// The dialog can close while a request is in flight. Never attach its result to a later opening.
async function requestGrant(method) {
  const actor = user;
  const body = method === 'POST' ? {writable: grantWritable.checked} : undefined;
  grantRequest?.abort();
  const {signal} = grantRequest = new AbortController();
  const current = () => !signal.aborted && curationDialog.open && user === actor;
  async function verifyMember() {
    const account = await api('/api/me', 'GET', undefined, signal);
    if (!current()) return false;
    if (account?.username === actor.username && !account.admin) return true;
    curationSessionChanged();
    return false;
  }

  clearTimeout(grantExpiry);
  clearGrantToken();
  grantError.textContent = '';
  grantConsent.checked = false;
  grantWritable.disabled = grantConsent.disabled = grantIssue.disabled = grantRevoke.disabled = true;
  grantStatus.textContent = method === 'GET' ? '正在读取授权状态…' : '正在处理授权…';
  try {
    if (method !== 'GET' && !await verifyMember()) return;
    const grant = await api('/api/curation/grant', method, body, signal);
    if (!current()) return;
    if (method !== 'DELETE' && !await verifyMember()) return;
    renderGrant(grant ?? {active: false}, method === 'DELETE' ? '已撤销授权' : '未授权');
    grantWritable.disabled = grantConsent.disabled = grantRevoke.disabled = false;
    if (method === 'POST') {
      grantToken.value = grant.token;
      $('#curation-issued').hidden = false;
      $('#curation-issued').scrollIntoView({block: 'nearest'});
    }
  } catch (error) {
    if (!current()) return;
    grantStatus.textContent = '授权状态未确认，请关闭后重新打开核对。';
    grantError.textContent = error.status ? error.message : `无法读取本机服务响应（${error.name}）。`;
  }
}

$('#open-curation').onclick = () => {
  if (busy || !user || user.admin) return;
  grantForm.reset();
  grantRevoke.hidden = true;
  grantIssue.textContent = '签发令牌';
  curationDialog.showModal();
  requestGrant('GET');
};
grantWritable.onchange = () => {
  grantConsent.checked = false;
  grantIssue.disabled = true;
};
grantConsent.onchange = () => { grantIssue.disabled = !grantConsent.checked; };
grantForm.onsubmit = event => {
  event.preventDefault();
  if (!grantIssue.disabled && grantConsent.checked) requestGrant('POST');
};
grantRevoke.onclick = () => requestGrant('DELETE');
$('#curation-copy').onclick = async () => {
  if (!curationDialog.open || !grantToken.value) return;
  const {signal} = grantRequest;
  const result = $('#curation-copy-result');
  try {
    await navigator.clipboard.writeText(grantToken.value);
    if (!signal.aborted && grantToken.value) result.textContent = '已复制，请勿粘贴到聊天中。';
  } catch (error) {
    if (signal.aborted || !grantToken.value) return;
    grantToken.select();
    result.textContent = `无法访问剪贴板（${error.name}），请手动复制选中的令牌。`;
  }
};
