// Each world unit is a centimetre. +z runs from the far wall towards the entrance.
const W = 1060, H = 500, D = 1330, EYE = 317;
const DOOR = 145, OPEN = 165, LINTEL = 202;

function node(parent, name, tag = 'div') {
  const el = document.createElement(tag);
  el.className = `light-${name}`;
  parent.append(el);
  return el;
}

function plane(parent, name, x, y, z, width, height, turn = '', tag) {
  const el = node(parent, name, tag);
  Object.assign(el.style, {
    width: `${width}px`, height: `${height}px`,
    transform: `translate3d(${x}px,${y}px,${z}px) ${turn}`,
  });
  return el;
}

// Staggered oak boards, with long fibres that wander across the cut.
let oakTile;
export function oakBoards() {
  const tile = document.createElement('canvas');
  tile.width = 960;
  tile.height = 1440;
  const c = tile.getContext('2d');
  let seed = 33;
  const random = () => (seed = seed * 16807 % 2147483647) / 2147483647;
  for (let x = 0; x < 960; x += 60) {
    const offset = Math.round(random() * 480);
    for (let j = -1; j < 3; j++) {
      const y = offset + j * 480;
      c.save();
      c.beginPath();
      c.rect(x, y, 60, 480);
      c.clip();
      c.fillStyle = `hsl(${30 + random() * 6} 39% ${66 + random() * 13}%)`;
      c.fillRect(x, y, 60, 480);
      const swell = random() * 260 + 90;
      for (let i = 0; i < 190; i++) {
        const a = random() * 70 - 5;
        const bend = 10 * Math.sin(a * .09) + random() * 2;
        c.beginPath();
        c.moveTo(x + a, y - 4);
        c.bezierCurveTo(x + a - bend, y + swell - 90, x + a + bend, y + swell, x + a, y + 484);
        c.lineWidth = random() * 1.6;
        c.strokeStyle = random() > .5 ? '#fff9e716' : '#6a36120e';
        c.stroke();
      }
      c.strokeStyle = '#53351b66';
      c.lineWidth = 1.8;
      c.strokeRect(x, y, 60, 480);
      c.strokeStyle = '#fffbd988';
      c.lineWidth = 1;
      c.strokeRect(x + 1.5, y + 1.5, 60, 480);
      c.restore();
    }
  }
  return tile;
}

function roof(world) {
  const flat = 'rotateX(90deg)';
  for (const side of [-1, 1]) {
    plane(world, 'ceiling', side < 0 ? -W / 2 : 174, 0, 0, 356, D, flat);
    plane(world, 'reveal', side * 174, -36, 0, D, 36, 'rotateY(-90deg)');
    plane(world, 'rail', side * 360, 5, 0, 5, D, flat);
    for (let z = 80; z < D; z += 138) {
      const spot = plane(world, 'spot', side * 360 - 4, 4, z, 10, 33, `rotateY(${side * -24}deg)`);
      spot.style.setProperty('--light-tilt', `${side * -30}deg`);
    }
  }
  plane(world, 'sky', -174, -36, 0, 348, D, flat);
  for (let z = 0; z < D; z += 165) {
    plane(world, 'mullion', -174, -36, z, 348, 24);
    plane(world, 'flange', -174, -12, z, 348, 7, flat);
  }
  plane(world, 'ceiling', -174, 0, 0, 348, 53, flat);
  plane(world, 'reveal', -174, -36, 53, 348, 36);
}

function bench(world) {
  const flat = 'rotateX(90deg)', side = 'rotateY(-90deg)';
  const x = -217, z = 461, y = H - 49;
  plane(world, 'bench-shadow', x - 58, H - .5, z - 25, 460, 134, flat);
  for (const a of [x + 35, x + 251]) {
    plane(world, 'foot-shadow', a - 23, H - 1, z - 9, 66, 84, flat);
    for (const b of [a, a + 14]) plane(world, 'end-leg', b, y + 10, z + 5, 48, 39, side);
    plane(world, 'leg', a, y + 10, z + 53, 14, 39);
    plane(world, 'leg', a, y + 10, z + 5, 14, 39);
  }
  for (const a of [x, x + 300]) plane(world, 'end-grain', a, y, z, 58, 10, side);
  for (const b of [z, z + 58]) plane(world, 'edge', x, y, b, 300, 10);
  plane(world, 'seat', x, y, z, 300, 58, flat);
}

