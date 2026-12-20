// Installed only for a public exhibition. The camera and current work stay mounted while logging in.
export function collection(detail, exhibitionId) {
  detail.append(document.querySelector('#walk-actions').content.cloneNode(true));
  const button = detail.querySelector('#walk-collect');
  const notice = detail.querySelector('#walk-collect-error');
  const dialog = detail.querySelector('#walk-login');
  const form = dialog.querySelector('form');
  const error = form.querySelector('[role=alert]');
  const submit = form.querySelector('[type=submit]');
  const channel = 'BroadcastChannel' in window ? new BroadcastChannel('world-session') : null;
  if (channel) channel.onmessage = () => location.reload();
  let work, user, busy = true;
  let saved = new Set();

  function update() {
    if (!work) return;
    const owned = saved.has(work.artifactId);
    button.dataset.artifactId = work.artifactId;
    button.hidden = !!user?.admin;
    button.disabled = busy || owned;
    button.textContent = owned ? '已收藏' : busy ? '请稍候…' : user ? '加入收藏' : '登录后收藏';
  }
  async function request(path, method = 'GET', body) {
    const response = await fetch(path,{method, cache:'no-store',
      headers: method === 'POST' ? {'Content-Type':'application/json','X-World-Client':'java-mvp'} : {},
      body: JSON.stringify(body)});
    if (response.status === 401 && path === '/api/me') return null;
    if (!response.ok) {
      if (response.status === 401) { user = null; saved.clear(); }
      throw new Error((await response.json()).message || `请求失败（${response.status}）`);
    }
    if (method === 'GET' || body) return response.json();
  }
  async function save(id) {
    await request(`/api/collection/${id}?exhibitionId=${exhibitionId}`, 'POST');
    saved.add(id);
  }
  async function run(action) {
    busy = submit.disabled = true;
    notice.textContent = error.textContent = '';
    update();
    try { await action(); }
    catch (failure) { (dialog.open ? error : notice).textContent = failure.message; }
    finally { busy = submit.disabled = false; update(); }
  }
  button.onclick = () => {
    if (user) return run(() => save(work.artifactId));
    dialog.querySelector('p span').textContent = work.title;
    error.textContent = '';
    dialog.showModal();
  };
  dialog.querySelector('[data-close]').onclick = () => { if (!busy) dialog.close(); };
  dialog.oncancel = event => { if (busy) event.preventDefault(); };
  dialog.onclose = () => form.reset();
  const account = accountForm(form,() => true);
  form.onsubmit = event => {
    event.preventDefault();
    if (busy) return;
    const id = work.artifactId;
    run(async () => {
      const {path,body} = account();
      user = await request(path,'POST',body);
      channel?.postMessage('changed');
      dialog.close();
      if (user.admin) throw new Error('馆员账号不参与收藏，请使用普通账号。');
      await save(id);
      saved = new Set(await request('/api/collection/ids'));
    });
  };
  run(async () => {
    user = await request('/api/me');
    if (user && !user.admin) saved = new Set(await request('/api/collection/ids'));
  });
  return item => {
    work = item;
    notice.textContent = '';
    update();
  };
}
