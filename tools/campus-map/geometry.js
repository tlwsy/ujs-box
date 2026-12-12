// Small WGS84 campus only. One feature per logical object, no vendor coordinate conversion.
'use strict';
const kinds = {
  building:['建筑','area'], dorm:['宿舍','area'], dining:['餐厅','area'],
  road:['主路','line'], street:['支路','line'], path:['步道','line'],
  poi:['设施','point'], gate:['校门','point'], green:['绿地','area'],
  water:['水域','area'], sport:['运动场','area'], campus:['校界','area']
};
const shapes = {area:'Polygon',line:'LineString',point:'Point'};
const bounds = [119.5005,32.1945,119.5218,32.2112];
const shapeOf = f => kinds[f.properties.kind][1];
const rings = f => shapeOf(f)==='area' ? f.geometry.coordinates :
  [shapeOf(f)==='point' ? [f.geometry.coordinates] : f.geometry.coordinates];
const equal = (a,b) => a[0]===b[0] && a[1]===b[1];
function checkPoint(p) {
  if (!Array.isArray(p) || p.length!==2 || !p.every(Number.isFinite) || p[0]<bounds[0] || p[0]>bounds[2] || p[1]<bounds[1] || p[1]>bounds[3])
    throw Error('坐标必须在江大校园范围内，格式为 WGS84 [经度, 纬度]');
}
function contains([x,y],ring) {
  let inside=false;
  for(let i=1;i<ring.length;i++) {
    const [a,b]=ring[i-1], [c,d]=ring[i];
    if ((b>y)!==(d>y) && x < (c-a)*(y-b)/(d-b)+a) inside=!inside;
  }
  return inside;
}
function area(ring) {
  let a=0;
  for(let i=1;i<ring.length;i++) a+=cross(ring[0],ring[i-1],ring[i]);
  return a/2;
}
const cross = ([ax,ay],[bx,by],[cx,cy]) => (bx-ax)*(cy-ay)-(by-ay)*(cx-ax);
function crosses(a,b,c,d) {
  for (let i=0;i<2;i++) if (Math.max(a[i],b[i])<Math.min(c[i],d[i]) || Math.max(c[i],d[i])<Math.min(a[i],b[i])) return false;
  return cross(a,b,c)*cross(a,b,d)<=0 && cross(c,d,a)*cross(c,d,b)<=0;
}
function checkFeature(f) {
  if (f?.type!=='Feature' || typeof f.id!=='string' || !/^[\w-]{1,80}$/.test(f.id)) throw Error('缺少合法的要素 ID');
  const p=f.properties;
  if (!p || typeof p.kind!=='string' || !Object.hasOwn(kinds,p.kind) || f.geometry?.type!==shapes[shapeOf(f)]) throw Error('图形和类别不匹配');
  if (typeof p.name!=='string' || p.name.length>48 || /[\u0000-\u001f]/.test(p.name) || ![1,2,3].includes(p.rank)) throw Error('名称或显示层级无效');
  if (p.sourceName!==undefined && (typeof p.sourceName!=='string'||p.sourceName.length>48)) throw Error('来源名称无效');
  if (p.status!==undefined && (p.status!=='closed'||shapeOf(f)!=='line')) throw Error('仅道路可标记为封闭');
  if (p.approximate!==undefined && typeof p.approximate!=='boolean') throw Error('约位标记无效');
  const paths=rings(f);
  if (!Array.isArray(paths) || !paths.length || paths.length>32) throw Error('无效的图形');
  let total=0;
  for (const [k,r] of paths.entries()) {
    if (!Array.isArray(r) || r.length < ({point:1,line:2,area:4})[shapeOf(f)] || (total+=r.length)>2048) throw Error('图形顶点数量无效');
    r.forEach(checkPoint);
    for (let i=1;i<r.length;i++) if(equal(r[i-1],r[i])) throw Error('相邻顶点不能重合');
    if(shapeOf(f)!=='area') continue;
    if (!equal(r[0],r.at(-1)) || Math.abs(area(r))<1e-14) throw Error('轮廓未闭合或面积过小');
    for(let i=1;i<r.length;i++) for(let j=i+2;j<r.length;j++) {
      if(i===1 && j===r.length-1) continue;
      if(crosses(r[i-1],r[i],r[j-1],r[j])) throw Error('轮廓不能自相交');
    }
    if(k && !contains(r[0],paths[0])) throw Error('内环必须位于外轮廓内部');
    for (const other of paths.slice(0,k)) {
      for(let i=1;i<r.length;i++) for(let j=1;j<other.length;j++)
        if(crosses(r[i-1],r[i],other[j-1],other[j])) throw Error('轮廓内外环相交');
    }
  }
  return f;
}
function validate(data) {
  if (data?.type!=='FeatureCollection' || data.schema!==1 || !Array.isArray(data.features) || data.features.length>5000 ||
      typeof data.snapshot!=='string' || !/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ$/.test(data.snapshot) || !Number.isFinite(Date.parse(data.snapshot))) throw Error('需要校园底图 GeoJSON v1，不是公交线路目录');
  const ids=new Set();let boundaries=0;
  for(const f of data.features) {
    try {checkFeature(f)} catch(error){ throw Error(`${String(f?.id||'未知要素').slice(0,48)}：${error.message}`) }
    if(ids.has(f.id)) throw Error(`重复 ID：${f.id}`);
    ids.add(f.id);
    if(f.properties.kind==='campus') boundaries++;
  }
  if(boundaries!==1) throw Error('底图须保留一个校园边界');
  return data;
}
if (typeof module!=='undefined') module.exports={validate,checkFeature};
