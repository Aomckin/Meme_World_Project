'use strict';

const stage = $('#exhibition-page');
const clone = selector => $(selector).content.firstElementChild.cloneNode(true);

function galleryMode(detail) {
  $('.intro').hidden = $('.bar').hidden = works.hidden = detail;
  $('#exhibition-space').hidden = !detail;
  stage.replaceChildren();
  $('#reload-exhibition').hidden = true;
  $('#back-exhibitions').textContent = '←　全部展览';
  $('#back-exhibitions').onclick = e => run(e.currentTarget, () => show('exhibitions'));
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
  function refresh() {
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
  function add(item, placement) {
    const row = clone('#exhibition-entry');
    row.dataset.id = item.id;
    row.querySelector('h3').textContent = item.title;
    setPicture(row.querySelector('img'), item.id, item.title);
    row.querySelector('textarea').value = placement?.caption || '';
    row.querySelector('select').value = placement?.frame || 'walnut';
    row.querySelector('.move-up').onclick = () => { row.previousElementSibling.before(row); refresh(); };
    row.querySelector('.move-down').onclick = () => { row.nextElementSibling.after(row); refresh(); };
    row.querySelector('.unpick').onclick = () => { row.remove(); refresh(); };
    lineup.append(row);
    refresh();
  }
  for (const item of collection) {
    const pick = document.createElement('button');
    pick.type = 'button';
    pick.dataset.id = item.id;
    const img = document.createElement('img');
    img.loading = 'lazy';
    setPicture(img, item.id, '');
    pick.append(img, item.title);
    pick.onclick = () => add(item);
    choices.set(item.id, pick);
    $('#picker').append(pick);
  }
  if (!collection.length) {
    $('#find-art').hidden = false;
    $('#find-art').onclick = e => run(e.currentTarget, () => show('public'));
  }
  for (const id of selected) add(collection.find(entry => entry.id === id));
  for (const placement of draft?.items || []) {
    const item = collection.find(entry => entry.id === placement.artifactId);
    if (item) add(item, placement);
  }
  refresh();
  form.onsubmit = event => {
    event.preventDefault();
    if (save.disabled) return;
    run(save, async () => {
      const data = {title: form.elements.title.value, intro: form.elements.intro.value,
        items: Array.from(lineup.children, row => ({artifactId: Number(row.dataset.id),
          frame: row.querySelector('select').value, caption: row.querySelector('textarea').value}))};
      const saved = draft ? await changeExhibition(draft, 'PUT', '', data) : await api('/api/exhibitions', 'POST', data);
      await visit(saved.id);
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
      reload.onclick = () => {
        if (method === 'PUT' && !confirm('重新加载会放弃这次未保存的编辑，继续吗？')) return;
        run(reload, () => visit(show.id));
      };
    }
    throw error;
  }
}

async function collectOnWall(button, exhibitionId, artifactId) {
  await api(`/api/collection/${artifactId}?exhibitionId=${exhibitionId}`, 'POST');
  const done = document.createElement('small');
  done.className = 'collect';
  done.textContent = '已收藏';
  done.setAttribute('role','status');
  button.replaceWith(done);
}

async function visit(id) {
  galleryMode(true);
  const refresh = $('#refresh-exhibition');
  refresh.hidden = false;
  refresh.onclick = () => run(refresh, () => visit(id));
  const path = `/api/exhibitions/${id}`;
  const url = `/?exhibition=${id}`;
  history.replaceState(null, '', url);
  const show = await api(path);
  const owned = new Set(user && !user.admin ? await api('/api/collection/ids') : []);
  stage.append(clone('#exhibition-detail'));
  $('#exhibition-view').dataset.id = id;
  $('#exhibition-title').textContent = show.title;
  document.title = `${show.title} · 迷因世界`;
  $('#exhibition-view .eyebrow').textContent = show.published ? 'ON VIEW　／　公开展出' : 'PREVIEW　／　仅自己可见';
  $('#exhibition-view .credit').textContent = `策展人　${show.owner}　·　${show.items.length} 件作品`;
  $('#exhibition-view .introduction').textContent = show.intro;
  if (show.items.length) {
    $('#enter-walk').hidden = false;
    $('#enter-walk').href = `/walk.html?exhibition=${id}`;
  }
  if (show.published) {
    $('#exhibition-link').href = url;
    $('#exhibition-link').hidden = false;
    shareLink($('#share-exhibition'),url);
  }
  if (user?.username === show.owner) {
    $('.owner-actions').hidden = false;
    $('#edit-exhibition').hidden = $('#publish-exhibition').hidden = show.published;
    $('#withdraw-exhibition').hidden = !show.published;
    $('#edit-exhibition').onclick = e => run(e.currentTarget, () => studio(show));
    const action = show.published ? 'withdraw' : 'publish';
    const button = $(`#${action}-exhibition`);
    button.onclick = () => {
      if (!confirm(show.published ? '撤回展览？收藏与公共作品仍然保留。' : '公开展览？所有人都能看到展名、序言、作品和铭牌，私人备注不会公开。')) return;
      run(button, async () => { await changeExhibition(show, 'POST', `/${action}`); await visit(id); });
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
    if (show.published && user && !user.admin) addReportButton(card,item.artifactId,item.title);
    const button = card.querySelector('.collect');
    button.hidden = !!user?.admin;
    if (!user) {
      button.textContent = '登录后收藏';
      button.onclick = () => askToCollect(item);
    } else if (owned.has(item.artifactId)) {
      button.textContent = '已收藏';
      button.disabled = true;
    } else {
      button.onclick = () => run(button, () => collectOnWall(button,id,item.artifactId));
    }
    $('#wall').append(card);
  });
  window.scrollTo(0, 0);
}
