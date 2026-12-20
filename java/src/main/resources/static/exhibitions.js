'use strict';

const stage = $('#exhibition-page');
const clone = selector => $(selector).content.firstElementChild.cloneNode(true);

function confirmLeaveStudio() {
  return !$('#studio-status[data-dirty=true]') || confirm('还有未保存的布展变更。放弃这些修改并离开吗？');
}

function warnAboutStudio(event) {
  event.preventDefault();
  event.returnValue = true;
}

function galleryMode(detail) {
  window.removeEventListener('beforeunload', warnAboutStudio);
  window.removeEventListener('scroll', wallProgress);
  window.removeEventListener('resize', wallProgress);
  $('.intro').hidden = $('.bar').hidden = works.hidden = detail;
  $('#exhibition-space').hidden = !detail;
  stage.replaceChildren();
  $('#reload-exhibition').hidden = true;
  $('#back-exhibitions').textContent = '←　全部展览';
  $('#back-exhibitions').onclick = e => run(e.currentTarget, () => confirmLeaveStudio() && show('exhibitions'));
}

function shareLink(button, path) {
  const url = new URL(path,location.origin);
  const note = document.createElement('p');
  note.className = 'share-note';
  note.setAttribute('role','status');
  const scope = location.protocol === 'https:' ? '仅限能连接本馆的会员，首次注册需另向馆员领取邀请。' : '本机地址只能在这台电脑上打开。';
  button.after(note);
  button.hidden = false;
  button.onclick = async () => {
    try {
      await navigator.clipboard.writeText(url.href);
      note.textContent = `链接已复制。${scope}`;
    } catch (error) {
      note.textContent = `请手动复制。${scope}`;
      const input = document.createElement('input');
      input.readOnly = true;
      input.setAttribute('aria-label','分享链接');
      input.value = url.href;
      note.append(input);
      input.select();
    }
  };
}

function setPicture(img, id, title) {
  img.alt = title;
  img.onerror = () => {
    if (img.src.endsWith('/thumbnail')) img.src = `/media/${id}/original`;
    else img.alt = '作品暂不可用';
  };
  img.src = `/media/${id}/thumbnail`;
}

function exhibitionList(entries) {
  $('#count').textContent = `展览目录　·　${entries.length} 场`;
  if (!entries.length) {
    const empty = document.createElement('p');
    empty.className = 'empty';
    empty.textContent = user && !user.admin ? '展厅还是空的。从你的收藏里选几件作品，办第一场展吧。' : '这里还没有公开的展览。';
    works.append(empty);
  }
  for (const show of entries) {
    const card = createCard('#exhibition-listing', show);
    const cover = card.querySelector('img');
    if (show.coverId) setPicture(cover, show.coverId, show.title);
    else {
      cover.hidden = true;
      card.querySelector('.poster span').hidden = false;
    }
    card.querySelector('.visibility').textContent = show.published ? '公开展出' : '仅自己可见';
    card.querySelector('.credit').textContent = `策展人　${show.owner}　·　${show.count} 件作品`;
    card.querySelector('.short-intro').textContent = show.intro;
    const button = card.querySelector('.visit-exhibition');
    button.textContent = show.published ? '进入展厅　→' : '预览与编辑　→';
    button.onclick = () => run(button, () => visit(show.id));
    if (!show.published && show.count) {
      const links = document.createElement('div');
      links.className = 'links';
      const preview = document.createElement('a');
      preview.className = 'draft-preview';
      preview.href = `/walk.html?exhibition=${show.id}`;
      preview.textContent = '三维预览';
      button.replaceWith(links);
      links.append(button, preview);
    }
    works.append(card);
  }
}

$('#new-exhibition').onclick = e => run(e.currentTarget, () => studio());

