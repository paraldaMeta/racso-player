'use strict'
const {test}=require('node:test')
const assert=require('node:assert/strict')
const {readFileSync}=require('node:fs')
const {EventEmitter}=require('node:events')
const {pathToFileURL}=require('node:url')
const path=require('node:path')
const {shortcut,displayTracker,projectMatches,frameCount}=require('../policy')
const bool=[false,true]
let seed=1300
const draw=n=>((seed=(Math.imul(seed,1664525)+1013904223)>>>0)%n)
// Run real handlers with a fake Electron lifecycle and deterministic timers.
function load(name,exports,extra={}) {
  const app=Object.assign(new EventEmitter(),{setName(){},commandLine:{appendSwitch(){}},
    getPath:()=>'/home/test',requestSingleInstanceLock:()=>false,quit(){}})
  const dir=path.dirname(require.resolve('../main'))
  const timers=new Map()
  const scope={Buffer,URL,app,console,__dirname:dir,module:{},process,
    setTimeout(fn){timers.set(fn,fn);return fn},clearTimeout:f=>timers.delete(f),
    require(id){
      if(id==='electron')return {app,screen:{}}
      if(['./editor-main','./studio','./ai-control','./threert'].includes(id))return {}
      if(id==='./policy')return require('../policy')
      return extra[id]||require(id)
    }}
  const api=require('node:vm').runInNewContext(readFileSync(dir+'/'+name+'.js','utf8')+'\n;({'+exports+'})',scope)
  return Object.assign(api,{timers,app})
}
test('keyboard routing across focus, modifier, Escape and fullscreen combinations',()=>{
 for(const meta of bool)for(const control of bool)for(const shift of bool)for(const alt of bool)
 for(const bar of bool)for(const fs of bool)for(const html of bool)
 for(const type of ['keyUp','keyDown'])for(const code of ['Escape','KeyT','KeyW','KeyR','KeyO','Enter','NumpadEnter']){
  const key=shortcut({code,key:code,type,meta,control,shift,alt},bar,fs,html)
  if(type==='keyUp'||control||shift||alt)assert.equal(key,undefined)
  else if(meta)assert.equal(key,code)
  else assert.equal(key,code!=='Escape'?undefined:bar?'CloseBar':fs&&!html?'ExitFullscreen':undefined)
 }
})
test('display changes update exactly once, stable moves do nothing',()=>{
 for(let word=0;word<3**8;word++){
  let n=0,previous=0,want=0,track=displayTracker(0,()=>n++)
  for(let i=0;i<8;i++){
   const id=Math.floor(word/3**i)%3
   if(previous!==id)want++
   track(id);assert.equal(n,want);previous=id
  }
 }
})
test('history is bounded, unique, stable on revalidation and protocol filtered',()=>{
 const m=load('main','sanitizeRecents,validateWebUrl')
 for(let i=0;i<1000;i++){
  const rows=Array.from({length:draw(35)},()=>({type:draw(3)?'url':'file',target:['https://a.org/','http://b.co','a.html','b.htm','javascript:1','data:,','file:///a',null,'a.txt','c.HTM','d.html','e.html','f.html'][draw(13)]}))
  const out=m.sanitizeRecents(rows)
  assert.ok(out.length<=6);assert.equal(new Set(out.map(x=>x.type+x.target)).size,out.length)
  assert.deepEqual(m.sanitizeRecents(out),out)
  for(const x of out)assert.match(x.target,x.type==='url'?/^https?:/:/\.html?$/i)
 }
})
test('HTML paths round-trip with spaces, CJK, reserved characters and mixed case',()=>{
 const m=load('main','validateLocalHtmlPath',{ 'node:fs':{statSync:()=>({isFile:()=>true})}})
 for(const ext of ['HTML','htm','HTML.js','HtMl','pdf','png','zip'])for(const sym of ['空 格','#','?','%','🐈','&']){
  const file='/tmp/a'+sym+'.'+ext
  const result=m.validateLocalHtmlPath(pathToFileURL(file).href)
  assert.equal(result.ok,/^html?$/i.test(ext))
  if(result.ok)assert.equal(result.filePath,file)
 }
})
test('re-entering the HUD during a fade always cancels collapse',()=>{
 const m=load('main',`pollTopEdgeHover,fadeOutAndCollapseHud,init(y){
  appMode='playing';hudVisible=true
  mainWindow={isDestroyed:()=>false,isVisible:()=>true,isMinimized:()=>false,getContentBounds:()=>({x:0,y:0,width:800})}
  hudView={webContents:{isDestroyed:()=>false,send(){}},setBounds(){},setVisible(){}}
  mainWindow.contentView={children:[hudView]};mainWindow.getContentSize=()=>[800,600]
  screen.getCursorScreenPoint=()=>({x:5,y})
 },visible:()=>hudVisible`)
 for(let y=-6;y<=64;y++){
  m.init(y);m.fadeOutAndCollapseHud();m.pollTopEdgeHover()
  assert.equal(m.timers.size,0);assert.ok(m.visible())
 }
})
test('ThreeRT identity, sibling directories and reported history',()=>{
 for(let i=0;i<1000;i++){
  const dir='/tmp/场景 '+draw(200)
  for(const suffix of ['', '/.threert/build','2','-old','/child','/.threert/buildX'])
   assert.equal(projectMatches('open: Demo '+dir+suffix+'\n',dir),!suffix||suffix==='/.threert/build')
  assert.equal(frameCount('shot: '+i+' frames accumulated'),i)
  assert.equal(frameCount(i+' spp'),0)
 }
})
test('AI results cannot cross a stop/restart or target switch',async()=>{
 const a=load('ai-control',`runInIsolatedWorld,reset,bind,enable(){enabled=true},active:()=>enabled`,{'node:fs':{existsSync:()=>false}})
 for(let i=0;i<100;i++){
  const wc=Object.assign(new EventEmitter(),{isDestroyed:()=>false,executeJavaScriptInIsolatedWorld:async()=>42})
  const file='/tmp/'+i+'.html', url=pathToFileURL(file).href
  a.bind(wc,{type:'file',target:file},null);wc.emit('did-navigate',{},url)
  assert.equal(a.active(),false);a.enable()
  const pending=a.runInIsolatedWorld(()=>42,null)
  wc.emit(['destroyed','render-process-gone','did-navigate'][draw(3)],{},url+'?v=1')
  assert.equal(a.active(),false);a.enable()
  await assert.rejects(pending);a.reset()
 }
})
test('navigation permissions and frame identity across source / destination products',()=>{
 const m=load('main',`isAllowedContentNavigation,isContentMainFrameEvent,securePrefs,
 init(type,wc){currentTarget={type};contentView={webContents:wc}}`,{'node:fs':{statSync:()=>({isFile:()=>true})}})
 assert.ok(m.securePrefs.sandbox && m.securePrefs.contextIsolation && m.securePrefs.webSecurity && !m.securePrefs.nodeIntegration)
 for(const type of ['file','url'])for(const same of bool)for(const frame of bool)for(const dead of bool){
  const wc={id:2,mainFrame:{},isDestroyed:()=>dead};m.init(type,wc)
  assert.equal(m.isContentMainFrameEvent({sender:{id:same?2:1},senderFrame:frame?wc.mainFrame:{}}),same&&frame&&!dead)
  for(const scheme of ['http','https','file','data','javascript','ftp','blob'])
   assert.equal(m.isAllowedContentNavigation(scheme+':///example.org/test.html'),['http','https'].includes(scheme)||scheme==='file'&&type==='file')
 }
})
test('each connection dispatches at most one action for every byte split',async()=>{
 const {PassThrough}=require('node:stream')
 let accept
 const fakeNet={createServer(fn){
  accept=fn;return Object.assign(new EventEmitter(),{listen(){},close(){}})
 }}
 const api=load('ai-control',`startSession,bind,reset,install(fn){dispatchCommand=fn}`,{
  'node:net':fakeNet,'node:fs':{existsSync:()=>false,mkdirSync(){},chmodSync(){}}
 })
 const wc=Object.assign(new EventEmitter(),{isDestroyed:()=>false})
 api.bind(wc,{type:'file',target:'/tmp/test.html'},null)
 api.startSession()
 const msg=Buffer.from(JSON.stringify({cmd:'fill',params:{text:'中文💡'}})+'\n')
 for(let i=0;i<=msg.length;i++){
  const seen=[],socket=new PassThrough()
  socket.setTimeout=()=>{};socket.end=()=>{}
  api.install(async req=>seen.push(req.params.text))
  accept(socket);socket.write(msg.subarray(0,i));socket.write(msg.subarray(i));socket.write(msg)
  await new Promise(resolve=>setImmediate(resolve))
  assert.deepEqual(seen,['中文💡']);socket.destroy()
 }
 api.reset()
})
test('invalid or off-screen saved bounds recover on the primary display',()=>{
 const m=load('main',`restore(bounds,workArea){
  persistedState.bounds=bounds
  screen.getAllDisplays=()=>[{workArea}]
  screen.getPrimaryDisplay=()=>({workArea})
  return resolveInitialBounds()
 }`)
 for(let i=0;i<500;i++){
  const wa={x:draw(3000)-1500,y:draw(3000)-1500,width:600+draw(3000),height:500+draw(1600)}
  const b=m.restore({x:wa.x+wa.width+draw(200),y:wa.y,width:draw(2000),height:draw(1200)},wa)
  assert.ok(b.x>=wa.x&&b.y>=wa.y&&b.x+b.width<=wa.x+wa.width&&b.y+b.height<=wa.y+wa.height)
 }
})
test('late load errors never close the next page',async()=>{
 const m=load('main',`openChecked,setup(make,fail){
  mainWindow={setTitle(){},isDestroyed:()=>false}
  createFreshContentView=()=>{contentView={webContents:make()}}
  hideHudImmediately=recordRecentItem=startHoverPolling=broadcastAppState=rebuildApplicationMenu=()=>{}
  returnToWelcome=fail
 }`)
 for(const old of ['url','file'])for(const current of ['url','file'])for(const aborted of bool){
  const jobs=[],errors=[]
  const load=()=>new Promise((resolve,reject)=>jobs.push(reject))
  m.setup(()=>({loadFile:load,loadURL:load}),msg=>errors.push(msg))
  for(const type of [old,current])m.openChecked(type,{ok:true,url:'https://example.org',filePath:'/tmp/test.html'})
  jobs[0](Error('stale'));await Promise.resolve()
  assert.equal(errors.length,0)
  jobs[1]({code:aborted?'ERR_ABORTED':'ERR_FAILED'});await Promise.resolve()
  assert.equal(errors.length,aborted?0:1)
 }
})
test('ThreeRT cancellation at any await prevents publication or subsequent commands',async()=>{
 const r=load('threert',`renderProject,cancelActiveRender,setup(run){
  checkThreeRtBinary=()=>({ok:true})
  validateProjectDir=()=>({ok:true,projectDir:'/tmp/demo'})
  ensureRendersDir=ensurePreviewWindow=broadcastPreviewState=()=>{}
  runThreeRt=run
 },state:()=>previewState.status`,{'node:fs':{existsSync:()=>false,realpathSync:s=>s}})
 for(let stop=1;stop<=5;stop++){
  let n=0
  r.setup(async()=>{if(++n===stop)r.cancelActiveRender()
   return {stdout:'hardware ray tracing\nopen: Test /tmp/demo/.threert/build\n35 frames accumulated',stderr:''}})
  await r.renderProject('/tmp/demo')
  assert.equal(n,stop);assert.notEqual(r.state(),'ready')
 }
})
test('saving repeatedly reloads once, switching documents cancels queued refresh',async()=>{
 let change
 const studio=load('studio','bind,toggleWatch,reset',{ 'node:fs':{watchFile:(p,o,fn)=>change=fn,unwatchFile(){}}})
 for(let n=1;n<25;n++)for(const switchPage of bool){
  let reloads=0
  const wc=Object.assign(new EventEmitter(),{isDestroyed:()=>false,reloadIgnoringCache:()=>reloads++,executeJavaScriptInIsolatedWorld:async()=>true})
  studio.bind(wc,{type:'file',target:'/tmp/a.html'},()=>{})
  wc.emit('did-navigate',{},'file:///tmp/a.html')
  await studio.toggleWatch()
  for(let j=1;j<=n;j++)change({size:j},{size:j-1})
  if(switchPage)wc.emit('did-navigate',{},'file:///tmp/b.html')
  for(const fn of studio.timers.values())fn()
  studio.timers.clear();studio.reset()
  assert.equal(reloads,switchPage?0:1)
 }
})
