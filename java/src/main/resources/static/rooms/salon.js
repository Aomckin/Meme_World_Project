// World coordinates: x runs along the façade, y down from the cornice,
// z from the camera towards the door. All surfaces share one pinhole camera.
const HALF = 640, DEPTH = 2130, HEIGHT = 880, EYE = 335;
const DOOR = 222, LINTEL = 344, SEAT = 1270;
const TAU = 2 * Math.PI;
const CAM = 370, FAR = DEPTH - CAM;

export function mount(stage, api) {
  const room = node(stage, 'div', 'room');
  const surfaces = [];
  const stops = [0];
  const events = new AbortController();
  const {signal} = events;
  const reduced = matchMedia('(prefers-reduced-motion: reduce)');
  const scale = api.scale ?? 1;
  const items = api.items;
  const count = Math.max(0, Math.ceil((items.length - 2) / 2));
  const frontCount = Math.min(2, items.length);
  let width, height, angle = 0, goal = 0, animation = 0, drag, swiped = false;

  function plane(x, y, z, dx, dz, ground = false) {
    const el = node(room, 'div', 'plane');
    surfaces.push({el, x, y, z, dx, dz, ground});
    return el;
  }
  const roof = plane(-HALF, 0, DEPTH, 1, 0, true);
  const parquet = plane(-HALF, HEIGHT, DEPTH, 1, 0, true);
  ceiling(canvas(roof, HALF * 2, DEPTH));
  floor(canvas(parquet, HALF * 2, DEPTH));
  const wings = [1030, 1770];
  function hang(parent, item, pos, side, yaw) {
    const button = node(parent, 'button', 'art');
    button.type = 'button';
    button.dataset.art = item.index;
    button.setAttribute('aria-label', `近看第 ${item.index + 1} 件作品：${item.title}`);
    const ratio = item.width / item.height;
    const rim = Math.round((side ? 30 : 25) * scale);
    const size = Math.min((side ? 545 : 312) / ratio, 338) * scale;
    const w = Math.round(size * ratio) + rim * 2, h = Math.round(size) + rim * 2;
    Object.assign(button.style, {left: `${pos - w/2}px`, top: `${417 - h/2}px`, width: `${w}px`, height: `${h}px`});
    frame(button, w, h, rim, item.frame);
    const img = node(button, 'img');
    img.alt = '';
    img.draggable = false;
    img.src = item.thumb;
    Object.assign(img.style, {inset: `${rim}px`, width: `${w - 2*rim}px`, height: `${h - 2*rim}px`});
    const label = node(button, 'span', 'plaque');
    label.textContent = `${String(item.index + 1).padStart(2, '0')}  ${item.title}`;
    button.addEventListener('click', () => api.open(item, button), {signal});
    button.addEventListener('focus', () => { if (button.matches(':focus-visible')) turn(yaw); }, {signal});
    stops.push(yaw);
  }
  for (const side of [-1, 0, 1]) {
    const front = !side;
    const wallPlane = plane(side === 1 ? HALF : -HALF, 0, side === -1 ? 0 : DEPTH, front ? 1 : 0, -side);
    const w = front ? HALF * 2 : DEPTH;
    const centers = front ? [228, w - 228] : side === 1 ? wings.map(z => DEPTH - z).reverse() : wings;
    wall(canvas(wallPlane, w, HEIGHT), w, centers, front, api.room);
    const group = front ? items.slice(count, count + frontCount) : side < 0 ? items.slice(0, count) : items.slice(count + frontCount);
    group.forEach((item, i) => {
      const pos = !front && group.length === 1 ? centers[side < 0 ? 1 : 0] : centers[i];
      const yaw = front ? Math.atan2(pos - HALF, FAR) : side * Math.atan2(HALF, (side < 0 ? pos : DEPTH - pos) - CAM);
      hang(wallPlane, item, pos, !front, yaw);
    });
    if (front) {
      const door = node(wallPlane, 'button', 'door');
      door.type = 'button';
      door.dataset.door = '';
      door.setAttribute('aria-label', api.room === api.total ? '从门回到第一展厅' : `从门前往第 ${api.room + 1} 展厅`);
      Object.assign(door.style, {left: `${HALF - DOOR/2}px`, top: `${LINTEL}px`, width: `${DOOR}px`, height: `${HEIGHT - LINTEL}px`});
      corridor(canvas(door, DOOR + 96, HEIGHT - LINTEL));
      door.addEventListener('click', () => api.next(), {signal});
      door.addEventListener('focus', () => { if (door.matches(':focus-visible')) turn(0); }, {signal});
    }
  }
  const passage = room.querySelector('.salon-door canvas');
  bench(plane);
  stops.sort((a, b) => a - b);
  // Project the local basis of each plane. The fourth row encodes camera
  // depth; division by it gives the vanishing point and foreshortening.
  function draw() {
    const sin = Math.sin(angle), cos = Math.cos(angle);
    const cx = width / 2, cy = height * .49;
    const f = Math.min(height * 1.14, width * (1.42 - Math.abs(sin) * .9));
    for (const {el, x, y, z, dx, dz, ground} of surfaces) {
      const depth = sin*x + cos*(z-CAM), u = sin*dx + cos*dz, v = ground ? -cos : 0;
      el.style.transform = `matrix3d(${[
        f*(cos*dx-sin*dz)+cx*u, cy*u, 0, u,
        (ground ? f*sin : 0)+cx*v, (ground ? 0 : f)+cy*v, 0, v,
        0, 0, 1, 0,
        f*(cos*x-sin*(z-CAM))+cx*depth, f*(y-HEIGHT+EYE)+cy*depth, 0, depth,
      ].map(n => n / FAR).join(',')})`;
    }
    passage.style.transform = `translateX(${-sin * 60}px)`;
  }
  function resize() {
    width = room.clientWidth;
    height = room.clientHeight;
    draw();
  }
  function turn(to) {
    goal = to;
    cancelAnimationFrame(animation);
    const start = performance.now(), from = angle;
    function tick() {
      const t = reduced.matches ? 1 : Math.min(1, (performance.now() - start) / 420);
      angle = from + (to - from) * (1 - (1-t)**3);
      draw();
      if (t < 1) animation = requestAnimationFrame(tick);
    }
    tick();
  }
  function move(direction) {
    const i = stops.indexOf(goal);
    turn(stops[(i + direction + stops.length) % stops.length]);
  }
  room.addEventListener('pointerdown', e => {
    if (e.button !== 0 || !e.isPrimary) return;
    swiped = false;
    drag = {id: e.pointerId, x: e.clientX, y: e.clientY, angle, goal};
  }, {signal});
  room.addEventListener('pointermove', e => {
    if (drag?.id !== e.pointerId) return;
    const dx = e.clientX - drag.x;
    if (!swiped && Math.hypot(dx, e.clientY - drag.y) < 7) return;
    if (!swiped) {
      room.setPointerCapture(e.pointerId);
      room.classList.add('salon-dragging');
      cancelAnimationFrame(animation);
      swiped = true;
    }
    angle = Math.min(stops.at(-1), Math.max(stops[0], drag.angle - dx / width * 1.05));
    draw();
  }, {signal});
  function release(e) {
    if (drag?.id !== e.pointerId) return;
    if (swiped) {
      const nearest = stops.reduce((a, b) => Math.abs(a-angle) < Math.abs(b-angle) ? a : b);
      const dx = drag.x - e.clientX;
      if (nearest === drag.goal && Math.abs(dx) > 38) move(Math.sign(dx));
      else turn(nearest);
    }
    room.classList.remove('salon-dragging');
    drag = null;
  }
  room.addEventListener('pointerup', release, {signal});
  room.addEventListener('pointercancel', release, {signal});
  room.addEventListener('click', e => {
    if (swiped && e.detail) e.stopPropagation();
  }, {capture: true, signal});
  const observer = new ResizeObserver(resize);
  observer.observe(room);
  resize();
  let saved;
  return {move,
    approach(item) {
      cancelAnimationFrame(animation);
      saved ??= angle;
      const stop = items.indexOf(item);
      angle = goal = stops.filter(a => a !== 0)[stop];
      draw();
    },
    leave() { if (saved !== undefined) turn(saved); saved = undefined; },
    destroy() {
    cancelAnimationFrame(animation);
    observer.disconnect();
    events.abort();
    room.remove();
  }};
}

