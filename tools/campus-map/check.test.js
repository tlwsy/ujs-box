'use strict';
const fs=require('node:fs');
const path=require('node:path');
const assert=require('node:assert/strict');
const test=require('node:test');
const {checkFeature, validate}=require('./geometry.js');
const read=file=>JSON.parse(fs.readFileSync(path.resolve(__dirname,file),'utf8'));
const campus=read(process.argv[2]||'../../androidApp/src/main/assets/campus.geojson');
const bus=read('../bus-route-editor/ujs-campus-bus-catalog-smoothed.json');

test('发布地图通过编辑器相同的导入校验，保留路网来源、讲堂群内院和校车地标',()=>{
  const {features}=validate(campus);
  assert.match(campus.attribution,/OpenStreetMap/);
  assert.match(campus.license,/odbl/);
  assert.ok(features.some(f=>f.properties.name==='讲堂群'&&f.geometry.coordinates.length===2));
  const names=new Set(features.map(f=>f.properties.name));
  for(const name of ['图书馆','三江楼','学苑路','泓江北路','京江楼','静湖','梅园','六食堂','D9','G6'])assert.ok(names.has(name),name);
});

test('学院和耒耜大楼为独立的建筑轮廓，不重复显示旧点位',()=>{
  function building(name){
    const matches=campus.features.filter(f=>f.properties.name===name);
    assert.equal(matches.length,1,name);
    const [f]=matches;
    assert.equal(f.properties.kind,'building');
    assert.equal(f.geometry.type,'Polygon');
    return f.geometry.coordinates;
  }
  const mechanical=building('机械工程学院');
  const materials=building('材料学院');
  assert.equal(mechanical.length,2,'机械楼保留内院');
  assert.ok(mechanical[0].every(([x,y])=>x>119.50825&&x<119.50955&&y>32.19818));
  assert.ok(materials[0].every(([x,y])=>x>119.50825&&x<119.50955&&y<32.19816));
  const west=building('耒耜大楼')[0];
  const park=campus.features.find(f=>f.id==='w327907904');
  assert.notEqual(park.properties.name,'耒耜大楼');
  assert.ok(west.every(([x,y])=>x<119.5044255&&y>32.2021));
  assert.ok(west.some(([x,y])=>x>119.5035&&y>32.2025));
});

test('不接受线路目录、重复 ID、越界、错序、缺失或不合法的几何数据',()=>{
  assert.throws(()=>validate(bus),/校园底图/);
  assert.throws(()=>validate({...campus,features:[...campus.features,campus.features[0]]}),/重复/);
  assert.throws(()=>validate({...campus,features:[]}),/校园边界/);
  const place=campus.features.find(f=>f.properties.kind==='poi');
  for(const p of [[32.2,119.51],[119.52,32.3],[119.51,NaN],[119.51,null],[],[119.51,32.20,1]])
    assert.throws(()=>checkFeature({...place,geometry:{type:'Point',coordinates:p}}),/坐标/);
  assert.throws(()=>checkFeature({...place,properties:{...place.properties,kind:'road'}}),/不匹配/);
  assert.throws(()=>checkFeature({...place,properties:{...place.properties,status:'closed'}}),/封闭/);
});

test('有内院的多边形可导入，自交、开口和重复顶点不可导入',()=>{
  const a=[119.505,32.2],b=[119.51,32.2],c=[119.51,32.205],d=[119.505,32.204];
  const polygon=(...coordinates)=>checkFeature({...campus.features[0],geometry:{type:'Polygon',coordinates}});
  assert.throws(()=>polygon([a,b,c,d]),/闭合/);
  assert.throws(()=>polygon([a,b,b,c,a]),/重合/);
  assert.throws(()=>polygon([a,c,b,d,a]),/相交/);
  assert.throws(()=>polygon([a,b,c,a],[d,b,c,d]),/内环/);
});

test('三条参考线的每条线段都贴合已打包的道路，不跨越建筑抄近路',()=>{
  const segments=[];
  for(const f of campus.features.filter(f=>['street','road'].includes(f.properties.kind))){
    const r=f.geometry.coordinates;
    for(let i=1;i<r.length;i++)segments.push([r[i-1],r[i]]);
  }
  function near(p,[a,b]){
    const dx=(b[0]-a[0])*94200,dy=(b[1]-a[1])*111000;
    const x=(p.lon-a[0])*94200,y=(p.lat-a[1])*111000;
    const t=Math.max(0,Math.min(1,(dx*x+dy*y)/(dx*dx+dy*dy)));
    return Math.hypot(x-t*dx,y-t*dy)<0.2;
  }
  for(const line of bus.lines){
    const r=line.routePath;
    for(let i=1;i<r.length;i++)assert.ok(segments.some(seg=>near(r[i-1],seg)&&near(r[i],seg)),`${line.lineId} 第 ${i} 段请核对`);
  }
});
