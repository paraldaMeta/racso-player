// Run on the Mac with a trusted ThreeRT project. Generates a standalone phone preview.
const fs=require('node:fs'),path=require('node:path'),os=require('node:os');
const {execFileSync:run}=require('node:child_process');
const {projectMatches,frameCount}=require('./reference/policy');
const bin=process.env.THREERT_BIN||'/Applications/ThreeRT.app/Contents/MacOS/threert';
if(!process.argv[2]||!path.isAbsolute(bin)) throw Error('node three-preview.cjs /path/to/trusted-project');
const project=fs.realpathSync(process.argv[2]);
if(!fs.statSync(path.join(project,'game.ts')).isFile())throw Error('缺少 game.ts');
const cli=(...args)=>run(bin,args,{encoding:'utf8',timeout:90000});
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'racso-'));
const png=path.join(dir,'render.png');
try{
 cli('open',project);
 const rt=cli('rt','on'), status=cli('status');
 if(!/hardware ray queries|hardware ray tracing/i.test(rt+status)||!projectMatches(status,project,project))throw Error('请确认硬件光追和项目路径');
 const frames=frameCount(cli('shot','-o',png,'--history','32'));
 if(!projectMatches(cli('status'),project,project))throw Error('渲染期间项目已切换');
 run('/usr/bin/sips',['-s','format','png',png,'--out',path.join(dir,'out.png')]);
 const file='ThreeRT-'+Date.now()+'.html';
 fs.writeFileSync(file,'<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><title>ThreeRT</title><body style="margin:0;background:black"><img style="width:100%;height:100dvh;object-fit:contain" src="data:image/png;base64,'+fs.readFileSync(path.join(dir,'out.png')).toString('base64')+'">',{flag:'wx'});
 console.log(file,frames,'frames');
}finally{fs.rmSync(dir,{recursive:true,force:true})}