function node(parent, tag, name) {
  const child = document.createElement(tag);
  if (name) child.className = `salon-${name}`;
  parent.append(child);
  return child;
}

function canvas(parent, w, h, scale = 1) {
  const el = node(parent, 'canvas');
  el.width = Math.round(w * scale);
  el.height = Math.round(h * scale);
  el.style.width = `${w}px`;
  el.style.height = `${h}px`;
  const c = el.getContext('2d');
  c.scale(scale, scale);
  return c;
}

function rect(c, x, y, w, h, color) {
  c.fillStyle = color;
  c.fillRect(x, y, w, h);
}

function ramp(c, x, y, dx, dy, ...colors) {
  const fill = c.createLinearGradient(x, y, x + dx, y + dy);
  colors.forEach((color, i) => fill.addColorStop(i / (colors.length - 1), color));
  return fill;
}

function oval(c, x, y, rx, ry, color) {
  c.fillStyle = color;
  c.beginPath();
  c.ellipse(x, y, rx, ry, 0, 0, TAU);
  c.fill();
}

function pool(c, x, y, rx, ry, color) {
  c.save();
  c.translate(x, y);
  c.scale(rx, ry);
  const glow = c.createRadialGradient(0, 0, 0, 0, 0, 1);
  glow.addColorStop(0, color);
  glow.addColorStop(1, 'transparent');
  rect(c, -1, -1, 2, 2, glow);
  c.restore();
}

