// The front wall is the reference plane. Dimensions below are in 1000-unit room heights.
const floorY = 758, eye = 413, dado = 587;
const clamp = (x, lo, hi) => Math.max(lo, Math.min(x, hi));
const box = (c, color, x, y, w, h) => {
  c.fillStyle = color;
  c.fillRect(x, y, w, h);
};

function gradient(g, stops) {
  stops.forEach((s, i) => {
    if (Array.isArray(s)) g.addColorStop(...s);
    else g.addColorStop(i / (stops.length - 1), s);
  });
  return g;
}
const down = (c, y, h, ...colors) => gradient(c.createLinearGradient(0, y, 0, y + h), colors);
const across = (c, x, w, ...colors) => gradient(c.createLinearGradient(x, 0, x + w, 0), colors);

function glow(c, x, y, rx, ry, color) {
  c.save();
  c.translate(x, y);
  c.scale(rx, ry);
  const light = gradient(c.createRadialGradient(0, 0, 0, 0, 0, 1), [color, 'transparent']);
  box(c, light, -1, -1, 2, 2);
  c.restore();
}

function polygon(c, color, ...points) {
  c.beginPath();
  c.moveTo(points[0], points[1]);
  for (let i = 2; i < points.length; i += 2) c.lineTo(points[i], points[i + 1]);
  c.closePath();
  c.fillStyle = color;
  c.fill();
}

function surface(width, height) {
  const el = document.createElement('canvas');
  el.width = Math.ceil(width);
  el.height = Math.ceil(height);
  return el.getContext('2d');
}

// Paint the three seamless materials once, without sampling any exhibit pixels.
let materials;
export function parquetTile() {
  materials ??= textures();
  return materials.parquet;
}

function textures() {
  let seed = 37;
  const random = () => (seed = 16807 * seed % 2147483647) / 2147483647;
  const linen = surface(384, 384), oak = surface(512, 128);
  for (const c of [linen, oak]) {
    const {width, height} = c.canvas;
    const pixels = c.createImageData(width, height);
    const warp = Array.from({length: width}, () => random() * 42);
    const weft = Array.from({length: height}, () => random() * 46);
    for (let y = 0; y < height; y++) {
      for (let x = 0; x < width; x++) {
        const k = (y * width + x) * 4;
        const p = x * 2 * Math.PI / width;
        const f = y + Math.sin(p + y / 14) * 2 + Math.cos(2 * p) * 1.4;
        const tone = c === linen
          ? 31 + random() * 146 + warp[x] + weft[y] + ((x + y) % 2) * 13
          : 98 + random() * 47 + weft[Math.floor(f + height) % height] + 22 * Math.sin(f * 1.9)
            - 32 * Math.sin(f * .62 + 4 * Math.sin(p)) ** 8 - 18 * Math.cos(f * .235);
        pixels.data[k] = pixels.data[k + 1] = pixels.data[k + 2] = tone;
        pixels.data[k + 3] = 255;
      }
    }
    c.putImageData(pixels, 0, 0);
  }
  // Orthogonal six-to-one battens, staggered by one width; rotate on the ground plane.
  const plank = 84, period = 12 * plank;
  const wood = surface(period, period);
  box(wood, '#351b10', 0, 0, period, period);
  for (let y = -6; y < 12; y++) {
    for (let x = -6; x < 12; x++) {
      const step = (x - y + 24) % 12;
      if (step !== 0 && step !== 11) continue;
      wood.save();
      wood.translate(x * plank, y * plank);
      if (step) {
        wood.translate(plank, 0);
        wood.rotate(Math.PI / 2);
      }
      const l = plank * 6;
      const hue = random() * 9 + 23, b = random() * 14 + (step ? 33 : 36);
      box(wood, `hsl(${hue} 46% ${b}%)`, 1, 1, l - 2, plank - 2);
      wood.globalCompositeOperation = 'overlay';
      wood.drawImage(oak.canvas, 0, random() * 42, 512, plank, 1, 1, l - 2, plank - 2);
      wood.globalCompositeOperation = 'source-over';
      box(wood, '#ffe7aa73', 1, 1, l - 2, 1.4);
      box(wood, '#30150092', 1, plank - 3, l - 2, 2);
      box(wood, '#ffdaa55c', l - 3, 2, 2, plank - 4);
      wood.restore();
    }
  }
  return {linen: linen.canvas, oak: oak.canvas, parquet: wood.canvas};
}

