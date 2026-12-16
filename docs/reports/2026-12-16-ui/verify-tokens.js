// Run with Node. Pass --write to refresh the review snapshot after a deliberate design change.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {resolve,example,presets,contrast} = require('./tokens.js');
const defaults = require('../../../adapters/shared/src/client/resources/assets/aurora/defaults/3.2.0.json');
const snapshot = resolve(example('Factory'));
assert.deepEqual(snapshot.values, resolve(defaults).values, 'Bundled defaults changed');
const graph = [snapshot.shared,...Object.values(snapshot.screens)];
const used = new Set(graph.flatMap(parts=>Object.values(parts)));
assert.deepEqual(used,new Set(Object.keys(snapshot.recipes)));
for (const [state,recipe] of Object.entries(snapshot.states)) {
  if (state !== 'rest') assert.ok(used.has(recipe), state);
}
for (const [group,part] of Object.entries(snapshot.screens)) {
  assert.ok(Object.keys(part).length,group);
  if (!['settings','tools'].includes(group)) assert.ok(fs.existsSync(path.join(__dirname,group+'.png')));
}
const faces=['MATERIAL_PANEL','MATERIAL_RAISED','MATERIAL_PRESSED','MATERIAL_SUNKEN','MATERIAL_CANVAS'];
function check(input) {
  const token=resolve(input);
  const v=token.values;
  assert.equal(token.components.toggle.on,token.components.primary.fill);
  assert.equal(token.components.toggle.onThumb,token.components.primary.text);
  assert.equal(token.components.segment.selectedText,token.components.primary.text);
  assert.equal(token.components.chart.primary,token.components.tab.indicator);
  const {frameBezel:frame,tabBezel:tab,actionBezel:action}=token.components;
  assert.equal(tab.facet,token.components.tab.indicator);
  for(const edge of [frame,tab,action]) assert.equal(edge.split,.5);
  for(const width of [frame.width,tab.height,action.width]) assert.ok(width>0 && width<=2);
  for(const rim of [frame,action]) {
    const inner=[rim.innerTop,rim.innerLeft,rim.innerRight,rim.innerBottom];
    assert.deepEqual(inner,rim===frame ? [rim.bottom,rim.right,rim.left,rim.top] :
      [rim.left,rim.top,rim.bottom,rim.right]);
  }
  for(const planes of [[frame.top,frame.left,frame.right,frame.bottom],
                       [tab.highlight,tab.facet],
                       [action.top,action.left,v.ACTION_STRONG,action.right,action.bottom]]) {
    for(const fill of planes) assert.match(fill,/^#[0-9A-F]{6}$/);
    for(let i=1;i<planes.length;i++) {
      assert.ok(contrast(planes[i-1],'#000000')>=contrast(planes[i],'#000000'),planes.join(' '));
    }
  }
  assert.equal(v.WINDOW_FILL.slice(0,7),v.MATERIAL_PANEL);
  for (const action of ['ACTION_STRONG','ACTION_PRESSED','ACTION_HOVER']) {
    assert.ok(contrast(v[action],v.ON_ACTION)>=4.5,action);
  }
  for (const face of faces) {
    for (const key of ['CUE','EDGE','FOCUS']) assert.ok(contrast(v[key],v[face])>=3,key+' on '+face);
    for (const key of ['MATERIAL_TEXT','LINK','SECONDARY','QUIET','MESSAGE_WARNING','MESSAGE_ERROR','MESSAGE_WORKING','MESSAGE_SUCCESS']) {
      assert.ok(contrast(v[key],v[face])>=4.5,key+' on '+face);
    }
  }
  return token;
}
for (const name of Object.keys(presets)) check(example(name));
const picks = example('Glacier');
const original = check(picks);
picks.themeEnabled=false;
assert.equal(check(picks).values.ACCENT,'#EB0029');
picks.themeEnabled=true;
assert.deepEqual(check(picks),original);
picks.reducedMotion=true;
assert.equal(check(picks).values['time.reveal'],0);
picks.reducedMotion=false;
picks.theme.backgroundOpacity=0;
const clear=check(picks).values;
assert.equal(clear.WINDOW_FILL,'#10172200');
picks.theme.backgroundOpacity=1;
const solid=check(picks).values;
assert.equal(solid.WINDOW_FILL,'#101722FF');
assert.deepEqual({...clear,WINDOW_FILL:solid.WINDOW_FILL},solid);
picks.theme.accent='#010101';
const changed=check(picks).values;
for(const key of Object.keys(solid).filter(k=>/^(MATERIAL_|STATUS_|HUD_|WINDOW_)/.test(k))) {
  assert.equal(changed[key],solid[key],key);
}
picks.theme.background='#FFFFFF';
const white=check(picks).values;
for(const key of ['ACCENT','ACTION_STRONG','ON_ACTION','STATUS_WARNING']) assert.equal(white[key],changed[key]);
for(const key of Object.keys(white).filter(k=>k.startsWith('LIP_'))) assert.equal(white[key],changed[key]);
assert.notEqual(white.MATERIAL_PANEL,'#FFFFFF');
assert.equal(picks.theme.background,'#FFFFFF');
picks.theme.accent=0;
assert.equal(check(picks).values.ACCENT,'#EB0029');
let seed=123;
function randomColor() {
  seed=(Math.imul(seed,1664525)+1013904223)>>>0;
  return seed|0xff000000;
}
for(let i=0;i<1024;i++) {
  picks.theme.background=randomColor();
  picks.theme.accent=randomColor();
  check(picks);
}
const file=path.join(__dirname,'tokens.json');
if (process.argv.includes('--write')) fs.writeFileSync(file,JSON.stringify(snapshot,null,2)+'\n');
assert.deepEqual(JSON.parse(fs.readFileSync(file,'utf8')),snapshot,'Stale factory export');
console.log('Passed theme, contrast, alias and snapshot checks for',used.size,'recipes and',
  graph.reduce((n,parts)=>n+Object.keys(parts).length,0),'named parts.');
