'use strict';

// Keep only the current session's place, never cards, edits or selections, across visits.
let deskPosition = {}, closeDesk;
function leaveDesk() {
  closeDesk?.();
  closeDesk = null;
}
function resetDesk(keepView = false) {
  leaveDesk();
  deskPosition = keepView ? {view:deskPosition.view} : {};
}

// Write in the original click's activation window. Never copy a thumbnail in place of the actual image.
async function copyDeskImage(id) {
  if (!navigator.clipboard?.write || !window.ClipboardItem) throw new Error('当前浏览器不支持复制图片，请下载原图。');
  async function pixels() {
    const response = await fetch(`/media/${id}/original`,{cache:'no-store',mode:'same-origin',redirect:'error'});
    if (!response.ok) throw new Error('原图暂不可用，请刷新收藏。');
    const image = await createImageBitmap(await response.blob());
    const canvas = document.createElement('canvas');
    canvas.width = image.width;
    canvas.height = image.height;
    try { canvas.getContext('2d').drawImage(image,0,0); }
    finally { image.close(); }
    return new Promise((resolve,reject) => canvas.toBlob(blob =>
      blob ? resolve(blob) : reject(new Error('图片转换失败，请下载原图。')),'image/png'));
  }
  const png = pixels();
  try {
    await Promise.all([png,navigator.clipboard.write([new ClipboardItem({'image/png':png})])]);
  } catch (reason) {
    if (reason.name === 'NotAllowedError') throw new Error('未能复制，请检查剪贴板权限或下载原图。');
    throw reason;
  }
}

