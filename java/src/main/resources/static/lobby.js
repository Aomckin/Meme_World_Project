'use strict';

$('#about-world').onclick = () => { if (!busy) $('#about').showModal(); };
const receipt = $('#seal-receipt');
let receiptTimer;
function clearReceipt() {
  clearTimeout(receiptTimer);
  receipt.hidden = true;
  for (const part of receipt.children) part.textContent = '';
}
function celebrate(stamp,title) {
  clearReceipt();
  receipt.querySelector('span').textContent = stamp;
  receipt.querySelector('strong').textContent = title;
  receipt.hidden = false;
  receiptTimer = setTimeout(clearReceipt,2800);
}

$('#start-collecting').onclick = e => run(e.currentTarget, () => show(user && !user.admin ? 'mine' : 'public'));
$('#surprise').onclick = e => run(e.currentTarget, async () => {
  const dest = await api('/api/lobby/surprise');
  selectRoom(dest.museum ? 'museums' : 'exhibitions');
  if (dest.museum) await visitMuseum(dest.museum);
  else await visit(dest.exhibition);
});

function displayLobby({shows,recent,museums}) {
  $('#count').textContent = '今日馆讯';
  $('#surprise').disabled = !shows.length && !museums.length;
  const shelf = (name,link,route) => {
    const section = clone('#lobby-shelf');
    section.dataset.shelf = route;
    section.querySelector('h2').textContent = name;
    const more = section.querySelector('button');
    more.textContent = link + '　→';
    more.onclick = () => run(more, () => show(route));
    works.append(section);
    return section.querySelector('.lobby-grid');
  };
  const label = (parent,tag,content) => {
    const el = document.createElement(tag);
    el.textContent = content;
    parent.append(el);
    return el;
  };
  if (shows.length) {
    const grid = shelf('最近开幕','全部展览','exhibitions');
    for (const item of shows) {
      const link = document.createElement('a');
      link.href = `/?exhibition=${item.id}`;
      const image = new Image();
      setPicture(image,item.coverId,item.title);
      link.append(image);
      const words = label(link,'div','');
      label(words,'small',`展览　／　${item.count} 件`);
      label(words,'h3',item.title);
      label(words,'p',`策展人　${item.owner}`);
      grid.append(link);
    }
  }
  if (recent.length) {
    const grid = shelf('新入馆藏','公共馆藏','public');
    for (const item of recent) {
      const tile = document.createElement('button');
      const image = new Image();
      image.alt = '';
      image.src = `/media/${item.id}/${item.thumbnailReady ? 'thumbnail' : 'original'}`;
      tile.append(image);
      label(tile,'strong',item.title);
      tile.onclick = () => openHistory(tile,item);
      grid.append(tile);
    }
  }
  if (museums.length) {
    const grid = shelf('敞开的门厅','全部展馆','museums');
    for (const home of museums) {
      const link = document.createElement('a');
      link.href = `/?museum=${encodeURIComponent(home.owner)}`;
      link.dataset.theme = home.theme;
      if (home.coverId) {
        const image = new Image();
        setPicture(image,home.coverId,'');
        link.append(image);
      }
      const words = label(link,'div','');
      label(words,'small',`馆长　${home.owner}　／　${home.count} 展`);
      label(words,'h3',home.name);
      label(words,'p',home.motto || home.intro);
      grid.append(link);
    }
  }
  if (!recent.length || !shows.length) {
    const welcome = document.createElement('section');
    welcome.className = 'inaugural';
    const text = label(welcome,'div','');
    label(text,'small','OPEN CALL　／　首展征集');
    label(text,'h2',recent.length ? '还没有人拉开第一场展的帷幕。' : '第一面墙，等一件作品。');
    label(text,'p',recent.length ? '挑一件喜欢的馆藏，写一句只有你想得到的铭牌。' : '从一张有权分享的图开始。只想自己留着？选「本机私藏」，原图不会上传。');
    const next = label(welcome,'button',user?.admin ? '馆藏管理' : !user ? '登录或注册' : recent.length ? '开始首展' : '贡献作品');
    next.onclick = () => {
      if (busy) return;
      if (!user) return login.showModal();
      if (user.admin) return run(next,() => show('admin'));
      if (recent.length) return run(next,myMuseum);
      upload.showModal();
    };
    works.append(welcome);
  }
}