async function studio(draft, selected = []) {
  const collection = await api('/api/collection');
  if (selected.length) {
    const available = new Set(collection.map(entry => entry.id));
    if (!selected.every(id => available.has(id))) throw new Error('所选作品已变动，请刷新收藏，核对后再布展。');
    selectRoom('exhibitions');
  }
  galleryMode(true);
  $('#refresh-exhibition').hidden = true;
  stage.append(clone('#exhibition-editor'));
  const form = $('#exhibition-form');
  const lineup = $('#lineup');
  const save = $('#save-exhibition');
  const choices = new Map();
  if (draft) {
    form.querySelector('h1').textContent = '编辑展览';
    form.elements.title.value = draft.title;
    form.elements.intro.value = draft.intro;
    $('#replacement-note').hidden = false;
  }
  save.insertAdjacentHTML('beforebegin', '<small id="studio-status" role="status"></small>');
  const status = $('#studio-status');
  const plan = () => ({title: form.elements.title.value, intro: form.elements.intro.value,
    items: Array.from(lineup.children, row => ({artifactId: Number(row.dataset.id),
      frame: row.querySelector('select').value, caption: row.querySelector('textarea').value}))});
  // A selection carried over from the collection is already unsaved work.
  let baseline = JSON.stringify(plan());
  function checkChanges() {
    const dirty = baseline !== JSON.stringify(plan());
    if (status.dataset.dirty === String(dirty)) return;
    status.dataset.dirty = dirty;
    status.textContent = dirty ? '有未保存的变更' : draft ? '与草稿一致' : '尚未布展';
    if (dirty) window.addEventListener('beforeunload', warnAboutStudio);
    else window.removeEventListener('beforeunload', warnAboutStudio);
  }
  form.oninput = checkChanges;
  form.onchange = checkChanges;
  function refresh() {
    checkChanges();
    const count = lineup.childElementCount;
    $('#selection-count').textContent = `${count} / 30`;
    $('#blank-wall').hidden = count > 0;
    save.disabled = !count;
    for (const choice of choices.values()) choice.disabled = count >= 30;
    Array.from(lineup.children).forEach((row, index) => {
      row.querySelector('.number').textContent = index ? `NO. ${index+1}` : 'NO. 1　／　封面';
      row.querySelector('.move-up').disabled = index === 0;
      row.querySelector('.move-down').disabled = index === count-1;
      choices.get(Number(row.dataset.id)).disabled = true;
    });
  }
  let dragged;
  function endDrag() {
    dragged = null;
    for (const row of lineup.querySelectorAll('.dragging,.drop-target')) row.classList.remove('dragging','drop-target');
  }
  function move(row, target) {
    if (row.compareDocumentPosition(target) & Node.DOCUMENT_POSITION_FOLLOWING) target.after(row);
    else target.before(row);
    refresh();
    row.scrollIntoView({block:'nearest'});
  }
  function add(item, placement) {
    const row = clone('#exhibition-entry');
    row.dataset.id = item.id;
    row.querySelector('h3').textContent = item.title;
    const image = row.querySelector('img');
    image.draggable = false;
    setPicture(image, item.id, item.title);
    const caption = row.querySelector('textarea');
    const frame = row.querySelector('select');
    caption.value = placement?.caption || '';
    frame.value = placement?.frame || 'walnut';
    const plaque = document.createElement('p');
    plaque.className = 'plaque';
    image.after(plaque);
    caption.oninput = () => { plaque.textContent = caption.value.trim(); };
    frame.onchange = () => { row.dataset.frame = frame.value; };
    caption.oninput();
    frame.onchange();

    const handle = document.createElement('span');
    handle.className = 'drag-handle';
    handle.draggable = true;
    handle.textContent = '⠿ 拖动排序';
    row.querySelector('.number').before(handle);
    handle.ondragstart = event => {
      dragged = row;
      event.dataTransfer.effectAllowed = 'move';
      event.dataTransfer.setData('application/x-meme-exhibit', row.dataset.id);
      row.classList.add('dragging');
    };
    row.ondragover = event => {
      if (!dragged || dragged === row) return;
      event.preventDefault();
      event.dataTransfer.dropEffect = 'move';
      row.classList.add('drop-target');
    };
    row.ondragleave = event => { if (!row.contains(event.relatedTarget)) row.classList.remove('drop-target'); };
    row.ondrop = event => {
      if (!dragged) return;
      event.preventDefault();
      const from = dragged;
      endDrag();
      if (row !== from) move(from, row);
    };
    handle.ondragend = endDrag;
    row.querySelector('.move-up').onclick = () => move(row, row.previousElementSibling);
    row.querySelector('.move-down').onclick = () => move(row, row.nextElementSibling);
    row.querySelector('.unpick').onclick = () => { row.remove(); refresh(); };
    lineup.append(row);
  }
  for (const item of collection) {
    const pick = document.createElement('button');
    pick.type = 'button';
    pick.dataset.id = item.id;
    const img = document.createElement('img');
    img.loading = 'lazy';
    setPicture(img, item.id, '');
    pick.append(img, item.title);
    pick.onclick = () => { add(item); refresh(); };
    choices.set(item.id, pick);
    $('#picker').append(pick);
  }
  if (!collection.length) {
    $('#find-art').hidden = false;
    $('#find-art').onclick = e => run(e.currentTarget, () => confirmLeaveStudio() && show('public'));
  }
  for (const id of selected) add(collection.find(entry => entry.id === id));
  for (const placement of draft?.items || []) {
    const item = collection.find(entry => entry.id === placement.artifactId);
    if (item) add(item, placement);
  }
  if (draft) baseline = JSON.stringify(plan());
  refresh();
  form.onsubmit = event => {
    event.preventDefault();
    if (save.disabled) return;
    run(save, async () => {
      form.inert = true;
      try {
        const data = plan();
        const saved = draft ? await changeExhibition(draft, 'PUT', '', data) : await api('/api/exhibitions', 'POST', data);
        await visit(saved.id);
      } finally {
        form.inert = false;
      }
    });
  };
  window.scrollTo(0, 0);
  form.elements.title.focus();
}

