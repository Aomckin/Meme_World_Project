import { paint } from './gallery3d.js';

// The art still belongs to one exhibition. Dividing walls are physical openings,
// so crossing any of the three rooms never reloads the artwork or the camera.
export function atrium(g,items,scale) {
  const rooms=Math.ceil(items.length/10), depth=10.4, half=5.4, height=4.85;
  const start=depth/2, end=start-rooms*depth;
  g.bounds(-half,half,end,start,height);
  g.spawn(0,1.65,4.05,0,.025);
  const plaster=g.material(paint(768,1024,(c,w,h)=>{
    const tone=c.createLinearGradient(0,0,0,h);
    ['#c2c1bd','#e2e1dd','#f7f6f1','#f5f3ef','#dedbd3','#bbb6ad'].forEach((t,i)=>tone.addColorStop([0,.06,.38,.75,.968,1][i],t));
    c.fillStyle=tone; c.fillRect(0,0,w,h);
    c.translate(w/2,h*.48); c.scale(1,1.56);
    const spot=c.createRadialGradient(0,0,0,0,0,w*.48);
    spot.addColorStop(0,'#fffef5bd'); spot.addColorStop(.6,'#fffef655'); spot.addColorStop(1,'#ffffff00');
    c.fillStyle=spot; c.fillRect(-w/2,-h/2,w,h);
  }),depth/3,height);
  const sky=g.material(paint(256,256,(c,w,h)=>{
    const light=c.createLinearGradient(0,0,w,h);
    light.addColorStop(0,'#b3c9df'); light.addColorStop(.5,'#d2e2eb'); light.addColorStop(1,'#fefff2');
    c.fillStyle=light; c.fillRect(0,0,w,h);
  }),0,0,2);
  const dark='#504b43';
  function plinth(x,z,w,yaw) {
    const nx=Math.sin(yaw), nz=Math.cos(yaw);
    g.box(x+nx*.022,.063,z+nz*.022,w,.126,.047,'#c2bcb0',yaw);
    g.box(x+nx*.029,.139,z+nz*.029,w,.014,.065,'#8a8478',yaw);
  }
  function bench(x,z) {
    g.block(x,z,2.48,.56,.51);
    g.shadow(x,.004,z,3.7,1.56);
    g.box(x,.45,z,2.48,.105,.56,g.oak);
    g.box(x,.45,z,2.49,.086,.565,'#c7a177');
    g.box(x,.387,z,2.38,.025,.49,'#795740');
    for (const dx of [-.91,.91]) {
      g.shadow(x+dx,.006,z,.67,1.12);
      g.box(x+dx,.19,z,.118,.38,.455,g.oak);
      g.box(x+dx,.022,z,.135,.044,.471,dark);
    }
  }
  const width=half*2, span=rooms*depth, mid=(start+end)/2;
  g.mat(0,0,mid,width,span,g.oak);
  for (const side of [-1,1]) {
    const yaw=-side*Math.PI/2;
    g.panel(half*side,height/2,mid,span,height,yaw,plaster);
    plinth(half*side,mid,span,yaw);
    g.box(side*3.6,height+.06,mid,3.6,.12,span,'#f3f3f0');
    g.box(side*1.8,height+.205,mid,.065,.41,span,'#e1e1dc');
    g.box(side*3.52,height-.044,mid,.048,.061,span,dark);
  }
  g.mat(0,height+.4,mid,3.6,span,sky);
  for (let z=end;z<=start;z+=1.55) {
    g.box(0,height+.23,z,3.65,.36,.067,'#dddcd6');
    g.box(0,height+.034,z,3.64,.038,.116,'#efeee9');
  }
  for (let i=0;i<=rooms;i++) {
    const z=start-i*depth;
    const divider=i>0 && i<rooms;
    const gap=divider?1.46:0;
    g.box(0,height+.2,z,width,.4,.04,'#e5e3df');
    for (const side of [-1,1]) {
      const w=half-gap, x=side*(gap+w/2);
      g.box(x,height/2,z,w,height,.266,'#dedad3');
      if (divider) g.block(x,z,w,.28,height);
      for (const face of [-1,1]) {
        const angle=face>0?0:Math.PI;
        g.panel(x,height/2,z+face*.141,w,height,angle,plaster);
        plinth(x,z+face*.142,w,angle);
      }
    }
    if (divider) {
      g.box(0,4.03,z,gap*2,1.64,.28,'#ebeae6');
      g.block(0,z,gap*2,.28,height,3.21);
      for (const side of [-1,1]) {
        const number=side===1?i+1:i;
        const label=g.material(paint(512,180,(c,w,h)=>{
          c.fillStyle='#ebeae6'; c.fillRect(0,0,w,h);
          c.fillStyle='#504f49'; c.font='300 112px Segoe UI';
          c.textAlign='center'; c.fillText(`0${number}`,w/2,124);
        }));
        g.panel(0,3.65,z+side*.144,1.4,.49,side>0?0:Math.PI,label);
      }
    }
  }
  for (let i=0;i<rooms;i++) {
    const z=-i*depth;
    bench(i===1?1.85:-1.85,z+.07);
    const slots=[];
    for (const side of [-1,1]) {
      const yaw=-side*Math.PI/2;
      for (const dz of [-3.3,0,3.3]) {
        const center=z+dz;
        g.box(side*3.52,4.67,center,.039,.26,.042,dark);
        g.box(side*3.52,4.51,center,.15,.22,.151,'#4b4944');
        g.box(side*3.52,4.397,center,.119,.014,.119,'#fffbea');
        slots.push([half*side,center,yaw]);
      }
    }
    for (const side of [-1,1]) {
      slots.push([side*3.42,z-depth/2+.142,0]);
      slots.push([side*3.42,z+depth/2-.142,Math.PI]);
    }
    // Keep small exhibitions on the two facing piers before populating the wings.
    const order=[6,8,0,3,1,4,2,5,7,9];
    items.slice(i*10,i*10+10).forEach((item,j)=>{
      const [x,cz,yaw]=slots[order[j]];
      const finish={brass:'oak',wood:'walnut',ebony:'ebony'}[item.frame] ?? 'oak';
      g.art(item,x,1.79,cz,yaw,2.34*scale,1.94*scale,finish);
    });
  }
}