const historyDialog = $('#provenance');
const reflection = $('#reflection');
const historyCollect = $('#history-collect');
function mayCloseHistory() {
  return !busy && (reflection.hidden || !reflection.dataset.dirty || confirm('私人感想尚未保存，放弃这次修改？'));
}
historyDialog.querySelector('.close').onclick = () => { if (mayCloseHistory()) historyDialog.close(); };
historyDialog.oncancel = event => { if (!mayCloseHistory()) event.preventDefault(); };
historyDialog.onclose = () => {
  reflection.reset();
  delete reflection.dataset.dirty;
  reflection.onsubmit = reflection.elements.reflection.oninput = historyCollect.onclick = null;
  historyDialog.querySelector('img').removeAttribute('src');
  historyDialog.querySelector('[role=alert]').textContent = '';
  $('#history-shows').replaceChildren();
};
function openHistory(button,item) {
  return run(button,async () => {
    const entry = await api(`/api/holdings/${item.id}/history`);
    const myItem = room === 'mine' && Object.hasOwn(item,'reflection');
    const member = user && !user.admin;
    const collected = member && (myItem || (await api('/api/collection/ids')).includes(item.id));
    $('#accession').textContent = 'MW–' + String(entry.id).padStart(6,'0') + '　／　藏品档案';
    $('#history-title').textContent = entry.title;
    $('#history-credit').textContent = `贡献者　${entry.contributor}　·　${entry.mime.slice(6).toUpperCase()}　${entry.width} × ${entry.height}`;
    const date = value => value ? caseDate.format(new Date(value)) : '未记录';
    $('#history-date').textContent = '首次入藏　' + date(entry.createdAt) + (myItem ? `\n我的收藏　${date(item.collectedAt)}` : '');
    const image = historyDialog.querySelector('img');
    image.alt = entry.title;
    image.src = `/media/${item.id}/original`;
    $('#history-links a').href = image.src;
    $('#history-links a[download]').href = `/media/${item.id}/download`;
    const list = $('#history-shows');
    list.replaceChildren();
    if (!entry.shows.length) list.textContent = '暂未在公开展览中展出。';
    for (const show of entry.shows) {
      const link = document.createElement('a');
      link.textContent = `《${show.title}》 · ${show.owner}　↗`;
      link.href = `/?exhibition=${show.id}#work-${entry.id}`;
      link.target = '_blank';
      link.rel = 'noopener';
      list.append(link);
    }
    historyCollect.hidden = !member || myItem;
    historyCollect.textContent = collected ? '已收藏' : '加入收藏';
    historyCollect.disabled = !!collected;
    historyCollect.onclick = () => run(historyCollect,async () => {
      await api(`/api/collection/${item.id}`,'POST');
      historyDialog.close();
      if (room === 'public') await show('public');
      celebrate('已入藏',entry.title);
    });
    reflection.hidden = !myItem;
    if (myItem) {
      const field = reflection.elements.reflection;
      field.value = item.reflection;
      const save = reflection.querySelector('button');
      save.textContent = '保存感想';
      field.oninput = () => {
        save.textContent = '保存感想';
        if (field.value === item.reflection) delete reflection.dataset.dirty;
        else reflection.dataset.dirty = 'true';
      };
      reflection.onsubmit = event => {
        event.preventDefault();
        run(save,async () => {
          const current = await api('/api/me');
          if (!current || current.username !== user.username || current.admin) throw new Error('登录已变化，请刷新后再保存。');
          const before = field.value;
          const value = before.trim() ? before : '';
          await api(`/api/collection/${entry.id}/reflection`,'PUT',{reflection:value});
          item.reflection = value;
          if (field.value === before) {
            field.value = value;
            delete reflection.dataset.dirty;
            save.textContent = '已保存';
          } else field.oninput();
        });
      };
    }
    historyDialog.showModal();
  });
}

// Native file drops only. No server request and no default destination until the member chooses.
const destination = $('#drop-choice');
destination.querySelector('.close').onclick = () => destination.close();
destination.onclose = () => { $('#drop-local').onclick = $('#drop-public').onclick = null; };
function canDrop() {
  return user && !user.admin && !busy && ['lobby','mine','local','public'].includes(room) && !$('dialog[open]');
}
document.addEventListener('dragover', event => {
  if (!event.dataTransfer.types.includes('Files') || event.target.type === 'file') return;
  event.preventDefault();
  event.dataTransfer.dropEffect = canDrop() ? 'copy' : 'none';
  document.body.classList.toggle('file-hover',!!canDrop());
});
document.addEventListener('dragleave',event => { if (!event.relatedTarget) document.body.classList.remove('file-hover'); });
document.addEventListener('drop', event => {
  document.body.classList.remove('file-hover');
  if (!event.dataTransfer.types.includes('Files') || event.target.type === 'file') return;
  event.preventDefault();
  if (!canDrop()) return;
  const files = event.dataTransfer.files;
  if (files.length !== 1 || !['image/png','image/jpeg','image/gif'].includes(files[0].type) || files[0].size > 8*1024*1024) {
    return message('请单次拖入一张不超过 8 MiB 的 PNG、JPEG 或 GIF 图片。',true);
  }
  const file = files[0];
  const place = field => {
    const transfer = new DataTransfer();
    transfer.items.add(file);
    field.files = transfer.files;
    field.dispatchEvent(new Event('change'));
  };
  $('#drop-local').disabled = file.type === 'image/gif';
  $('#drop-local').onclick = async () => {
    destination.close();
    if (room !== 'local') await run($('#refresh'),() => show('local'));
    if (localAdd.disabled) return;
    localAdd.click();
    place($('#local-picker input'));
  };
  $('#drop-public').onclick = () => {
    destination.close();
    upload.showModal();
    place(form.elements.image);
  };
  destination.showModal();
});
