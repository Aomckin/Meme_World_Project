import { gallery } from './gallery3d.js';
import { atrium } from './atrium.js';
import { heritage } from './heritage.js';

const clamp=(v,a,b)=>Math.min(b,Math.max(a,v));
const reduced=matchMedia('(prefers-reduced-motion: reduce)');
const deltaAngle=a=>Math.atan2(Math.sin(a),Math.cos(a));
const walkKeys=['w','s','a','d','q','e','shift','arrowup','arrowdown','arrowleft','arrowright'];

export function mount(stage,api) {
  const canvas=document.createElement('canvas');
  canvas.className='free-view';
  canvas.tabIndex=0;
  canvas.setAttribute('aria-label','自由漫游。按 H 或点击空白进入 FPS，移动鼠标环顾，WASD 行走，Q 降 E 升，回车近看正前方作品，R 回入口。');
  stage.append(canvas);
  const gl=canvas.getContext('webgl2',{alpha:false,antialias:true});
  if (!gl) {
    stage.className='free-unavailable';
    stage.textContent='此浏览器未开启 WebGL 2，请启用图形加速，或在上方切换至原来的三种漫游方式。';
    return {move(){},reset(){},destroy(){}};
  }
  const white=api.style==='atrium';
  // A lost context cannot be drawn again without rebuilding all the meshes.
  canvas.addEventListener('webglcontextlost',()=>{
    if (canvas.isConnected) {
      const message=document.createElement('p');
      message.className='free-unavailable';
      message.textContent='三维画面已中断，请刷新页面恢复。';
      canvas.replaceWith(message);
    }
  });
  const world=gallery(gl,white,request);
  (white ? atrium : heritage)(world,api.items,api.scale);
  world.bake();
  const [xmin,xmax,zmin,zmax,ceiling]=world.limits;
  const events=new AbortController();
  const on=(el,event,fn)=>el.addEventListener(event,fn,{signal:events.signal});
  let pose=[...world.initial],before=null,tween,frame=0,last=0,drag,held=new Set(),stick=[0,0],lift=0;
  canvas.dataset.count=world.pictures.length;
  const map=document.createElement('canvas');
  map.className='free-map'; map.width=254; map.height=278;
  map.setAttribute('aria-hidden','true');
  stage.append(map);
  const ctx=map.getContext('2d');
  function drawMap() {
    const s=Math.min(216/(xmax-xmin),234/(zmax-zmin));
    ctx.setTransform(1,0,0,1,0,0);
    ctx.clearRect(0,0,map.width,map.height);
    ctx.translate(127-(xmax+xmin)*s/2,139-(zmax+zmin)*s/2);
    ctx.scale(s,s);
    ctx.strokeStyle='#fff5dfdb'; ctx.lineWidth=2/s;
    ctx.strokeRect(xmin,zmin,xmax-xmin,zmax-zmin);
    for (const b of world.blocks) {
      if (b.bottom>0) continue;
      ctx.fillStyle=b.top<1?'#fff6':'#fffce5db';
      ctx.fillRect(b.x-b.w/2,b.z-b.d/2,b.w,b.d);
    }
    ctx.fillStyle='#ffd393';
    for (const {center:[x,,z],normal:n} of world.pictures) {
      ctx.fillRect(x+n[0]*.36-2/s,z+n[2]*.36-2/s,4/s,4/s);
    }
    ctx.translate(pose[0],pose[2]); ctx.rotate(pose[3]); ctx.scale(1/s,1/s);
    ctx.fillStyle='#ffd08565'; ctx.beginPath(); ctx.moveTo(0,0); ctx.arc(0,0,33,-2.23,-.91); ctx.fill();
    ctx.fillStyle='#fff5cc'; ctx.beginPath();ctx.moveTo(0,-12);ctx.lineTo(8,7);ctx.lineTo(0,4);ctx.lineTo(-8,7);ctx.fill();
  }
  function blocked(x,y,z) {
    const r=.24;
    return x<xmin+r || x>xmax-r || z<zmin+r || z>zmax-r || y<.4 || y>ceiling-.38 ||
      world.blocks.some(b=>Math.abs(x-b.x)<b.w/2+r && Math.abs(z-b.z)<b.d/2+r && y>b.bottom-r && y<b.top+r);
  }
  function translate(right,forward,dy) {
    const a=pose[3], s=Math.sin(a),c=Math.cos(a);
    const d=[c*right+s*forward,dy,s*right-c*forward];
    const steps=Math.ceil(Math.hypot(...d)/.1);
    for (let j=0;j<steps;j++) for (let i=0;i<3;i++) {
      const old=pose[i]; pose[i]+=d[i]/steps;
      if (blocked(...pose)) pose[i]=old;
    }
  }
  function view() {
    const [x,y,z,a,b]=pose, sin=Math.sin(a),cos=Math.cos(a), sb=Math.sin(b),cb=Math.cos(b);
    const aspect=canvas.width/canvas.height, f=Math.max(Math.min(1.72,aspect*2.05),aspect*.88);
    return {eye:[x,y,z],forward:[sin*cb,sb,-cos*cb],right:[cos,0,sin],up:[-sin*sb,cb,cos*sb],lens:[f/aspect,f]};
  }
  function hit(x,y) {
    const v=view(),b=canvas.getBoundingClientRect();
    const u=((x-b.left)*2/b.width-1)/v.lens[0], t=(1-(y-b.top)*2/b.height)/v.lens[1];
    return world.pick(v.eye,v.forward.map((d,i)=>d+u*v.right[i]+t*v.up[i]));
  }
  // Metres per second. Ease into a walk but brake quickly: no head bob, roll,
  // momentum on the mouse, or long glide after the user releases a key.
  const speed=[0,0,0];
  let wheel=0;
  function walk(dt,down) {
    const x=down('d')-down('a')+stick[0];
    const z=down('w')-down('s')+down('arrowup')-down('arrowdown')+stick[1];
    const pace=(held.has('shift') ? 3.6 : 1.75)/Math.max(1,Math.hypot(x,z));
    const target=[x*pace,z*pace,1.2*(lift+down('e')-down('q'))];
    for (let i=0;i<3;i++) {
      const braking=speed[i]*target[i]<=0 || Math.abs(target[i])<Math.abs(speed[i]);
      speed[i]+=(target[i]-speed[i])*(1-Math.exp(-dt/(braking ? .033 : .075)));
      if (!target[i] && Math.abs(speed[i])<.012) speed[i]=0;
    }
    if (z) wheel=0;
    const scroll=clamp(wheel*(1-Math.exp(-dt/.085)),-2*dt,2*dt);
    wheel-=scroll;
    if (Math.abs(wheel)<.001) wheel=0;
    pose[3]+=(down('arrowright')-down('arrowleft'))*dt*1.35;
    const rate=api.tuning.speed;
    translate(speed[0]*dt*rate,(speed[1]*dt+scroll)*rate,speed[2]*dt*rate);
  }
  function request() { if (!frame) frame=requestAnimationFrame(draw); }
  function draw(time) {
    frame=0;
    const dt=last ? clamp((time-last)/1000,0,.055) : 0;
    last=time;
    const down=k=>Number(held.has(k));
    if (tween) {
      const t=clamp((time-tween.start)/tween.duration,0,1);
      const blend=t*t*(3-2*t);
      pose=tween.from.map((p,i)=>p+blend*tween.delta[i]);
      if (t===1) tween=null;
    } else if (!before) walk(dt,down);
    world.render(view()); drawMap();
    if (tween || held.size || stick[0] || stick[1] || lift || wheel || speed.some(Boolean)) request(); else last=0;
  }
  function travel(to,duration=620) {
    const delta=to.map((v,i)=>v-pose[i]);
    delta[3]=deltaAngle(delta[3]);
    // Do not fly through partitions when selecting a different work across the museum.
    const unobstructed=Array.from({length:32},(_,i)=>pose.map((v,j)=>v+delta[j]*(i+1)/32)).every(p=>!blocked(...p));
    const distance=Math.hypot(...delta.slice(0,3));
    // Avoid rapid sweeps across the whole hall or spinning through a half turn.
    if (!unobstructed || reduced.matches || distance>8 || Math.abs(delta[3])>1.55) {
      tween=null; pose=to;
      if (!reduced.matches) canvas.animate([{opacity:.34},{opacity:1}],{duration:260});
    } else tween={from:pose.slice(),delta,start:performance.now(),duration:Math.max(duration,distance*132)};
    request();
  }
  function approach(item) {
    stop();
    if (!before) before=pose.slice();
    const art=world.pictures.find(a=>a.item.index===item.index);
    world.focus(art);
    const {center:[x,y,z],normal:n,W,H,yaw}=art;
    const [lx,ly]=view().lens;
    let distance=Math.max(W*lx/.8,(H+.28)*ly/.76)*.5;
    // A narrow aisle or another exhibit can limit the available viewing distance.
    for (let d=.42;d<distance+.1;d+=.08) {
      if (blocked(x+n[0]*d,y,z+n[2]*d)) {distance=Math.max(.4,d-.09);break;}
    }
    travel([x+n[0]*distance,y-.073,z+n[2]*distance,-yaw,0]);
  }
  function leave() {
    if (!before) return;
    world.focus(null); travel(before,510); before=null;
  }
  function reset() { stop(); tween=null; pose=world.initial.slice(); request(); }
  function stop() {
    held.clear(); speed.fill(0); wheel=0; stick=[0,0]; lift=0; drag=null;
    canvas.classList.remove('grabbing');
  }
  function busy() { return before || document.querySelector('dialog[open]'); }
  function look(dx,dy) {
    if (busy() || tween || (!dx && !dy)) return;
    const sensitivity=.0022*api.tuning.sensitivity;
    pose[3]+=dx*sensitivity;
    pose[4]=clamp(pose[4]-dy*sensitivity,-1.44,1.44);
    request();
  }
  function inspectCenter() {
    const v=view();
    const art=world.pick(v.eye,v.forward);
    if (art) api.open(art.item);
  }
  on(window,'blur',stop);
  on(document,'visibilitychange',stop);
  on(document,'keydown',e=>{
    if (busy() || e.metaKey || e.ctrlKey || e.altKey) return;
    const key=e.key.toLowerCase();
    if (key==='r') {reset();return;}
    if (key==='enter' && !e.target.closest('button,a,select,input')) {
      inspectCenter();
      return;
    }
    if (!walkKeys.includes(key)) return;
    e.preventDefault(); held.add(key); tween=null; request();
  });
  on(document,'keyup',e=>held.delete(e.key.toLowerCase()));
  const viewport=stage.parentElement;
  const handsFree=e=>e.pointerType!=='touch' && viewport.classList.contains('mouse-look');
  on(canvas,'pointerdown',e=>{
    if (e.button!==0 || drag || busy() || e.pointerType==='mouse') return;
    canvas.focus({preventScroll:true});
    canvas.setPointerCapture(e.pointerId);
    drag={id:e.pointerId,x:e.clientX,y:e.clientY,yaw:pose[3],pitch:pose[4],moved:false};
  });
  on(canvas,'pointermove',e=>{
    if (handsFree(e)) return;
    if (!drag) {
      if (e.pointerType==='mouse' && !before) canvas.classList.toggle('aim',!!hit(e.clientX,e.clientY));
      return;
    }
    if (e.pointerId!==drag.id) return;
    const dx=e.clientX-drag.x,dy=e.clientY-drag.y;
    if (!drag.moved && Math.hypot(dx,dy)<5) return;
    drag.moved=true; tween=null; canvas.classList.add('grabbing');
    const speed=2.95/Math.max(500,canvas.clientWidth);
    pose[3]=drag.yaw-dx*speed;
    pose[4]=clamp(drag.pitch+dy*speed,-1.44,1.44); request();
  });
  // Open on click, not pointerup: a subsequent synthetic touch click must not
  // hit the newly revealed retreat control and immediately undo the approach.
  let tapped=false;
  on(canvas,'pointerup',e=>{
    if (e.pointerId!==drag?.id) return;
    tapped=!drag.moved;
    drag=null; canvas.classList.remove('grabbing');
  });
  on(canvas,'click',e=>{
    if (handsFree(e) || busy() || (!tapped && e.pointerType!=='mouse')) return;
    tapped=false;
    e.stopPropagation(); // The click entering FPS must not also pick the centre artwork.
    const art=hit(e.clientX,e.clientY);
    if (art) api.open(art.item);
    else if (e.pointerType==='mouse') api.enterFPS();
  });
  on(canvas,'pointercancel',stop);
  on(viewport,'wheel',e=>{
    if (e.ctrlKey || busy()) return;
    e.preventDefault(); tween=null;
    const delta=-e.deltaY*(e.deltaMode===1 ? .08 : .0024);
    if (delta*wheel<0) wheel=0;
    wheel=clamp(wheel+delta,-.5,.5); request();
  });
  const pad=document.createElement('div'); pad.className='free-pad';
  pad.innerHTML='<div class="free-stick" aria-label="拖动行走"><i></i></div><div class="free-height"><button aria-label="升高机位">＋</button><button aria-label="降低机位">−</button></div>';
  stage.append(pad);
  const joystick=pad.firstChild;
  function steer(e) {
    if (!joystick.hasPointerCapture(e.pointerId)) return;
    const b=joystick.getBoundingClientRect();
    const x=e.clientX-b.left-b.width/2, y=e.clientY-b.top-b.height/2;
    const radius=Math.max(b.width*.33,Math.hypot(x,y));
    stick=[x/radius,-y/radius];
    joystick.firstChild.style.transform=`translate(${stick[0]*27}px,${-stick[1]*27}px)`;
    tween=null; request();
  }
  on(joystick,'pointerdown',e=>{joystick.setPointerCapture(e.pointerId);steer(e);});
  on(joystick,'pointermove',steer);
  on(joystick,'lostpointercapture',()=>{stick=[0,0];joystick.firstChild.style.transform='';});
  pad.querySelectorAll('button').forEach((button,i)=>{
    on(button,'pointerdown',e=>{button.setPointerCapture(e.pointerId);lift=i?-1:1;request();});
    on(button,'lostpointercapture',()=>lift=0);
  });
  const observer=new ResizeObserver(()=>{
    const dpr=Math.min(2,devicePixelRatio,2100/Math.max(1,stage.clientWidth));
    canvas.width=Math.max(1,Math.round(stage.clientWidth*dpr));
    canvas.height=Math.max(1,Math.round(stage.clientHeight*dpr));
    if (before) approach(world.pictures.find(art=>art.item.index===api.active())?.item || api.items[0]);
    request();
  });
  observer.observe(stage);
  return {approach,leave,reset,stop,look,inspectCenter,move:direction=>{pose[3]+=direction*.32;request();},
    destroy(){ events.abort(); observer.disconnect();cancelAnimationFrame(frame);world.destroy();
      gl.getExtension('WEBGL_lose_context')?.loseContext();stage.replaceChildren(); },
  };
}
