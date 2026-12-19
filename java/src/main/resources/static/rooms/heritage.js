// The green salon and a smaller crimson cabinet share an off-axis enfilade.
// Wall-local u runs to the viewer's right; n measures relief into the room.
export function heritage(g, items, scale = 1) {
  const H = 5.2, X = 6.6, north = -8.9, south = 7;
  const greenZ = -3.45, redZ = -3.75, axis = -2.18, aperture = 2.12, head = 3.42;
  const halfTurn = Math.PI, right = halfTurn / 2;
  const m = materials(g);
  g.bounds(-X, X, north, south, H);
  g.spawn(-2.82, 1.61, 5.89, .272, .042);
  g.box(0, -.06, (south+north)/2, 2*X, .12, south-north, g.parquet);
  g.box(0, H+.06, (south+north)/2, 2*X, .12, south-north, '#e3dfd6');
  // Recessed ivory ceiling with a continuous picture rail and downlights.
  for (const [cx,cz,w,d] of [[0,1.76,9.3,7.1],[0,-6.33,9.3,2.4]]) {
    g.box(cx,H-.016,cz,w,.032,d,'#eae6d9');
    for (const side of [-1,1]) {
      for (const [inset,thick,drop,shade] of [[0,.22,.115,'#c7bfad'],[.11,.062,.14,'#efe5d2'],[.24,.037,.058,'#b49769']]) {
        g.box(cx,H-drop/2,cz+side*(d/2-inset),w-2*inset+thick,drop,thick,shade);
        g.box(cx+side*(w/2-inset),H-drop/2,cz,thick,drop,d-2*inset,shade);
      }
      for (let x=-4;x<=4;x+=1.6) {
        const z=cz+side*d/2;
        g.box(cx+x,H-.19,z,.038,.18,.038,'#a69882');
        g.box(cx+x,H-.32,z,.155,.19,.155,'#e9dfc9');
        g.box(cx+x,H-.418,z,.129,.011,.129,'#fffada');
      }
    }
  }

  function surface(x, z, yaw) {
    const c = Math.cos(yaw), s = Math.sin(yaw);
    const point = (u, n) => [x + c*u + s*n, z - s*u + c*n];
    const solid = (u, y, n, w, h, d, mat) => {
      const [px,pz] = point(u,n);
      g.box(px,y,pz,w,h,d,mat,yaw);
    };
    const sheet = (u, y, n, w, h, mat) => {
      const [px,pz] = point(u,n);
      g.panel(px,y,pz,w,h,yaw,mat);
    };
    const art = (i, u, y, w, h, finish = 'gold') => {
      if (i >= items.length) return;
      const [px,pz] = point(u,.006);
      g.art(items[i],px,y,pz,yaw,w*scale,h*scale,finish);
    };
    return {solid,sheet,art,point};
  }

  function finishWall(face, w, paper, height = H) {
    const {solid,sheet} = face;
    sheet(0,(height+1)/2,.001,w,height-1,paper);
    solid(0,.52,.024,w,1.04,.05,'#422519');
    sheet(0,.524,.051,w,.88,m.dado);
    solid(0,.065,.043,w,.13,.089,'#291912');
    solid(0,.998,.046,w,.082,.097,'#573021');
    solid(0,1.046,.063,w,.021,.128,'#8e5d33');
    solid(0,1.075,.052,w,.042,.106,'#352018');
    if (height === H) {
      solid(0,H-.235,.02,w,.47,.045,'#d3cec0');
      sheet(0,H-.23,.046,w,.46,m.plaster);
      solid(0,H-.044,.127,w,.088,.26,'#f1ece1');
      solid(0,H-.126,.079,w,.065,.162,'#ded9cc');
      solid(0,H-.471,.042,w,.032,.084,'#e8e4d9');
    }
  }
  function outer(x,z,w,yaw,paper) {
    const face = surface(x,z,yaw);
    face.solid(0,H/2,-.08,w,H,.16,'#493027');
    finishWall(face,w,paper);
    return face;
  }
  const west = outer(-X,(south+greenZ)/2,south-greenZ,right,m.silk);
  const east = outer(X,(south+greenZ)/2,south-greenZ,-right,m.silk);
  const entrance = outer(0,south,X*2,halfTurn,m.silk);
  const rear = outer(0,north,X*2,0,m.crimson);
  const redWest = outer(-X,(redZ+north)/2,redZ-north,right,m.crimson);
  const redEast = outer(X,(redZ+north)/2,redZ-north,-right,m.crimson);

  // A full-height masonry partition, pierced only by the walkable portal.
  const mid = (greenZ+redZ)/2, thick = greenZ-redZ;
  for (const [a,b] of [[-X,axis-aperture/2],[axis+aperture/2,X]]) {
    const x = (a+b)/2, w = b-a;
    g.box(x,H/2,mid,w,H,thick,'#392418');
    g.block(x,mid,w,thick+.21,H);
    finishWall(surface(x,greenZ,0),w,m.silk);
    finishWall(surface(x,redZ,halfTurn),w,m.crimson);
  }
  g.box(axis,(H+head)/2,mid,aperture,H-head,thick,'#42281a');
  g.block(axis,mid,aperture,thick,H,head);
  for (const [z,yaw,paper] of [[greenZ,0,m.silk],[redZ,halfTurn,m.crimson]]) {
    const f = surface(axis,z,yaw);
    f.sheet(0,(H+head)/2,.001,aperture,H-head,paper);
    f.sheet(0,H-.23,.046,aperture,.46,m.plaster);
    f.solid(0,H-.044,.127,aperture,.088,.26,'#f1ece1');
    f.solid(0,H-.126,.079,aperture,.065,.162,'#ded9cc');
    f.solid(0,H-.471,.042,aperture,.032,.084,'#e8e4d9');
    portal(f,aperture,head);
  }
  g.box(axis,.006,mid,aperture,.012,thick+.22,'#7a5632');
  const front = surface(0,greenZ,0), redFront = surface(0,redZ,halfTurn);

  // A subtly angled, freestanding two-sided salon wall, with two ways around it.
  const island = surface(2.75,.31,-.18), span = 3.78, depth = .34, high = 3.89;
  island.solid(0,high/2,0,span,high,depth,'#392219');
  island.solid(0,high-.015,0,span+.12,.096,depth+.115,'#50301f');
  island.solid(0,high-.072,0,span+.08,.022,depth+.08,'#bb9456');
  island.solid(0,.055,0,span+.13,.11,depth+.24,'#2b1914');
  const faces = [1,-1].map(sign => {
    const [x,z] = island.point(0,sign*depth/2);
    const f = surface(x,z,sign === 1 ? -.18 : Math.PI-.18);
    finishWall(f,span,m.silk,high-.09);
    for (const side of [-1,1]) f.solid(side*(span/2-.035),high/2,.035,.075,high-.1,.075,'#492b1d');
    return f;
  });
  // Overlapping short AABBs follow the slant, rather than blocking the whole envelope.
  for (let i=0;i<5;i++) {
    const [x,z] = island.point((i-2)*span/5,0);
    g.block(x,z,span/5+.2,.74,high);
    g.shadow(x,.002,z,1.42,1.12);
  }
  const [obverse,reverse] = faces;

  // Prioritise pieces on the arrival sightline. Upper tiers deliberately break
  // the vertical axes of the lower row. Outer walls use local u, not world x/z.
  front.art(0,.13,2.13,1.58,1.71);
  front.art(1,-4.79,1.97,2.16,1.38,'walnut');
  obverse.art(2,.57,2.26,1.71,1.94);
  front.art(3,-4.42,3.72,1.47,1.15);
  rear.art(4,-1.85,2.35,2.26,2.06);
  west.art(5,3.38,2.01,1.82,1.45,'walnut');
  front.art(6,.31,3.91,1.45,.93,'walnut');
  obverse.art(7,-1.11,1.74,.89,.94,'walnut');
  west.art(8,1.03,2.51,2.05,2.26);
  front.art(9,-5.92,3.51,.81,1.01,'ebony');
  obverse.art(10,-1.18,2.97,.86,.87);
  front.art(11,2.32,2.32,1.68,1.94,'ebony');
  west.art(12,3.53,3.79,1.96,1.08);
  east.art(13,1.69,2.01,2.21,1.43,'walnut');
  entrance.art(14,-2.16,2.54,2.36,2.23);
  reverse.art(15,.87,2.13,1.32,1.56);
  redWest.art(16,.22,2.32,2.61,1.93,'walnut');
  rear.art(17,3.66,2.04,2.15,1.54);
  east.art(18,-3.42,2.41,2.06,2.28);
  front.art(19,4.95,2.51,2.22,2.35);
  entrance.art(20,2.24,2.03,2.38,1.51,'ebony');
  west.art(21,-2.61,2.4,2.68,2.14,'walnut');
  rear.art(22,-4.98,2.55,1.92,2.31);
  reverse.art(23,-.81,2.41,1.34,1.93,'walnut');
  east.art(24,1.22,3.73,1.81,1.15);
  redEast.art(25,-.38,2.56,2.59,2.14);
  entrance.art(26,1.64,3.86,1.81,1.02);
  rear.art(27,1.07,2.37,1.98,1.97,'walnut');
  rear.art(28,4.06,3.78,1.78,1.05,'ebony');
  redFront.art(29,-1.75,2.48,2.52,2.26);

  g.mat(-1.07,.003,1.78,3.76,2.55,m.rug);
  displayTable(g,-1.09,1.8,m);
}

