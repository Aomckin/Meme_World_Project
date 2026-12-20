'use strict';

async function myMuseum() {
  selectRoom('museums');
  await visitMuseum(user.username);
}
$('#identity').onclick = e => run(e.currentTarget, () => confirmLeaveStudio() && myMuseum());

const museumEmblems = {
  arch: ['拱门', 'M5 27h22M7 27V14a9 9 0 0 1 18 0v13M12 27V14a4 4 0 0 1 8 0v13'],
  sprout: ['新芽', 'M16 27V15Q16 5 28 5Q28 17 16 17M16 21Q5 21 4 10Q16 10 16 21M9 27h14'],
  orbit: ['星轨', 'M6 16a10 10 0 1 0 20 0a10 10 0 1 0 -20 0M3 23a15 5 -28 1 0 26 -14a15 5 -28 1 0 -26 14'],
  reed: ['芦苇', 'M15 28V6M12 9q0-3 3-6q3 3 3 6t-3 6q-3-3-3-6M20 28Q20 16 27 9M10 28Q10 20 4 15M5 28h21']
};

function museumEmblem(key) {
  const [title, shape] = museumEmblems[key];
  const mark = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  mark.classList.add('museum-mark');
  mark.dataset.emblem = key;
  mark.setAttribute('viewBox', '0 0 32 32');
  mark.setAttribute('role', 'img');
  mark.setAttribute('aria-label', `${title}馆徽`);
  const path = document.createElementNS(mark.namespaceURI, 'path');
  path.setAttribute('d', shape);
  mark.append(path);
  return mark;
}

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
    card.querySelector('h3').prepend(museumEmblem(home.emblem));
    card.querySelector('.short-intro').textContent = home.motto || home.intro;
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

async function visitMuseum(owner, preview = false) {
  galleryMode(true);
  $('#refresh-exhibition').hidden = true;
  $('#back-exhibitions').textContent = '←　全部展馆';
  $('#back-exhibitions').onclick = e => run(e.currentTarget, () => show('museums'));
  history.replaceState(null, '', `/?museum=${encodeURIComponent(owner)}`);
  const path = `/api/museums/${encodeURIComponent(owner)}`;
  const home = await api(path);
  const mine = user?.username === home.owner && !user.admin;
  const view = clone('#museum-home');
  if (!mine || preview) {
    view.querySelector('#private-links').remove();
    view.querySelector('#museum-form').remove();
    view.querySelector('#edit-museum').remove();
  }
  stage.append(view);
  const entrance = view.querySelector('.exhibition-heading');
  entrance.dataset.theme = home.theme;
  const mark = museumEmblem(home.emblem);
  mark.id = 'museum-emblem';
  $('#museum-label').before(mark);
  const motto = document.createElement('p');
  motto.id = 'museum-motto';
  motto.textContent = home.motto;
  $('#museum-title').after(motto);
  const inscription = document.createElement('div');
  inscription.className = 'museum-inscription';
  inscription.append(...entrance.children);
  entrance.append(inscription);
  if (home.coverId) {
    const cover = document.createElement('div');
    cover.id = 'museum-cover';
    const image = document.createElement('img');
    setPicture(image, home.coverId, `${home.name}的封面作品`);
    cover.append(image);
    entrance.append(cover);
  }
  if (mine) {
    const toggle = document.createElement('button');
    toggle.id = preview ? 'exit-museum-preview' : 'preview-museum';
    toggle.textContent = preview ? '返回馆主视角' : '访客视角预览';
    toggle.onclick = () => run(toggle, () => {
      if (!preview && $('#museum-form').dataset.dirty && !confirm('预览会显示已保存的展馆。放弃未保存的修改并继续吗？')) return;
      return visitMuseum(owner, !preview);
    });
    $('#share-museum').before(toggle);
  }
  if (home.published) shareLink($('#share-museum'), `/?museum=${encodeURIComponent(home.owner)}`);
  $('#museum-title').textContent = home.name;
  document.title = `${home.name} · 迷因世界`;
  const status = home.published ? '开放中' : '尚未开放，仅自己可见';
  $('#museum-label').textContent = `${preview ? '访客视角' : 'MUSEUM'}　／　${status}`;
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
    if (item.id === home.featuredId) {
      card.classList.add('featured-show');
      card.querySelector('.number').prepend('馆长主推　／　');
      grid.prepend(card);
    } else grid.append(card);
  }
  if (mine && !preview) {
    const desk = await api(`${path}/desk`);
    museumDesk(desk);
    const settings = $('#museum-form');
    museumChoices(settings, home, desk.covers);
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
    settings.oninput = () => { settings.dataset.dirty = 'true'; };
    settings.onsubmit = event => {
      event.preventDefault();
      const published = settings.elements.published.checked;
      if (published && !home.published && !confirm('开放展馆？所有人都能看到馆名、签名、简介、封面和已公开的展览。收藏夹和私人草稿不会公开。')) return;
      run($('#save-museum'), async () => {
        const data = Object.fromEntries(new FormData(settings));
        data.published = published;
        data.coverId = data.coverId ? Number(data.coverId) : null;
        data.featuredId = data.featuredId ? Number(data.featuredId) : null;
        await api('/api/museums/me','PUT', data);
        await visitMuseum(owner);
      });
    };
    if (!home.shows.length || !home.published) await firstVisit(home, desk.draft);
  }
  window.scrollTo(0, 0);
}

