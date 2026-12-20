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
    for (const link of document.querySelectorAll('#private-links button')) {
      link.onclick = () => run(link, () => show(link.dataset.go));
    }
    const settings = $('#museum-form');
    const edit = $('#edit-museum');
    edit.hidden = false;
    edit.onclick = () => {
      settings.hidden = !settings.hidden;
      edit.textContent = settings.hidden ? '编辑展馆' : '收起设置';
      if (!settings.hidden) settings.elements.namedItem('name').focus();
    };
    settings.elements.namedItem('name').value = home.name;
    settings.elements.intro.value = home.intro;
    settings.elements.published.checked = home.published;
    settings.onsubmit = event => {
      event.preventDefault();
      const published = settings.elements.published.checked;
      if (published && !home.published && !confirm('开放展馆？所有人都能看到馆名、简介和已公开的展览。私密展览不会公开。')) return;
      run($('#save-museum'), async () => {
        await api('/api/museums/me','PUT', {name:settings.elements.namedItem('name').value, intro:settings.elements.intro.value, published});
        await visitMuseum(owner);
      });
    };
  }
  window.scrollTo(0, 0);
}
