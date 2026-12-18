const test=require('node:test'),assert=require('node:assert/strict')
const fs=require('node:fs/promises'),path=require('node:path'),os=require('node:os')
const {appendLayout,saveCopy}=require('../editor-files')
test('layout export preserves original bytes, rejects aliases and markup injection',async t=>{
  const dir=await fs.mkdtemp(path.join(os.tmpdir(),'racso-'))
  t.after(()=>fs.rm(dir,{recursive:true,force:true}))
  const file=path.join(dir,'入口.HTM'),initial=Buffer.from('\uFEFF<h1>原件</h1>\r\n')
  await fs.writeFile(file,initial)
  await fs.symlink(file,path.join(dir,'alias.html'))
  for(const name of ['入口.HTM','alias.html','hello.js'])await assert.rejects(saveCopy(file,path.join(dir,name),'overwrite'))
  for(const bad of ['',null,'</style><script>', 'X'.repeat(256001)])assert.throws(()=>appendLayout(initial,bad))
  for(let i=0;i<64;i++){
    const dest=path.join(dir,'测试 #🌸 '+i+'.html'),css='h1{translate:'+i+'px 8px!important}'
    await saveCopy(file,dest,appendLayout(initial,css))
    const copy=await fs.readFile(dest)
    assert.deepEqual(initial,copy.subarray(0,initial.length))
    assert(copy.toString().includes(css))
  }
  assert.deepEqual(await fs.readFile(file),initial)
})