function grain(c, image, x, y, w, h, strength, angle = 0) {
  const pattern = c.createPattern(image, 'repeat');
  pattern.setTransform(new DOMMatrix().rotate(angle).scale(.65));
  c.save();
  c.globalCompositeOperation = 'overlay';
  c.globalAlpha = strength;
  box(c, pattern, x, y, w, h);
  c.restore();
}

// One mitered moulding profile, with a separate light response on each face.
function moulding(c, x, y, w, h, t, colors, open = false) {
  const bottom = y + h, right = x + w, end = bottom - (open ? 0 : t);
  const bevel = (paint, a, b, u, v, l, m, q, r, shade) => {
    polygon(c, paint, a, b, u, v, l, m, q, r);
    c.fillStyle = shade;
    c.fill();
  };
  bevel(down(c, y, t, ...colors), x, y, right, y, right - t, y + t, x + t, y + t, '#ffe7b30d');
  bevel(across(c, x, t, ...colors), x, y, x + t, y + t, x + t, end, x, bottom, '#1f0a0024');
  bevel(across(c, right, -t, ...colors), right, y, right, bottom, right - t, end, right - t, y + t, '#19060043');
  if (!open) bevel(down(c, bottom, -t, ...colors), x, bottom, x + t, end, right - t, end, right, bottom, '#2410000e');
}

const walnut = ['#190e0a', '#a36c41', '#60361c', '#3a2116', '#251510', '#744525', '#27180e'];
const gilt = ['#362011', '#ffe59a', '#aa6d28', '#563014', '#d8a450', '#fff2b5', '#6a3b16'];

function paneling(c, start, end) {
  const width = end - start;
  box(c, down(c, dado, 171, '#150907', '#4f291a', '#351b13', '#1e0f0c'), start, dado, width, 171);
  for (let x = start + 9; x + 100 < end; x += 189) {
    box(c, '#1b0d0b', x, 613, 171, 115);
    moulding(c, x, 613, 171, 115, 5, ['#2a110e', '#875133', '#341609', '#130807']);
    moulding(c, x + 6, 619, 159, 103, 10, ['#150908', '#1d0f0d', '#744428', '#36180d', '#875034', '#331b0e']);
    box(c, down(c, 628, 84, '#2c1410', '#44251a', '#301811'), x + 16, 629, 139, 83);
    box(c, '#ffbd851c', x + 17, 629, 137, 1.2);
  }
  grain(c, materials.oak, start, dado, width, 171, .88, 90);
  box(c, down(c, dado - 10, 10, '#29070000', '#29070077'), start, dado - 10, width, 11);
  box(c, down(c, dado, 21, '#c58652', '#4f2b1a', '#30170e', '#7c482d', '#2c130c', '#140908', '#33160c'), start, dado, width, 21);
  box(c, '#efbf8d6b', start, dado + 3, width, 1);
  box(c, down(c, 731, 27, '#2c130c', '#6c4028', '#31190e', '#31190f', '#160908', '#110706'), start, 731, width, 27);
  box(c, '#815032', start, 747, width, 1.5);
}

function wall(c, half, edge, spots) {
  box(c, down(c, 0, dado, '#3e0e14', '#77181c', '#76161b', '#591015'), -half, 0, half * 2, dado);
  glow(c, 0, 30, 680, 560, '#dd754043');
  for (const {x, w} of spots) {
    glow(c, x, 198, Math.max(355, w * .94), 465, '#ee85544d');
    glow(c, x, 282, Math.max(243, w * .75), 342, '#ffae6e20');
  }
  grain(c, materials.linen, -half, 0, half * 2, dado, .26);
  paneling(c, edge, half);
  c.save();
  c.scale(-1, 1);
  paneling(c, edge, half);
  c.restore();
}

