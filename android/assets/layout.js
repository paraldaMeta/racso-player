// Loaded only while the user edits a local page. Only layout rules go into the copy.
;(()=>{
  const key='__racsoLayoutV1'
  if(window[key]){window[key].show();return}
  const engine=window.__racsoDragEngine
  const make=(tag,css,parent=document.documentElement)=>{
    const el=document.createElement(tag)
    el.style.cssText=css
    parent.appendChild(el)
    return el
  }
  const pad=make('div','all:initial;position:fixed!important;inset:0!important;z-index:2147483646!important;pointer-events:auto;touch-action:none!important;cursor:move!important;user-select:none!important')
  const host=make('div','all:initial;position:fixed!important;inset:0!important;pointer-events:none!important;z-index:2147483647!important')
  const shadow=host.attachShadow({mode:'closed'})

  const box=make('div','display:none;position:absolute;outline:2px solid #51bafc;outline-offset:3px;border-radius:3px;box-shadow:0 0 0 4px #52baff16',shadow)
  const bar=make('div','position:absolute;bottom:max(12px,env(safe-area-inset-bottom));left:50%;transform:translateX(-50%);pointer-events:auto;display:flex;align-items:center;justify-content:center;flex-wrap:wrap;gap:5px;background:#141a24f7;padding:7px;color:white;border:1px solid #485366;border-radius:14px;box-shadow:0 6px 30px #0005;width:max-content;max-width:94vw;font:14px system-ui;user-select:none',shadow)
  const label=make('span','padding:0 6px;color:#c4ddff;font-size:13px;white-space:nowrap',bar)
  const style=make('style','',document.head)
  const hit=make('style','',document.head)
  const hint='直接拖动文字'
  label.title='点击可将工具栏移至另一侧'
  label.style.cursor='pointer'
  label.onclick=()=>{
    const top=bar.style.top!==''
    bar.style.top=top?'':'max(12px,env(safe-area-inset-top))'
    bar.style.bottom=top?'max(12px,env(safe-area-inset-bottom))':''
  }
  let selected=null, current=null, before=null, mode=true, moving=false, pending='',saved='',closing=false
  const rules=new Map(),undo=[],redo=[]
  const css=()=>Array.from(rules,([selector,r])=>selector+'{'+(r.inline?'display:inline-block!important;':'')+
    'translate:'+r.x+'px '+r.y+'px!important;scale:'+r.s+'!important}').join('\n')
  function draw(){
    style.textContent=css()
    back.disabled=!undo.length
    forward.disabled=!redo.length
    for(const b of [back,forward])b.style.opacity=b.disabled?'.42':'1'
    const rect=selected?.getBoundingClientRect()
    box.style.display=mode && rect && rect.width?'block':'none'
    if(rect)Object.assign(box.style,{left:rect.left+'px',top:rect.top+'px',width:rect.width+'px',height:rect.height+'px'})
    const r=rules.get(current)
    label.textContent=!mode?'预览中':r?'X '+r.x+'  Y '+r.y+'  ·  '+Math.round(r.s*100)+'%':hint
  }
  function path(el){
    const parts=[]
    for(let node=el;node && node!==document.body;node=node.parentElement){
      const page=['data-page','data-slide-index','data-scene'].filter(a=>node.hasAttribute(a))
        .map(a=>'['+a+'="'+CSS.escape(node.getAttribute(a))+'"]').join('')
      if(node.id && document.querySelectorAll('#'+CSS.escape(node.id)).length===1){
        parts.unshift('#'+CSS.escape(node.id)+page)
      }else{
        const pos=Array.prototype.indexOf.call(node.parentElement.children,node)+1
        parts.unshift(node.localName+':nth-child('+pos+')'+page)
      }
    }
    const body=document.body
    return 'body'+(body.hasAttribute('data-page')?'[data-page="'+CSS.escape(body.dataset.page)+'"]':'')+'>'+parts.join('>')
  }
  function pick(x,y){
    const candidates=document.elementsFromPoint(x,y).filter(el=>el instanceof HTMLElement && document.body.contains(el) && el!==document.body)
    const text=candidates.find(el=>Array.from(el.childNodes).some(n=>n.nodeType===3 && n.textContent.trim()))
    const el=text?.closest('h1,h2,h3,h4,h5,h6,li,button,figcaption') || text ||
      candidates.find(el=>el.matches('img,video,canvas') && el.clientWidth<innerWidth*.95)
    selected=el||null
    current=el?path(el):null
    draw()
  }
  const round=x=>Math.round(x*10)/10
  function start(){
    if(!selected || !selected.isConnected || document.querySelector(current)!==selected)return false
    before=rules.get(current)
    if(!before){
      const c=getComputedStyle(selected), t=c.translate.split(' ').map(parseFloat)
      const offset=(i,n)=>Number.isFinite(t[i])?c.translate.split(' ')[i].endsWith('%')?t[i]*n/100:t[i]:0
      rules.set(current,{x:round(offset(0,selected.offsetWidth)),y:round(offset(1,selected.offsetHeight)),s:parseFloat(c.scale)||1,inline:c.display==='inline'})
    }
    return true
  }
  function record(){
    undo.push({id:current,old:before,next:rules.get(current)})
    redo.length=0
    draw()
  }
  function history(from,to,field){
    const item=from.pop()
    if(!item)return
    if(item[field])rules.set(item.id,item[field]);else rules.delete(item.id)
    to.push(item)
    current=item.id
    selected=document.querySelector(current)
    draw()
  }
  function resize(delta){
    if(!start())return
    const r=rules.get(current)
    rules.set(current,{...r,s:round(Math.max(.2,Math.min(5,r.s+delta)))})
    record()
  }
  function move(dx,dy){
    const r=rules.get(current)
    rules.set(current,{...r,x:round(r.x+dx),y:round(r.y+dy)})
    draw()
  }
  function button(text,fn,primary=false){
    const b=make('button','appearance:none;border:0;border-radius:8px;font:500 14px system-ui;min-height:35px;padding:5px 10px;cursor:pointer;white-space:nowrap;touch-action:manipulation;background:'+(primary?'#9fd2ff;color:#102033':'#2b3545;color:white'),bar)
    b.textContent=text
    b.onclick=e=>{e.stopPropagation();fn()}
    return b
  }
  const back=button('撤销',()=>history(undo,redo,'old'))
  const forward=button('重做',()=>history(redo,undo,'next'))
  button('缩小',()=>resize(-.1))
  button('放大',()=>resize(.1))
  function show(on=true){
    mode=on
    selected=current=null
    pad.style.pointerEvents=on?'auto':'none'
    hit.textContent=on?'body *{pointer-events:auto!important;user-select:none!important;transition:none!important}':''
    preview.textContent=on?'预览':'继续编辑'
    draw()
  }
  const preview=button('预览',()=>show(!mode))
  button('另存',()=>{if(rules.size){pending='save';label.textContent='选择保存位置…'}else label.textContent='请先拖动文字'},true)
  const close=button('退出',()=>{
    if(css()!==saved && !closing){
      closing=true
      close.textContent='放弃修改？'
      setTimeout(()=>{closing=false;close.textContent='退出'},3000)
    }else pending='exit'
  })
  function down(e){pick(e.clientX,e.clientY)}
  pad.addEventListener('pointerdown',down)
  // Drag events are attached to the glass pane; the document keeps its own transforms.
  let scaleX=1,scaleY=1
  const drag=engine(pad).draggable({listeners:{
    start(){
      moving=start()
      if(!moving)return
      const p=selected.parentElement
      const rect=p.getBoundingClientRect()
      scaleX=(rect.width/p.offsetWidth)||1
      scaleY=(rect.height/p.offsetHeight)||1
      if(!isFinite(scaleX))scaleX=1
      if(!isFinite(scaleY))scaleY=1
    },
    move(e){if(moving)move(e.dx/scaleX,e.dy/scaleY)},
    end(){if(moving)record();moving=false}
  }})
  function keys(e){
    if(!mode)return
    const dir={ArrowLeft:[-1,0],ArrowRight:[1,0],ArrowDown:[0,1],ArrowUp:[0,-1]}[e.key]
    if(dir && selected && start()){
      e.preventDefault();e.stopImmediatePropagation()
      const unit=e.shiftKey?10:1
      move(dir[0]*unit,dir[1]*unit);record()
    }
  }
  window.addEventListener('keydown',keys,true)
  window[key]={show,
    command(name){Array.from(bar.children).find(b=>b.textContent===name)?.click()},
    take(){
      const action=pending;pending=''
      if(!action)return null
      return {action,css:css()}
    },
    result(message,value){if(value!==undefined)saved=value;label.textContent=message},
    destroy(){
      window.removeEventListener('keydown',keys,true)
      drag.unset();pad.remove();host.remove();style.remove();hit.remove()
      delete window[key]
    }
  }
  show()
})()
