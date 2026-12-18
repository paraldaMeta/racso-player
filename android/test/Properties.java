package com.racso.player;
import android.net.Uri;
import java.util.Random;
public class Properties {
 static int checked, failed;
 static void check(boolean ok, String label) {
   checked++;
   if(!ok && failed++<6) System.out.println("Counterexample: "+label);
 }
 public static void main(String[] args) throws Exception {
  Random r=new Random(20261218);
  for(int i=0;i<1000;i++){
   String x="r"+r.nextInt(100000), host=x+".example.org";
   int uid=10000+r.nextInt(80000);
   check(AiControlSession.allowedPeer(uid,uid) && AiControlSession.allowedPeer(2000,uid) && !AiControlSession.allowedPeer(uid+1,uid),"peer");
   check(!TargetValidator.mayServe(false,uid,uid) && !TargetValidator.mayServe(true,uid+1,uid) && TargetValidator.mayServe(true,uid,uid),"grant");
   String file=x+"🌸.html";
   for(String name:new String[]{file, Uri.encode(file)}) {
    java.util.List<String> p=VirtualHostBridge.normalizeAndValidatePath("/a/../"+name);
    check(p!=null && p.size()==1 && file.equals(p.get(0)),name);
   }
   for(String bad:new String[]{"%ff","%c0%af","%00","%2F","%5C","%2e%2e","..","%xx"})
    check(VirtualHostBridge.normalizeAndValidatePath("/"+bad+"/"+x)==null,bad);
   long n=r.nextInt(999999)+1, start=r.nextInt((int)n), end=start+r.nextInt(999999);
   java.lang.reflect.Method m=VirtualHostBridge.class.getDeclaredMethod("parseByteRange",String.class,long.class);
   m.setAccessible(true);
   Object range=m.invoke(null,"bytes="+start+"-"+end,n);
   for(String k:new String[]{"start","end","length"}){
    java.lang.reflect.Field f=range.getClass().getDeclaredField(k);
    f.setAccessible(true);
    long last=Math.min(end,n-1);
    check(f.getLong(range)==(k.equals("start")?start:k.equals("end")?last:last-start+1),"range "+k);
   }
   check(m.invoke(null,"bytes="+n+"-",n)==null,"range outside");
   String port=":"+(1+r.nextInt(65535)), path="/"+x+"?q=%20#"+x;
   String url="https://"+host+port+path;
   TargetValidator.UrlResult result=TargetValidator.validateWebUrl(url);
   check(result.ok && result.url.endsWith(path),url);
   check(TargetValidator.validateWebUrl(host+port+path).ok,host+port);
   check(!TargetValidator.validateWebUrl("https://"+x+"@racso.local/").ok,"virtual origin");
   for(String s:new String[]{"javascript","file","content","data","intent",x})
    check(!TargetValidator.validateWebUrl(s+"://"+host).ok,s);
   check(!TargetValidator.isAllowedTopLevelNavigation(Uri.parse("https://racso.local/"+x),false),"web -> local");
   check(!TargetValidator.isVirtualHostUri(Uri.parse("https://racso.local"+port+path))||port.equals(":443"),"origin "+port);
   check(TargetValidator.stripQueryAndFragment(url).equals("https://"+host+port+"/"+x),"query");
   for(String ext:new String[]{".html",".HTM",".hTmL"}) {
    check(TargetValidator.isHtmlFileName(x+ext),ext);
    check(!TargetValidator.isHtmlFileName(x+ext+"."+x),ext+"."+x);
   }
  }
  String a="/media/%E8%8A%B1%E8%A7%81/%E8%AF%BE%E4%BB%B6%20preview.mp4";
  long[] times=new long[7];
  int sum=0;
  for(int j=0;j<7;j++){
   long t=System.nanoTime();
   for(int i=0;i<20000;i++) sum+=VirtualHostBridge.normalizeAndValidatePath(new String(a)).size();
   times[j]=(System.nanoTime()-t)/20000;
  }
  java.util.Arrays.sort(times);
  System.out.println("Repeated media path ns/op median="+times[3]+" checksum="+sum);
  System.out.println("Checks="+checked+" Failed="+failed);
  if(failed>0)System.exit(1);
 }
}
