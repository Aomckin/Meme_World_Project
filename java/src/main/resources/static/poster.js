'use strict';

// Use only the currently published wall and the pixels of its first visible piece.
async function savePoster(wall) {
  async function currentWall() {
    const me = await api('/api/me');
    if (!me || me.admin || me.username !== wall.owner) throw new Error('仅策展人可制作纪念海报，请确认登录账号。');
    const current = await api(`/api/exhibitions/${wall.id}`);
    if (!current.published || current.owner !== me.username || current.version !== wall.version ||
        !current.items.length || current.items[0].artifactId !== wall.items[0]?.artifactId) {
      throw new Error('展览或封面已变化，请刷新展览后再制作。');
    }
    return current;
  }
  const show = await currentWall();
  const cover = await fetch(`/media/${show.items[0].artifactId}/original`,
    {mode:'same-origin', redirect:'error', cache:'no-store'});
  if (!cover.ok) throw new Error('封面暂不可用，请刷新展览。');
  const image = await createImageBitmap(await cover.blob());
  const canvas = document.createElement('canvas');
  try {
    drawPoster(canvas, image, show);
  } finally {
    image.close();
  }
  const png = await new Promise(resolve => canvas.toBlob(resolve,'image/png'));
  if (!png) throw new Error('未能生成 PNG，请重试。');
  // Encoding can take long enough for a different tab to withdraw the show.
  await currentWall();
  const link = document.createElement('a');
  link.href = URL.createObjectURL(png);
  link.download = `Meme-World-Exhibition-${show.id}.png`;
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 10000);
  message('已生成纪念海报。文件独立于展览，撤展后不会自动收回。');
}

function drawPoster(canvas, image, {id,title,owner,intro}) {
  const ctx = canvas.getContext('2d');
  const green = '#19392f', brass = '#dcbc80', paper = '#faf5e6';
  const serif = 'Georgia,"Songti SC",SimSun,serif';
  const sans = '"Microsoft YaHei","PingFang SC",sans-serif';
  function wrap(text, font, width) {
    ctx.font = font;
    const lines = [];
    let line = '';
    for (const char of text) {
      if (ctx.measureText(line + char).width > width) {
        lines.push(line);
        line = '';
      }
      line += char;
    }
    if (line) lines.push(line);
    return lines;
  }
  const titleSize = title.length > 32 ? 62 : 86;
  const heading = `bold ${titleSize}px ${serif}`;
  const body = `34px ${serif}`;
  const names = wrap(title,heading,1170);
  const lines = wrap(intro.replace(/\s+/g,' '),body,1120);
  const titleHeight = (titleSize + 22) * names.length;
  const bottom = 1460 + titleHeight + lines.length * 56;
  canvas.width = 1440;
  canvas.height = Math.max(1920,bottom + 150);
  const height = canvas.height;
  ctx.fillStyle = paper;
  ctx.fillRect(0,0,1440,height);
  const sky = ctx.createRadialGradient(720,490,40,720,490,880);
  sky.addColorStop(0,'#426456');
  sky.addColorStop(1,green);
  ctx.fillStyle = sky;
  ctx.fillRect(0,0,1440,1120);
  ctx.lineWidth = 2;
  ctx.strokeStyle = '#b99a61';
  ctx.strokeRect(36,36,1368,height - 72);
  ctx.strokeRect(48,48,1344,height - 96);
  ctx.textAlign = 'center';
  ctx.fillStyle = brass;
  ctx.font = `bold 29px ${serif}`;
  ctx.fillText('M E M E    W O R L D     ／     迷 因 世 界',720,133);
  // A brass arcade above the mat echoes the gallery entrance without cropping the art.
  for (const radius of [550,570]) {
    ctx.beginPath();
    ctx.arc(720,758,radius,Math.PI,2*Math.PI);
    ctx.lineTo(720+radius,1120);
    ctx.moveTo(720-radius,758);
    ctx.lineTo(720-radius,1120);
    ctx.stroke();
  }
  const scale = Math.min(1100/image.width,734/image.height);
  const w = image.width*scale, h = image.height*scale;
  const x = (1440-w)/2, y = 646-h/2;
  ctx.save();
  ctx.shadowColor = '#081c19b0';
  ctx.shadowBlur = 38;
  ctx.shadowOffsetY = 18;
  ctx.fillStyle = paper;
  ctx.fillRect(x-29,y-29,w+58,h+58);
  ctx.restore();
  ctx.lineWidth = 8;
  ctx.strokeRect(x-32,y-32,w+64,h+64);
  ctx.imageSmoothingQuality = 'high';
  ctx.drawImage(image,x,y,w,h);
  ctx.fillStyle = '#815b2a';
  ctx.font = `bold 26px ${serif}`;
  ctx.fillText(`EXHIBITION    N° ${String(id).padStart(4,'0')}     ·     主题展览`,720,1214);
  ctx.fillStyle = green;
  ctx.font = heading;
  names.forEach((line,i) => ctx.fillText(line,720,1240+(i+1)*(titleSize+22)));
  ctx.font = `30px ${sans}`;
  ctx.fillText(`策展人　@${owner}`,720,1318+titleHeight);
  ctx.fillStyle = '#a88951';
  ctx.fillRect(645,1370+titleHeight,150,3);
  ctx.fillStyle = '#35483e';
  ctx.font = body;
  lines.forEach((line,i) => ctx.fillText(line,720,1460+titleHeight+i*56));
  ctx.fillStyle = '#806338';
  ctx.font = `26px ${serif}`;
  ctx.fillText('观 展 纪 念      ◆      A   G A L L E R Y   K E E P S A K E',720,height-100);
}
