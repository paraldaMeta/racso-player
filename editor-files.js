'use strict'
const fs=require('node:fs/promises')
const path=require('node:path')
const {randomUUID}=require('node:crypto')
function appendLayout(data,css){
  if(typeof css!=='string'||!css.length||css.length>256000||css.includes('<'))throw Error('无效排版')
  return Buffer.concat([data,Buffer.from('\n<style data-racso-layout>\n'+css+'\n</style>\n')])
}
async function saveCopy(original,dest,text){
  if(!/\.html?$/i.test(dest))throw Error('请使用 .html 或 .htm 后缀')
  if(original){
    const old=await fs.stat(original).catch(()=>null)
    const next=await fs.stat(dest).catch(()=>null)
    if(original===dest || (old&&next&&old.ino===next.ino&&old.dev===next.dev))throw Error('请另选文件名，保留原件')
  }
  const tmp=path.join(path.dirname(dest),'.racso-'+randomUUID())
  await fs.writeFile(tmp,text,{flag:'wx',mode:0o600})
  try{await fs.rename(tmp,dest)}catch(err){await fs.unlink(tmp);throw err}
}
module.exports={appendLayout,saveCopy}