// Publication must refer to the version the owner saw, even when the Agent is still editing.
async function changeExhibition(show, method, suffix, data = {}) {
  try {
    return await api(`/api/exhibitions/${show.id}${suffix}`, method, {...data, expectedVersion: show.version});
  } catch (error) {
    if (error.status === 409) {
      const reload = $('#reload-exhibition');
      reload.hidden = false;
      reload.onclick = () => run(reload, () => confirmLeaveStudio() && visit(show.id));
    }
    throw error;
  }
}

function wallCount() {
  $('#wall-collected').textContent = `本场已收藏 ${document.querySelectorAll('#wall .collected').length} 件`;
}

async function collectOnWall(button, exhibitionId, artifactId) {
  await api(`/api/collection/${artifactId}?exhibitionId=${exhibitionId}`, 'POST');
  const title = button.closest('.exhibit').querySelector('h3').textContent;
  const done = document.createElement('small');
  done.className = 'collect collected';
  done.textContent = '已收藏';
  done.setAttribute('role','status');
  button.replaceWith(done);
  wallCount();
  celebrate('已入藏',title);
}

async function visit(id, visitor = false) {
  galleryMode(true);
  const refresh = $('#refresh-exhibition');
  refresh.hidden = false;
  refresh.onclick = () => run(refresh, () => visit(id, visitor));
  const path = `/api/exhibitions/${id}`;
  const url = `/?exhibition=${id}`;
  history.replaceState(null, '', url);
  const show = await api(path);
  const curator = user?.username === show.owner;
  const member = user && !user.admin;
  visitor = visitor && curator && !show.published;
  const [ids,directory] = await Promise.all([
    show.published && member ? api('/api/collection/ids') : [],
    show.published ? api('/api/exhibitions') : []
  ]);
  const owned = new Set(ids);
  const view = clone('#exhibition-detail');
  stage.append(view);
  view.dataset.id = id;
  view.dataset.visitor = visitor;
  $('#exhibition-title').textContent = show.title;
  document.title = `${show.title} · 迷因世界`;
  $('#exhibition-view .eyebrow').textContent = show.published ? 'ON VIEW　／　公开展出' : 'PREVIEW　／　仅自己可见';
  $('#exhibition-view .credit').textContent = `策展人　${show.owner}　·　${show.items.length} 件作品`;
  $('#exhibition-view .introduction').textContent = show.intro;
  if (show.items.length) {
    const walk = $('#enter-walk');
    walk.insertAdjacentHTML('beforebegin', '<div class="wall-entry"><button class="primary" id="start-wall">从第一件看起 ↓</button></div>');
    $('#start-wall').onclick = () => $('#wall').scrollIntoView();
    $('.wall-entry').append(walk);
    walk.hidden = visitor;
    walk.href = `/walk.html?exhibition=${id}`;
  }
  if (curator && !show.published) {
    const toggle = document.createElement('button');
    toggle.id = 'visitor-preview';
    toggle.textContent = visitor ? '返回策展视角' : '检查访客视角';
    toggle.onclick = () => run(toggle, () => visit(id,!visitor));
    if (visitor) {
      $('#exhibition-view .eyebrow').textContent = '访客视角　／　仅自己可见，尚未公开';
      $('.owner-actions').before(toggle);
    } else $('#edit-exhibition').after(toggle);
  }
  if (show.published) {
    $('#exhibition-link').href = url;
    $('#exhibition-link').hidden = false;
    shareLink($('#share-exhibition'),url);
  }
  if (curator && !visitor) {
    $('.owner-actions').hidden = false;
    if (show.published && show.items.length) {
      const poster = document.createElement('button');
      poster.id = 'save-poster';
      poster.textContent = '保存纪念海报 · PNG';
      poster.onclick = () => run(poster, () => savePoster(show));
      $('#withdraw-exhibition').before(poster);
    }
    $('#edit-exhibition').hidden = $('#publish-exhibition').hidden = show.published;
    $('#withdraw-exhibition').hidden = !show.published;
    $('#edit-exhibition').onclick = e => run(e.currentTarget, () => studio(show));
    const action = show.published ? 'withdraw' : 'publish';
    const button = $(`#${action}-exhibition`);
    button.onclick = () => {
      if (!confirm(show.published ? '撤回展览？收藏与公共作品仍然保留。' : '公开展览？所有人都能看到展名、序言、作品和铭牌，私人备注不会公开。')) return;
      run(button, async () => {
        await changeExhibition(show, 'POST', `/${action}`);
        await visit(id);
        if (action === 'publish' && !$('#exhibition-link').hidden) celebrate('正式开幕',show.title);
      });
    };
  }
  if (!show.items.length) $('#wall').textContent = '目前没有可展示的作品。';
  show.items.forEach((item, index) => {
    const card = createCard('#exhibit-template', {...item, id: item.artifactId});
    card.dataset.frame = item.frame;
    card.id = `work-${item.artifactId}`;
    card.querySelector('.number').textContent = `NO. ${String(index + 1).padStart(2,'0')}`;
    card.querySelector('.credit').textContent = `贡献者　${item.contributor}`;
    card.querySelector('.plaque').textContent = item.caption;
    card.querySelector('.frame').href = card.querySelector('.original').href = `/media/${item.artifactId}/original`;
    setPicture(card.querySelector('img'), item.artifactId, item.title);
    if (show.published && member) addReportButton(card,item.artifactId,item.title);
    const button = card.querySelector('.collect');
    if (!show.published || user?.admin) button.remove();
    else {
      button.hidden = false;
      if (!user) {
        button.textContent = '登录后收藏';
        button.onclick = () => askToCollect(item);
      } else if (owned.has(item.artifactId)) {
        button.textContent = '已收藏';
        button.classList.add('collected');
        button.disabled = true;
      } else button.onclick = () => run(button, () => collectOnWall(button,id,item.artifactId));
    }
    $('#wall').append(card);
  });
  const wall = $('#wall');
  if (show.items.length) {
    wall.insertAdjacentHTML('beforebegin', `<div class="wall-guide">
      <span>观展进度</span><progress id="wall-progress" aria-label="观展进度" value="0" max="100"></progress>
      <span id="wall-percent"></span><button class="text" id="to-finale">散场 ↓</button></div>`);
    $('#to-finale').onclick = () => $('#wall-finale').scrollIntoView();
    window.addEventListener('scroll', wallProgress, {passive:true});
    window.addEventListener('resize', wallProgress);
  }
  wall.insertAdjacentHTML('afterend', `<section id="wall-finale">
    <div class="eyebrow">FIN　／　散场</div><h2>谢谢你来看展</h2>
    <p id="wall-collected" role="status" hidden></p>
    <div class="links"><button class="text" id="back-to-opening">回到开场 ↑</button></div>
    <div id="other-exhibitions" hidden><h3>馆主的其他公开展</h3></div>
  </section>`);
  $('#back-to-opening').onclick = () => window.scrollTo(0,0);
  if (show.published) moreExhibitions(show,directory);
  else if (curator) {
    const toggle = document.createElement('button');
    toggle.textContent = visitor ? '回策展台检查' : '换个视角再看一遍';
    toggle.onclick = () => $('#visitor-preview').click();
    $('#back-to-opening').after(toggle);
  }
  window.scrollTo(0, 0);
  if (show.items.length) wallProgress();
}