function museumChoices(settings, home, covers) {
  const signature = document.createElement('label');
  signature.textContent = '馆长签名';
  const motto = document.createElement('input');
  motto.name = 'motto';
  motto.placeholder = '写给来访者的一句话，选填，最多 100 字';
  motto.value = home.motto;
  signature.append(motto);
  settings.elements.namedItem('name').parentElement.after(signature);

  const group = (name, title) => {
    const field = document.createElement('fieldset');
    const heading = document.createElement('legend');
    heading.textContent = title;
    const choices = document.createElement('div');
    choices.className = 'museum-choices';
    field.append(heading, choices);
    settings.querySelector('.consent').before(field);
    return (value, text, checked, imageId) => {
      const label = document.createElement('label');
      const input = document.createElement('input');
      input.type = 'radio';
      input.name = name;
      input.value = value;
      input.checked = checked;
      label.append(input);
      if (name === 'emblem') label.append(museumEmblem(value));
      if (imageId) {
        const image = document.createElement('img');
        image.loading = 'lazy';
        setPicture(image, imageId, '');
        label.append(image);
      }
      const caption = document.createElement('span');
      caption.textContent = text;
      label.append(caption);
      choices.append(label);
    };
  };
  const emblem = group('emblem', '馆徽');
  for (const [key, [name]] of Object.entries(museumEmblems)) emblem(key, name, home.emblem === key);
  const cover = group('coverId', '门厅封面 · 仅限公开展览中的在架作品');
  cover('', '自动选择', !covers.some(work => work.selected));
  for (const work of covers) cover(work.id, work.title, work.selected, work.id);
  const feature = group('featuredId', '主推展览 · 置于展厅首位');
  feature('', '不主推', !home.featuredId);
  for (const show of home.shows) feature(show.id, show.title, home.featuredId === show.id, show.coverId);
}

function museumDesk({recent, draft}) {
  const links = $('#private-links');
  links.hidden = false;
  for (const link of links.querySelectorAll('[data-go]')) {
    link.onclick = () => run(link, () => show(link.dataset.go));
  }
  const shelf = document.createElement('div');
  shelf.id = 'recent-collection';
  const heading = document.createElement('h3');
  heading.textContent = '最近收藏';
  shelf.append(heading);
  if (!recent.length) shelf.append('还没有在架收藏。');
  for (const work of recent) {
    const link = document.createElement('a');
    link.href = `/media/${work.id}/original`;
    link.target = '_blank';
    link.rel = 'noopener';
    link.title = `在新窗口查看《${work.title}》原图`;
    const image = document.createElement('img');
    setPicture(image, work.id, '');
    const title = document.createElement('span');
    title.textContent = work.title;
    link.append(image, title);
    shelf.append(link);
  }
  links.querySelector('small').after(shelf);
  if (draft) {
    const resume = document.createElement('button');
    resume.id = 'continue-draft';
    resume.textContent = `继续草稿 · ${draft.title}　→`;
    resume.onclick = () => run(resume, () => { selectRoom('exhibitions'); return visit(draft.id); });
    shelf.after(resume);
  }
}

async function firstVisit(home, draft) {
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
  if (draft) {
    step('继续布置你的第一场展', `《${draft.title}》仍是私人草稿。检查顺序和铭牌，满意后再公开。`, '回到预览', () => { selectRoom('exhibitions'); return visit(draft.id); });
  } else {
    step('从收藏里挑选第一面墙', `已有 ${ids.length} 件收藏。挑选 1–30 件，写序言和铭牌。保存只是私人预览，发布前随时能修改。`, '开始布展', () => { selectRoom('exhibitions'); return studio(); });
  }
}