function doorway(c, a, top) {
  // The broad stepped architrave sits proud of the dado, on two separate plinths.
  const t = Math.min(49, a * .31), edge = a + t;
  const cap = top - t * 1.14, w = edge * 2;
  const height = floorY - top;
  box(c, down(c, cap - 25, 30, '#27050700', '#1d06098a'), -edge - 10, cap - 25, w + 20, 30);
  for (const side of [-1, 1]) {
    c.save();
    c.scale(side, 1);
    box(c, across(c, edge, 38, '#140306b3', '#24030642', '#22040600'), edge, cap + 12, 38, floorY - cap - 12);
    box(c, '#402415', a, cap, t, floorY - cap);
    box(c, across(c, a, t, '#120806', '#49251a', '#704029', '#492717', '#673822', '#361a11'), a, top - 8, t, height + 8);
    for (const p of [.26, .36, .66, .76]) {
      box(c, across(c, a + t * p, t * .055, '#150a0680', '#cb8e525c'), a + t * p, top, t * .055, height);
    }
    moulding(c, a + t * .405, top + 10, t * .215, height - 88, t * .054, ['#170b0a', '#9d6842', '#2d150e']);
    grain(c, materials.oak, a, top, t, height, .98, 90);
    c.restore();
  }
  box(c, down(c, cap, t, '#20100c', '#744025', '#492316', '#542f1a'), -edge, cap, w, top - cap);
  grain(c, materials.oak, -edge, cap, w, top - cap, 1);
  moulding(c, -edge, top - t, w, height + t, t * .18, walnut, true);
  moulding(c, -a - t * .18, top - t * .18, (a + t * .18) * 2, height + t * .18, t * .18, walnut, true);
  box(c, down(c, cap - 6, 23, '#bc8753', '#572f19', '#48210f', '#97633e', '#29120b', '#110706', '#24110bb0'), -edge - 9, cap - 6, w + 18, 23);
  box(c, '#edb67a7d', -edge - 9, cap - 3, w + 18, 1);
  box(c, down(c, top - 13, 13, ...walnut), -edge + 4, top - 13, w - 8, 13);
  for (const x of [-edge, a]) {
    box(c, down(c, top - 8, 12, ...walnut), x - 3, top - 8, t + 6, 12);
    box(c, across(c, x, t, '#220f0a', '#583321', '#482518', '#27130b'), x - 2, floorY - 66, t + 4, 66);
    moulding(c, x + 2, floorY - 57, t - 4, 42, 4, walnut);
    box(c, down(c, floorY - 72, 10, ...walnut), x - 4, floorY - 72, t + 8, 10);
    box(c, down(c, floorY - 13, 14, ...walnut), x - 4, floorY - 13, t + 8, 14);
  }
}

function frame(c, {x, y, w, h, t, item}) {
  const l = x - w / 2 - t, top = y - h / 2 - t, width = w + t * 2, height = h + t * 2;
  c.save();
  c.shadowColor = '#130502cf';
  c.shadowBlur = t * .68;
  c.shadowOffsetY = t * .6;
  box(c, '#25120b', l - 1, top, width + 2, height + 4);
  c.restore();
  const dark = ['#16100b', '#654f37', '#36271d', '#151110', '#493b31', '#17100c'];
  const ivory = ['#b5a387', '#efe3c9', '#fffef7', '#ddd1bd', '#e5dec9', '#bda88a'];
  const profile = {ebony:dark, wood:walnut, ivory}[item.frame] ?? gilt;
  const rim = (p, size, colors) => {
    const d = p * t;
    moulding(c, l + d, top + d, width - 2 * d, height - 2 * d, t * size, colors);
  };
  rim(0, .23, gilt);
  rim(.22, .55, profile);
  rim(.75, .25, gilt);
  for (let i = t; i < width - t; i += t * .31) {
    for (const b of [top + t * .29, top + height - t * .29]) {
      box(c, down(c, b - t * .09, t * .18, ...gilt), l + i, b - t * .09, t * .21, t * .18);
    }
  }
  for (let i = t; i < height - t; i += t * .31) {
    for (const a of [l + t * .29, l + width - t * .29]) {
      box(c, across(c, a - t * .09, t * .18, ...gilt), a - t * .09, top + i, t * .18, t * .21);
    }
  }
  grain(c, materials.linen, l, top, width, height, .65);
  const label = item.title;
  const pw = clamp(width * .4, 69, 127), py = top + height + 12;
  box(c, '#1d0406bb', x - pw / 2 - 1, py, pw + 2, 23);
  box(c, across(c, x - pw / 2, pw, '#976537', '#ebc986', '#b78b52'), x - pw / 2, py, pw, 20);
  box(c, '#f8e0a7', x - pw / 2, py, pw, 1);
  c.font = '11px SimSun, serif';
  c.textAlign = 'center';
  c.fillStyle = '#362115';
  c.fillText(Array.from(label).length > 10 ? Array.from(label).slice(0, 9).join('') + '…' : label, x, py + 14, pw - 10);
}