function portal(f,w,h) {
  for (const side of [-1,1]) {
    const u = side*(w/2+.109);
    f.solid(u,h/2,.068,.218,h,.15,'#4b2c1d');
    f.solid(u,h/2,.152,.11,h,.028,'#704530');
    f.solid(u+side*.071,h/2,.162,.019,h,.027,'#b99857');
    f.solid(u-side*.09,h/2,.15,.032,h,.038,'#2f1d16');
    f.solid(u,.147,.109,.261,.294,.23,'#482919');
    f.solid(u,.305,.121,.268,.033,.245,'#92623a');
  }
  f.solid(0,h+.113,.08,w+.438,.226,.16,'#573523');
  f.solid(0,h+.051,.155,w+.452,.035,.052,'#bb9757');
  f.solid(0,h+.231,.117,w+.52,.06,.246,'#352219');
  f.solid(0,h+.274,.142,w+.59,.04,.286,'#835937');
}

function displayTable(g,x,z,m) {
  g.block(x,z,2.06,.99,1);
  g.shadow(x,.005,z,2.78,1.63);
  for (const side of [-1,1]) for (const end of [-1,1]) {
    const px=x+side*.87, pz=z+end*.343;
    g.box(px,.4,pz,.105,.73,.105,'#9b6b2a');
    g.box(px,.074,pz,.151,.148,.151,'#b9904c');
    g.box(px,.656,pz,.17,.225,.17,'#c89a4a');
    g.box(px,.53,pz,.146,.054,.146,'#e1b851');
    g.box(px,.17,pz,.119,.039,.119,'#644514');
    g.box(px,.343,pz,.074,.29,.126,'#dcb66b',side*.19);
  }
  g.box(x,.764,z,1.92,.194,.87,'#9b6b28');
  for (const side of [-1,1]) {
    g.panel(x,.764,z+side*.437,1.92,.165,side>0 ? 0 : Math.PI,m.leaf);
    g.panel(x+side*.962,.764,z,.87,.165,side*Math.PI/2,m.leaf);
  }
  g.box(x,.868,z,2.016,.041,.95,'#e2bc68');
  g.box(x,.913,z,2.06,.052,.99,'#e0d4b6');
  // Open catalogue on a dark board, with a central gilded ribbon.
  g.box(x-.19,.956,z+.07,.67,.033,.44,'#40261b',-.14);
  g.box(x-.19,.983,z+.07,.636,.025,.414,'#ece1c3',-.14);
  g.box(x-.19,.997,z+.07,.014,.005,.427,'#ad7128',-.14);
}

