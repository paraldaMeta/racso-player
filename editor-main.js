'use strict'
const { BrowserWindow, dialog }=require('electron')
const fs=require('node:fs')
const path=require('node:path')
const {saveCopy,appendLayout}=require('./editor-files')
const sessions=new WeakMap()
const read=name=>fs.readFileSync(path.join(__dirname,'android/assets',name),'utf8')
const run=(wc,code)=>wc.executeJavaScriptInIsolatedWorld(837,[{code}])
async function open(wc,file){
  if(sessions.has(wc))return run(wc,'window.__racsoLayoutV1?.show()')
  const owner=BrowserWindow.getFocusedWindow()
  const source=wc.getURL()
  const script='if(!window.__racsoDragEngine){const module={exports:{}}, exports=module.exports;'+read('interact.min.js')+'\nwindow.__racsoDragEngine=module.exports}\n'+read('layout.js')+'\n;true'
  await run(wc,script)
  const state={};sessions.set(wc,state)
  function stop(){
    clearTimeout(state.timer)
    wc.removeListener('did-navigate',stop)
    wc.removeListener('destroyed',stop)
    if(sessions.get(wc)===state)sessions.delete(wc)
  }
  wc.once('did-navigate',stop)
  wc.once('destroyed',stop)
  async function poll(){
    if(wc.isDestroyed()||sessions.get(wc)!==state)return
    try{
      const item=await run(wc,'window.__racsoLayoutV1?.take()')
      if(item?.action==='exit'){
        await run(wc,'window.__racsoLayoutV1.destroy()')
        return stop()
      }
      if(item?.action==='save' && source.split('#')[0]===wc.getURL().split('#')[0]){
        const options={title:'另存排版副本',defaultPath:file.replace(/\.html?$/i,'-排版.html'),filters:[{name:'HTML',extensions:['html','htm']}]}
        const out=await dialog.showSaveDialog(...(owner&&!owner.isDestroyed()?[owner,options]:[options]))
        if(sessions.get(wc)!==state)return
        if(!out.canceled&&out.filePath){
          const data=await fs.promises.readFile(file)
          await saveCopy(file,out.filePath,appendLayout(data,item.css))
          await run(wc,'window.__racsoLayoutV1.result("副本已保存",'+JSON.stringify(item.css)+')')
        }else await run(wc,'window.__racsoLayoutV1.result("已取消")')
      }
    }catch(error){
      if(wc.isDestroyed()||sessions.get(wc)!==state)return
      await run(wc,'window.__racsoLayoutV1?.result("保存失败，请另选文件名")').catch(stop)
    }
    if(sessions.get(wc)===state)state.timer=setTimeout(poll,180)
  }
  poll()
}
module.exports={open}
