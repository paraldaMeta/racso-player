package com.racso.player;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.*;
import android.webkit.WebView;
import android.widget.Toast;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

final class LayoutEditor {
    static final int SAVE=701;
    private final Activity host;
    private final VirtualHostBridge files;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private WebView active;
    private String pending;
    LayoutEditor(Activity h,VirtualHostBridge f){host=h;files=f;}
    boolean visible(){return active!=null;}
    private String asset(String name)throws IOException{
        try(InputStream in=host.getAssets().open(name);ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[8192];
            for(int n;(n=in.read(buf))!=-1;)out.write(buf,0,n);
            return out.toString("UTF-8");
        }
    }
    void close(){
        if(active!=null)active.evaluateJavascript("window.__racsoLayoutV1?.destroy()",null);
        handler.removeCallbacksAndMessages(null);
        active=null;pending=null;
    }
    void open(WebView view){
        if(view==null||view.getUrl()==null||!TargetValidator.isVirtualHostUri(Uri.parse(view.getUrl())))return;
        if(active==view){view.evaluateJavascript("window.__racsoLayoutV1?.show()",null);return;}
        active=view;
        try{
            String js="if(!window.__racsoDragEngine){const module={exports:{}},exports=module.exports;"+asset("interact.min.js")+
                "\nwindow.__racsoDragEngine=module.exports}\n"+asset("layout.js")+"\n;true";
            view.evaluateJavascript(js,ok->{
                if(active!=view)return;
                if("true".equals(ok))poll(view);
                else{close();Toast.makeText(host,"无法编辑，请更新系统 WebView",Toast.LENGTH_SHORT).show();}
            });
        }catch(IOException ex){close();}
    }
    void poll(WebView view){
        if(active!=view||pending!=null)return;
        view.evaluateJavascript("window.__racsoLayoutV1?.take()",value->{
            if(view!=active)return;
            try{
                JSONObject r=new JSONObject(value);
                if("exit".equals(r.optString("action"))){close();return;}
                String css=r.getString("css");
                if("save".equals(r.optString("action"))&&css.length()>0&&css.length()<=256000&&!css.contains("<")){
                    pending=css;
                    host.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                       .setType("text/html").putExtra(Intent.EXTRA_TITLE,"Racso-layout.html"),SAVE);
                    return;
                }
            }catch(JSONException ignored){}catch(RuntimeException e){pending=null;}
            handler.postDelayed(()->poll(view),240);
        });
    }
    void save(Uri out){
        WebView view=active;
        String css=pending;
        if(css==null||view==null)return;
        if(out==null){finish(view,"已取消",null);return;}
        new Thread(()->{
            try(InputStream in=files.editorStream();OutputStream to=host.getContentResolver().openOutputStream(out,"wt")){
                byte[] buf=new byte[65536];
                for(int n;(n=in.read(buf))!=-1;)to.write(buf,0,n);
                to.write(("\n<style data-racso-layout>\n"+css+"\n</style>\n").getBytes(StandardCharsets.UTF_8));
            }catch(Exception ex){handler.post(()->finish(view,"另存失败，请重试",null));return;}
            handler.post(()->finish(view,"副本已保存",css));
        }).start();
    }
    void finish(WebView view,String msg,String css){
        if(view!=active)return;
        pending=null;
        view.evaluateJavascript("window.__racsoLayoutV1?.result("+JSONObject.quote(msg)+(css==null?"":","+JSONObject.quote(css))+")",null);
        poll(view);
    }
}
