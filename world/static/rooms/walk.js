import { mount as rouge } from './rouge.js';
import { mount as salon } from './salon.js';
import { mount as light } from './light.js';

const styles = {rouge, salon, light};
const $ = selector => document.querySelector(selector);
const stage = $('#room'), guide = $('#guide'), detail = $('#closeup');
const motion = matchMedia('(prefers-reduced-motion: reduce)');
const works = JSON.parse($('#works').textContent).map((item, index) => ({...item, index}));
const pad = value => String(value).padStart(2, '0');
const initial = new URLSearchParams(location.hash.slice(1));
let style = Object.hasOwn(styles, initial.get('style')) ? initial.get('style') : 'rouge';
let capacity = [2,4,6].includes(Number(initial.get('size'))) ? Number(initial.get('size')) : 6;
let room = Math.min(Math.ceil(works.length / capacity), Math.max(1, parseInt(initial.get('room'), 10) || 1));
let scene, active, transition, focused, origin;
const total = () => Math.ceil(works.length / capacity);
$('#capacity').value = capacity;
if (initial.has('scale')) $('#scale').value = initial.get('scale');

function show() {
  const start = (room - 1) * capacity;
  scene?.destroy();
  stage.replaceChildren();
  const frame = document.createElement('div');
  frame.style.cssText = 'position:absolute;inset:0;overflow:hidden';
  stage.append(frame);
  const scale = Number($('#scale').value);
  scene = styles[style](frame, {
    room, total:total(), items:works.slice(start, start + capacity), scale:scale / 100,
    open:inspect, next:() => travel(1, true), prev:() => travel(-1),
  });
  stage.dataset.style = style;
  stage.dataset.room = room;
  for (const button of document.querySelectorAll('.walk-switch button')) {
    button.setAttribute('aria-pressed', button.dataset.style === style);
  }
  $('#room-index span').textContent = `${pad(room)} / ${pad(total())}`;
  $('#next').textContent = total() === 1 ? '回到正面' : room === total() ? '回到首厅 ↻' : '下一厅 →';
  $('#previous').hidden = total() === 1;
  $('#rooms').replaceChildren();
  for (let i = 1; i <= total(); i++) {
    const button = document.createElement('button');
    button.textContent = pad(i);
    button.setAttribute('aria-label', `第 ${i} 厅`);
    if (room === i) button.setAttribute('aria-current', 'true');
    button.onclick = () => { guide.close(); go(i); };
    $('#rooms').append(button);
  }
  history.replaceState(null, '', '#' + new URLSearchParams({style,room,size:capacity,scale}));
}

function travel(delta, door = false) {
  go((room - 1 + delta + total()) % total() + 1, door);
}

function go(number, throughDoor = false) {
  if (transition || detail.open) return;
  const door = throughDoor && stage.querySelector('[data-door]');
  const rect = door ? door.getBoundingClientRect() : null;
  function arrive() {
    room = number;
    show();
    if (!motion.matches) {
      stage.animate([{opacity:.15, transform:'scale(.96)'}, {opacity:1,transform:'none'}], {duration:360,easing:'ease-out'});
    }
    transition = null;
  }
  if (motion.matches) return arrive();
  const target = rect ? `${rect.left + rect.width/2}px ${rect.top + rect.height/2}px` : '50% 50%';
  transition = stage.animate([
    {opacity:1, transform:'none', transformOrigin:target},
    {opacity:.05, transform:rect ? 'scale(2.8)' : 'scale(1.12)', transformOrigin:target},
  ], {duration:rect ? 470 : 190, easing:'ease-in'});
  transition.onfinish = arrive;
}