function hall(world, api) {
  const flat = 'rotateX(90deg)';
  // The threshold opens into a second volume, not a picture painted on the wall.
  plane(world, 'vestibule', -200, 0, -440, 950, H);
  plane(world, 'glass', 245, 94, -439, 322, H - 94);
  plane(world, 'sill', -200, H, -440, 950, 440, flat);
  for (const x of [-200, 750]) plane(world, 'return', x, 0, -440, 440, H, 'rotateY(-90deg)');
  plane(world, 'return', -200, 0, -440, 950, 440, flat);
  for (const x of [DOOR, DOOR + OPEN]) plane(world, 'jamb', x, LINTEL, -42, 42, H - LINTEL, 'rotateY(-90deg)');
  plane(world, 'soffit', DOOR, LINTEL, -42, OPEN, 42, flat);

  const back = plane(world, 'wall', -W / 2, 0, 0, W, H);
  back.classList.add('light-back');
  const left = plane(world, 'wall', -W / 2, 0, D, D, H, 'rotateY(90deg)');
  const right = plane(world, 'wall', W / 2, 0, 0, D, H, 'rotateY(-90deg)');
  left.classList.add('light-west');
  right.classList.add('light-east');
  const floor = plane(world, 'floor', -W / 2, H, 0, W, D, flat);
  for (const surf of [back, floor, right]) node(surf, 'sun');
  const door = plane(world, 'door', DOOR, LINTEL, 1, OPEN, H - LINTEL, '', 'button');
  const next = api.room === api.total ? 1 : api.room + 1;
  door.type = 'button';
  door.dataset.door = String(next);
  door.setAttribute('aria-label', api.room === api.total ? '返回第一展厅' : `前往第 ${next} 展厅`);
  const mark = plane(world, 'sign', DOOR + OPEN + 26, 269, 1, 102, 74);
  mark.textContent = String(next).padStart(2, '0');
  mark.setAttribute('aria-hidden', 'true');
  roof(world);
  bench(world);
  return { left, back, right, door };
}

function hang(wall, item, center, scale) {
  const ratio = item.width / item.height;
  const h = Math.min(185, 224 / ratio, 180 / Math.sqrt(ratio)) * scale;
  const w = h * ratio;
  const art = node(wall, 'art', 'button');
  art.type = 'button';
  art.dataset.art = String(item.index);
  art.dataset.frame = item.frame;
  art.setAttribute('aria-label', `近看《${item.title}》`);
  Object.assign(art.style, { left: `${center}px`, top: `${EYE}px`, width: `${w + 24}px`, height: `${h + 24}px` });
  const img = node(art, 'print', 'img');
  img.alt = '';
  img.src = item.thumb;
  img.draggable = false;
  const label = node(art, 'label', 'span');
  label.textContent = item.title;
  const detail = node(label, 'caption', 'span');
  detail.textContent = item.plaque;
  return art;
}

