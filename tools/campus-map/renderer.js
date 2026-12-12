'use strict';
// Local tangent plane: never modify original WGS84 vertices when panning/zooming.
const reference=[119.5112,32.20286], metres=[94200,111000];
const clamp=(v,a,b)=>Math.max(a,Math.min(b,v));
const view={x:0,y:0,s:1};
const xy=([x,y],v=view)=>[v.x+(x-reference[0])*metres[0]*v.s,v.y-(y-reference[1])*metres[1]*v.s];
const ll=([x,y])=>[+(reference[0]+(x-view.x)/(metres[0]*view.s)).toFixed(7),+(reference[1]-(y-view.y)/(metres[1]*view.s)).toFixed(7)];
const length=([x,y],[u,v])=>Math.hypot(x-u,y-v);
const mid=([a,b],[x,y])=>[(a+x)/2,(b+y)/2];
function lineDistance(p,a,b) {
  const [x,y]=a, dx=b[0]-x, dy=b[1]-y;
  const t=clamp(((p[0]-x)*dx+(p[1]-y)*dy)/(dx*dx+dy*dy||1),0,1);
  return length(p,[x+t*dx,y+t*dy]);
}
function frame(pts) {
  const xs=pts.map(p=>p[0]),ys=pts.map(p=>p[1]);
  return [Math.min(...xs),Math.min(...ys),Math.max(...xs),Math.max(...ys)];
}
function onLine(pts) {
  const distances=pts.slice(1).map((p,i)=>length(p,pts[i]));
  let left=distances.reduce((a,b)=>a+b,0)/2;
  for (const [i,n] of distances.entries()) {
    if(left<=n && n) return pts[i].map((q,k)=>q+left/n*(pts[i+1][k]-q));
    left-=n;
  }
  return pts[0];
}
function overview(width,height,print=false) {
  const top=print?140:76, bottom=print?96:48;
  return {x:width/2,y:(height+top-bottom)/2,s:Math.max(.06,Math.min((width-(print?200:56))/1950,(height-top-bottom)/1740))};
}
function palette() {
  const css=getComputedStyle(document.documentElement);
  return Object.fromEntries(['base','ground','boundary','green','water','sport','road','path','line','building','outline','dorm','dining',
      'poi','gate','ink','paper','subtle','focus','route','danger'].map(k=>[k,css.getPropertyValue('--'+k).trim()]));
}
function circle(c,p,r,fill,stroke,width=1) {
  c.beginPath(); c.arc(...p,r,0,Math.PI*2);c.fillStyle=fill;c.fill();
  if(stroke){c.lineWidth=width;c.strokeStyle=stroke;c.stroke()}
}
function path(c,paths) {
  c.beginPath();
  for(const points of paths) {c.moveTo(...points[0]);for(let i=1;i<points.length;i++) c.lineTo(...points[i]);}
}
function stroke(c,color,width){c.strokeStyle=color;c.lineWidth=width;c.stroke()}
function font(size,bold=true) {return `${bold?600:400} ${size}px system-ui,"Microsoft YaHei",sans-serif`}
const order=['campus','green','sport','water','path','building','dorm','dining','street','road','gate','poi'];
function render(c,w,h,v,features,{selected,vertex,route,draft=[],print=false,date}={}) {
  const P=palette(), s=v.s, fs=print?1.55:1, roadWidth=clamp(2.8+s*5,3,30);
  const screen=p=>xy(p,v), visible=[],labels=[],reserved=[];
  c.fillStyle=P.base;c.fillRect(0,0,w,h);c.lineCap='round';c.lineJoin='round';
  const groups=Object.fromEntries(order.map(k=>[k,[]]));
  for(const f of features) {
    const paths=rings(f).map(r=>r.map(screen));const rect=frame(paths[0]);
    const [x,y,x2,y2]=rect;if(x>w+120||y>h+80||x2< -120||y2< -80)continue;
    groups[f.properties.kind].push({f,paths,rect});
  }
  for(const kind of order) {
    if(kind==='path' && s<.36 && selected?.properties.kind!=='path') continue;
    if(kind==='street') for(const way of [...groups.street,...groups.road]) {
      path(c,way.paths);stroke(c,P.line,roadWidth*(way.f.properties.kind==='street'?.54:1)+1.6);
    }
    for(const item of groups[kind]) {
      const {f,paths,rect:[a,b,x,y]}=item,p=f.properties;
      const shape=shapeOf(f),isPoint=shape==='point';
      if(isPoint && p.rank===3 && s<.79 && f!==selected)continue;
      visible.push(item);path(c,paths);
      if(shape==='area') {
        c.fillStyle=kind==='campus'?P.ground:P[kind];c.fill('evenodd');
        if(kind==='campus')stroke(c,P.boundary,1.6);
        else if(['building','dorm','dining','sport'].includes(kind)) stroke(c,P.outline,clamp(.35+s*.58,.5,1.6));
      } else if(shape==='line') {
        if(kind==='path') {c.setLineDash([3,3]);stroke(c,P.path,clamp(s,1,3));c.setLineDash([])}
        else stroke(c,P.road,roadWidth*(kind==='road'?1:.54));

      } else circle(c,paths[0][0],4*fs,P[kind],P.paper,1.5*fs);
      if(!p.name || kind==='campus' || (p.rank===2&&s<.47) || (p.rank===3&&s<.85)) continue;
      const isRoad=shape==='line';
      if(isRoad && Math.hypot(x-a,y-b)<72*fs)continue;
      const center=isRoad?onLine(paths[0]):[(a+x)/2,(b+y)/2];
      const priority=p.rank*10+(isRoad?0:isPoint?2:1);
      labels.push({center,priority,isPoint,isRoad,text:(p.approximate?'约·':'')+p.name,size:(isRoad?12:p.rank===1?14:12)*fs,rank:p.rank});
    }
  }
  if(route) {
    const positions=r=>r.map(q=>screen([q.lon,q.lat]));
    path(c,[positions(route.routePath)]);stroke(c,P.paper,6*fs);stroke(c,P.route,3.5*fs);
    positions(route.stops).forEach(([x,y])=>{
      circle(c,[x,y],5*fs,P.paper,P.route,2.5*fs);reserved.push([x-6*fs,y-6*fs,x+6*fs,y+6*fs]);
    });
  }
  for(const {f,paths} of visible) if(f.properties.status==='closed'){
    path(c,paths);c.setLineDash([6,5]);stroke(c,P.danger,3*fs);c.setLineDash([]);
  }
  const seen=new Map();c.textAlign='center';c.textBaseline='middle';
  for(const {center:[x,y],priority,isPoint,isRoad,text,size,rank} of labels.sort((a,b)=>a.priority-b.priority)) {
    if(isRoad && seen.has(text) && length(seen.get(text),[x,y])<300*fs)continue;
    c.font=font(size,rank===1&&!isRoad);const dx=c.measureText(text).width/2+4*fs,dy=size*.65+2*fs;
    const offsets=isPoint?[[0,-dy-6*fs],[dx+6*fs,0],[0,dy+6*fs],[-dx-6*fs,0]]:[[0,0],[0,-dy],[0,dy]];
    for(const [u,t] of offsets){
      const cx=x+u,cy=y+t; const r=[cx-dx,cy-dy,cx+dx,cy+dy];
      if(r[0]<0||r[2]>w||r[1]<0||r[3]>h||reserved.some(([l,m,n,o])=>l<r[2]&&m<r[3]&&n>r[0]&&o>r[1]))continue;
      reserved.push(r);if(isRoad)seen.set(text,[x,y]);
      c.lineWidth=3.8*fs;c.strokeStyle=P.ground;c.strokeText(text,cx,cy);c.fillStyle=isRoad?P.subtle:P.ink;c.fillText(text,cx,cy);break;
    }
  }
  if(selected || draft.length) {
    const edit=selected?rings(selected).map(r=>r.map(screen)):[draft.map(screen)];
    path(c,edit);stroke(c,P.focus,2.5);
    for(const [j,r] of edit.entries()) {
      if(selected&&shapeOf(selected)!=='point')for(let i=1;i<r.length;i++)if(length(r[i-1],r[i])>=28)circle(c,mid(r[i-1],r[i]),4,P.paper,P.focus,1.5);
      for(let i=0;i<r.length-(selected&&shapeOf(selected)==='area'?1:0);i++) {
        const active=vertex?.ring===j&&vertex.index===i;
        circle(c,r[i],active?7:5,active?P.focus:P.paper,P.focus,2);
      }
    }
  }
  c.textAlign='left';c.fillStyle=P.ink;
  if(print){
    c.font=font(56);c.fillText('江苏大学  /  校本部',76,74);
    c.font=font(30,false);c.textAlign='right';c.fillText(`${date}    ·    ${route?.lineNumber||'校园导览'}    ·    北 ↑`,w-76,74);
    // The campus tapers towards the north; use the clear northeast margin for the key.
    c.save();c.textAlign='left';
    const legend=[['building','建筑'],['dorm','宿舍'],['dining','食堂'],['sport','运动场'],['green','绿地'],['water','水域'],['road','主路'],['path','步道'],['poi','设施'],['gate','校门']];
    let slot=0;
    for(const [kind,title] of legend){
      if(!groups[kind].length)continue;
      const x=w-690+(slot%2)*310,y=275+Math.floor(slot/2)*76;slot++;
      if(kind==='poi'||kind==='gate')circle(c,[x+23,y],13,P[kind],P.paper,3);
      else if(kind==='road'||kind==='path'){
        path(c,[[[x,y],[x+46,y]]]);
        if(kind==='road'){stroke(c,P.line,14);stroke(c,P.road,10)}
        else{c.setLineDash([5,5]);stroke(c,P.path,5);c.setLineDash([])}
      }else{
        c.fillStyle=P[kind];c.fillRect(x,y-14,46,28);c.strokeStyle=P.outline;c.lineWidth=1.5;c.strokeRect(x,y-14,46,28);
      }
      c.fillStyle=P.ink;c.font=font(31,false);c.fillText(title,x+70,y);
    }
    c.restore();
    c.font=font(25,false);c.fillText('© OpenStreetMap contributors · openstreetmap.org/copyright · ODbL 1.0',w-76,h-45);
    const pending=features.some(f=>f.properties.approximate);
    c.textAlign='left';c.fillText(pending?'非官方示意图    /    约· 表示位置待核对':'非官方示意图',76,h-45);
  }
  const m=[500,200,100,50,20,10,5].find(m=>m*s<=120*fs)||5;
  const sx=print?76:16,sy=h-(print?108:46);
  path(c,[[[sx,sy-4],[sx,sy],[sx+m*s,sy],[sx+m*s,sy-4]]]);stroke(c,P.ink,2*fs);
  c.font=font(12*fs);c.strokeStyle=P.ground;c.lineWidth=4;c.strokeText(m+' m',sx,sy-15*fs);c.fillText(m+' m',sx,sy-15*fs);
  return visible;
}
