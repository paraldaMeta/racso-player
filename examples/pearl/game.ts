import {Scene,PerspectiveCamera,Mesh,MeshStandardMaterial as M,MeshPhysicalMaterial as P,LatheGeometry,BoxGeometry,SphereGeometry,TorusGeometry,RectAreaLight} from '@threert/scene'
import {defineGame} from '@threert/gameplay'
export default defineGame({
 state:{},
 setup(){
 const scene=new Scene(),camera=new PerspectiveCamera(31,16/9,.05,90)
 camera.position.set(0,1.84,7.1);camera.lookAt(0,1.42,0);camera.setManualExposure(8.8);scene.add(camera)
 const rose=new P({color:0xac2946,roughness:.22,clearcoat:1,clearcoatRoughness:.1})
 const pink=new M({color:0xffc4b8,roughness:.29,metalness:.12})
 const gold=new M({color:0xffce91,roughness:.16,metalness:.98})
 const pearl=new P({color:0xffe8db,roughness:.21,clearcoat:.8})
 const floor=new M({color:0x682133,roughness:.16,metalness:.25})
 function mesh(g:BoxGeometry|SphereGeometry|LatheGeometry|TorusGeometry,m:M,x:number,y:number,z:number){
  const o=new Mesh(g,m);o.position.set(x,y,z);scene.add(o);return o
 }
 function spin(m:M,p:number[][]){return mesh(new LatheGeometry(p.map(([x,y])=>({x,y})),96),m,0,0,0)}
 mesh(new BoxGeometry(40,.1,32),floor,0,-.05,0)
 mesh(new BoxGeometry(40,22,.1),new M({color:0x8f3541,roughness:.7}),0,4,-3.2)
 spin(pink,[[0,0],[1.22,0],[1.27,.05],[1.27,.26],[1.23,.29],[0,.29]])
 spin(gold,[[1.27,.14],[1.275,.14],[1.275,.167],[1.27,.167]])
 spin(rose,[[0,.29],[.48,.29],[.56,.32],[.6,.39],[.61,.47],[.61,1.78],[.6,1.88],[.565,1.95],[.5,2.01],[.36,2.07],[.29,2.13],[.28,2.22],[0,2.22]])
 spin(gold,[[0,2.12],[.329,2.12],[.34,2.14],[.34,2.36],[.32,2.38],[0,2.38]])
 mesh(new SphereGeometry(.365,56,32),pearl,0,2.71,0)
 for(let j=0;j<8;j++){
 const a=Math.PI*j/4
 const o=mesh(new TorusGeometry(.102,.008,6,32),gold,.118*Math.sin(a),1.28+.118*Math.cos(a),.607)
 o.scale.set(.49,1,1);o.rotation.set(0,.21*Math.sin(a),-a)
 }
 for(let i=0;i<4;i++)mesh(new TorusGeometry(2.39+.074*i,.013,8,128),gold,-.8,.82,-2.74)
 for(let i=0;i<17;i++){
 const a=i*2.4,r=1.56+(i%5)*.35
 const o=mesh(new SphereGeometry(1,24,14),i%3?pink:rose,r*Math.cos(a),.06+.03*(i%2),r*Math.sin(a)*.68)
 o.scale.set(.29,.049,.17);o.rotation.set(.14,i,.12)
 }
 for(const [x,y,z,w,h,b,c] of [[-3,3.4,2.5,1.15,4,2300,0xfff6ec],[3,2.8,.3,.54,3,1800,0xffd4c6],[0,5,-1.6,3,2,2600,0xffd5be]]){
 const l=new RectAreaLight(c,b,w,h);l.position.set(x,y,z);l.lookAt(0,1.3,0);l.card=false;scene.add(l)
 }
 return {scene,camera}
 },frame(){},handlers:{}
})
