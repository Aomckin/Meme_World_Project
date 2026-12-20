import { start } from './walk.js';

const $ = selector => document.querySelector(selector);
const study = new URLSearchParams(location.search).has('study');
const notice = $('.walk-empty');

async function read(path) {
  const response = await fetch(path, {cache:'no-store'});
  if (response.status === 404) return null;
  if (!response.ok) throw new Error(`读取展览失败：${response.status}`);
  return response.json();
}

async function enter() {
  let title, subtitle, works, exhibitionId;
  if (study) {
    const ticket = new URLSearchParams(location.hash.slice(1)).get('ticket');
    if (ticket) {
      history.replaceState(null, '', location.pathname + location.search);
      const grant = await fetch('/study/unlock', {method:'POST', headers:{'Content-Type':'application/json','X-World-Client':'java-mvp'}, body: JSON.stringify({ticket})});
      if (!grant.ok && grant.status !== 404) throw new Error('试展授权失败');
    }
    const items = await read('/study/pieces');
    if (!items) {
      $('.walk-empty h1').textContent = '私人试展未开启';
      $('.walk-empty p').textContent = '请使用本机启动器打开的窗口。换账号、超时或服务重启后需重新开启。';
      return;
    }
    title = '私人试展';
    subtitle = '仅限本机 · 不公开';
    works = items.map(({id,width,height}, index) => ({index, width, height, frame:'brass',
      title:`藏品 ${String(id).padStart(3,'0')}`, plaque:'本机试展',
      thumb:`/study/${id}/thumbnail`, original:`/study/${id}/original`}));
  } else {
    const id = new URLSearchParams(location.search).get('exhibition');
    const show = /^[1-9]\d*$/.test(id) ? await read(`/api/exhibitions/${id}`) : null;
    if (!show) {
      $('.walk-empty h1').textContent = '这场展览暂未开放';
      $('.walk-empty p').textContent = '展览尚未公开、已撤回或不存在。';
      return;
    }
    if (show.published) exhibitionId = id;
    const back = `/?exhibition=${id}`;
    $('.walk-identity a').href = back;
    title = show.title;
    subtitle = show.published ? `策展人　${show.owner}` : '私人预览';
    works = show.items.map((piece, index) => {
      const base = `/media/${piece.artifactId}`;
      return {index, artifactId:piece.artifactId, title:piece.title, plaque:piece.caption, width:piece.width, height:piece.height,
        frame:({walnut:'wood',black:'ebony',ivory:'ivory'})[piece.frame],
        thumb:base + (piece.thumbnailReady ? '/thumbnail' : '/original'), original:base + '/original',
        detail:`${back}#work-${piece.artifactId}`};
    });
    if (!works.length) {
      $('.walk-empty h1').textContent = '暂时没有可展示的作品';
      $('.walk-empty a').href = back;
      $('.walk-empty a').textContent = '返回展览';
      return;
    }
  }
  document.title = `${title} · 入馆漫游`;
  $('.walk-identity h1').textContent = title;
  $('.walk-identity small').textContent = `${subtitle}　·　${works.length} 件`;
  document.querySelectorAll('.walk-hud').forEach(el => el.hidden = false);
  start(works, exhibitionId);
  notice.hidden = true;
}

enter().catch(error => {
  $('.walk-empty h1').textContent = '暂时无法打开展馆';
  $('.walk-empty p').textContent = '请检查本地服务，刷新后再试。';
  console.error(error);
});
