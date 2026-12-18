"""SMT obligations for accepted media ranges and a normalized path stack.
The link from Java source to these models is checked separately by generated examples.
"""
from z3 import *
def prove(label,assume,claim):
 s=Solver()
 s.add(assume,Not(claim))
 result=s.check()
 print(label,result)
 if result!=unsat: raise AssertionError(s.model())
n,a,b,k,d=Ints('n a b k d')
M=2**63-1
valid=And(n>=1,n<=M,a>=0,a<n,b>=a,b<=M)
end=If(b>=n,n-1,b)
length=end-a+1
prove('normal range within file and signed long',valid,And(a<=end,end<n,length>0,length<=M,a+length<=n))
first=If(n-k<0,0,n-k)
prove('suffix clamp',And(n>0,n<=M,k>0,k<=M),And(first>=0,first<n,n-first==If(k>n,n,k),n-k>=-M))
prove('stream read never crosses range',And(valid,d>=0,d<=length,k>=0,k<=length-d),a+d+k<=n)
# Stack height starts at zero. Ordinary names push, dot skips, parent requires depth > 0.
prove('stack base',d==0,d>=0)
prove('stack step',And(d>=0,Or(k==1,k==0,And(k==-1,d>0))),d+k>=0)
uid,app,epoch,view=Ints('uid app epoch view')
local,enabled,match=Bools('local enabled match')
served=And(local,epoch==view)
allowed=And(enabled,match,Or(uid==app,uid==2000))
prove('remote pages have no mount',Not(local),Not(served))
prove('stale view is denied',epoch!=view,Not(served))
prove('unknown UID denied',And(uid!=app,uid!=2000),Not(allowed))
prove('token required',Not(match),Not(allowed))
prove('revoked session denied',Not(enabled),Not(allowed))
