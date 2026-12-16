// Aurora design study. Classic script for local files, CommonJS for verification.
// The client remains the authority for colors. CSS uses #RRGGBBAA, Java uses AARRGGBB.
const AuroraTokens = (() => {
  const presets = {
    Factory: ['#16171D', '#5C6BC0', 0.42, 10],
    Glacier: ['#101722', '#80F1DC', 0.88, 8],
    Ember: ['#300D0D', '#656565', 1, 10],
    Orchid: ['#22163A', '#FFB6DB', 0.82, 6],
    Grove: ['#142B1C', '#FBC02D', 0.74, 4]
  };
  const stock = {
    MATERIAL_CANVAS: '#101116', MATERIAL_PANEL: '#16171D', MATERIAL_RAISED: '#1D1F27',
    MATERIAL_HOVER: '#242631', MATERIAL_PRESSED: '#1A1C24', MATERIAL_SUNKEN: '#0D0E13',
    MATERIAL_BORDER: '#24262F', MATERIAL_BORDER_STRONG: '#343743'
  };
  const fixed = {
    MATERIAL_TEXT: '#EDF1FB', MATERIAL_TEXT_SECONDARY: '#BEC5D6', MATERIAL_TEXT_MUTED: '#939DB4',
    STATUS_SUCCESS: '#7EE2B8', STATUS_WARNING: '#ECC36B', STATUS_ERROR: '#FF9A9A', STATUS_WORKING: '#8FB7FF',
    HUD_BACKDROP_TOP: '#16171D', HUD_BACKDROP_BOT: '#1D1F27'
  };
  const clamp = (x, a, b) => Math.min(b, Math.max(a, x));
  const byte = n => Math.round(n).toString(16).padStart(2, '0').toUpperCase();
  const channels = color => [1, 3, 5].map(i => parseInt(color.slice(i, i+2), 16) / 255);
  function contrast(a, b) {
    function light(c) {
      const [r,g,b] = channels(c).map(x => x <= .03928 ? x/12.92 : ((x+.055)/1.055)**2.4);
      return .2126*r + .7152*g + .0722*b + .05;
    }
    const x = light(a), y = light(b);
    return Math.max(x,y)/Math.min(x,y);
  }
  function hsl(c) {
    const [r,g,b] = channels(c), max = Math.max(r,g,b), min = Math.min(r,g,b);
    const d = max-min, l = (max+min)/2;
    if (!d) return [0,0,l];
    const h = max===r ? (g-b)/d+(g<b?6:0) : max===g ? (b-r)/d+2 : (r-g)/d+4;
    return [h/6, d/(1-Math.abs(2*l-1)), l];
  }
  function rgb(h,s,l) {
    const q = l<.5 ? l*(1+s) : l+s-l*s, p = 2*l-q;
    return '#' + [h+1/3,h,h-1/3].map(t => {
      t = (t+1)%1;
      const v = t<1/6 ? p+(q-p)*6*t : t<.5 ? q : t<2/3 ? p+(q-p)*(2/3-t)*6 : p;
      return byte(v*255);
    }).join('');
  }
  // Mirror UnifiedPalette.tintNeutrals. Never feed these results back to a picker.
  function neutrals(background) {
    const out = {...stock};
    if (background===stock.MATERIAL_PANEL) return out;
    const [h,s,l] = hsl(background);
    let target = Math.min(l,.28);
    while (target>.04 && contrast(rgb(h,s,target),fixed.MATERIAL_TEXT)<7) target-=.01;
    for (const [key, color] of Object.entries(stock)) {
      const window = ['MATERIAL_PANEL','MATERIAL_CANVAS'].includes(key);
      const raised = ['MATERIAL_RAISED','MATERIAL_HOVER','MATERIAL_PRESSED'].includes(key);
      const delta = hsl(color)[2]-hsl(stock.MATERIAL_PANEL)[2];
      out[key] = rgb(h,raised ? Math.min(s*.35,.10) : s,
        clamp(delta+(window ? target : Math.max(target,.07)),.02,.90));
    }
    return out;
  }
  function lift(color, surfaces, min) {
    let [h,s,l] = hsl(color);
    for (let i=0; i<100 && surfaces.some(c => contrast(color,c)<min); i++) {
      l = clamp(l+.01,.02,.98);
      color = rgb(h,s,l);
    }
    return color;
  }
  // Exact strong/pressed pair and label from UnifiedPalette.accent in Dark mode.
  function actions(base) {
    const [h,s,l] = hsl(base);
    let level = clamp(l,.34,.62), strong = rgb(h,s,level);
    let on = contrast(strong,'#FFFFFF')>=4.5 ? '#FFFFFF' : '#101116';
    while (contrast(strong,on)<4.5 && level>.10) {
      level=Math.max(.10,level-.05);
      strong=rgb(h,s,level);
      on='#FFFFFF';
    }
    function readable(v) {
      v=clamp(v,.05,.95);
      let color=rgb(h,s,v);
      for (let i=0; i<100 && contrast(color,on)<4.5; i++) {
        v=clamp(v+(on==='#FFFFFF'?-.005:.005),.02,.98);
        color=rgb(h,s,v);
      }
      return color;
    }
    if (strong===base) {
      level+=on==='#FFFFFF'?-.02:.02;
      strong=readable(level);
    }
    const marker=lift(base,[stock.MATERIAL_RAISED],3);
    return {
      ACCENT:base, ACTION_STRONG:strong, ON_ACTION:on, ACCENT_MARKER:marker,
      ACTION_HOVER:readable(level+(on==='#FFFFFF'?-.03:.05)),
      ACTION_PRESSED:readable(level+(on==='#FFFFFF'?-.07:.02)),
      SELECTION_SOFT:base+'24', ACCENT_OUTLINE:marker+'8C'
    };
  }
  // Opaque sRGB facets. The user's opacity remains exclusive to WINDOW_FILL.
  function facets(c) {
    function mix(a,b,t) {
      const target=channels(b);
      return '#'+channels(a).map((v,i)=>byte(255*(v+(target[i]-v)*t))).join('');
    }
    const face=c.MATERIAL_PANEL, light=c.MATERIAL_TEXT, accent=c.CUE;
    const stone=mix(face,accent,.16);
    const action=c.ACTION_STRONG;
    return {
      RIM_LIGHT:mix(stone,light,.36), RIM_SIDE:mix(stone,light,.16),
      RIM_RETURN:mix(stone,face,.35), RIM_SHADE:mix(face,'#000000',.52),
      CUT_LIGHT:mix(accent,'#FFFFFF',.68), CUT_BODY:accent,
      CUT_SIDE:mix(face,accent,.61), CUT_SHADE:mix(face,accent,.29),
      LIP_LIGHT:mix(action,'#FFFFFF',.53), LIP_SIDE:mix(action,'#FFFFFF',.22),
      LIP_RETURN:mix(action,'#000000',.24), LIP_SHADE:mix(action,'#000000',.43)
    };
  }
  function palette(inputs) {
    const {themeEnabled, theme} = inputs;
    function hex(argb) {
      if (Number.isInteger(argb)) return '#'+(argb & 0xffffff).toString(16).padStart(6,'0').toUpperCase();
      if (!/^#[0-9a-f]{6}$/i.test(argb)) throw Error('Expected #RRGGBB or packed ARGB');
      return argb.toUpperCase();
    }
    const zeroAlpha=Number.isInteger(theme.accent) && (theme.accent>>>24)===0;
    const accent = themeEnabled && !zeroAlpha ? hex(theme.accent) : '#EB0029';
    const bg = themeEnabled ? hex(theme.background) : stock.MATERIAL_PANEL;
    const colors = {...neutrals(bg), ...fixed, ...actions(accent)};
    const [h,s]=hsl(accent);
    colors.OVERLAY_DIM=themeEnabled ? rgb(h,s*.22,.045)+'99' : '#0A0B0D99';
    colors.ON_ACCENT=colors.ON_ACTION;
    const opacity = Number.isNaN(theme.backgroundOpacity) ? 1 : clamp(theme.backgroundOpacity,0,1);
    colors.WINDOW_FILL=colors.MATERIAL_PANEL+byte(Math.fround(Math.fround(opacity)*255));
    // Proposed accessibility roles. Check solid faces, never infer the scene from picker RGB.
    const faces=[colors.MATERIAL_PANEL,colors.MATERIAL_RAISED,colors.MATERIAL_SUNKEN,
                 colors.MATERIAL_PRESSED,colors.MATERIAL_CANVAS];
    colors.CUE=lift(colors.ACCENT_MARKER,faces,3);
    colors.LINK=lift(colors.ACCENT,faces,4.5);
    colors.FOCUS=lift(colors.CUE,[...faces, fixed.HUD_BACKDROP_TOP],3);
    colors.EDGE=lift(colors.MATERIAL_BORDER_STRONG,faces,3);
    colors.QUIET=lift(colors.MATERIAL_TEXT_MUTED,faces,4.5);
    colors.SECONDARY=lift(colors.MATERIAL_TEXT_SECONDARY,faces,4.5);
    for (const state of ['SUCCESS','ERROR','WARNING','WORKING']) {
      colors['MESSAGE_'+state]=lift(colors['STATUS_'+state],faces,4.5);
    }
    return {...colors,...facets(colors)};
  }

  // Style properties point to roles. The unit belongs to the host, never to an RGB choice.
  const metrics = {
    'space.hair':1, 'space.tight':2, 'space.xs':4, 'space.sm':8, 'space.md':12, 'space.lg':16, 'space.xl':24,
    'bezel.frame':2, 'bezel.fold':5, 'bezel.span':64, 'bezel.maxShare':.38, 'bezel.action':1.5, 'bezel.tab':3,
    'stroke.rule':1, 'stroke.focus':2, 'stroke.casing':1, 'stroke.guide':1,
    'radius.frame':0, 'radius.control':0, 'radius.round':'half-height',
    'size.hit':24, 'size.icon':14, 'size.symbol':20, 'size.handle':6, 'size.track':32, 'size.switch':16,
    'size.thumb':12, 'size.rail':4, 'size.row':34, 'size.header':28, 'size.tile':104,
    'size.switchColumn':40, 'size.gridColumns':4, 'size.gridGap':6, 'size.listLines':2,
    'size.windowWidth':460, 'size.windowHeight':308, 'size.previewShare':.45, 'size.tick':4,
    'time.direct':0, 'time.switch':110, 'time.reveal':140, 'time.feedback':1500,
    'layout.alignLabel':'start', 'layout.alignTile':'center', 'layout.alignValue':'end',
    'layout.longText':'whole-word wrap, then bounded ellipsis', 'layout.numeric':'tabular',
    'layer.world':0, 'layer.glass':1, 'layer.dim':2, 'layer.content':3, 'layer.popup':4, 'layer.notice':5
  };
  const types = {
    'type.brand':{scale:1.8,weight:600}, 'type.title':{scale:1.35,weight:600},
    'type.heading':{scale:1.15,weight:600}, 'type.body':{scale:1,weight:500},
    'type.action':{scale:1,weight:600}, 'type.help':{scale:1,weight:400,lineHeight:1.25},
    'type.value':{scale:1,weight:500,digits:'tabular'}, 'type.metric':{scale:1.8,weight:600,digits:'tabular'}
  };
  const authored = {
    'asset.font':'Configured face and weight, scaled by Text Size where supported',
    'asset.mark':'Original Aurora wave artwork', 'asset.world':'Original terrain, game image or clip',
    'asset.identity':'Account skin or privacy placeholder', 'asset.item':'Game-owned item or effect',
    'asset.pack':'Pack thumbnail or missing image', 'asset.crosshair':'Configured RGBA and blending',
    'asset.waypoint':'Waypoint color, shape and visibility', 'asset.hud':'Module override or HudText policy',
    'asset.picker':'Exact selected RGBA, with alpha only when supported', 'asset.mask':'Opaque export mask',
    'asset.chart':'Series identity plus marker shape and label', 'asset.text':'Player message formatting after masking'
  };
  const primary = {fill:'ACTION_STRONG',text:'ON_ACTION',icon:'ON_ACTION',pressed:'ACTION_PRESSED'};
  const control = {fill:'MATERIAL_RAISED',text:'MATERIAL_TEXT',edge:'EDGE',pressed:'MATERIAL_PRESSED',
                   type:'type.action',inset:'space.sm',radius:'radius.control',hit:'size.hit'};
  const recipes = {
    typography:{family:'asset.font',body:'type.body',label:'layout.alignLabel',value:'layout.alignValue',overflow:'layout.longText'},
    modal:{scrim:'OVERLAY_DIM',z:'layer.dim',surface:'MATERIAL_PANEL',title:'type.title',body:'type.body'},
    container:{panel:'MATERIAL_PANEL',underlay:'MATERIAL_CANVAS',z:'layer.content',inset:'space.md',gap:'space.sm'},
    grid:{columns:'size.gridColumns',gutter:'size.gridGap',align:'layout.alignTile'},
    list:{lines:'size.listLines',switchColumn:'size.switchColumn',inset:'space.sm',row:'size.row'},
    frameBezel:{width:'bezel.frame',depth:'bezel.fold',span:'bezel.span',maxShare:'bezel.maxShare',top:'RIM_LIGHT',left:'RIM_SIDE',
                right:'RIM_RETURN',bottom:'RIM_SHADE',glint:'CUT_LIGHT',facet:'CUT_BODY',turn:'CUT_SIDE',shadow:'CUT_SHADE'},
    tabBezel:{height:'bezel.tab',glint:'CUT_LIGHT',facet:'CUT_BODY',turn:'CUT_SIDE'},
    actionBezel:{width:'bezel.action',top:'LIP_LIGHT',left:'LIP_SIDE',right:'LIP_RETURN',bottom:'LIP_SHADE'},
    window:{fill:'WINDOW_FILL',fallback:'MATERIAL_PANEL',edge:'MATERIAL_BORDER_STRONG',radius:'radius.frame',
            padding:'space.md',width:'size.windowWidth',height:'size.windowHeight',blur:'effect.blur',z:'layer.glass'},
    pane:{fill:'MATERIAL_PANEL',edge:'MATERIAL_BORDER',gap:'space.sm',padding:'space.md'},
    toolbar:{text:'MATERIAL_TEXT',height:'size.header',gap:'space.sm',divider:'MATERIAL_BORDER_STRONG'},
    rule:{line:'MATERIAL_BORDER_STRONG',width:'stroke.rule'}, separator:{line:'EDGE',width:'stroke.rule'},
    brand:{art:'asset.mark',text:'MATERIAL_TEXT',type:'type.brand',gap:'space.sm'},
    title:{text:'MATERIAL_TEXT',type:'type.title'}, heading:{text:'MATERIAL_TEXT',type:'type.heading'},
    body:{text:'MATERIAL_TEXT',type:'type.body'}, help:{text:'SECONDARY',type:'type.help'},
    quiet:{text:'QUIET',type:'type.help'}, value:{text:'MATERIAL_TEXT',type:'type.value'},
    metric:{text:'MATERIAL_TEXT',type:'type.metric'}, link:{text:'LINK',underline:'stroke.rule',type:'type.action'},
    icon:{ink:'MATERIAL_TEXT',size:'size.icon'}, glyph:{ink:'MATERIAL_TEXT',size:'size.symbol'},
    button:control, primary:{...control,...primary}, danger:{...control,text:'MESSAGE_ERROR',icon:'MESSAGE_ERROR'},
    iconButton:{...control,icon:'MATERIAL_TEXT',size:'size.icon'}, close:{icon:'MATERIAL_TEXT',hit:'size.hit'},
    tab:{text:'SECONDARY',selectedText:'MATERIAL_TEXT',indicator:'CUE',type:'type.action',hit:'size.hit',line:'stroke.focus'},
    segment:{...control,well:'MATERIAL_SUNKEN',selected:'ACTION_STRONG',selectedText:'ON_ACTION'},
    row:{text:'MATERIAL_TEXT',detail:'SECONDARY',icon:'MATERIAL_TEXT',divider:'MATERIAL_BORDER_STRONG',
         minHeight:'size.row',padding:'space.sm',gap:'space.sm'},
    tile:{fill:'MATERIAL_RAISED',text:'MATERIAL_TEXT',icon:'MATERIAL_TEXT',size:'size.tile',
          gap:'space.xs',radius:'radius.control',type:'type.action'},
    toggle:{on:'ACTION_STRONG',onThumb:'ON_ACCENT',off:'MATERIAL_SUNKEN',offThumb:'MATERIAL_TEXT',
            edge:'EDGE',width:'size.track',height:'size.switch',thumb:'size.thumb',hit:'size.hit',
            inset:'space.tight',radius:'radius.round',duration:'time.switch'},
    slider:{rail:'MATERIAL_SUNKEN',progress:'CUE',thumb:'MATERIAL_TEXT',casing:'HUD_BACKDROP_TOP',
            height:'size.rail',knob:'size.thumb',hit:'size.hit',value:'type.value'},
    field:{...control,fill:'MATERIAL_SUNKEN',placeholder:'QUIET',caret:'CUE',selection:'ACTION_STRONG',
           selectionText:'ON_ACTION',type:'type.body',error:'MESSAGE_ERROR'},
    select:{...control,arrow:'MATERIAL_TEXT',openEdge:'FOCUS'}, popover:{fill:'MATERIAL_PANEL',edge:'EDGE',
            padding:'space.sm',text:'MATERIAL_TEXT',z:'layer.popup',duration:'time.reveal'},
    accordion:{...control,arrow:'SECONDARY',type:'type.heading'}, key:{...control,type:'type.value',listening:'FOCUS'},
    scroll:{track:'MATERIAL_SUNKEN',thumb:'EDGE',hit:'size.hit',width:'size.rail'},
    swatch:{value:'asset.picker',edge:'EDGE',hit:'size.hit',matte:'MATERIAL_SUNKEN'},
    canvas:{cell:'asset.picker',grid:'EDGE',cursor:'FOCUS',casing:'HUD_BACKDROP_TOP',well:'MATERIAL_SUNKEN'},
    focus:{outer:'FOCUS',inner:'HUD_BACKDROP_TOP',width:'stroke.focus',gap:'space.tight',casing:'stroke.casing'},
    pressed:{offset:'space.hair',duration:'time.direct'},
    hover:{ink:'MATERIAL_TEXT',underline:'stroke.rule'}, disabled:{text:'QUIET',icon:'QUIET',reason:'SECONDARY'},
    selected:{check:'CUE',label:'LINK',line:'stroke.focus'}, invalid:{edge:'MESSAGE_ERROR',reason:'MESSAGE_ERROR'},
    busy:{icon:'MESSAGE_WORKING',text:'MATERIAL_TEXT',rail:'MATERIAL_SUNKEN',progress:'CUE'},
    success:{text:'MESSAGE_SUCCESS',icon:'MESSAGE_SUCCESS'}, warning:{icon:'MESSAGE_WARNING',text:'MESSAGE_WARNING'},
    notice:{fill:'MATERIAL_PANEL',text:'MATERIAL_TEXT',z:'layer.notice',duration:'time.feedback',padding:'space.sm'},
    drag:{edge:'CUE',handle:'MATERIAL_TEXT',target:'FOCUS',casing:'HUD_BACKDROP_TOP',width:'stroke.focus'},
    world:{image:'asset.world',z:'layer.world'}, account:{...control,portrait:'asset.identity'},
    preview:{image:'asset.world',edge:'MATERIAL_BORDER_STRONG',share:'size.previewShare',well:'MATERIAL_SUNKEN'},
    reticle:{ink:'asset.crosshair',sample:'asset.world'}, module:{content:'asset.hud',top:'HUD_BACKDROP_TOP',bottom:'HUD_BACKDROP_BOT'},
    overlay:{fill:'HUD_BACKDROP_TOP',text:'MATERIAL_TEXT',icon:'MATERIAL_TEXT',gap:'space.xs'},
    guide:{line:'FOCUS',back:'HUD_BACKDROP_TOP',width:'stroke.guide'},
    handle:{fill:'FOCUS',outline:'HUD_BACKDROP_TOP',size:'size.handle',hit:'size.hit'},
    pin:{fill:'asset.waypoint',casing:'HUD_BACKDROP_TOP',selected:'FOCUS',hit:'size.hit'},
    item:{content:'asset.item',well:'MATERIAL_SUNKEN'}, chat:{text:'asset.text',back:'HUD_BACKDROP_TOP'},
    pack:{image:'asset.pack',well:'MATERIAL_SUNKEN'}, mask:{content:'asset.mask',selection:'FOCUS',handle:'MATERIAL_TEXT'},
    range:{rail:'MATERIAL_SUNKEN',inside:'SELECTION_SOFT',outline:'CUE',ticks:'EDGE',tickSize:'size.tick',head:'MATERIAL_TEXT'},
    plate:{fill:'MATERIAL_PANEL',text:'MATERIAL_TEXT',ink:'CUE',padding:'space.xs'},
    colorField:{fill:'MATERIAL_SUNKEN',value:'asset.picker',hex:'MATERIAL_TEXT',caret:'CUE',type:'type.value',edge:'EDGE'},
    readout:{content:'asset.hud',digits:'type.value',align:'layout.alignValue',shadow:'HUD_BACKDROP_TOP'},
    legend:{key:'asset.chart',text:'SECONDARY',value:'type.value',gap:'space.xs'},
    marker:{ink:'MESSAGE_WARNING',outline:'HUD_BACKDROP_TOP',hit:'size.hit'},
    chart:{primary:'CUE',series:'asset.chart',grid:'MATERIAL_BORDER_STRONG',axis:'SECONDARY',point:'CUE',
           selected:'MATERIAL_TEXT',casing:'HUD_BACKDROP_TOP',line:'stroke.focus',digits:'type.value'}
  };
  const states = {
    rest:'base', hover:'hover', focusVisible:'focus', active:'pressed',
    disabled:'disabled', selected:'selected', dragging:'drag', invalid:'invalid', pending:'busy', saved:'success',
    caution:'warning', error:'invalid', armed:'danger', noResults:'help', unavailable:'disabled'
  };
  // Each word defines one named part. Grouping here prevents copy-pasting values into screen definitions.
  function parts(groups) {
    const result={};
    for (const [recipe,names] of Object.entries(groups)) {
      if (!recipes[recipe]) throw Error('Unknown recipe '+recipe);
      for (const name of names.split(' ')) {
        if (result[name]) throw Error('Duplicate part '+name);
        result[name]=recipe;
      }
    }
    return result;
  }
  const shared = parts({
    modal:'confirmation', typography:'typography', container:'content', grid:'gridLayout', list:'listLayout',
    frameBezel:'frameRim', tabBezel:'activeTabRim', actionBezel:'primaryRim',
    window:'frame', pane:'section', toolbar:'header footer', rule:'divider', separator:'controlBoundary',
    brand:'wordmark', title:'title', heading:'group', body:'label', help:'description emptyText reason',
    value:'number', quiet:'timestamp', icon:'symbol', button:'cancel back reset', primary:'done apply confirm',
    iconButton:'clear resetValue', close:'close', field:'search input', select:'dropdown', popover:'tooltip menu dialog',
    row:'option', tab:'navigation', segment:'choice', toggle:'switch', slider:'adjustment', accordion:'expander',
    key:'binding', scroll:'scrollbar', swatch:'color', canvas:'picker', focus:'ring', notice:'toast',
    drag:'dropTarget', busy:'progress', warning:'caution', success:'completed', invalid:'error', disabled:'unavailable',
    danger:'delete', link:'more', selected:'selected', hover:'hover', pressed:'pressed'
  });
  const screens = {
    title:parts({world:'panorama',brand:'logo',tab:'singleplayer multiplayer realms',selected:'currentMode',
      button:'auroraSettings minecraftOptions mods quit',iconButton:'fullscreen',account:'player',
      popover:'accountMenu',quiet:'version legal',plate:'readabilityPlate'}),
    features:parts({tab:'features settings',field:'query',segment:'layout',icon:'searchIcon chevron',
      row:'feature settingsResult match',glyph:'featureIcon',heading:'name',help:'purpose path',separator:'switchDivider',
      toggle:'enabled',link:'openDetails clearSearch',drag:'reorder',button:'profiles earlier later'}),
    grid:parts({tile:'card',glyph:'featureIcon',heading:'name',icon:'detailCue',toggle:'enabled',
      focus:'activeCard',drag:'handle insertLine',button:'earlier later',help:'arrangeHint'}),
    compact:parts({button:'parent smaller larger',select:'page',value:'menuSize',segment:'textSize',toggle:'reducedMotion',
      iconButton:'restoreSize',help:'effectiveSize',tab:'general appearance worldHud performance tools'}),
    crosshair:parts({select:'style',slider:'size thickness gap alpha',value:'sizeValue thicknessValue gapValue hex',
      swatch:'color',toggle:'blending',preview:'scene',reticle:'normal inReach',segment:'terrain magnification',
      accordion:'attackIndicator reachIndicator',canvas:'pixels',field:'width height',button:'erase undo playOnce'}),
    profiles:parts({primary:'create',segment:'controlsScope',row:'profile',glyph:'profileIcon',heading:'name',
      help:'ruleCount scopeHint',selected:'active',button:'switchProfile duplicate bindServer openFolder',
      iconButton:'edit',field:'rename servers iconSearch',key:'hotkey',tile:'iconChoice',danger:'deleteProfile'}),
    hud:parts({world:'world',toolbar:'editingTools',iconButton:'undo redo',button:'settings resetPositions smaller larger',
      module:'readout armor potion inventory keystrokes score ping nowPlaying alert minimap vanillaHud',
      readout:'coordinates duration cps fps reach health sprint sneak totemCounter durability',item:'itemSlot',key:'keycap',
      overlay:'hint moduleLabel',guide:'alignment',drag:'selection',handle:'corner',pane:'inspector',
      field:'x y',value:'scale',toggle:'visible locked',row:'moduleSettings moduleList',danger:'disableFeature',
      chat:'chatMessage',reticle:'crosshair'}),
    map:parts({world:'terrain',toolbar:'mapTools',select:'dimension',field:'coordinates name position group description',
      button:'go player waypoints settings edit copy addAtCenter pan stop',iconButton:'zoomIn zoomOut',
      pin:'waypoint destination playerMarker',overlay:'mapLabel compass distancePlate',pane:'inspector',
      title:'place',value:'distance xyz',primary:'navigate saveAndNavigate',swatch:'markerColor',toggle:'visible',
      row:'savedPoint archive',danger:'deleteWaypoint',warning:'hiddenGroup'}),
    memory:parts({world:'footage',button:'leave setIn setOut addMarker options preview pause resume restart',
      toolbar:'transport',tab:'camera look edit export',iconButton:'play step undo redo zoom',
      value:'current total duration speed',range:'timeline selection',handle:'inPoint outPoint',marker:'bookmark',
      primary:'saveRange exportRange saveClip',row:'clip player marker',field:'name timecode',select:'quality format resolution frameRate sky cameraMode target interpolation',
      toggle:'audio interface',slider:'playbackSpeed',busy:'loading encoding download',warning:'unsaved incompatible',
      danger:'discard clearKeys deleteClip',popover:'confirmLeave ffmpeg markerPicker',key:'timeKey speedKey',preview:'thumbnail',
      icon:'audioState captureState'}),
    pulsar:parts({tab:'overview reach aim jumpResets history settings',pane:'captureStrip',icon:'captureStatus',
      button:'enable start stop filterClear report',select:'range opponent outcome coverage',metric:'headline',
      value:'denominator averageReach combo criticalHits',chart:'trend scatter distribution',legend:'legend grade attackKey',popover:'pointDetail',
      primary:'review',row:'recording exchange',help:'scope missingSamples',warning:'partial',danger:'deleteRecording'}),
    settings:parts({row:'setting searchResult item effect sound particle',key:'capture',warning:'conflict portability',
      slider:'volume threshold opacity blur',select:'font weight',preview:'sample',colorField:'colorHex channel',field:'filterText',swatch:'before after background accent',
      canvas:'spectrum',toggle:'themeEnabled',button:'revert'}),
    tools:parts({row:'server packResult file diagnostics',preview:'screenshot',mask:'redaction',handle:'cropCorner',
      drag:'selectedPack insertion',pack:'thumbnail',button:'copy crop redact retry install openFolder importLegacy',
      primary:'saveCopy',notice:'savedFile',field:'rename searchPacks',key:'shortcut',icon:'folder',
      value:'latency dimensions fileSize',help:'version compatibility folderPath',warning:'crash recovery',busy:'packDownload scan',popover:'supportDialog'})
  };
  // The grid shares the feature header and search, including changes to their aliases.
  for (const key of ['features','settings','profiles','query','layout','searchIcon','clearSearch']) {
    screens.grid[key]=screens.features[key];
  }
  function resolve(inputs) {
    inputs={themeEnabled:inputs.themeEnabled, reducedMotion:Boolean(inputs.reducedMotion), theme:{...inputs.theme}};
    const colors=palette(inputs);
    const values={...colors,...metrics,...types,...authored, 'effect.blur':clamp(Math.round(inputs.theme.blurRadius),0,10)};
    if (inputs.reducedMotion) values['time.switch']=values['time.reveal']=0;
    const components={};
    for (const [name,styles] of Object.entries(recipes)) {
      components[name]={};
      for (const [part,role] of Object.entries(styles)) {
        if (!Object.hasOwn(values,role)) throw Error(name+'.'+part+' points to '+role);
        components[name][part]=values[role];
      }
    }
    return {version:1,inputs,values,recipes,components,states,shared,screens};
  }
  function example(name) {
    const [background,accent,backgroundOpacity,blurRadius]=presets[name];
    return {themeEnabled:true,reducedMotion:false,theme:{mode:'DARK',background,accent,backgroundOpacity,blurRadius}};
  }
  return {resolve,example,presets,contrast};
})();
if (typeof module !== 'undefined' && module.exports) {
  module.exports=AuroraTokens;
  if (require.main===module) {
    const input=AuroraTokens.example(process.argv[2] || 'Factory');
    console.log(JSON.stringify(AuroraTokens.resolve(input),null,2));
  }
}
