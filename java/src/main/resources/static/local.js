'use strict';

// A site-local cache, not an access-control boundary against someone using the same browser profile.
// Only read the active member's records. Resolve writes on commit, not on request success.
async function localRecords(owner, change) {
  if (!owner || user?.username !== owner || user.admin || room !== 'local') throw new Error('请先登录个人账号。');
  try {
    const db = await new Promise((resolve, reject) => {
      const request = indexedDB.open('world-local-album', 1);
      request.onupgradeneeded = () => {
        const store = request.result.createObjectStore('pictures', {keyPath:['owner','id']});
        store.createIndex('by-owner', 'owner');
      };
      request.onerror = () => reject(request.error);
      request.onsuccess = () => resolve(request.result);
    });
    try {
      return await new Promise((resolve, reject) => {
        const tx = db.transaction('pictures', change ? 'readwrite' : 'readonly');
        const store = tx.objectStore('pictures');
        let result;
        tx.oncomplete = () => resolve(result);
        tx.onabort = () => reject(tx.error || new Error('另一页已更改或移除了这件私藏。请刷新后再试。'));
        if (!change) {
          const query = store.index('by-owner').getAll(owner);
          query.onsuccess = () => { result = query.result; };
        } else if (!change.original) {
          store.add(change.saved);
        } else {
          // A stale editor must never recreate a removed picture or overwrite newer edits.
          const key = [owner,change.original.id];
          const current = store.get(key);
          current.onsuccess = () => {
            if (current.result?.revision !== change.original.revision) return tx.abort();
            if (change.saved) store.put(change.saved);
            else store.delete(key);
          };
        }
      });
    } finally { db.close(); }
  } catch (error) {
    if (error.name === 'QuotaExceededError') throw new Error('浏览器存储空间不足。未保存，请保留原件，腾出空间再试。');
    if (error.name === 'Error') throw error;
    throw new Error('无法读写本机私藏。请允许站点存储并检查剩余空间，图片不会转为上传。');
  }
}

const localEditor = $('#local-editor');
const localView = $('#local-view');
const localAdd = $('#local-add');
const localPreview = $('#local-preview');
function releaseLocalImages() {
  for (const image of works.querySelectorAll('img[src^="blob:"]')) URL.revokeObjectURL(image.src);
}
function leaveLocal() {
  releaseLocalImages();
  localAdd.disabled = true;
  localAdd.onclick = null;
  localEditor.close();
  localView.close();
}
localView.querySelector('.close').onclick = () => localView.close();
localView.onclose = () => {
  localView.querySelector('img').removeAttribute('src');
  $('#local-view-title').textContent = '';
};
function clearLocalPreview() {
  if (localPreview.src) URL.revokeObjectURL(localPreview.src);
  localPreview.removeAttribute('src');
  localPreview.hidden = true;
}
localEditor.querySelector('.close').onclick = () => { if (!busy) localEditor.close(); };
localEditor.oncancel = event => { if (busy) event.preventDefault(); };
localEditor.onclose = () => {
  clearLocalPreview();
  const edit = localEditor.querySelector('form');
  edit.reset();
  edit.onsubmit = edit.elements.image.onchange = null;
  edit.querySelector('[role=alert]').textContent = '';
};

