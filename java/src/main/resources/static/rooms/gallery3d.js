// Locally textured, metre-scale gallery. Static meshes are batched by surface;
// the same planes are used for drawing and for occlusion-aware picking.
import { oakBoards } from './light.js';
import { parquetTile } from './rouge.js';

const vertex = `#version 300 es
layout(location=0) in vec3 point;
layout(location=1) in vec3 normal;
layout(location=2) in vec2 texcoord;
layout(location=3) in vec3 tint;
uniform vec3 eye, rightAxis, upAxis, forward;
uniform vec2 lens;
out vec3 p, n, color;
out vec2 uv;
void main() {
  vec3 d=point-eye;
  float z=dot(d,forward);
  gl_Position=vec4(dot(d,rightAxis)*lens.x,dot(d,upAxis)*lens.y,z*1.001-0.06003,z);
  p=point; n=normal; uv=texcoord; color=tint;
}`;
const fragment = `#version 300 es
precision highp float;
in vec3 p, n, color;
in vec2 uv;
uniform sampler2D image;
uniform vec3 eye;
uniform bool daylight;
uniform int kind;
out vec4 pixel;
void main() {
  vec4 tex=texture(image,uv);
  vec3 albedo=tex.rgb*color;
  float d=length(eye-p);
  float light=.86+.095*n.y+.06*n.x+.025*n.z;
  if (daylight) {
    light+=.095;
    // Daylight from divided roof lights, projected diagonally onto the floor and walls.
    vec2 s=vec2(p.x-0.94*(4.85-p.y),p.z+.39*(4.85-p.y));
    float pane=(1.-smoothstep(1.7,1.8,abs(s.x)))*smoothstep(.018,.08,abs(fract(s.y/1.55)-.5));
    light+=.15*pane*max(0.,n.y-n.x)*smoothstep(0.,.9,4.75-p.y);
    light-=.075*smoothstep(3.1,4.8,p.y);
  } else {
    float along=p.x*abs(n.z)+p.z*abs(n.x);
    float pool=.5+.5*cos(along*2.9-.5);
    float band=1.-smoothstep(.2,2.38,abs(p.y-2.62));
    light+=band*(.12+pool*.24)-.075;
    light+=max(0.,n.y)*(.24*sin(p.x*.57+1.)*cos(p.z*.65)+.08);
    light+=max(0.,-n.y)*.26;
  }
  if (kind==1) light=1.;
  if (kind==2) light=1.13;
  if (kind==3) {
    vec3 view=normalize(eye-p);
    light+=.26*pow(max(0.,dot(reflect(-view,n),normalize(vec3(-.4,.87,.21)))),12.);
  }
  vec3 rgb=albedo*light;
  if (kind==1) rgb=mix(vec3(.96,.95,.92),rgb,tex.a);
  rgb=mix(rgb,vec3(.90,.87,.80),smoothstep(6.,48.,d)*.18);
  pixel=vec4(rgb,kind==1 ? 1. : tex.a);
}`;

const dot = (a,b) => a[0]*b[0]+a[1]*b[1]+a[2]*b[2];
const add = (p,u,k) => p.map((v,i) => v + k*u[i]);
const up = [0,1,0];
const axes = yaw => [[Math.cos(yaw),0,-Math.sin(yaw)],[Math.sin(yaw),0,Math.cos(yaw)]];
const rgb = hex => [1,3,5].map(i => parseInt(hex.slice(i,i+2),16)/255);
let oak;

export function paint(width, height, draw) {
  const el=document.createElement('canvas');
  el.width=width; el.height=height;
  draw(el.getContext('2d'),width,height);
  return el;
}

