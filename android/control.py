"""USB control for a trusted Android device. Pair inside the AI drawer first."""
import subprocess,socket,json,getpass,sys,base64,pathlib,re
def adb(*args):
 return subprocess.check_output(['adb',*args],text=True).strip()
def request(name,token,cmd,params):
 if not re.fullmatch('racso_player_ai_[0-9]+_[0-9]+',name):raise ValueError('请核对配对名称')
 port=adb('forward','tcp:0','localabstract:'+name)
 try:
  with socket.create_connection(('127.0.0.1',int(port)),timeout=12) as sock:
   sock.sendall((json.dumps(dict(token=token,cmd=cmd,params=params))+'\n').encode())
   response=json.loads(sock.makefile('rb').readline(13*1024*1024))
   return response
 finally:adb('forward','--remove','tcp:'+port)
if __name__=='__main__':
 name=input('配对名称 ').strip()
 token=getpass.getpass('本页配对码 ')
 while True:
  s=input('命令或回车退出 ').strip()
  if not s:break
  cmd,_,args=s.partition(' ')
  result=request(name,token,cmd,json.loads(args or '{}'))
  png=result.get('data',{}).pop('png',None)
  if png:
   import time
   file=pathlib.Path('shot-%d.png'%time.time_ns())
   file.write_bytes(base64.b64decode(png))
   print(file)
  print(json.dumps(result,ensure_ascii=False))
