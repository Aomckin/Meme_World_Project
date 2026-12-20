'use strict';

async function myMuseum() {
  selectRoom('museums');
  await visitMuseum(user.username);
}
$('#identity').onclick = e => run(e.currentTarget, myMuseum);

function museumList(entries) {
  $('#count').textContent = `开放展馆　·　${entries.length} 间`;
  if (user && !user.admin) {
    const tools = clone('#museum-actions');
    const button = tools.querySelector('#my-museum');
    button.onclick = () => run(button, () => visitMuseum(user.username));
    works.append(tools);
  }
  if (!entries.length) {
    const empty = document.createElement('p');
    empty.className = 'empty';
    empty.textContent = '暂时没有开放的展馆。你也可以先逛逛主题展览。';
    works.append(empty);
  }
  for (const home of entries) {
    const card = createCard('#exhibition-listing', {id:home.owner, title:home.name});
    card.dataset.theme = home.theme;
    card.querySelector('.number').textContent = `馆长　${home.owner}`;
    card.querySelector('.visibility').textContent = `${home.count} 场公开展览`;
    card.querySelector('.short-intro').textContent = home.intro;
    const cover = card.querySelector('img');
    if (home.coverId) setPicture(cover, home.coverId, home.name);
    else {
      cover.hidden = true;
      card.querySelector('.poster span').hidden = false;
    }
    const visitButton = card.querySelector('.visit-exhibition');
    visitButton.textContent = '走进展馆　→';
    visitButton.onclick = () => run(visitButton, () => visitMuseum(home.owner));
    works.append(card);
  }
}

async function visitMuseum(owner) {
  galleryMode(true);
  $('#refresh-exhibition').hidden = true;
  $('#back-exhibitions').textContent = '←　全部展馆';
  $('#back-exhibitions').onclick = e => run(e.currentTarget, () => show('museums'));
  history.replaceState(null, '', `/?museum=${encodeURIComponent(owner)}`);
  const home = await api(`/api/museums/${encodeURIComponent(owner)}`);
  stage.append(clone('#museum-home'));
  const entrance = stage.querySelector('.exhibition-heading');
  entrance.dataset.theme = home.theme;
  if (home.published) shareLink($('#share-museum'), `/?museum=${encodeURIComponent(home.owner)}`);
  $('#museum-title').textContent = home.name;
  document.title = `${home.name} · 迷因世界`;
  $('#museum-label').textContent = home.published ? 'MUSEUM　／　开放中' : 'PREVIEW　／　仅自己可见';
  $('#museum-credit').textContent = `馆长　${home.owner}　·　${home.shows.length} 场公开展览`;
  $('#museum-intro').textContent = home.intro;
  const grid = $('.museum-shows');
  if (!home.shows.length) grid.textContent = '还没有公开展出的作品。';
  for (const item of home.shows) {
    const card = createCard('#exhibition-listing', item);
    const image = card.querySelector('img');
    if (item.coverId) setPicture(image, item.coverId, item.title);
    else { image.hidden = true; card.querySelector('.poster span').hidden = false; }
    card.querySelector('.visibility').textContent = `${item.count} 件作品`;
    card.querySelector('.short-intro').textContent = item.intro;
    const actions = document.createElement('div');
    actions.className = 'links';
    const wall = document.createElement('a');
    wall.href = `/?exhibition=${item.id}`;
    wall.textContent = '查看展墙';
    actions.append(wall);
    if (item.count) {
      const walk = document.createElement('a');
      walk.href = `/walk.html?exhibition=${item.id}`;
      walk.textContent = '入馆漫游　→';
      actions.append(walk);
    }
    card.querySelector('.visit-exhibition').replaceWith(actions);
    grid.append(card);
  }
  if (user?.username === home.owner) {
    $('#private-links').hidden = false;
    for (const link of document.querySelectorAll('#private-links [data-go]')) {
      link.onclick = () => run(link, () => show(link.dataset.go));
    }
    const settings = $('#museum-form');
    const edit = $('#edit-museum');
    edit.hidden = false;
    edit.onclick = () => {
      settings.hidden = !settings.hidden;
      edit.textContent = settings.hidden ? '编辑展馆' : '收起设置';
      entrance.dataset.theme = settings.hidden ? home.theme : settings.elements.theme.value;
      if (!settings.hidden) settings.elements.namedItem('name').focus();
    };
    settings.elements.theme.value = home.theme;
    settings.elements.theme.onchange = () => { entrance.dataset.theme = settings.elements.theme.value; };
    settings.elements.namedItem('name').value = home.name;
    settings.elements.intro.value = home.intro;
    settings.elements.published.checked = home.published;
    settings.onsubmit = event => {
      event.preventDefault();
      const published = settings.elements.published.checked;
      if (published && !home.published && !confirm('开放展馆？所有人都能看到馆名、简介和已公开的展览。私密展览不会公开。')) return;
      run($('#save-museum'), async () => {
        await api('/api/museums/me','PUT', {name:settings.elements.namedItem('name').value, intro:settings.elements.intro.value, theme:settings.elements.theme.value, published});
        await visitMuseum(owner);
      });
    };
    if (!home.shows.length || !home.published) await firstVisit(home);
  }
  window.scrollTo(0, 0);
}

async function firstVisit(home) {
  const guide = $('#first-visit');
  const next = $('#next-visit');
  const step = (title, text, label, action) => {
    guide.querySelector('h2').textContent = title;
    guide.querySelector('p').textContent = text;
    next.textContent = label;
    next.onclick = () => run(next,action);
    guide.hidden = false;
  };
  if (home.shows.length) {
    step('展览已公开，展馆还没开门', '可以单独分享展览，或设置馆名和门厅主题，勾选「开放展馆」后再分享整间展馆。', '设置我的展馆', () => {
      if ($('#museum-form').hidden) $('#edit-museum').click();
      $('#museum-form').scrollIntoView({block:'center'});
    });
    return;
  }
  const ids = await api('/api/collection/ids');
  if (!ids.length) {
    step('先收藏一件喜欢的作品', '逛逛公共馆藏，点「收藏」就能带回自己的收藏夹。如果馆里还是空的，也可以明确贡献一张自己的图。本机私藏不会自动上传。', '去挑选作品', () => show('public'));
    return;
  }
  const draft = (await api('/api/exhibitions')).find(item => item.owner === user.username && !item.published);
  if (draft) {
    step('继续布置你的第一场展', `《${draft.title}》仍是私人草稿。检查顺序和铭牌，满意后再公开。`, '回到预览', () => { selectRoom('exhibitions'); return visit(draft.id); });
  } else {
    step('从收藏里挑选第一面墙', `已有 ${ids.length} 件收藏。挑选 1–30 件，写序言和铭牌。保存只是私人预览，发布前随时能修改。`, '开始布展', () => { selectRoom('exhibitions'); return studio(); });
  }
}