// Fixed grain: the parquet and silk stay in place between visits.
function grain(seed) {
  return () => ((seed = Math.imul(seed, 1664525) + 1013904223 >>> 0) / 4294967296);
}

const plaster = ['#614735', '#ffe8b4', '#c3a77b', '#81644a', '#d8bb8b', '#f6dfb7', '#947052', '#3e291e'];
const gold = ['#39200e', '#f5ce70', '#a86b19', '#5e3008', '#ffe39a', '#a46624', '#3d1d04'];

// Mitred profiles are drawn in four pieces so even the short rails have
// a continuous bevel and a different exposure to the skylight.
function profile(c, x, y, w, h, b, palette) {
  c.save();
  c.translate(x, y);
  for (let i = 0; i < 4; i++) {
    const length = i % 2 ? h : w;
    c.beginPath();
    c.moveTo(0, 0);
    c.lineTo(length, 0);
    c.lineTo(length - b, b);
    c.lineTo(b, b);
    c.closePath();
    c.fillStyle = ramp(c, 0, 0, 0, b, ...palette);
    c.fill();
    c.fillStyle = ['#fff7c826', '#240b0050', '#240b0036', '#fff8c510'][i];
    c.fill();
    c.translate(length, 0);
    c.rotate(Math.PI / 2);
  }
  c.restore();
}

function rosette(c, x, y, r) {
  c.save();
  c.translate(x, y);
  oval(c, 0, 1, r, r, '#49260c');
  for (let i = 0; i < 12; i++) {
    oval(c, 0, r * .5, r * .12, r * .46, i % 2 ? '#dba64a' : '#ffe6a1');
    c.rotate(TAU / 12);
  }
  oval(c, 0, 0, r * .35, r * .35, '#643913');
  oval(c, 0, -1, r * .25, r * .25, '#f8d281');
  c.restore();
}

function frame(button, w, h, rim, material) {
  const c = canvas(button, w, h, 1.5);
  const band = {wood: ['#49200e', '#b76a2d', '#673210', '#46210b'],
    ivory: ['#bea982', '#fffdf6', '#e5dec9', '#cfc5ad'],
    ebony: ['#211b16', '#51433a', '#151311', '#38291d'], brass: gold}[material];
  profile(c, 0, 0, w, h, rim, gold);
  const t = rim * .2;
  profile(c, t, t, w - 2*t, h - 2*t, rim * .48, band);
  const inset = rim * .73;
  profile(c, inset, inset, w - 2*inset, h - 2*inset, rim - inset, gold);
  for (const y of [rim * .43, h - rim * .43]) {
    for (let x = rim; x < w - rim; x += 8) oval(c, x, y, 2.9, 2.3, '#ffdf91ab');
  }
  for (const x of [rim * .43, w - rim * .43]) {
    for (let y = rim; y < h - rim; y += 8) oval(c, x, y, 2.3, 2.9, '#ffdf91ab');
    for (const y of [rim * .45, h - rim * .45]) rosette(c, x, y, rim * .45);
  }
  rect(c, 0, 0, w, h, ramp(c, 0, 0, w, h, '#ffeba533', 'transparent', '#16090040', '#fff0b411'));
}