function wallProgress() {
  const {bottom} = $('#wall').getBoundingClientRect();
  const distance = window.scrollY + bottom - innerHeight;
  const value = distance <= 0 ? 100 : Math.round(100 * Math.min(1, Math.max(0,window.scrollY / distance)));
  $('#wall-progress').value = value;
  $('#wall-percent').textContent = `${value}%`;
}

function moreExhibitions(current, directory) {
  const others = $('#other-exhibitions');
  for (const entry of directory) {
    if (!entry.published || entry.owner !== current.owner || entry.id === current.id) continue;
    const link = document.createElement('a');
    link.href = `/?exhibition=${entry.id}`;
    link.textContent = `《${entry.title}》　${entry.count} 件 →`;
    others.append(link);
    others.hidden = false;
  }
  if (user && !user.admin) {
    wallCount();
    $('#wall-collected').hidden = false;
    const mine = document.createElement('button');
    mine.textContent = '整理我的收藏';
    mine.onclick = () => run(mine, () => show('mine'));
    $('#back-to-opening').after(mine);
    const first = document.createElement('button');
    first.id = 'first-show';
    first.className = 'primary';
    first.textContent = directory.some(entry => entry.owner === user.username && entry.published) ? '回我的展馆 →' : '我的第一场展 →';
    first.onclick = () => run(first, myMuseum);
    $('#wall-finale .links').append(first);
  } else {
    const browse = document.createElement('button');
    browse.textContent = '再逛一场展 →';
    browse.onclick = () => run(browse, () => show('exhibitions'));
    $('#back-to-opening').after(browse);
  }
}
