const {chromium}=require('playwright'),assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path')
const source=file=>fs.readFileSync(path.join(__dirname,'../android/assets/',file),'utf8')
const script='(()=>{const module={exports:{}},exports=module.exports;'+source('interact.min.js')+'\nwindow.__racsoDragEngine=module.exports})()\n'+source('layout.js')
;(async()=>{
 const browser=await chromium.launch({channel:'chrome',headless:true})
 try{
  const page=await browser.newPage({viewport:{width:1200,height:740}})
  page.on('pageerror',e=>console.error(e.message))
  if(process.argv[2]){await page.route(/^https?:/,r=>r.abort());await page.goto(require('node:url').pathToFileURL(path.resolve(process.argv[2])).href+'#2',{waitUntil:'domcontentloaded'});await page.waitForTimeout(2800)}
  else await page.setContent('<div id="show" data-page="2"><div style="pointer-events:none"><h1 id="title" style="margin:130px">Hello</h1></div></div>')
  await page.evaluate(script)
  const rect=()=>page.locator('#title').boundingBox()
  const before=await rect()
  console.log('before',before)
  const x=before.x+33,y=before.y+before.height/2
  await page.mouse.move(x,y);await page.mouse.down();await page.mouse.move(x+90,y+55,{steps:10});await page.mouse.up()
  const after=await rect()
  console.log('after',after)
  assert(Math.abs(after.x-before.x-90)<3&&Math.abs(after.y-before.y-55)<3)
  if(!process.argv[2]){
    await page.evaluate(()=>document.getElementById('show').dataset.page='3')
    assert.equal((await rect()).x,before.x)
  }
 }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