function silk(c, w) {
  const tile = document.createElement('canvas');
  tile.width = 80;
  tile.height = 112;
  const p = tile.getContext('2d');
  // Paired acanthus leaves, staggered on a diamond lattice.
  const leaf = new Path2D('M0 19 Q-1 4 7 -3 Q14 -11 16 -3 Q17 2 13 3 Q15 -4 11 -2 Q5 2 6 7 Q14 0 20 9 Q13 5 10 10 Q7 16 0 19 M0 4 Q9 -8 0 -19 Z M0 26 Q18 21 21 9 Q27 -7 38 -8 Q20 -3 20 -18 Q25 -9 38 -8 Q27 -4 24 8 Q21 24 0 28Z');
  p.fillStyle = '#d1dd9826';
  for (const [x, y] of [[40, 55], [0, 0], [80, 0], [0, 112], [80, 112]]) {
    p.save();
    p.translate(x, y);
    p.fill(leaf);
    p.scale(-1, 1);
    p.fill(leaf);
    p.restore();
  }
  rect(c, 0, 0, w, HEIGHT, c.createPattern(tile, 'repeat'));
  for (let x = 0; x < w; x += 3) rect(c, x, 0, 1, HEIGHT, '#01161412');
}

function cornice(c, w) {
  const strip = (y, h, colors) => rect(c, 0, y, w, h, ramp(c, 0, y, 0, h, ...colors));
  strip(0, 42, plaster);
  strip(42, 29, ['#5a3822', '#ac895c', '#75502d']);
  for (let x = 0; x < w; x += 26) {
    rect(c, x + 3, 43, 17, 24, ramp(c, x, 43, 5, 24, '#8e6e4b', '#d2b389', '#ffebc3', '#745131'));
  }
  strip(66, 20, plaster);
  strip(86, 20, ['#5c4329', '#a4854f', '#8f7144']);
  for (let x = 0; x < w; x += 20) {
    oval(c, x, 96, 8, 9, '#52381e');
    oval(c, x, 94, 6, 8, '#dfbf80');
    oval(c, x - 2, 91, 3, 3, '#ffe2a6');
  }
  strip(104, 14, plaster);
  strip(118, 74, ['#130b06b8', '#180d0829', 'transparent']);
  strip(149, 6, gold);
  strip(696, 12, gold);
  strip(708, 172, ['#142d25', '#2a4434', '#0a1914']);
  const panels = Math.round(w / 184);
  for (let i = 0; i < panels; i++) {
    const x = i * w / panels;
    profile(c, x + 9, 733, w / panels - 18, 104, 11, ['#0c1711', '#627154', '#233327', '#0c1810', '#475842']);
    profile(c, x + 23, 747, w / panels - 46, 76, 3, gold);
  }
  strip(708, 18, ['#b8a26c', '#394032', '#263528', '#111811', '#5c5e42']);
  strip(845, 35, ['#706044', '#181811', '#504d35', '#191411', '#080604']);
}

function portal(c, room) {
  const x = HALF - DOOR/2;
  rect(c, x - 40, LINTEL - 55, DOOR + 80, HEIGHT - LINTEL + 55, '#100c08');
  for (const left of [x - 46, x + DOOR]) {
    rect(c, left, LINTEL - 35, 46, HEIGHT - LINTEL + 35, ramp(c, left, 0, 46, 0, ...plaster));
    for (let i = 0; i < 4; i++) rect(c, left + 11 + i * 6, LINTEL + 17, 5, 438, ramp(c, left + 11 + i * 6, 0, 5, 0, '#77573e', '#e9ca93'));
    for (const y of [LINTEL - 14, HEIGHT - 62]) rect(c, left - 4, y, 54, 27, ramp(c, 0, y, 0, 27, ...plaster));
    rect(c, left - 5, HEIGHT - 36, 56, 36, ramp(c, left, 0, 56, 0, ...plaster));
  }
  rect(c, x - 61, LINTEL - 76, DOOR + 122, 26, ramp(c, 0, LINTEL - 76, 0, 26, ...plaster));
  rect(c, x - 50, LINTEL - 50, DOOR + 100, 34, '#aa8656');
  profile(c, x - 50, LINTEL - 50, DOOR + 100, 34, 6, gold);
  rect(c, x - 45, LINTEL - 16, DOOR + 90, 16, ramp(c, 0, LINTEL - 16, 0, 16, ...gold));
  for (const side of [-1, 1]) {
    for (let i = 0; i < 5; i++) rosette(c, HALF + side * (52 + i * 21), LINTEL - 33, 7);
    c.save();
    c.translate(HALF, LINTEL - 78);
    c.scale(side, 1);
    c.beginPath();
    c.moveTo(0, -46);
    c.bezierCurveTo(39, -46, 47, 1, 102, -12);
    c.bezierCurveTo(149, -20, 130, -55, 106, -40);
    c.bezierCurveTo(126, -33, 102, -10, 94, -33);
    c.bezierCurveTo(86, -64, 161, -55, 147, -3);
    c.lineTo(0, 3);
    c.fillStyle = ramp(c, 0, -47, 0, 47, ...plaster);
    c.fill();
    c.restore();
  }
  rosette(c, HALF, LINTEL - 111, 35);
  oval(c, HALF, LINTEL - 33, 40, 22, '#281b11');
  c.font = 'bold 26px Georgia, serif';
  c.textAlign = 'center';
  c.fillStyle = '#ffe5a9';
  c.fillText(String(room).padStart(2, '0'), HALF, LINTEL - 24);
}