function parquet(c, half, start) {
  const pattern = c.createPattern(materials.parquet, 'repeat');
  // Project narrow scan lines onto a common eye line, including the floor in the enfilade.
  for (let y = start; y < 1000; y++) {
    const depth = (y - eye) / (floorY - eye);
    const z = 1050 * (1 - 1 / depth);
    pattern.setTransform(new DOMMatrix().translate(0, y - z * depth).scale(.52 * depth).rotate(45));
    box(c, pattern, -half, y, half * 2, 1.35);
  }
  box(c, down(c, start, 1000 - start, '#31180b67', '#a16a3c15', '#4e200939'), -half, start, half * 2, 1000 - start);
  glow(c, 0, 812, 445, 387, '#ffdba65e');
  glow(c, 0, 862, 220, 402, '#fff1b875');
  grain(c, materials.linen, -half, start, half * 2, 1000 - start, .18);
}

function passage(c, a, top, drift) {
  c.save();
  c.beginPath();
  c.rect(-a, top, 2 * a, floorY - top);
  c.clip();
  for (const scale of [.57, .323, .184]) {
    c.clearRect(-a, top, 2 * a, floorY - top);
    c.save();
    c.translate(drift * (1 - scale), eye * (1 - scale));
    c.scale(scale, scale);
    const extent = a * 4 + Math.abs(drift) * 2;
    box(c, down(c, -140, 760, '#3f1112', '#a4412e', '#701911'), -extent, -450, 2 * extent, 1070);
    glow(c, 0, 164, a * 2.5, 490, '#ffc68b7a');
    paneling(c, -extent, extent);
    box(c, down(c, floorY, 54, '#1808009e', '#18080000'), -extent, floorY, 2 * extent, 54);
    for (const x of [-a - 174, a + 174]) {
      moulding(c, x - 74, 214, 148, 241, 16, gilt);
      box(c, down(c, 230, 208, '#645349', '#18272a', '#887353', '#2e1b13'), x - 58, 230, 116, 209);
    }
    if (scale === .184) {
      moulding(c, -99, 172, 198, 302, 18, gilt);
      box(c, down(c, 190, 266, '#42616e', '#f0ba7a', '#433421'), -81, 190, 162, 266);
      polygon(c, '#291f1a', -81, 456, -81, 337, -41, 289, 26, 375, 81, 324, 81, 456);
    } else doorway(c, a, top);
    c.restore();
    if (scale !== .184) {
      const x = drift * (1 - scale), y = eye + (top - eye) * scale;
      c.beginPath();
      c.rect(x - a * scale, y, 2 * a * scale, (floorY - top) * scale);
      c.clip();
    }
  }
  c.restore();
}