function openDesk(items, index) {
  $('#shelves').append(clone('#shelf-template'));
  $('#desk-filters').append(clone('#filter-template'));
  $('#selection').append(clone('#batch-template'));
  const search = $('#collection-search');
  const order = $('#collection-order');
  search.value = deskPosition.search ?? '';
  order.value = deskPosition.order ?? 'latest';
  const picked = new Set();
  const cards = new Map();
  const pageSize = 24;
  let page, visible, matches, viewer, folderNames;
  let folder = index.folders.find(f => f.id === deskPosition.folder) ?? null;
  let tag = deskPosition.tag ?? '';
  let view = deskPosition.view ?? 'wall';
  closeDesk = () => {
    deskPosition = {search:search.value,order:order.value,folder:folder?.id,tag,page,view,y:window.scrollY};
    clearTimeout(thumbnailTimer);
    viewer?.close();
    viewer?.remove();
    organizer.close();
    delete works.dataset.view;
  };
  const tags = id => index.tags[id] || [];
  const folders = id => index.memberships[id] || [];
  const date = new Intl.DateTimeFormat('zh-CN', {year:'numeric', month:'2-digit', day:'2-digit', hour:'2-digit', minute:'2-digit', hour12:false});

  function filterButton(text, active, action) {
    const button = document.createElement('button');
    button.textContent = text;
    button.setAttribute('aria-pressed',active);
    button.onclick = action;
    return button;
  }
  const modes = document.createElement('div');
  modes.className = 'desk-modes';
  modes.setAttribute('role','group');
  modes.setAttribute('aria-label','收藏视图');
  for (const [key,name] of [['wall','藏品墙'],['gallery','画廊'],['arrange','整理台']]) {
    const button = filterButton(name,view === key,() => {
      view = key;
      for (const option of modes.children) option.setAttribute('aria-pressed',option === button);
      draw(page);
    });
    button.dataset.deskView = key;
    modes.append(button);
  }
  $('#desk-filters .desk-status').append(modes);

  function filters() {
    folderNames = new Map(index.folders.map(f => [f.id,f.name]));
    const counts = new Map(), labels = new Map();
    for (const item of items) {
      for (const id of folders(item.id)) counts.set(id, (counts.get(id) || 0) + 1);
      for (const name of tags(item.id)) labels.set(name, (labels.get(name) || 0) + 1);
    }
    if (!labels.has(tag)) tag = '';
    const folderList = $('#folder-list');
    folderList.replaceChildren();
    for (const entry of [null, ...index.folders]) {
      const button = filterButton(entry?.name ?? '全部收藏', entry === folder, () => {
        folder = entry; filters(); draw(0);
      });
      const count = document.createElement('span');
      count.textContent = entry ? counts.get(entry.id) || 0 : items.length;
      button.append(count);
      folderList.append(button);
    }
    $('#folder-rename').hidden = !folder;
    const tagList = $('#tag-list');
    tagList.replaceChildren();
    for (const [name,n] of [...labels].sort((a,b) => b[1]-a[1])) {
      const button = filterButton(`# ${name} · ${n}`, tag === name, () => {
        tag = tag === name ? '' : name; filters(); draw(0);
      });
      tagList.append(button);
    }
  }

  function selection() {
    const n = picked.size;
    $('#selection').hidden = !n;
    const hidden = n - visible.filter(item => picked.has(item.id)).length;
    $('#picked-count').textContent = `已选 ${n} 件` + (hidden ? `（含本页外 ${hidden} 件）` : '');
    $('#to-studio').disabled = n > 30;
    $('#to-studio').textContent = n > 30 ? '布展最多 30 件' : '创建主题展览 →';
    $('#select-page').disabled = !visible.length;
    $('#select-page').textContent = visible.length && visible.every(item => picked.has(item.id)) ? '取消本页选择' : '全选本页';
    const positions = new Map([...picked].map((id,i) => [id,i+1]));
    for (const {id} of visible) {
      const card = cards.get(id);
      card.querySelector('.pick input').checked = picked.has(id);
      card.querySelector('.pick span').textContent = picked.has(id) ? `第 ${positions.get(id)} 件` : '选择';
    }
  }
  function choose(group, checked) {
    const ids = group.map(item => item.id);
    if (checked && new Set([...picked,...ids]).size > 200) {
      message('一次最多整理 200 件，请分批选择。', true);
    } else {
      for (const id of ids) checked ? picked.add(id) : picked.delete(id);
      message('');
    }
    selection();
  }
  function remove(id) {
    viewer?.close();
    items = items.filter(item => item.id !== id);
    picked.delete(id);
    cards.delete(id);
    filters(); draw(page);
  }
  let playing;
  function stopGif() {
    if (!playing) return;
    playing.img.src = playing.poster;
    playing = null;
  }
  function createItem(item) {
    const card = artwork(item);
    const frame = card.querySelector('.frame');
    frame.setAttribute('aria-haspopup','dialog');
    frame.setAttribute('aria-label',`查看《${item.title}》与编辑详情`);
    frame.onclick = e => {
      if (e.ctrlKey || e.metaKey || e.shiftKey || e.altKey) return;
      e.preventDefault();
      if (!busy) inspect(item);
    };
    card.style.setProperty('--desk-ratio',item.width / item.height);
    if (item.mime === 'image/gif') {
      card.classList.add('desk-gif');
      const img = frame.querySelector('img');
      frame.onmouseenter = () => {
        if (img.hidden) return;
        playing = {img,poster:img.src};
        img.src = frame.href;
      };
      frame.onmouseleave = stopGif;
    }
    const pick = document.createElement('label');
    pick.className = 'pick';
    const box = document.createElement('input');
    box.type = 'checkbox';
    box.setAttribute('aria-label',`选择《${item.title}》`);
    box.onchange = () => choose([item],box.checked);
    pick.append(box,document.createElement('span'));
    const quick = document.createElement('button');
    quick.className = 'quick-copy';
    const gif = item.mime === 'image/gif';
    quick.textContent = gif ? '复制静态图' : '复制图片';
    quick.title = gif ? '只复制首帧，保留动画请下载原件' : '复制原图像素到剪贴板';
    quick.onclick = () => run(quick,async () => {
      await copyDeskImage(item.id);
      celebrate(gif ? '已复制首帧' : '已复制',item.title);
    });
    card.prepend(pick,quick);
    const stamp = document.createElement('small');
    stamp.className = 'stamp';
    stamp.textContent = item.collectedAt ? `${date.format(new Date(item.collectedAt))} 收藏` : '收藏时间未记录';
    const personal = document.createElement('div');
    personal.className = 'personal';
    card.querySelector('.caption h3').after(stamp,personal);
    card.append(editor(item,remove),curationEditor(item));
    cards.set(item.id,card);
    return card;
  }
  function itemCard(item) {
    const card = cards.get(item.id) || createItem(item);
    const personal = card.querySelector('.personal');
    personal.replaceChildren();
    for (const name of tags(item.id)) {
      const chip = document.createElement('span');
      chip.textContent = `# ${name}`;
      personal.append(chip);
    }
    if (folders(item.id).length) {
      const label = document.createElement('small');
      label.textContent = `收藏夹 · ${folders(item.id).map(id => folderNames.get(id)).join(' / ')}`;
      personal.append(label);
    }
    return card;
  }
  function draw(target) {
    clearTimeout(thumbnailTimer);
    stopGif();
    works.dataset.view = view;
    const needle = search.value.trim().toLocaleLowerCase();
    matches = items.filter(item => (!folder || folders(item.id).includes(folder.id)) &&
      (!tag || tags(item.id).includes(tag)) && (!needle || [item.title,item.note,item.reflection,...tags(item.id)].some(s => s?.toLocaleLowerCase().includes(needle))));
    // The API is newest first, with fixed-width UTC timestamps. Unknown dates remain last either way.
    if (order.value === 'earliest') matches.sort((a,b) => (a.collectedAt || '~') < (b.collectedAt || '~') ? -1 : (a.collectedAt === b.collectedAt ? 0 : 1));
    const pages = Math.ceil(matches.length/pageSize);
    page = Math.max(0, Math.min(target,pages-1));
    visible = matches.slice(page*pageSize,(page+1)*pageSize);
    $('#count').textContent = `${folder?.name ?? '全部收藏'}　·　${matches.length} 件`;
    $('#reset-filters').hidden = !needle && !folder && !tag;
    works.replaceChildren();
    const pending = new Map();
    for (const item of visible) {
      const card = itemCard(item);
      if (!item.thumbnailReady && card.querySelector('.frame img').hidden) pending.set(item.id,card);
      works.append(card);
    }
    if (!matches.length) {
      const empty = document.createElement('div');
      empty.className = 'empty';
      empty.textContent = !items.length ? '还没有收藏。逛逛主题展览，挑一件喜欢的作品带回来。' :
          folder && !needle && !tag ? '收藏夹还是空的。回到全部收藏，勾选作品后加入这个收藏夹。' : '没有找到匹配的收藏，试试清除筛选。';
      works.append(empty);
    }
    watchThumbnails(pending);
    const pager = $('#pages');
    pager.replaceChildren();
    if (pages > 1) {
      const prev = document.createElement('button'), next = document.createElement('button');
      prev.textContent = '← 上一页'; next.textContent = '下一页 →';
      prev.disabled = page === 0; next.disabled = page === pages-1;
      prev.onclick = () => { draw(page-1); $('#desk-filters').scrollIntoView(); };
      next.onclick = () => { draw(page+1); $('#desk-filters').scrollIntoView(); };
      pager.append(prev,`${page+1} / ${pages}`,next);
    }
    selection();
  }

  function inspect(start) {
    stopGif();
    const dialog = viewer = document.createElement('dialog');
    dialog.id = 'desk-viewer';
    dialog.setAttribute('aria-labelledby','desk-title');
    dialog.innerHTML = `
      <div class="desk-view-tools">
        <button class="desk-prev" aria-label="上一张" aria-keyshortcuts="ArrowLeft">←</button>
        <span class="desk-index" aria-live="polite"></span>
        <button class="desk-next" aria-label="下一张" aria-keyshortcuts="ArrowRight">→</button>
        <button class="close" aria-label="关闭" autofocus>×</button>
      </div>
      <div class="desk-lightbox">
        <div class="desk-mat"><img class="desk-original"></div>
        <div class="desk-detail">
          <div class="desk-tools"><button class="desk-copy primary">复制图片</button>
            <small role="status"></small></div>
          <p role="alert"></p>
        </div>
      </div>`;
    const prev = dialog.querySelector('.desk-prev'), next = dialog.querySelector('.desk-next');
    const picture = dialog.querySelector('.desk-original'), detail = dialog.querySelector('.desk-detail');
    const copy = dialog.querySelector('.desk-copy'), status = dialog.querySelector('[role=status]');
    const error = dialog.querySelector('[role=alert]');
    // Move the actual forms so drafts and save indicators survive switching photos and views.
    let card, current = matches.indexOf(start);
    function restore() {
      if (!card) return;
      card.append(detail.querySelector('.note'),detail.querySelector('.curation-info'));
      card.style.minHeight = '';
    }
    function display(i) {
      if (i < 0 || i >= matches.length || busy) return;
      restore();
      current = i;
      const item = matches[i], gif = item.mime === 'image/gif';
      card = itemCard(item);
      if (view === 'arrange' && card.isConnected) card.style.minHeight = `${card.offsetHeight}px`;
      dialog.dataset.id = item.id;
      dialog.querySelector('.desk-index').textContent = `${i+1} / ${matches.length}`;
      prev.disabled = i === 0;
      next.disabled = i === matches.length-1;
      error.textContent = '';
      copy.disabled = true;
      status.textContent = gif ? 'GIF 仅复制静态图，下载可保留动画。' : '';
      picture.alt = item.title;
      picture.src = card.querySelector('.frame').href;
      const caption = card.querySelector('.caption').cloneNode(true);
      caption.querySelector('h3').id = 'desk-title';
      caption.querySelector('.history-button').onclick = e => openHistory(e.currentTarget,item);
      if (gif) caption.querySelector('.download').textContent = '下载动画 ↓';
      detail.querySelector('.caption')?.remove();
      detail.prepend(caption);
      detail.append(card.querySelector('.note'),card.querySelector('.curation-info'));
      if (dialog.open && (!dialog.contains(document.activeElement) || document.activeElement.disabled)) {
        dialog.querySelector('.close').focus({preventScroll:true});
      }
      detail.scrollTop = 0;
      dialog.scrollTop = 0;
    }
    picture.onload = () => { copy.disabled = false; };
    picture.onerror = () => { error.textContent = '原图暂不可用，请刷新收藏。'; };
    copy.onclick = () => run(copy,async () => {
      await copyDeskImage(matches[current].id);
      status.textContent = matches[current].mime === 'image/gif' ? '已复制静态图。下载可保留动画。' : '已复制图片。';
    });
    dialog.onkeydown = e => {
      if (e.altKey || e.ctrlKey || e.metaKey || e.isComposing || e.target.closest('input,textarea,select,[contenteditable]')) return;
      if (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight') return;
      e.preventDefault();
      display(current + (e.key === 'ArrowLeft' ? -1 : 1));
    };
    prev.onclick = () => display(current-1);
    next.onclick = () => display(current+1);
    dialog.querySelector('.close').onclick = () => { if (!busy) dialog.close(); };
    dialog.oncancel = e => { if (busy) e.preventDefault(); };
    dialog.onclose = () => {
      restore();
      dialog.remove();
      viewer = null;
    };
    document.body.append(dialog);
    display(current);
    dialog.showModal();
  }

  function organize(mode) {
    if (busy) return;
    const dialog = $('#organizer');
    const edit = $('#organize-name'), list = $('#organize-folder');
    const isTag = mode === 'tag', filing = mode === 'file', rename = mode === 'rename';
    const usingList = filing && index.folders.length > 0;
    const ids = [...picked];
    $('#organize-title').textContent = isTag ? '整理私人标签' : rename ? '重命名收藏夹' : filing ? '整理到收藏夹' : '新建收藏夹';
    dialog.querySelector('.hint').textContent = isTag || filing ? `应用于所选 ${ids.length} 件收藏，含其他页和已筛走的作品。` : '收藏夹只对你可见。';
    $('#edit-label').hidden = edit.disabled = usingList;
    $('#edit-label span').textContent = isTag ? '私人标签（一次一个）' : '收藏夹名';
    edit.maxLength = isTag ? 24 : 40;
    edit.value = rename ? folder.name : isTag ? tag : '';
    $('#tag-options').replaceChildren();
    if (isTag) for (const name of new Set(items.flatMap(item => tags(item.id)))) $('#tag-options').append(new Option(name,name));
    $('#choose-folder').hidden = list.disabled = !usingList;
    list.replaceChildren();
    if (usingList) for (const f of index.folders) list.add(new Option(f.name,f.id,false,f===folder));
    const submit = dialog.querySelector('.primary'), remove = dialog.querySelector('.danger');
    submit.textContent = isTag ? '添加标签' : usingList ? '加入收藏夹' : filing ? '新建并加入' : rename ? '保存' : '新建';
    remove.hidden = !isTag && !usingList;
    remove.textContent = isTag ? '移除标签' : '从夹中移出';
    const form = dialog.querySelector('form');
    form.onsubmit = event => {
      event.preventDefault();
      const add = event.submitter === submit;
      run(event.submitter, async () => {
        let folderId = Number(list.value);
        const value = edit.value.trim();
        if (!isTag && !usingList) {
          const saved = await api('/api/collection/folders' + (rename ? `/${folder.id}` : ''),
              rename ? 'PUT' : 'POST', filing ? {name:value,ids} : {name:value});
          if (rename) folder.name = saved.name;
          else index.folders.push(saved);
          folderId = saved.id;
        }
        if (filing || isTag) {
          if (usingList || isTag) await api('/api/collection/organize','POST',isTag ? {ids,tag:value,add} : {ids,folderId,add});
          const groups = isTag ? index.tags : index.memberships;
          const key = isTag ? value : folderId;
          for (const id of ids) {
            const group = new Set(groups[id]);
            add ? group.add(key) : group.delete(key);
            groups[id] = [...group];
          }
        }
        dialog.close();
        filters(); draw(page);
        message(isTag || filing ? `已整理 ${ids.length} 件收藏。` : '收藏夹已保存。');
      });
    };
    dialog.showModal();
    (usingList ? list : edit).focus();
  }
  search.oninput = order.onchange = () => draw(0);
  $('#reset-filters').onclick = () => { search.value = ''; tag = ''; folder = null; filters(); draw(0); };
  $('#select-page').onclick = () => choose(visible,visible.some(item => !picked.has(item.id)));
  $('#clear-picks').onclick = () => { picked.clear(); selection(); };
  $('#folder-create').onclick = () => organize('create');
  $('#folder-rename').onclick = () => organize('rename');
  $('#batch-tag').onclick = () => organize('tag');
  $('#batch-folder').onclick = () => organize('file');
  $('#to-studio').onclick = e => run(e.currentTarget,() => studio(null,[...picked]));
  filters(); draw(deskPosition.page ?? 0);
  window.scrollTo(0,deskPosition.y ?? 0);
}

const organizer = $('#organizer');
organizer.querySelector('.close').onclick = () => { if (!busy) organizer.close(); };
organizer.oncancel = e => { if (busy) e.preventDefault(); };
organizer.onclose = () => {
  const form = organizer.querySelector('form');
  form.onsubmit = null;
  form.reset();
  $('#tag-options').replaceChildren();
  $('#organize-folder').replaceChildren();
  organizer.querySelector('[role=alert]').textContent = '';
};