function ceiling(c) {
  const w = 2 * HALF;
  rect(c, 0, 0, w, DEPTH, '#c9ac81');
  for (const i of [4, 34, 94, 122]) profile(c, i, i, w - 2*i, DEPTH - i*2, 26, plaster);
  rect(c, 196, 196, w - 392, DEPTH - 392, ramp(c, 0, 196, 0, DEPTH, '#fff9cc', '#fffbe9', '#abb9af'));
  profile(c, 168, 168, w - 336, DEPTH - 336, 30, gold);
  for (let x = 196; x < w - 196; x += 148) rect(c, x, 196, 9, DEPTH - 392, '#766b55');
  for (let y = 196; y < DEPTH - 196; y += 152) rect(c, 196, y, w - 392, 9, '#766b55');
}

function floor(c) {
  const rnd = grain(1158);
  rect(c, 0, 0, HALF*2, DEPTH, '#3e1d0d');
  // Herringbone tiles interlock at their ends. Grain follows each board.
  c.save();
  c.rotate(-Math.PI / 4);
  for (let row = -4; row < 83; row++) {
    for (let col = -1; col < 10; col++) {
      const x = (col*10 - row) * 36, y = row * 36;
      if (x > 950 || x < -1770) continue;
      for (const vertical of [false, true]) {
        c.save();
        c.translate(x + (vertical ? 216 : 0), y);
        if (vertical) c.rotate(Math.PI / 2);
        const hue = 24 + rnd()*9, tone = 30 + rnd()*19;
        rect(c, 0, 0, 179, 35, `hsl(${hue} 47% ${tone}%)`);
        rect(c, 0, 0, 180, 1, '#ffcf8770');
        for (let i = 0; i < 18; i++) rect(c, rnd()*48, rnd()*34, rnd()*110 + 20, rnd()*2, i%2 ? '#47180024' : '#ffe19b1f');
        c.restore();
      }
    }
  }
  c.restore();
  for (const i of [8, 50, 63]) profile(c, i, i, 2*(HALF - i), DEPTH, 12, ['#421c0a', '#b57b3f', '#522608']);
  pool(c, HALF, 585, 870, 1040, '#ffd58577');
  c.save();
  c.transform(1, -.2, .29, 1, -95, 390);
  c.shadowBlur = 18;
  c.shadowColor = '#fff7cc8f';
  for (let x = 0; x < 6; x++) for (let y = 0; y < 3; y++) rect(c, x*149, 198*y, 132, 177, '#fff2b773');
  c.restore();
  pool(c, HALF, 16, 126, 360, '#fff9c761');
  rect(c, 0, 0, HALF*2, 150, ramp(c, 0, 0, 0, 150, '#15080294', 'transparent'));
  pool(c, HALF + 22, DEPTH - SEAT, 355, 210, '#170700b8');
  pool(c, HALF, DEPTH - SEAT, 263, 122, '#160804e8');
}