function materials(g) {
  // One weave tile, not a canvas per wall. Sizes below are complete repeat periods.
  function tile(w,h,u,v,paint) {
    const canvas = document.createElement('canvas');
    canvas.width=w;
    canvas.height=h;
    paint(canvas.getContext('2d'));
    return g.material(canvas,u,v);
  }
  return {
    silk:tile(384,512,.86,1.15,damask),
    crimson:tile(240,240,.73,.73,c => {
      fill(c,0,0,240,240,'#933c36');
      weave(c,240,240);
    }),
    dado:tile(448,336,1.18,.88,walnut),
    plaster:tile(384,160,1.104,.46,cornice),
    rug:tile(900,610,3.76,2.55,carpet),
    leaf:tile(384,96,.66,.165,gilding),
  };
}

function fill(c,x,y,w,h,color) {
  c.fillStyle=color;
  c.fillRect(x,y,w,h);
}
function gradient(c,x,y,dx,dy,colors) {
  const g=c.createLinearGradient(x,y,x+dx,y+dy);
  colors.forEach((value,i) => g.addColorStop(i/(colors.length-1),value));
  return g;
}
function weave(c,w,h) {
  for (let x=0;x<w;x+=2) fill(c,x,0,1,h,x%6 ? '#e6dfae0c' : '#21140715');
  for (let y=0;y<h;y+=3) fill(c,0,y,w,1,'#17150c13');
}
function medallion(c,x,y,rx,ry,color) {
  c.beginPath();
  c.ellipse(x,y,rx,ry,0,0,Math.PI*2);
  c.fillStyle=color;
  c.fill();
}
function rosette(c,x,y,size,n,petal,eye) {
  c.save();
  c.translate(x,y);
  for (let i=0;i<n;i++) {
    medallion(c,0,-size*.58,size*.18,size*.42,petal);
    c.rotate(2*Math.PI/n);
  }
  medallion(c,0,0,size*.26,size*.26,eye);
  c.restore();
}
function damask(c) {
  fill(c,0,0,384,512,'#536247');
  const branch = new Path2D('M0 -108 C22 -83 30 -69 12 -51 C25 -58 35 -71 37 -89 C68 -48 10 -42 7 -12 C20 -27 47 -41 50 -18 C35 -31 13 -14 3 8 L0 28Z');
  const acanthus = new Path2D('M4 69 C11 43 83 48 86 -8 C63 -3 87 -37 64 -45 C78 -26 50 -7 47 5 C56 -22 32 -8 25 7 C44 -5 32 24 19 32 C26 1 10 16 4 31 C29 10 2 48 4 69Z');
  const stem = new Path2D('M0 118 C20 73 91 47 91 -4 C91 -65 13 -98 0 -138 M9 73 C20 54 63 47 54 24 C47 10 35 27 48 28');
  for (let j=-1;j<=4;j++) {
    for (let i=-1;i<=2;i++) {
      const x=192*i+(j%2)*96,y=j*128;
      c.save();
      c.translate(x,y);
      c.scale(.94,.94);
      for (const side of [1,-1]) {
        c.save();
        c.scale(side,1);
        c.lineWidth=2;
        c.strokeStyle='#8f936c';
        c.stroke(stem);
        c.fillStyle='#79845c';
        c.fill(branch);
        c.fillStyle='#717e56';
        c.fill(acanthus);
        medallion(c,18,-27,3,5,'#abb27b');
        medallion(c,79,35,3.5,5,'#8a9267');
        c.restore();
      }
      rosette(c,0,5,15,8,'#99a173','#4b5940');
      c.restore();
    }
  }
  weave(c,384,512);
}
function walnut(c) {
  fill(c,0,0,448,336,gradient(c,0,0,0,336,['#27160d','#593728','#45281c','#502e1c','#25150c']));
  function panel(x,y,w,h) {
    const trim=['#2b190f','#815333','#341c10','#24140e','#65412b','#986440','#4a2715'];
    for (const color of trim) {
      fill(c,x,y,w,h,color);
      x+=3;y+=3;w-=6;h-=6;
    }
    fill(c,x,y,w,h,gradient(c,0,y,0,h,['#321a10','#4d2b1a','#59331c','#482614']));
    fill(c,x,y+h,w,2,'#ac8051');
  }
  panel(18,30,88,276);
  panel(125,30,304,276);
  for (let x=0;x<448;x++) {
    const tint=Math.sin(x*1.354)+.4*Math.sin(x*3)+.4*Math.sin(x*.145);
    c.strokeStyle=tint>0?'#e29d6025':'#25100729';
    c.beginPath();c.moveTo(x,0);
    c.bezierCurveTo(x+tint*13,72,x-tint*10,220,x,336);
    c.stroke();
  }
  for (const y of [4,12,320,328]) fill(c,0,y,448,5,gradient(c,0,y,0,5,['#af7e53','#4a2a1a','#1b0e07']));
}
function cornice(c) {
  const chalk=['#b0aa9e','#eee9db','#fdf9ee','#d6cdbd','#a19b8d'];
  fill(c,0,0,384,160,gradient(c,0,0,0,160,['#a09887','#dad5c8','#f2eee4']));
  for (const [y,h] of [[0,49],[48,14],[68,10],[123,16],[141,17]]) {
    fill(c,0,y,384,h,gradient(c,0,y,0,h,chalk));
  }
  for (let x=0;x<384;x+=32) {
    fill(c,x,48,24,20,gradient(c,x,48,24,0,chalk));
    medallion(c,x+16,101,13,21,'#9c9382');
    medallion(c,x+15,99,11,19,gradient(c,x+4,94,22,8,chalk));
    medallion(c,x+15,95,6,12,'#f4efe3');
  }
}
function carpet(c) {
  const ivory='#e3bc7f', red='#952a28', ink='#322d2e';
  fill(c,0,0,900,610,red);
  for (const [p,color] of [[4,ivory],[8,ink],[16,ivory],[19,'#622724'],[50,ivory],[53,ink],[60,ivory],[64,red]]) {
    fill(c,p,p,900-2*p,610-2*p,color);
  }
  for (let x=33;x<884;x+=29) {
    for (const y of [34,576]) rosette(c,x,y,12,6,ivory,ink);
  }
  for (let y=63;y<560;y+=30) {
    for (const x of [34,866]) rosette(c,x,y,12,6,ivory,ink);
  }
  for (let y=91;y<536;y+=48) for (let x=96;x<823;x+=53) {
    rosette(c,x,y,12,5,'#b34936','#e0a155');
  }
  for (const [r,color] of [[212,ivory],[207,ink],[196,ivory],[192,'#6c2720']]) {
    medallion(c,450,305,r*1.36,r,color);
  }
  rosette(c,450,305,176,16,'#ba6d40',ink);
  weave(c,900,610);
}
function gilding(c) {
  const gold=['#5c3517','#dfb464','#fff0a3','#bf8635','#5a3012'];
  fill(c,0,0,384,96,gradient(c,0,0,0,96,['#b47b36','#6b3e12','#a37735']));
  for (let x=0;x<384;x+=96) {
    rosette(c,x+48,48,36,12,gradient(c,x+12,12,72,72,gold),'#f5cd76');
    for (let i=0;i<17;i++) {
      c.strokeStyle=gold[i%5];
      c.lineWidth=2;
      c.beginPath(); c.moveTo(x,30+i*2); c.quadraticCurveTo(x+32,42,x+48,84); c.stroke();
    }
  }
  for (const y of [0,84]) fill(c,0,y,384,12,gradient(c,0,y,0,12,gold));
}