function program(gl) {
  const output=gl.createProgram();
  for (const [type,source] of [[gl.VERTEX_SHADER,vertex],[gl.FRAGMENT_SHADER,fragment]]) {
    const shader=gl.createShader(type);
    gl.shaderSource(shader,source);
    gl.compileShader(shader);
    if (!gl.getShaderParameter(shader,gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(shader));
    gl.attachShader(output,shader);
    gl.deleteShader(shader);
  }
  gl.linkProgram(output);
  if (!gl.getProgramParameter(output,gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(output));
  return output;
}

export function gallery(gl, daylight, invalidate) {
  const pipeline=program(gl);
  gl.useProgram(pipeline);
  const uniform=name=>gl.getUniformLocation(pipeline,name);
  const camera=['eye','rightAxis','upAxis','forward','lens','kind'].map(uniform);
  gl.uniform1i(uniform('daylight'),daylight);
  gl.enable(gl.DEPTH_TEST);
  gl.enable(gl.BLEND);
  gl.blendFunc(gl.SRC_ALPHA,gl.ONE_MINUS_SRC_ALPHA);
  const batches=[], faces=[], pictures=[], blocks=[];
  let bounds, spawn, selection, dead=false;

  function upload(batch, image) {
    gl.bindTexture(gl.TEXTURE_2D,batch.texture);
    gl.texImage2D(gl.TEXTURE_2D,0,gl.RGBA,gl.RGBA,gl.UNSIGNED_BYTE,image);
    gl.generateMipmap(gl.TEXTURE_2D);
  }
  function material(image,width=0,height=0,kind=0,translucent=false) {
    const batch={width,height,kind,translucent,texture:gl.createTexture(),vertices:[]};
    batches.push(batch);
    upload(batch,image);
    if (!width) {
      for (const axis of [gl.TEXTURE_WRAP_S,gl.TEXTURE_WRAP_T]) gl.texParameteri(gl.TEXTURE_2D,axis,gl.CLAMP_TO_EDGE);
    }
    return batch;
  }
  const solid=material(paint(1,1,c=>{ c.fillStyle='#ffffff'; c.fillRect(0,0,1,1); }));
  const shadowInk=material(paint(192,192,c=>{
    const gradient=c.createRadialGradient(96,96,1,96,96,96);
    gradient.addColorStop(0,'#301f0fc4'); gradient.addColorStop(.45,'#301e106b'); gradient.addColorStop(1,'#29150000');
    c.fillStyle=gradient; c.fillRect(0,0,192,192);
  }),0,0,0,true);
  function quad(center,u,v,n,w,h,finish) {
    const flat=typeof finish==='string', batch=flat ? solid : finish;
    const color=flat ? rgb(finish) : [1,1,1];
    const du=batch.width ? w/batch.width : 1, dv=batch.height ? h/batch.height : 1;
    for (const [a,b] of [[-1,1],[-1,-1],[1,1],[1,1],[-1,-1],[1,-1]]) {
      batch.vertices.push(...add(add(center,u,w*a/2),v,h*b/2),...n,(a+1)*du/2,(1-b)*dv/2,...color);
    }
    if (!batch.translucent) faces.push({center,u,v,n,w,h,selection});
  }
  function panel(x,y,z,w,h,yaw,finish) {
    const [u,n]=axes(yaw);
    quad([x,y,z],u,up,n,w,h,finish);
  }
  function mat(x,y,z,w,d,finish) { quad([x,y,z],[1,0,0],[0,0,-1],up,w,d,finish); }
  function box(x,y,z,w,h,d,finish,yaw=0) {
    const [u,n]=axes(yaw), center=[x,y,z];
    for (const side of [1,-1]) {
      const times=axis=>axis.map(a=>a*side);
      quad(add(center,n,d*side/2),times(u),up,times(n),w,h,finish);
      quad(add(center,u,w*side/2),n.map(a=>-a*side),up,times(u),d,h,finish);
      quad(add(center,up,h*side/2),u,n.map(a=>-a*side),times(up),w,d,finish);
    }
  }
  const plate=material(paint(384,384,c=>{
    c.fillStyle='#1f1209'; c.shadowColor='#211303b8'; c.shadowOffsetY=11; c.shadowBlur=15;
    c.fillRect(33,33,318,318);
  }),0,0,0,true);
  function art(item,x,y,z,yaw,maxW,maxH,finish) {
    const factor=Math.min(maxW/item.width,maxH/item.height);
    const w=item.width*factor,h=item.height*factor;
    const [u,n]=axes(yaw), center=[x,y,z];
    const point=(dx,dy,dz)=>add(add(add(center,u,dx),up,dy),n,dz);
    finish = {wood:'walnut', ebony:'ebony', ivory:'ivory'}[item.frame] ?? finish;
    const rim={ivory:['#e5dec9','#fffdf6','#bea982'],gold:['#96622f','#efc378','#68431d'],walnut:['#603d29','#986c46','#38261a'],ebony:['#242423','#595753','#161616'],oak:['#b59060','#e0bf90','#805d3e']}[finish];
    const border=daylight ? .086 : .104;
    const W=w+2*border,H=h+2*border;
    // The projecting rails, rebate and mat board are separate surfaces, not a painted border.
    panel(...point(0,0,.003),W*384/318,H*384/318,yaw,plate);
    const batch=material(paint(1,1,c=>c.fillRect(0,0,1,1)),0,0,1);
    const art={item,center:point(0,0,.065),normal:n,yaw,W,H,batch};
    pictures.push(art);
    selection=art;
    box(...point(0,0,.03),W,H,.052,rim[2],yaw);
    panel(...point(0,0,.057),W-.025,H-.025,yaw,'#fffdf6');
    function rail(inset,width,depth,shade) {
      const rw=W-2*inset,rh=H-2*inset;
      for (const sign of [-1,1]) {
        box(...point(0,sign*(rh-width)/2,depth/2),rw,width,depth,shade,yaw);
        box(...point(sign*(rw-width)/2,0,depth/2),width,rh-2*width,depth,shade,yaw);
      }
    }
    rail(0,.033,.102,rim[0]);
    rail(.004,.007,.107,rim[1]);
    rail(.033,.009,.08,rim[2]);
    if (!daylight) rail(.042,.019,.089,rim[1]);
    panel(...point(0,0,.059),w+.009,h+.009,yaw,'#7f7567');
    panel(...point(0,0,.061),w,h,yaw,batch);
    const label=material(paint(480,154,(c,W,H)=>{
      c.fillStyle=daylight?'#fffefa':'#d5b785'; c.fillRect(0,0,W,H);
      c.fillStyle='#332d26'; c.font='bold 31px Georgia'; c.fillText(String(item.index+1).padStart(2,'0'),26,46);
      c.font='26px Microsoft YaHei'; c.fillText(item.title.slice(0,16),26,93,W-52);
      c.fillStyle='#67594a'; c.font='17px Microsoft YaHei'; c.fillText(item.plaque.slice(0,24),26,131,W-52);
    }));
    panel(...point(0,-H/2-.11,.015),.36,.115,yaw,label);
    selection=null;
    const thumb=art.image=new Image();
    thumb.onload=()=>{
      if (dead) return;
      if (!art.highRes) upload(batch,thumb);
      gl.canvas.dataset.loaded=Number(gl.canvas.dataset.loaded || 0)+1;
      invalidate();
    };
    thumb.onerror=()=>{ if (!dead) gl.canvas.dataset.missing='true'; };
    thumb.src=item.thumb;
  }
  function focus(art) {
    if (selection===art) return;
    if (selection) {
      selection.highRes=false;
      if (selection.image.naturalWidth) upload(selection.batch,selection.image);
    }
    selection=art;
    if (!art || art.item.original===art.item.thumb) return;
    const original=new Image();
    original.onload=()=>{
      if (dead || selection!==art) return;
      art.highRes=true;
      const size=Math.min(gl.getParameter(gl.MAX_TEXTURE_SIZE),4096);
      const ratio=Math.min(1,size/Math.max(original.width,original.height));
      upload(art.batch,ratio===1 ? original : paint(Math.round(original.width*ratio),Math.round(original.height*ratio),
        (c,w,h)=>c.drawImage(original,0,0,w,h)));
      invalidate();
    };
    original.onerror=()=>{ if (!dead && selection===art) gl.canvas.dataset.missing='true'; };
    original.src=art.item.original;
  }
  function pick(eye,ray) {
    let nearest=Infinity, result=null;
    for (const face of faces) {
      const denom=dot(ray,face.n);
      if (Math.abs(denom)<.00001) continue;
      const delta=face.center.map((x,i)=>x-eye[i]);
      const t=dot(delta,face.n)/denom;
      if (t<.03 || t>=nearest) continue;
      const diff=add(delta,ray,-t);
      if (Math.abs(dot(diff,face.u))>face.w/2 || Math.abs(dot(diff,face.v))>face.h/2) continue;
      nearest=t; result=face.selection;
    }
    return result;
  }
  function bake() {
    batches.sort((a,b)=>Number(a.translucent)-Number(b.translucent));
    for (const batch of batches) {
      batch.count=batch.vertices.length/11;
      batch.vao=gl.createVertexArray(); gl.bindVertexArray(batch.vao);
      batch.buffer=gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER,batch.buffer);
      gl.bufferData(gl.ARRAY_BUFFER,new Float32Array(batch.vertices),gl.STATIC_DRAW);
      batch.vertices=null;
      for (const [index,count,offset] of [[0,3,0],[1,3,3],[2,2,6],[3,3,8]]) {
        gl.enableVertexAttribArray(index);
        gl.vertexAttribPointer(index,count,gl.FLOAT,false,44,offset*4);
      }
    }
  }
  function render({eye,right,up,forward,lens}) {
    gl.viewport(0,0,gl.canvas.width,gl.canvas.height);
    gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
    [eye,right,up,forward].forEach((v,i)=>gl.uniform3fv(camera[i],v));
    gl.uniform2fv(camera[4],lens);
    for (const batch of batches) {
      gl.depthMask(!batch.translucent);
      gl.uniform1i(camera[5],batch.kind);
      gl.bindTexture(gl.TEXTURE_2D,batch.texture);
      gl.bindVertexArray(batch.vao);
      gl.drawArrays(gl.TRIANGLES,0,batch.count);
    }
    gl.depthMask(true);
  }
  return {
    panel,mat,box,art,material,focus,pick,bake,render,pictures,blocks,
    bounds:(...values)=>bounds=values, spawn:(...values)=>spawn=values,
    get limits(){return bounds;}, get initial(){return spawn;},
    block:(x,z,w,d,top,bottom=0)=>blocks.push({x,z,w,d,top,bottom}),
    shadow:(x,y,z,w,d)=>mat(x,y,z,w,d,shadowInk),
    get oak(){return this.oakSurface ??= material(oak ??= oakBoards(),3.52,5.28,3);},
    get parquet(){return this.parquetSurface ??= material(parquetTile(),2.2,2.2,3);},
    destroy(){
      dead=true;
      for (const b of batches) {
        gl.deleteBuffer(b.buffer); gl.deleteTexture(b.texture); gl.deleteVertexArray(b.vao);
      }
      gl.deleteProgram(pipeline);
    },
  };
}
