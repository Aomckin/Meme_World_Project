// The local controls have no form, action or input names. Only publish() sends media.
const account = document.querySelector('#collection-tools').dataset.account;
const titleInput = document.querySelector('#new-title');
const imageInput = document.querySelector('#new-image');
const keep = document.querySelector('#keep-local');
const donate = document.querySelector('#donate');
const result = document.querySelector('#collection-result');
const list = document.querySelector('#local-list');
const count = document.querySelector('#local-count');
const query = document.querySelector('#local-query');
const template = document.querySelector('#local-card');
let db;

function openShelf() {
  return new Promise((resolve, reject) => {
    const req = indexedDB.open(`world-private-${account}`, 1);
    req.onupgradeneeded = () => req.result.createObjectStore('works', { autoIncrement: true, keyPath: 'id' });
    req.onerror = () => reject(req.error);
    req.onsuccess = () => resolve(req.result);
  });
}

function store(action, value) {
  return new Promise((resolve, reject) => {
    const tx = db.transaction('works', action === 'getAll' ? 'readonly' : 'readwrite');
    const bucket = tx.objectStore('works');
    const req = action === 'getAll' ? bucket.getAll() : bucket[action](value);
    tx.oncomplete = () => resolve(req.result);
    tx.onabort = () => reject(tx.error);
  });
}

function filterShelf() {
  const needle = query.value.trim().toLowerCase();
  let shown = 0;
  for (const card of list.children) {
    const fields = [card.querySelector('h2').textContent, card.querySelector('.tags').value,
      card.querySelector('.note').value];
    card.hidden = !fields.some(value => value.toLowerCase().includes(needle));
    if (!card.hidden) shown++;
  }
  count.textContent = `${shown} 件`;
}
query.addEventListener('input', filterShelf);

async function run(button, message, action) {
  button.disabled = true;
  message.textContent = '';
  try {
    await action();
  } catch (error) {
    message.textContent = error.name === 'QuotaExceededError' ? '本机空间不足，未保存也未上传。' : `未完成：${error.message}`;
  } finally {
    button.disabled = false;
  }
}

async function publish(title, blob) {
  // Check the current session *before* sending the file from a possibly stale tab.
  const session = await fetch('/api/collection/account', { cache: 'no-store' });
  if (!session.ok || (await session.json()).scope !== account) {
    throw new Error('账号已切换或已退出，请刷新后再贡献。');
  }
  const form = new FormData();
  form.set('title', title);
  form.set('destination', 'public');
  form.set('image', blob, 'artwork');
  const response = await fetch('/collection/upload', {
    method: 'POST', body: form, headers: { 'X-World-Account': account }
  });
  if (!response.ok) {
    const doc = new DOMParser().parseFromString(await response.text(), 'text/html');
    throw new Error(doc.querySelector('[role=alert]')?.textContent || `提交失败（${response.status}）`);
  }
  location.assign(response.url);
}

function show(work) {
  const card = template.content.firstElementChild.cloneNode(true);
  card.querySelector('h2').textContent = work.title;
  const url = URL.createObjectURL(work.blob);
  card.querySelector('img').src = url;
  const link = card.querySelector('a');
  link.href = url;
  link.download = `${work.title}.${work.blob.type.split('/')[1]}`;
  const tags = card.querySelector('.tags');
  const note = card.querySelector('.note');
  tags.value = work.tags;
  note.value = work.note;
  const message = card.querySelector('[role=status]');
  const save = card.querySelector('.save');
  const remove = card.querySelector('.remove');
  const publishButton = card.querySelector('.publish');
  save.onclick = () => run(save, message, async () => {
    await store('put', { ...work, tags: tags.value, note: note.value });
    message.textContent = '本机记录已保存。';
  });
  remove.onclick = () => run(remove, message, async () => {
    if (!confirm('仅移除这份浏览器缓存和本机记录？不会删除原文件或公共馆藏。')) return;
    await store('delete', work.id);
    URL.revokeObjectURL(url);
    card.remove();
    filterShelf();
  });
  publishButton.onclick = () => run(publishButton, message, () => publish(work.title, work.blob));
  list.prepend(card);
}

async function add(local) {
  const title = titleInput.value.trim();
  const file = imageInput.files[0];
  if (!title || !file) throw new Error('请填写藏品名称并选择图片。');
  if (!file.size || file.size > 8 * 1024 * 1024) throw new Error('请选择不超过 8 MiB 的图片。');
  if (!local) {
    if (confirm(`将《${title}》的原图和标题交给公共馆藏？原图可能含位置等元数据，贡献后个人不能撤回。`)) {
      await publish(title, file);
    }
    return;
  }
  if (!['image/png', 'image/jpeg', 'image/gif'].includes(file.type)) throw new Error('请选择 PNG、JPEG 或 GIF。');
  const blob = new Blob([await file.arrayBuffer()], { type: file.type });
  const bitmap = await createImageBitmap(blob);
  const pixels = bitmap.width * bitmap.height;
  bitmap.close();
  if (pixels > 12000000) throw new Error('图片超过 1,200 万像素。');
  const work = { title, blob, tags: '', note: '' };
  work.id = await store('add', work);
  show(work);
  titleInput.value = imageInput.value = query.value = '';
  filterShelf();
  result.textContent = '已存到本机，未上传。';
}

donate.onclick = () => run(donate, result, () => add(false));
donate.disabled = false;
window.addEventListener('pageshow', event => { if (event.persisted) location.reload(); });
window.addEventListener('pagehide', () => {
  list.replaceChildren();
  db?.close();
});
try {
  db = await openShelf();
  for (const work of await store('getAll')) show(work);
  filterShelf();
  keep.onclick = () => run(keep, result, () => add(true));
  keep.disabled = false;
} catch (error) {
  document.querySelector('#storage-warning').textContent = `无法使用浏览器本机存储，不会改为上传。${error.message}`;
}
