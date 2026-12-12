'use strict';
const $=id=>document.getElementById(id), map=$('map'), ctx=map.getContext('2d');
const small=matchMedia('(max-width:760px)');
const groups=[['建筑与宿舍','building','dorm','dining'],['道路','road','street'],['步行与骑行','path'],['生活设施与校门','poi','gate'],['绿地与运动场','green','sport'],['水域','water']];
const hidden=new Set(), undo=[], redo=[];
let base, layer, catalog=[], active, index=-1, vertex, tool='select', draft=[], visible=[], filter, timer, request;
const store='ujsbox.campus-editor.v1';
function note(message){
  clearTimeout(timer);$('message').textContent=message;$('message').hidden=false;
  timer=setTimeout(()=>$('message').hidden=true,4200);
}
function panel(open){$('panel').classList.toggle('open',open);$('toggle').setAttribute('aria-expanded',String(open))}
function route(){return catalog.find(l=>l.lineId===$('route').value)}
function repaint(){
  if(request)return;
  request=requestAnimationFrame(()=>{
    request=null;
    if(!layer)return;
    const features=layer.features.filter((f,i)=>i!==index&&!hidden.has(f.properties.kind));
    if(active)features.push(active);
    visible=render(ctx,map.clientWidth,map.clientHeight,view,features,{selected:active,vertex,route:route(),draft});
  });
}
function fit(){Object.assign(view,overview(map.clientWidth,map.clientHeight));repaint()}
function resize(){
  const dpr=Math.min(devicePixelRatio||1,3);
  map.width=Math.round(map.clientWidth*dpr);map.height=Math.round(map.clientHeight*dpr);
  ctx.setTransform(dpr,0,0,dpr,0,0);fit();
}
function zoom(factor,p=[map.clientWidth/2,map.clientHeight/2]){
  const s=clamp(view.s*factor,.075,24);
  view.x=p[0]+(view.x-p[0])*s/view.s;view.y=p[1]+(view.y-p[1])*s/view.s;view.s=s;repaint();
}
function focusFeature(){
  if(!active)return;
  const [a,b,x,y]=frame(rings(active)[0].map(p=>xy(p,{x:0,y:0,s:1})));
  const w=map.clientWidth,h=map.clientHeight;
  view.s=clamp(Math.min(w*.74/(x-a),h*.65/(y-b)),.1,4);
  view.x=(w-(x+a)*view.s)/2;view.y=(h-(y+b)*view.s)/2;
  panel(false);repaint();
}
function download(blob,name){
  const link=document.createElement('a');link.href=URL.createObjectURL(blob);link.download=name;link.click();
  setTimeout(()=>URL.revokeObjectURL(link.href),30000);
}
function save(){
  try{localStorage.setItem(store,JSON.stringify(layer));$('save').textContent='已存本机草稿'}
  catch(error){$('save').textContent='草稿未写入';note('浏览器禁止存储或空间不足，请导出 GeoJSON 备份。')}
}
function commit(next){
  if(undo.length>=60)undo.shift();
  undo.push(layer);redo.length=0;layer=next;
  save();clearEdit();
}
function historyStep(src,dst){
  if(!src.length||!discard())return;
  dst.push(layer);layer=src.pop();save();clearEdit();
}
function discard(){
  const dirty=draft.length>0 || (active&&(index<0||JSON.stringify(layer.features[index])!==JSON.stringify(active)));
  return !dirty||confirm('放弃尚未保存的绘制或修改？');
}
function clearEdit(){
  tool='select';active=null;index=-1;vertex=null;draft=[];
  $('inspector').hidden=true;$('browse').hidden=false;
  tools();browse();repaint();
}
function tools(){
  for(const b of document.querySelectorAll('[data-tool]'))b.setAttribute('aria-pressed',String(b.dataset.tool===tool));
  map.classList.toggle('drawing',tool!=='select');
  $('drawbar').hidden=tool==='select';$('step').textContent=tool==='point'?'点地图标记':`${draft.length} 个点`;
  $('pop').hidden=$('finish').hidden=tool==='point';$('pop').disabled=!draft.length;
  $('finish').disabled=draft.length<(tool==='area'?3:2);
  $('undo').disabled=!undo.length;$('redo').disabled=!redo.length;
  for(const k of ['export','print','import'])$(k).disabled=!layer && k!=='import';
}
function browse(){
  if(!layer)return;
  const items=layer.features.filter(f=>f.properties.kind!=='campus');
  $('summary').textContent=`${layer.snapshot.slice(0,10)} 路网快照 · WGS84`;
  $('count').textContent=items.length+' 个要素';
  const query=$('query').value.trim().toLowerCase();
  const search=!!query||!!filter;
  $('layers').hidden=search;$('results').hidden=!search;
  if(search){
    const results=$('results');results.replaceChildren();
    const reset=document.createElement('button');reset.textContent='返回全部图层';reset.onclick=()=>{filter=null;$('query').value='';browse()};results.append(reset);
    const matches=items.filter(f=>filter?filter(f):[f.properties.name,kinds[f.properties.kind][0],f.id].some(q=>q.toLowerCase().includes(query)));
    const h=document.createElement('h3');h.textContent=matches.length?`${matches.length} 个匹配项`:'没有匹配项，请换个名称';results.append(h);
    for(const f of matches){
      const button=document.createElement('button');button.className='result';button.textContent=f.properties.name||f.id;
      const tag=document.createElement('small');tag.textContent=kinds[f.properties.kind][0]+(f.properties.approximate?' · 约位':'');
      button.append(tag);button.onclick=()=>{if(discard()){edit(f);focusFeature()}};results.append(button);
    }
    return;
  }
  $('groups').replaceChildren();
  for(const [name,...keys] of groups){
    const member=f=>keys.includes(f.properties.kind);
    const row=document.createElement('div');row.className='layer';
    const toggle=document.createElement('input');toggle.type='checkbox';toggle.checked=!hidden.has(keys[0]);toggle.setAttribute('aria-label',`显示${name}`);
    toggle.onchange=()=>{for(const k of keys)toggle.checked?hidden.delete(k):hidden.add(k);repaint()};
    const list=document.createElement('button');list.title=`查看${name}清单`;
    const swatch=document.createElement('span');swatch.className='swatch';swatch.style.background=`var(--${keys[0]})`;
    const n=document.createElement('small');n.textContent=items.filter(member).length+'  ›';list.append(swatch,name,n);
    list.onclick=()=>{filter=member;browse()};row.append(toggle,list);$('groups').append(row);
  }
  $('review').textContent=`核对约位地点 · ${items.filter(f=>f.properties.approximate).length}`;
}
function toolMode(mode){
  if(!layer||!discard())return;
  clearEdit();tool=mode;tools();panel(false);map.focus();
  if(tool!=='select')note(tool==='point'?'单击放置地点，拖动平移地图':'依次点选顶点，按 Enter 或点完成');
}
function finish(){
  if(!draft.length||tool==='select'||(tool!=='point'&&$('finish').disabled))return;
  const kind={point:'poi',line:'street',area:'building'}[tool];
  const coords=tool==='area'?[[...draft,draft[0]]]:tool==='line'?draft:draft[0];
  const feature={type:'Feature',id:'edit-'+crypto.randomUUID(),properties:{kind,name:'',rank:2},geometry:{type:shapes[tool],coordinates:coords}};
  try{checkFeature(feature)}catch(error){note(error.message);return}
  edit(feature);$('name').focus();
}
function edit(f){
  index=layer.features.indexOf(f);active=structuredClone(f);tool='select';draft=[];
  const p=active.properties, shape=shapeOf(active);
  tools();$('browse').hidden=true;$('inspector').hidden=false;$('panel').scrollTop=0;panel(true);
  $('title').textContent=index<0?'新增要素':p.name||kinds[p.kind][0];
  $('origin').textContent=index<0?'尚未写入底图':`${f.id} · ${f.id.startsWith('ujs-')?'校内标注':f.id.startsWith('edit-')?'手动绘制':'OSM 来源'}`;
  if(p.sourceName)$('origin').textContent+=` · 原名：${p.sourceName}`;
  $('kind').replaceChildren();
  for(const [k,[label,type]] of Object.entries(kinds)) if(type===shape && k!=='campus')$('kind').add(new Option(label,k));
  $('kind').value=p.kind;$('name').value=p.name;$('rank').value=p.rank;
  $('closedRow').hidden=shape!=='line';$('closed').checked=p.status==='closed';$('approx').checked=!!p.approximate;
  $('delete').hidden=index<0;$('apply').textContent=index<0?'添加到地图':'保存更改';
  $('instructions').textContent=shape==='point'?'拖动地图上的标记，或修改上方坐标。':'拖动实心顶点调整形状，拖动空心中点加点。';
  pickVertex(shape==='point'?{ring:0,index:0}:null);
}
function pickVertex(v){
  vertex=v;$('vertex').hidden=!v;repaint();if(!v)return;
  const r=rings(active)[v.ring], p=r[v.index];
  $('lon').value=p[0];$('lat').value=p[1];
  $('vertexLabel').textContent=(v.ring?`内环 ${v.ring} · `:'')+`第 ${v.index+1} 个顶点`;
  $('removeVertex').hidden=shapeOf(active)==='point';$('removeVertex').disabled=r.length<=(shapeOf(active)==='line'?2:4);
}
function moveVertex(p){
  checkPoint(p);
  if(shapeOf(active)==='point')active.geometry.coordinates=p;
  else {
    const r=rings(active)[vertex.ring];r[vertex.index]=p;
    if(shapeOf(active)==='area'&&vertex.index===0)r[r.length-1]=p;
  }
  pickVertex(vertex);
}
function applyEdit(){
  try{checkFeature(active)}catch(error){note(error.message);return}
  if(shapeOf(active)==='area') rings(active).forEach((r,i)=>{if((area(r)>0)!==(i===0))r.reverse()});
  if(index>=0 && JSON.stringify(active)===JSON.stringify(layer.features[index])){clearEdit();panel(false);return}
  if(index<0 && layer.features.length>=5000){note('已达到 5000 个要素上限。');return}
  const next=layer.features.slice();next[index<0?next.length:index]=active;
  groups.find(g=>g.includes(active.properties.kind)).slice(1).forEach(k=>hidden.delete(k));
  commit({...layer,features:next});panel(false);note('已保存，可撤销。导出 GeoJSON 后才能替换 App 数据。');
}
$('removeVertex').onclick=()=>{
  const r=rings(active)[vertex.ring];r.splice(vertex.index,1);
  if(shapeOf(active)==='area')r[r.length-1]=r[0];pickVertex(null);
};
$('lon').onchange=$('lat').onchange=()=>{
  try{moveVertex([$('lon').valueAsNumber,$('lat').valueAsNumber])}catch(error){note(error.message);pickVertex(vertex)}
};
$('name').oninput=()=>{active.properties.name=$('name').value.trim();repaint()};
$('rank').onchange=()=>{active.properties.rank=Number($('rank').value);repaint()};
$('kind').onchange=()=>{active.properties.kind=$('kind').value;repaint()};
$('closed').onchange=()=>{if($('closed').checked)active.properties.status='closed';else delete active.properties.status;repaint()};
$('approx').onchange=()=>{if($('approx').checked)active.properties.approximate=true;else delete active.properties.approximate;repaint()};
$('query').oninput=()=>{filter=null;browse()};$('review').onclick=()=>{filter=f=>f.properties.approximate;browse()};
$('apply').onclick=applyEdit;$('locate').onclick=focusFeature;
$('delete').onclick=()=>{if(confirm(`删除「${active.properties.name||active.id}」？`))commit({...layer,features:layer.features.filter((_,i)=>i!==index)})};
$('back').onclick=()=>{if(discard())clearEdit()};$('toggle').onclick=()=>panel(!$('panel').classList.contains('open'));
$('undo').onclick=()=>historyStep(undo,redo);$('redo').onclick=()=>historyStep(redo,undo);
$('in').onclick=()=>zoom(1.5);$('out').onclick=()=>zoom(1/1.5);$('fit').onclick=fit;
function theme(dark){document.documentElement.classList.toggle('dark',dark);$('night').textContent=dark?'日间':'夜间';repaint()}
$('night').onclick=()=>theme(!document.documentElement.classList.contains('dark'));
$('route').onchange=()=>{panel(false);repaint()};
$('pop').onclick=()=>{draft.pop();tools();repaint()};$('finish').onclick=finish;$('cancel').onclick=clearEdit;
for(const b of document.querySelectorAll('[data-tool]'))b.onclick=()=>toolMode(b.dataset.tool);
function hit(p) {
  let best=null,score=Infinity;
  for(const {f,paths} of visible){
    const shape=shapeOf(f);if(f.properties.kind==='campus')continue;
    if(shape==='point') {
      const d=length(p,paths[0]);if(d<11 && d<score){score=d;best=f}
    } else if(shape==='line') {
      const r=paths[0];
      for(let i=1;i<r.length;i++){
        const d=lineDistance(p,r[i-1],r[i]);if(d<6&&d+12<score){score=d+12;best=f}
      }
    } else if(score>=20 && contains(p,paths[0]) && !paths.slice(1).some(r=>contains(p,r))) {
      const size=20+Math.abs(area(paths[0]));if(size<score){score=size;best=f}
    }
  }
  return best;
}
function handle(p) {
  if(!active)return null;
  let nearest=12,key=null;
  for(const [j,r] of rings(active).entries()){
    for(let i=0;i<r.length-(shapeOf(active)==='area'?1:0);i++){
      const d=length(xy(r[i]),p);
      if(d<nearest){nearest=d;key={ring:j,index:i}}
    }
    for(let i=1;i<r.length;i++){
      const a=xy(r[i-1]),b=xy(r[i]),d=length(mid(a,b),p);
      if(length(a,b)>=28&&d<nearest){nearest=d;key={ring:j,index:i,insert:true}}
    }
  }
  return key;
}
function tap(p){
  if(tool!=='select') {
    const q=ll(p);
    try{checkPoint(q)}catch(error){note(error.message);return}
    if(tool==='area'&&draft.length>=3&&length(p,xy(draft[0]))<10){finish();return}
    if(!draft.length||!equal(draft.at(-1),q))draft.push(q);
    if(tool==='point')finish();else{tools();repaint()}
    return;
  }
  const f=hit(p);
  if(f===active&&f){panel(true);return}
  if(!discard())return;
  if(f)edit(f);else{clearEdit();panel(false)}
}
const pointers=new Map();let gesture;
const local=e=>{const r=map.getBoundingClientRect();return [e.clientX-r.left,e.clientY-r.top]};
map.onpointerdown=e=>{
  if(!layer||e.button!==0)return;
  map.focus({preventScroll:true});
  const p=local(e);map.setPointerCapture(e.pointerId);pointers.set(e.pointerId,p);
  if(pointers.size>1){gesture=null;return}
  const v=handle(p);
  gesture={start:p,v,moved:false};
  if(v&&!v.insert)pickVertex(v);
};
map.onpointermove=e=>{
  const p=local(e);$('position').textContent='WGS84   '+ll(p).map(n=>n.toFixed(6)).join(', ');
  if(!pointers.has(e.pointerId))return;
  const last=pointers.get(e.pointerId);
  if(pointers.size===2){
    const other=[...pointers].find(([id])=>id!==e.pointerId)[1];
    const center=mid(last,other),next=mid(p,other);
    zoom(length(p,other)/Math.max(1,length(last,other)),center);view.x+=next[0]-center[0];view.y+=next[1]-center[1];
  } else if(gesture && (gesture.moved||length(p,gesture.start)>4)) {
    const v=gesture.v;
    if(v){
      const pos=ll(p);
      try{checkPoint(pos)}catch(error){note(error.message);return}
      if(v.insert){rings(active)[v.ring].splice(v.index,0,pos);v.insert=false;vertex=v}
      moveVertex(pos);
    }else{view.x+=p[0]-last[0];view.y+=p[1]-last[1];repaint()}
    gesture.moved=true;
  }
  pointers.set(e.pointerId,p);
};
map.onpointerup=e=>{
  const g=gesture;gesture=null;pointers.delete(e.pointerId);
  if(!g||g.moved)return;
  if(!g.v)tap(local(e));else if(!g.v.insert)panel(true);
};
map.onpointercancel=e=>{pointers.delete(e.pointerId);gesture=null};
map.onwheel=e=>{e.preventDefault();zoom(Math.exp(-clamp(e.deltaY,-150,150)*.0025),local(e))};
window.addEventListener('keydown',e=>{
  if(!layer||e.target.matches('input,select,textarea')||e.isComposing)return;
  const k=e.key.toLowerCase();
  if((e.ctrlKey||e.metaKey)&&k==='z'){e.preventDefault();$(e.shiftKey?'redo':'undo').click()}
  else if(k==='escape'){if(tool!=='select'||discard()){clearEdit();panel(false)}}
  else if(k==='enter'&&e.target===map){if(tool!=='select')finish();else if(active)applyEdit()}
  else if(e.target===map){
    if(k==='+'||k==='=')zoom(1.5);if(k==='-')zoom(1/1.5);
    const dir={arrowup:[0,48],arrowdown:[0,-48],arrowleft:[48,0],arrowright:[-48,0]}[k];
    if(dir){e.preventDefault();view.x+=dir[0];view.y+=dir[1];repaint()}
  }
});
function complete(){
  if(!layer)return false;
  if(active || draft.length){note('请先保存要素，或取消编辑后再导出。');panel(!!active);return false}
  return true;
}
function printMap(){
  const canvas=document.createElement('canvas');canvas.width=3400;canvas.height=3100;
  render(canvas.getContext('2d'),canvas.width,canvas.height,overview(canvas.width,canvas.height,true),
    layer.features.filter(f=>!hidden.has(f.properties.kind)),{print:true,date:layer.snapshot.slice(0,10),route:route()});
  return canvas;
}
$('print').onclick=()=>{
  if(complete())printMap().toBlob(blob=>blob?download(blob,'江苏大学校园导览.png'):note('无法生成图片，请在桌面浏览器重试。'));
};
function serialize(data){
  const {features,...head}=data;
  head.license=base.license;head.attribution=base.attribution;
  return JSON.stringify(head).slice(0,-1)+',"features":[\n'+features.map(f=>JSON.stringify(f)).join(',\n')+'\n]}\n';
}
$('export').onclick=()=>{
  if(!complete())return;
  const text=serialize(validate(layer));
  download(new Blob([text],{type:'application/geo+json'}),'campus.geojson');
};
$('import').onclick=()=>$('file').click();
$('file').onchange=async()=>{
  const file=$('file').files[0];if(!file)return;
  try{
    if(file.size>4*1024*1024)throw Error('地图文件不能超过 4 MiB');
    const next=validate(JSON.parse(await file.text()));
    if(!discard() || (layer&&!confirm(`以 ${next.features.length} 个要素替换当前地图？可以撤销。`)))return;
    if(!base){base=next;layer=next;clearEdit();save()}else commit(next);
    hidden.clear();filter=null;$('query').value='';browse();fit();panel(false);note('底图已导入');
  }catch(error){note('导入失败，原图未改变：'+(error instanceof SyntaxError?'JSON 格式有误':error.message))}
  finally{$('file').value=''}
};
$('reset').onclick=()=>{
  if(base&&discard()&&confirm('恢复随附地图并覆盖本机草稿？可撤销。')){
    hidden.clear();commit(base);fit();panel(false);
  }
};
async function init(){
  tools();theme(matchMedia('(prefers-color-scheme:dark)').matches);
  new ResizeObserver(resize).observe(map);
  try{
    const local=JSON.parse($('data').textContent);
    const load=async path=>{const r=await fetch(path);if(!r.ok)throw Error('未找到随附底图');return r.json()};
    if(!local&&location.protocol==='file:')throw Error('请用离线版，或导入 campus.geojson');
    base=validate(local?.map??await load('../../androidApp/src/main/assets/campus.geojson'));
    layer=base;$('save').textContent='随附地图';
    try{
      const saved=localStorage.getItem(store);
      if(saved){
        const prev=validate(JSON.parse(saved));
        // A local building correction need not change the upstream OSM timestamp.
        const sameBase=prev.snapshot===base.snapshot && prev.revision===base.revision;
        if(sameBase||confirm('随附地图已更新。确定打开旧草稿以便备份；取消则查看新版地图。')){
          layer=prev;$('save').textContent='已恢复本机草稿';
        }
      }
    }catch(error){note('草稿不可用，已打开随附地图。请及时导出。')}
    clearEdit();fit();
    try{
      catalog=local?.lines??(await load('../bus-route-editor/ujs-campus-bus-catalog-smoothed.json')).lines;
      for(const l of catalog)$('route').add(new Option(l.lineNumber,l.lineId));
    }catch(error){note('校车参考线不可用，底图仍可编辑。')}
  }catch(error){$('save').textContent='请导入底图';$('summary').textContent=error.message;note(error.message)}
}
init();