async function openLocal() {
  const owner = user?.username;
  const items = await localRecords(owner);
  items.sort((a,b) => b.created - a.created);
  $('#desk-filters').append(clone('#local-tools'));
  $('#local-owner').textContent = `仅此浏览器 · ${owner} · 不上传、不跨设备同步`;
  const search = $('#local-search');
  let page = 0;
  const size = 12;

  function editPicture(original) {
    if (busy) return;
    const edit = localEditor.querySelector('form');
    const {image,title,tags,description} = edit.elements;
    const save = edit.querySelector('.primary');
    const error = edit.querySelector('[role=alert]');
    $('#local-heading').textContent = original ? '编辑本机私藏' : '添加本机私藏';
    $('#local-picker').hidden = image.disabled = !!original;
    save.textContent = original ? '保存修改' : '仅存本机';
    save.disabled = !original;
    let picture = original?.picture;
    if (original) {
      title.value = original.title;
      tags.value = original.tags.join('，');
      description.value = original.description;
      localPreview.src = URL.createObjectURL(picture);
      localPreview.hidden = false;
    }
    image.onchange = async () => {
      const file = image.files[0];
      save.disabled = true;
      picture = null;
      error.textContent = '';
      clearLocalPreview();
      if (!file) return;
      if (!['image/png','image/jpeg'].includes(file.type) || file.size > 8*1024*1024) {
        error.textContent = '请选择不超过 8 MiB 的 PNG 或 JPEG 图片。';
        return;
      }
      try {
        // Snapshot bytes rather than persisting a reference to the source file or its name.
        const bytes = new Uint8Array(await file.arrayBuffer());
        if (image.files[0] !== file) return;
        const signature = file.type === 'image/png' ? [137,80,78,71,13,10,26,10] : [255,216,255];
        if (!signature.every((value,i) => bytes[i] === value)) throw new Error();
        const blob = new Blob([bytes], {type:file.type});
        localPreview.src = URL.createObjectURL(blob);
        await localPreview.decode();
        if (image.files[0] !== file) return;
        if (localPreview.naturalWidth * localPreview.naturalHeight > 12000000) {
          error.textContent = '图片超出 1200 万像素，请缩小后再试。';
          return;
        }
        picture = blob;
        localPreview.hidden = save.disabled = false;
        if (!title.value) title.value = file.name.replace(/\.[^.]+$/, '').slice(0,120);
      } catch {
        if (image.files[0] === file) error.textContent = '无法读取这张图片，请重新选择 PNG 或 JPEG 原图。';
      }
    };
    edit.onsubmit = event => {
      event.preventDefault();
      if (save.disabled || !picture) return;
      run(save, async () => {
        const saved = {
          owner, id: original?.id ?? crypto.randomUUID(), created: original?.created ?? Date.now(),
          revision: (original?.revision ?? 0) + 1, picture, title: title.value.trim(),
          tags: [...new Set(tags.value.split(/[,，]/).map(tag => tag.trim()).filter(Boolean))],
          description: description.value.trim()
        };
        if (!saved.title) throw new Error('请填写私藏标题。');
        await localRecords(owner,{original,saved});
        localEditor.close();
        if (original) items[items.indexOf(original)] = saved;
        else { items.unshift(saved); search.value = ''; page = 0; }
        draw(page);
        message('已保存在当前浏览器，未上传。');
      });
    };
    localEditor.showModal();
  }

  function cardFor(item) {
    const card = clone('#local-card');
    const url = URL.createObjectURL(item.picture);
    const frame = card.querySelector('.frame');
    frame.setAttribute('aria-label',`查看《${item.title}》`);
    frame.querySelector('img').src = url;
    frame.onclick = () => {
      $('#local-view-title').textContent = item.title;
      localView.querySelector('img').src = url;
      localView.showModal();
    };
    card.querySelector('h3').textContent = item.title;
    card.querySelector('.number').textContent = new Date(item.created).toLocaleDateString('zh-CN');
    card.querySelector('.size').textContent = `${Math.ceil(item.picture.size/1024)} KiB`;
    card.querySelector('.credit').textContent = item.description;
    for (const tag of item.tags) {
      const chip = document.createElement('span');
      chip.textContent = tag;
      card.querySelector('.personal').append(chip);
    }
    const download = card.querySelector('.local-export');
    download.href = url;
    download.download = item.title + (item.picture.type === 'image/png' ? '.png' : '.jpg');
    card.querySelector('.local-edit').onclick = () => editPicture(item);
    card.querySelector('.local-share button').onclick = () => { if (!busy) offerLocal(item.picture,owner); };
    const remove = card.querySelector('.local-delete');
    remove.onclick = () => {
      if (busy || !confirm(`移除《${item.title}》的本机副本、标签和描述？此操作无法撤销，不影响已贡献的作品或账号收藏。`)) return;
      run(remove, async () => {
        await localRecords(owner,{original:item});
        items.splice(items.indexOf(item),1);
        draw(page);
        message('已移除本机副本。');
      });
    };
    return card;
  }

  function draw(target) {
    const query = search.value.trim().toLowerCase();
    const matches = items.filter(item => [item.title,item.description,...item.tags].some(v => v.toLowerCase().includes(query)));
    const pages = Math.ceil(matches.length/size);
    page = Math.max(0,Math.min(target,pages-1));
    releaseLocalImages();
    works.replaceChildren();
    $('#count').textContent = query ? `找到 ${matches.length} 件 · 共 ${items.length} 件` : `本机留存　·　${items.length} 件`;
    for (const item of matches.slice(page*size,(page+1)*size)) works.append(cardFor(item));
    if (!matches.length) {
      const empty = document.createElement('p');
      empty.className = 'empty';
      empty.textContent = query ? '没有找到匹配的私藏，试试别的词。' : '还没有本机私藏。点「仅存本机」，收下第一张不想公开的图片。';
      works.append(empty);
    }
    const pager = $('#pages');
    pager.replaceChildren();
    if (pages > 1) {
      const prev = document.createElement('button'), next = document.createElement('button');
      prev.textContent = '上一页'; next.textContent = '下一页';
      prev.disabled = page === 0; next.disabled = page === pages-1;
      prev.onclick = () => { draw(page-1); search.scrollIntoView(); };
      next.onclick = () => { draw(page+1); search.scrollIntoView(); };
      pager.append(prev,`${page+1} / ${pages}`,next);
    }
  }
  localAdd.disabled = false;
  localAdd.onclick = () => editPicture();
  search.oninput = () => draw(0);
  draw(0);
}
