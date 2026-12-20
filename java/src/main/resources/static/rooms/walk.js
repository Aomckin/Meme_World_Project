import { mount as rouge } from './rouge.js';
import { mount as salon } from './salon.js';
import { mount as light } from './light.js';
import { mount as free } from './free.js';
import { collection } from './collection.js';

const styles = {rouge, salon, light, atrium: free, heritage: free};
const $ = selector => document.querySelector(selector);
const stage = $('#room'), guide = $('#guide'), detail = $('#closeup'), restore = $('#restore');
const motion = matchMedia('(prefers-reduced-motion: reduce)');
export function start(works, exhibitionId) {
const selectWork = exhibitionId ? collection(detail, exhibitionId) : null;
const pad = value => String(value).padStart(2, '0');
const initial = new URLSearchParams(location.hash.slice(1));
let style = Object.hasOwn(styles, initial.get('style')) ? initial.get('style') : 'atrium';
const freeMode = () => styles[style] === free;
let compact = [2,4,6].includes(Number(initial.get('size'))) ? Number(initial.get('size')) : 6;
let capacity = freeMode() ? 30 : compact;
const total = () => Math.ceil(works.length / capacity);
let room = Math.min(total(), Math.max(1, parseInt(initial.get('room'), 10) || 1));
let scene, active, transition, zoom;
const basicTip = $('.walk-tip').textContent, basicGuide = $('#guide p').textContent;
$('#capacity').value = compact;
if (initial.has('scale')) $('#scale').value = initial.get('scale');

// The same object stays live across room changes. Tuning never rebuilds the scene.
const tuning = {};
const sliders = document.querySelectorAll('#tuning input');
for (const slider of sliders) {
  const key = `meme-world.walk.${slider.name}`;
  function update() {
    tuning[slider.name] = slider.valueAsNumber / 100;
    const text = `${slider.value}%`;
    slider.nextElementSibling.value = text;
    slider.setAttribute('aria-valuetext',text);
  }
  slider.oninput = update;
  try {
    const saved = Number(localStorage.getItem(key));
    if (saved >= Number(slider.min) && saved <= Number(slider.max)) slider.value = saved;
  } catch (error) {
    if (error.name !== 'SecurityError') throw error;
    console.warn('浏览器已禁用本地存储，漫游手感仅在本页生效。');
  }
  update();
  slider.onchange = () => {
    try { localStorage.setItem(key,slider.value); }
    catch (error) {
      if (!(error instanceof DOMException)) throw error;
      console.warn('未能保存漫游手感：',error.name);
    }
  };
}
$('#tuning-reset').onclick = () => {
  for (const slider of sliders) {
    slider.value = slider.defaultValue;
    slider.oninput();
    slider.onchange();
  }
};

function show() {
  const start = (room - 1) * capacity;
  scene?.destroy();
  stage.inert = !detail.hidden;
  stage.replaceChildren();
  const frame = document.createElement('div');
  frame.style.cssText = 'position:absolute;inset:0;overflow:hidden';
  stage.append(frame);
  const scale = Number($('#scale').value);
  scene = styles[style](frame, {
    style, room, total:total(), items:works.slice(start, start + capacity), scale:scale / 100,
    open:inspect, next:() => travel(1, true), prev:() => travel(-1), active:()=>active,
    tuning, enterFPS:()=>quiet(true),
  });
  stage.dataset.style = style;
  stage.dataset.room = room;
  for (const button of document.querySelectorAll('.walk-switch button')) {
    button.setAttribute('aria-pressed', button.dataset.style === style);
    if (button.dataset.style === style) button.scrollIntoView({block:'nearest',inline:'nearest'});
  }
  const isFree = freeMode();
  $('#capacity').parentElement.hidden = isFree;
  $('#reset').hidden = !isFree;
  $('#tuning').hidden = !isFree;
  $('#arrange').title = isFree ? '漫游手感与导览' : '试排与导览';
  $('#arrange').setAttribute('aria-label',$('#arrange').title);
  $('#guide p').textContent = isFree ? '单击空白或按 H 进入 FPS 模式，移动鼠标转头。用中心点对准画作，单击靠近。近看时再点或按 Esc 退后。按 H 或 Esc 释放鼠标。WASD 行走，滚轮前后移动，Q 降 E 升，Shift 加速，R 回入口。触屏可滑动环顾、摇杆移动。' : basicGuide;
  $('.walk-tip').textContent = isFree ? '点击空白或按 H 进入 FPS　·　WASD 行走　·　点画靠近' : basicTip;
  $('#quiet').title = isFree ? 'FPS 鼠标环顾 · H' : '隐去控件 · H';
  const unit = isFree ? '馆' : '厅';
  for (const [id,dir] of [['left','左'],['right','右']]) {
    const btn = $('#'+id);
    btn.title = isFree ? `向${dir}转` : `沿墙向${dir}`;
    btn.setAttribute('aria-label', btn.title);
  }
  $('#room-index span').textContent = `${pad(room)} / ${pad(total())}${isFree?' 馆':''}`;
  $('#next').textContent = total() === 1 ? '回到正面' : room === total() ? `回到首${unit} ↻` : `下一${unit} →`;
  $('#next').hidden = isFree && total() === 1;
  $('#next').title = `下一${unit} · PageDown`;
  $('#previous').hidden = total() === 1;
  $('#previous').title = `上一${unit} · PageUp`;
  $('#previous').setAttribute('aria-label',`上一${unit}`);
  $('#rooms').replaceChildren();
  for (let i = 1; i <= total(); i++) {
    const button = document.createElement('button');
    button.textContent = pad(i);
    button.setAttribute('aria-label', `第 ${i} ${unit}`);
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
  if (transition || !detail.hidden) return;
  scene.stop?.();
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

// The three original viewpoints zoom their scene, never a separate lightbox.
// The two free-camera museums move the eye in world coordinates instead.
function nearView(item) {
  const frame = stage.firstElementChild;
  const el = frame.querySelector(`[data-art="${item.index}"]`);
  const img = el.querySelector('img');
  img.src = item.original;
  const old = getComputedStyle(frame).transform;
  frame.getAnimations().forEach(a=>a.cancel());
  frame.style.transformOrigin = '0 0';
  frame.style.transform = 'none';
  scene.approach(item);
  const r = el.getBoundingClientRect();
  const factor = Math.min(innerWidth * .79 / r.width, innerHeight * .68 / r.height);
  const dx = innerWidth/2 - (r.left+r.width/2)*factor;
  const dy = innerHeight*.45 - (r.top+r.height/2)*factor;
  frame.style.transform = `translate(${dx}px,${dy}px) scale(${factor})`;
  if (!motion.matches) frame.animate([{transform:old},{transform:frame.style.transform}],{duration:470,easing:'ease-out'});
  zoom = {frame,img,item};
}
function inspect(item) {
  if (transition || guide.open) return;
  if (zoom) zoom.img.src = zoom.item.thumb;
  active = item.index;
  if (freeMode()) scene.approach(item); else nearView(item);
  const link = $('#closeup a');
  link.hidden = !item.detail;
  if (item.detail) link.href = item.detail;
  selectWork?.(item);
  detail.hidden = false;
  if (mouseLook) syncMouse();
  detail.setAttribute('aria-label', `近看：${item.title}`);
  $('#before').hidden = $('#after').hidden = works.length < 2;
  $('#close').focus({preventScroll:true});
  stage.inert = true;
}
function step(delta) {
  const next = (active + delta + works.length) % works.length;
  const nextRoom = Math.floor(next / capacity) + 1;
  if (room !== nextRoom) { room = nextRoom; show(); zoom=null; }
  inspect(works[next]);
}
function leave() {
  detail.hidden = true;
  stage.inert = false;
  if (zoom) {
    const {frame,img,item}=zoom;
    frame.getAnimations().forEach(a=>a.cancel());
    if (!motion.matches) {
      stage.inert = true;
      const retreat = frame.animate([{transform:frame.style.transform},{transform:'none'}],{duration:435,easing:'ease-in-out'});
      retreat.onfinish = () => { if (detail.hidden) stage.inert = false; };
    }
    frame.style.transform='none';
    img.src=item.thumb;
    zoom=null;
  }
  scene.leave();
  if (mouseLook) syncMouse();
}
$('#before').onclick = () => step(-1);
$('#after').onclick = () => step(1);
$('#close').onclick = leave;
detail.onclick = e => { if (e.target === detail) leave(); };
window.addEventListener('resize', () => { if (zoom) requestAnimationFrame(()=>{if (zoom) nearView(zoom.item);}); });
$('#guide [data-close]').onclick = () => guide.close();
guide.onclick = event => {
  if (event.target !== guide) return;
  const r = guide.getBoundingClientRect();
  if (event.clientX < r.left || event.clientX > r.right || event.clientY < r.top || event.clientY > r.bottom) guide.close();
};
$('#capacity').onchange = e => {
  const first = (room - 1) * capacity;
  capacity = compact = Number(e.target.value);
  room = Math.floor(first / capacity) + 1;
  show();
};
$('#scale').onchange = show;
$('#arrange').onclick = $('#room-index').onclick = () => {
  if (transition) return;
  scene.stop?.();
  guide.showModal();
  $('#rooms [aria-current]').scrollIntoView({block:'nearest'});
};
for (const button of document.querySelectorAll('.walk-switch button')) {
  button.onclick = () => {
    if (transition || style === button.dataset.style) return;
    const first = (room-1)*capacity;
    style = button.dataset.style;
    capacity = freeMode() ? 30 : compact;
    go(Math.floor(first/capacity)+1);
  };
}
$('#reset').onclick = () => scene.reset();
$('#left').onclick = () => scene.move(-1);
$('#right').onclick = () => scene.move(1);
$('#next').onclick = () => travel(1);
$('#previous').onclick = () => travel(-1);
// Lock the persistent viewport, not a canvas replaced on every PageDown.
// Without pointer-lock permission, relative movement still works inside the window.
let mouseLook = false;
function syncMouse() {
  const enabled = mouseLook && detail.hidden;
  stage.classList.toggle('mouse-look',enabled);
  if (!enabled) {
    stage.classList.remove('locked');
    if (document.pointerLockElement === stage) document.exitPointerLock();
    return;
  }
  if (stage.requestPointerLock && document.pointerLockElement !== stage) {
    stage.requestPointerLock()?.catch(error => console.warn('鼠标未锁定，仅在展馆窗口内环顾：',error.name));
  }
}
function quiet(hide, mouse = true) {
  if (hide === !restore.hidden || (hide && (transition || guide.open || !detail.hidden))) return;
  for (const bar of document.querySelectorAll('.walk-hud')) bar.hidden = hide;
  restore.hidden = !hide;
  mouseLook = hide && mouse && !!scene.look;
  scene.stop?.();
  syncMouse();
}
$('#quiet').onclick = e => quiet(true,e.pointerType !== 'touch');
restore.onclick = () => quiet(false);
document.addEventListener('pointerlockchange', () => {
  if (document.pointerLockElement === stage) {
    if (mouseLook && detail.hidden) stage.classList.add('locked');
    else document.exitPointerLock();
  } else if (stage.classList.contains('locked')) quiet(false);
});
window.addEventListener('blur', () => { if (mouseLook) quiet(false); });
stage.addEventListener('mousemove', e => {
  if (mouseLook && detail.hidden && !transition) scene.look?.(e.movementX,e.movementY);
});
stage.addEventListener('click', e => {
  if (mouseLook && detail.hidden && !transition && e.pointerType !== 'touch') scene.inspectCenter?.();
});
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
  if (event.ctrlKey || transition || guide.open || !detail.hidden || freeMode()) return;
  const delta = Math.abs(event.deltaX) > Math.abs(event.deltaY) ? event.deltaX : event.deltaY;
  if (delta && event.timeStamp - lastWheel > 260) { scene.move(Math.sign(delta)); lastWheel = event.timeStamp; }
}, {passive:true});
document.addEventListener('keydown', event => {
  if (event.ctrlKey || event.altKey || event.metaKey || transition || document.querySelector('dialog[open]')) return;
  const key = event.key.toLowerCase();
  if (!detail.hidden && key==='escape') { leave(); return; }
  if (key === 'arrowleft' || key === 'arrowright') {
    event.preventDefault();
    const delta = key === 'arrowleft' ? -1 : 1;
    if (!detail.hidden) step(delta); else if (!freeMode()) scene.move(delta);
  } else if (detail.hidden) {
    if (key === 'h' && !event.repeat) quiet(restore.hidden);
    if (key === 'escape' && !restore.hidden) quiet(false);
    if (key === 'f' && !full.hidden) full.click();
    if (key === 'pagedown') travel(1);
    if (key === 'pageup') travel(-1);
  }
});
window.addEventListener('pageshow', e => { if (e.persisted) location.reload(); });
show();
}