function cordon(c, a, half) {
  const brass = ['#24130b', '#956123', '#ffefb8', '#c79450', '#523217', '#201307', '#ecc578', '#4f3216'];
  const step = clamp(a * 2.05, 244, 386);
  for (const side of [-1, 1]) {
    c.save();
    c.scale(side, 1);
    for (let x = a * 1.35 + 46; x < half; x += step) {
      glow(c, x + 16, 838, 85, 13, '#130808ca');
      glow(c, x, 857, 11, 45, '#ffbe6263');
      c.beginPath();
      c.moveTo(x, 634);
      c.quadraticCurveTo(x + step / 2, 734, x + step, 634);
      c.strokeStyle = down(c, 640, 45, '#30110d', '#521814', '#360908');
      c.lineWidth = 8;
      c.stroke();
      c.save();
      c.translate(0, -2.5);
      c.strokeStyle = '#c07746a8';
      c.lineWidth = 1.6;
      c.stroke();
      c.restore();
      for (const [y, h, w] of [[828, 8, 53], [824, 6, 39], [819, 6, 24], [628, 192, 9], [804, 16, 14], [627, 10, 17], [640, 4, 13]]) {
        box(c, across(c, x - w / 2, w, ...brass), x - w / 2, y, w, h);
      }
      const ball = gradient(c.createRadialGradient(x - 4, 611, 1, x, 616, 13), ['#fffde1', '#e7b565', '#704416', '#24130b', '#c38d40']);
      c.beginPath();
      c.arc(x, 616, 12.5, 0, 2 * Math.PI);
      c.fillStyle = ball;
      c.fill();
    }
    c.restore();
  }
}

function position(el, x, y, w, h) {
  Object.assign(el.style, {left: `${x}px`, top: `${y}px`, width: `${w}px`, height: `${h}px`});
}

