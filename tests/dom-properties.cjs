const {_electron}=require('playwright')
const path=require('node:path'),assert=require('node:assert/strict'),wait=n=>new Promise(r=>setTimeout(r,n))
if(require('node:fs').existsSync(path.join(require('node:os').homedir(),'.racso-player/control.sock'))) throw Error('Stop any existing session before testing')
;(async()=>{
const app=await _electron.launch({executablePath:path.resolve(process.argv[2]),args:['--user-data-dir='+require('node:fs').mkdtempSync(path.join(require('node:os').tmpdir(),'racso-check-')),path.resolve(__dirname,'测试.html')]})
try{
await wait(1200)
const js=code=>app.evaluate(({webContents},s)=>webContents.getAllWebContents().find(w=>w.getURL().includes('%E6%B5%8B')).executeJavaScript(s),code)
const menu=label=>app.evaluate(({Menu},s)=>Menu.getApplicationMenu().items.flatMap(i=>i.submenu?.items||[]).find(i=>i.label?.includes(s)).click(),label)
await menu('开启当前本地');await wait(350)
const cli=async(...args)=>JSON.parse(await require('node:util').promisify(require('node:child_process').execFile)(process.execPath,[path.resolve(__dirname,'../racso.cjs'),...args.map(String),'--json']).then(r=>r.stdout,e=>e.stdout))
for(const style of ['opacity:0','visibility:hidden','display:none','opacity:0.01']){
 await js('document.querySelector("#subject").style.cssText='+JSON.stringify(style))
 const snap=await cli('snapshot');assert(!snap.data.elements.some(i=>i.text==='主题'))
}
await js('document.querySelector("#subject").style.cssText=""')
for(const att of ['hidden','inert','disabled','readonly']){
 const s=(await cli('snapshot')).data.elements.find(i=>i.text==='主题')
 await js('document.querySelector("#subject").setAttribute("'+att+'","")')
 assert.equal((await cli('fill',s.id,'test')).ok,false)
 await js('document.querySelector("#subject").removeAttribute("'+att+'")')
}
for(const ac of ['new-password','one-time-code','ONE-TIME-CODE','CURRENT-PASSWORD']){
 await js('document.querySelector("#subject").autocomplete="'+ac+'";document.querySelector("#subject").focus()')
 assert.equal((await cli('key','a')).ok,false)
}
await js('document.querySelector("#subject").removeAttribute("autocomplete")')
const button=(await cli('snapshot')).data.elements.find(i=>i.text==='更新标题')
for(const opacity of [0.1,0.5,1]){
 await js('document.body.insertAdjacentHTML("beforeend",\'<div class="shade" style="position:fixed;inset:0;z-index:9999;opacity:'+opacity+'"></div>\')')
 assert.equal((await cli('click',button.id)).ok,false)
 await js('document.querySelector(".shade").remove()')
}
await menu('停止当前本地')
for(let i=0;i<3;i++){
 await app.evaluate(({BrowserWindow})=>BrowserWindow.getAllWindows()[0].close());await wait(240)
 await app.evaluate(({app},p)=>app.emit('open-file',{preventDefault(){}},p),path.resolve(__dirname,'测试.html'));await wait(800)
 assert.equal(await js('typeof require'),'undefined')
}
console.log('DOM, key, occlusion, reopen: passed')
}finally{await app.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