function inspect(item, element) {
  if (transition || guide.open) return;
  active = item.index;
  focused = element;
  const source = element?.getBoundingClientRect();
  if (!detail.open) detail.showModal();
  const img = $('#photo img');
  const area = $('#photo').getBoundingClientRect();
  const zoom = Math.min(area.width / item.width, area.height / item.height);
  const width = item.width * zoom, height = item.height * zoom;
  img.style.width = width + 'px';
  img.style.height = height + 'px';
  img.alt = item.title;
  img.onerror = () => { img.alt = '展品已不可用，请返回并刷新展览'; };
  img.src = item.original;
  $('#serial').textContent = `NO. ${pad(active + 1)}　/　${works.length}`;
  $('#closeup h2').textContent = item.title;
  $('#closeup p').textContent = item.plaque;
  const link = $('#closeup a');
  link.hidden = !item.detail;
  if (item.detail) link.href = item.detail;
  $('#before').hidden = $('#after').hidden = works.length < 2;
  $('#closeup figcaption').scrollTop = 0;
  if (!motion.matches && source?.width) {
    const dx = source.left + source.width/2 - (area.left + area.width/2);
    const dy = source.top + source.height/2 - (area.top + area.height/2);
    origin = `translate(${dx}px,${dy}px) scale(${Math.min(source.width / width, source.height / height)})`;
    img.animate([{transform:origin}, {transform:'none'}], {duration:440, easing:'cubic-bezier(.2,.72,.15,1)'});
  } else {
    origin = null;
    if (!motion.matches) img.animate([{opacity:.3},{opacity:1}], {duration:200});
  }
}
function step(delta) {
  const next = (active + delta + works.length) % works.length;
  const nextRoom = Math.floor(next / capacity) + 1;
  if (room !== nextRoom) { room = nextRoom; show(); }
  inspect(works[next]);
}
function leave() {
  if (origin && !motion.matches) {
    $('#photo img').animate([{transform:'none'}, {transform:origin}], {duration:205, easing:'ease-in'}).onfinish = () => detail.close();
  } else detail.close();
}
detail.onclose = () => {
  const img = $('#photo img');
  img.onerror = null;
  img.removeAttribute('src');
  if (focused?.isConnected) focused.focus({preventScroll:true});
};
$('#before').onclick = () => step(-1);
$('#after').onclick = () => step(1);
$('#close').onclick = leave;
detail.onclick = e => { if (e.target === detail || e.target === $('#photo')) leave(); };
$('#guide [data-close]').onclick = () => guide.close();
guide.onclick = event => {
  if (event.target !== guide) return;
  const r = guide.getBoundingClientRect();
  if (event.clientX < r.left || event.clientX > r.right || event.clientY < r.top || event.clientY > r.bottom) guide.close();
};
$('#capacity').onchange = e => {
  const first = (room - 1) * capacity;
  capacity = Number(e.target.value);
  room = Math.floor(first / capacity) + 1;
  show();
};
$('#scale').onchange = show;
$('#arrange').onclick = $('#room-index').onclick = () => {
  if (transition) return;
  guide.showModal();
  $('#rooms [aria-current]').scrollIntoView({block:'nearest'});
};
for (const button of document.querySelectorAll('.walk-switch button')) {
  button.onclick = () => {
    if (transition || style === button.dataset.style) return;
    style = button.dataset.style;
    go(room);
  };
}
$('#left').onclick = () => scene.move(-1);
$('#right').onclick = () => scene.move(1);
$('#next').onclick = () => travel(1);
$('#previous').onclick = () => travel(-1);
function quiet() {
  for (const bar of document.querySelectorAll('.walk-hud')) bar.hidden = !bar.hidden;
  $('#restore').hidden = !$('#restore').hidden;
}
$('#quiet').onclick = $('#restore').onclick = quiet;
const full = $('#fullscreen');
full.hidden = !document.fullscreenEnabled;
full.onclick = async () => {
  try {
    if (document.fullscreenElement) await document.exitFullscreen();
    else await document.documentElement.requestFullscreen();
  } catch (error) {
    full.title = '浏览器未允许全屏：' + error.message;
  }
};
document.addEventListener('fullscreenchange', () => full.setAttribute('aria-label',document.fullscreenElement ? '退出全屏' : '全屏'));
let lastWheel = 0;
stage.addEventListener('wheel', event => {
  if (event.ctrlKey || transition || guide.open || detail.open) return;
  const delta = Math.abs(event.deltaX) > Math.abs(event.deltaY) ? event.deltaX : event.deltaY;
  if (delta && event.timeStamp - lastWheel > 260) { scene.move(Math.sign(delta)); lastWheel = event.timeStamp; }
}, {passive:true});
document.addEventListener('keydown', event => {
  if (event.ctrlKey || event.altKey || event.metaKey || transition || guide.open) return;
  const key = event.key.toLowerCase();
  if (key === 'arrowleft' || key === 'arrowright') {
    event.preventDefault();
    const delta = key === 'arrowleft' ? -1 : 1;
    if (detail.open) step(delta); else scene.move(delta);
  } else if (!detail.open) {
    if (key === 'h' || (key === 'escape' && !$('#restore').hidden)) quiet();
    if (key === 'f' && !full.hidden) full.click();
    if (key === 'pagedown') travel(1);
    if (key === 'pageup') travel(-1);
  }
});
window.addEventListener('pageshow', e => { if (e.persisted) location.reload(); });
show();