export function mount(stage, api) {
  materials ??= textures();
  const scene = document.createElement('div');
  scene.className = 'rouge-scene';
  stage.append(scene);
  const plane = document.createElement('div');
  plane.className = 'rouge-plane';
  const door = document.createElement('button');
  door.className = 'rouge-door';
  door.type = 'button';
  door.dataset.door = '';
  door.setAttribute('aria-label', api.room === api.total ? '穿过门洞，回到第一厅' : `穿过门洞，进入第 ${api.room + 1} 厅`);
  door.onclick = () => api.next();
  const art = api.items.map(item => {
    const button = document.createElement('button');
    button.className = 'rouge-art';
    button.type = 'button';
    button.dataset.art = item.index;
    button.setAttribute('aria-label', `近看：${item.title}`);
    const img = document.createElement('img');
    img.alt = item.title;
    img.src = item.thumb;
    img.draggable = false;
    button.append(img);
    button.onclick = () => api.open(item, button);
    return {button, item};
  });
  let camera = 0, target = 0, unit, view, stops, drag, suppress, animation;
  let ground, ropes, hall, aperture, lintel;
  const reduced = matchMedia('(prefers-reduced-motion: reduce)');
  function render() {
    const translate = factor => `translate3d(${(view / 2 - camera * factor) * unit}px,0,0) scale(${unit})`;
    plane.style.transform = translate(1);
    ground.style.transform = translate(1.16);
    ropes.style.transform = translate(1.23);
    if (Math.abs(camera) < view / 2 + aperture) passage(hall, aperture, lintel, camera);
  }
  function travel(x) {
    cancelAnimationFrame(animation);
    target = clamp(x, stops[0], stops.at(-1));
    const start = camera, now = performance.now();
    function tick(time) {
      const p = reduced.matches ? 1 : clamp((time - now) / 420, 0, 1);
      camera = start + (target - start) * (1 - (1 - p) ** 3);
      render();
      if (p < 1) animation = requestAnimationFrame(tick);
    }
    tick(now);
  }
  function layout() {
    if (!scene.clientHeight || !scene.clientWidth) return;
    cancelAnimationFrame(animation);
    unit = scene.clientHeight / 1000;
    view = scene.clientWidth / unit;
    const narrow = view < 955;
    aperture = clamp(view * .137, 98, 169);
    lintel = 195;
    const frameScale = api.scale ?? 1;
    const t = clamp(view * .017, 13, 28) * frameScale;
    const width = Math.min(560, view * (narrow ? .48 : .295));
    const gap = clamp(view * .054, 36, 111);
    const edge = aperture + Math.min(49, aperture * .31);
    const split = Math.ceil(art.length / 2);
    const ends = [edge, edge];
    const adjacent = [...art.slice(0, split).reverse(), ...art.slice(split)];
    adjacent.forEach((entry, i) => {
      const side = i < split ? 0 : 1;
      const {item, button} = entry;
      const size = Math.min(width / item.width, 337 / item.height) * frameScale;
      const w = item.width * size, h = item.height * size;
      const x = (ends[side] + gap + t + w / 2) * (side ? 1 : -1);
      const y = 345;
      ends[side] += gap + 2 * t + w;
      Object.assign(entry, {x, y, w, h, t});
      position(button, x - w / 2, y - h / 2, w, h);
      button.onfocus = () => { if (!drag && Math.abs(x - camera) + w / 2 > view / 2) travel(x); };
    });
    const first = adjacent[0];
    const origin = Math.min(0, first.x - first.w / 2 - t + view * .455);
    stops = [...art.map(p => p.x), origin, 0].sort((x, y) => x - y);
    camera = target = origin;
    const half = Math.ceil(Math.max(...ends) + view * .5 + 120);
    const ratio = Math.min(devicePixelRatio * unit, 1.7, 7100 / half);
    function layer(name, extent, y, height) {
      const c = surface(2 * extent * ratio, height * ratio);
      c.canvas.className = `rouge-${name}`;
      c.canvas.setAttribute('aria-hidden', 'true');
      const offset = name === 'floor' || name === 'cord' ? unit : 1;
      position(c.canvas, -extent * offset, y * offset, extent * 2, height);
      c.scale(ratio, ratio);
      c.translate(extent, -y);
      return c;
    }
    const floor = layer('floor', half * 1.24, 462, 538);
    parquet(floor, half * 1.24, 462);
    ground = floor.canvas;
    const wallLayer = layer('wall', half, 0, floorY + 2);
    wall(wallLayer, half, edge, art);
    doorway(wallLayer, aperture, lintel);
    wallLayer.clearRect(-aperture, lintel, 2 * aperture, floorY - lintel + 2);
    art.forEach(p => frame(wallLayer, p));
    hall = layer('hall', aperture, lintel, floorY - lintel);
    const barrier = layer('cord', half * 1.23, 598, 308);
    cordon(barrier, aperture, half * 1.23);
    ropes = barrier.canvas;
    position(door, -aperture, lintel, aperture * 2, floorY - lintel);
    door.onfocus = () => { if (!drag && Math.abs(camera) + aperture > view / 2) travel(0); };
    plane.replaceChildren(wallLayer.canvas, hall.canvas, door, ...art.map(p => p.button));
    scene.replaceChildren(ground, plane, ropes);
    render();
  }
  layout();
  const resize = new ResizeObserver(() => {
    if (scene.clientHeight !== Math.round(1000 * unit) || scene.clientWidth !== Math.round(view * unit)) layout();
  });
  resize.observe(scene);
  const move = direction => {
    const next = direction > 0 ? stops.find(x => x > target + 1) : stops.findLast(x => x < target - 1);
    if (next !== undefined) travel(next);
  };
  scene.onpointerdown = e => {
    if (e.button !== 0 || !e.isPrimary) return;
    cancelAnimationFrame(animation);
    target = camera;
    suppress = false;
    drag = {id: e.pointerId, start: e.clientX, from: camera};
    e.target.setPointerCapture(e.pointerId);
  };
  scene.onpointermove = e => {
    if (e.pointerId !== drag?.id) return;
    const dx = e.clientX - drag.start;
    if (Math.abs(dx) < 6 && !suppress) return;
    suppress = true;
    scene.classList.add('rouge-drag');
    camera = target = clamp(drag.from - dx / unit, stops[0], stops.at(-1));
    render();
  };
  scene.onpointerup = scene.onpointercancel = scene.onlostpointercapture = e => {
    if (e.pointerId !== drag?.id) return;
    drag = null;
    scene.classList.remove('rouge-drag');
  };
  scene.addEventListener('click', e => {
    if (suppress && e.detail) {
      e.preventDefault();
      e.stopPropagation();
    }
  }, true);
  let saved;
  return {move,
    approach(item) {
      cancelAnimationFrame(animation);
      saved ??= camera;
      camera = target = art.find(a => a.item === item).x;
      render();
    },
    leave() { if (saved !== undefined) travel(saved); saved = undefined; },
    destroy() {
    resize.disconnect();
    cancelAnimationFrame(animation);
    scene.remove();
  }};
}