function corridor(c) {
  const w = DOOR + 96, h = HEIGHT - LINTEL;
  rect(c, 0, 0, w, h, ramp(c, 0, 0, 0, h, '#543c24', '#ba865a', '#70432a', '#ebc28f'));
  for (const side of [-1, 1]) {
    c.save();
    c.translate(w/2, 191);
    c.scale(side, 1);
    for (let i = 0; i < 5; i++) {
      const x = i*38 + 40;
      rect(c, x, -x*2, 14, x*4.2, ramp(c, x, 0, 14, 0, ...plaster));
      rect(c, x+16, -x, 17, x*1.7, '#482718');
      profile(c, x+16, -x, 17, x*1.7, 4, gold);
    }
    c.restore();
  }
  rect(c, 121, 94, 76, 176, '#fcf5d7');
  profile(c, 113, 86, 92, 184, 10, plaster);
  for (let i = 0; i < 3; i++) rect(c, 141 + 17*i, 94, 3, 176, '#a39678');
  for (let i = 0; i < 5; i++) rect(c, 121, 110 + i*31, 76, 3, '#a39678');
  pool(c, 159, 181, 192, 217, '#fffbc4b3');
  pool(c, 155, 355, 69, 176, '#ffecaeab');
}

function bench(plane) {
  const top = HEIGHT - 104, z = SEAT - 73;
  for (const depth of [z + 128, z]) {
    const c = canvas(plane(-211, top, depth, 1, 0), 422, 104);
    for (const x of [21, 375]) {
      rect(c, x, 36, 26, 68, ramp(c, x, 0, 26, 0, '#130e09', '#67442b', '#221409', '#100906'));
      for (const y of [61, 94]) rect(c, x - 2, y, 30, 7, ramp(c, x, y, 30, 0, ...gold));
      oval(c, x+13, 79, 15, 13, ramp(c, x, 70, 24, 12, '#3f2816', '#1a100a', '#100907'));
    }
    rect(c, 4, 33, 414, 23, ramp(c, 0, 33, 0, 23, '#0c0906', '#54331d', '#1c0e05'));
    rect(c, 4, 43, 414, 4, '#ab7939');
    rect(c, 0, 0, 422, 36, ramp(c, 0, 0, 0, 36, '#563e31', '#2d1f1b', '#150d0c', '#37221a', '#0b0908'));
    for (let x = 6; x < 418; x += 10) oval(c, x, 26, 2, 2, '#ab8046');
  }
  for (const x of [-211, 211]) {
    const c = canvas(plane(x, top, z, 0, 1), 128, 45);
    rect(c, 0, 0, 128, 45, ramp(c, 0, 0, 0, 45, '#463025', '#1c100c', '#180d09'));
  }
  const c = canvas(plane(-211, top, z + 128, 1, 0, true), 422, 128);
  rect(c, 0, 0, 422, 128, ramp(c, 0, 0, 12, 128, '#2b211c', '#664a3e', '#332523', '#211a18', '#493228'));
  for (let y = 20; y <= 115; y += 42) {
    for (let x = 21; x < 422; x += 42) {
      pool(c, x - 5, y - 5, 23, 22, '#c69d785c');
      pool(c, x, y, 14, 14, '#060505d4');
      oval(c, x, y, 3, 3, '#120d0a');
    }
  }
}

function wall(c, w, centers, front, room) {
  rect(c, 0, 0, w, HEIGHT, ramp(c, 0, 100, 0, HEIGHT - 100, '#1f5945', '#205d49', '#124035', '#0b3026'));
  silk(c, w);
  cornice(c, w);
  for (const x of centers) {
    const span = front ? 413 : 697;
    profile(c, x - span/2, 177, span, 496, 6, gold);
    profile(c, x - span/2 + 9, 186, span - 18, 478, 2, ['#221c0e', '#cdac65']);
    for (const side of [-1, 1]) {
      for (const y of [190, 660]) rosette(c, x + side * (span/2 - 13), y, 10);
    }
    pool(c, x - 24, 283, span * .75, 425, '#fff8c840');
  }
  if (front) portal(c, room);
  // A cool corner shadow and broad warm daylight across the hanging line.
  rect(c, 0, 0, 102, HEIGHT, ramp(c, 0, 0, 102, 0, '#01090799', 'transparent'));
  rect(c, w - 102, 0, 102, HEIGHT, ramp(c, w - 102, 0, 102, 0, 'transparent', '#01090799'));
  rect(c, 0, 0, w, HEIGHT, ramp(c, w * .15, 0, w * .66, HEIGHT, '#15090130', '#fff1b408', '#0f05011a'));
}