export function mount(stage, api) {
  const root = node(stage, 'room');
  const world = node(root, 'world');
  root.style.setProperty('--light-wood', oakTile ??= `url(${oakBoards().toDataURL()})`);
  const { left, back, right, door } = hall(world, api);
  const n = api.items.length;
  const leftCount = Math.floor((n - 1) / 2);
  const backCount = Math.min(n - leftCount, 2);
  const route = [];
  const events = new AbortController();
  const on = (el, type, fn) => el.addEventListener(type, fn, { signal: events.signal });
  let dragged = false, drag, position, destination, frame, lens, view;
  const reduced = matchMedia('(prefers-reduced-motion: reduce)');

  function stop(el, action, pose) {
    const index = route.length;
    route.push(pose);
    on(el, 'click', e => {
      if (!dragged || !e.detail) action();
    });
    on(el, 'focus', () => { if (el.matches(':focus-visible')) glide(index); });
  }

  const entry = leftCount + backCount;
  api.items.forEach((item, i) => {
    const west = i < leftCount, east = i >= entry;
    const x = west ? -W / 2 : east ? W / 2 : backCount === 1 ? -136 : i === leftCount ? -374 : -85;
    const z = west ? 229 + (leftCount - 1 - i) * 345 : east ? 229 + (i - entry) * 345 : 0;
    const art = hang(west ? left : east ? right : back, item, west ? D - z : east ? z : x + W / 2, api.scale ?? 1);
    stop(art, () => api.open(item, art), { x, z, angle: west ? -78 : east ? 78 : x < -200 ? -8 : 6 });
    if (i + 1 === entry) stop(door, () => api.next(), null);
  });
  position = destination = entry;

  function paint(value) {
    position = value;
    const i = Math.floor(value), t = value - i;
    const start = view[(i % view.length + view.length) % view.length];
    const end = view[((i + 1) % view.length + view.length) % view.length];
    const blend = key => start[key] + (end[key] - start[key]) * t;
    world.style.transform = `translateZ(${lens}px) rotateY(${blend('angle')}deg) translate3d(${-blend('x')}px,${-EYE}px,${-blend('z')}px)`;
  }

  function resize() {
    const w = root.clientWidth, h = root.clientHeight;
    if (!w || !h) return;
    lens = Math.min(h * 1.08, w * 1.57);
    root.style.perspective = `${lens}px`;
    const distance = lens * Math.max(348 / w, 285 / Math.max(180, h - 145));
    const close = Math.min(650, distance);
    const narrow = Math.min(1, Math.max(0, (1.45 - w / h) * 1.4));
    view = route.map(p => {
      if (!p) return { x: -235 - narrow * 105, z: 970, angle: 11 + narrow * (backCount === 1 ? 9 : 10.5) };
      const rad = p.angle * Math.PI / 180;
      return { x: p.x - Math.sin(rad) * close, z: p.z + Math.cos(rad) * close, angle: p.angle };
    });
    paint(position);
  }

  function glide(to) {
    cancelAnimationFrame(frame);
    destination = to;
    const from = position, start = performance.now();
    const duration = reduced.matches ? 0 : 295 + Math.min(450, Math.abs(to - from) * 350);
    function tick(now) {
      const t = duration ? Math.min(1, (now - start) / duration) : 1;
      paint(from + (to - from) * t * t * (3 - 2 * t));
      if (t < 1) frame = requestAnimationFrame(tick);
    }
    tick(start);
  }

  on(root, 'pointerdown', e => {
    if (!e.isPrimary || e.button !== 0) return;
    dragged = false;
    drag = { id: e.pointerId, x: e.clientX };
    e.target.setPointerCapture(e.pointerId);
  });
  on(root, 'pointermove', e => {
    if (drag?.id !== e.pointerId) return;
    const delta = drag.x - e.clientX;
    if (!dragged) {
      if (Math.abs(delta) < 6) return;
      cancelAnimationFrame(frame);
      drag.from = position;
      dragged = true;
      root.classList.add('light-dragging');
    }
    paint(drag.from + delta / Math.min(620, root.clientWidth * .72));
  });
  function release(e) {
    if (drag?.id !== e.pointerId) return;
    if (dragged) {
      const offset = position - drag.from;
      glide(Math.round(position + Math.sign(offset) * .32));
    }
    root.classList.remove('light-dragging');
    drag = null;
  }
  on(root, 'pointerup', release);
  on(root, 'pointercancel', release);
  on(root, 'lostpointercapture', release);
  const observer = new ResizeObserver(resize);
  resize();
  observer.observe(root);
  return {
    move(direction) { glide(destination + direction); },
    approach(item) {
      cancelAnimationFrame(frame);
      const i = api.items.indexOf(item);
      paint(i < entry ? i : i + 1);
    },
    leave() { glide(destination); },
    destroy() {
      cancelAnimationFrame(frame);
      observer.disconnect();
      events.abort();
      root.remove();
    },
  };
}
