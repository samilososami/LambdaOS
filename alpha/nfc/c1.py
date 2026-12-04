MASK=0xffffffff
LF_ODD=0x29CE5C; LF_EVEN=0x870804
def bit(x,n): return (x>>n)&1
def filt(x):
    f  = 0xf22c0 >> (x       & 0xf) & 16
    f |= 0x6c9c0 >> (x >>  4 & 0xf) &  8
    f |= 0x3c8b0 >> (x >>  8 & 0xf) &  4
    f |= 0x1e458 >> (x >> 12 & 0xf) &  2
    f |= 0x0d938 >> (x >> 16 & 0xf) &  1
    return bit(0xEC57E80A,f)
def par(x): return bin(x&MASK).count('1')&1
def c1init(key):
    odd=even=0
    for i in range(47,0,-2):
        odd=((odd<<1)|bit(key,(i-1)^7))&MASK
        even=((even<<1)|bit(key,i^7))&MASK
    return [odd,even]
def c1bit(s,inn,enc):
    ret=filt(s[0])
    feed=ret&(1 if enc else 0)
    feed^=inn&1
    feed^=LF_ODD&s[0]
    feed^=LF_EVEN&s[1]
    s[1]=((s[1]<<1)|par(feed))&MASK
    s[0],s[1]=s[1],s[0]
    return ret
def c1word(s,inn,enc):
    r=0
    for i in range(32):
        r|=c1bit(s,(inn>>(i^24))&1,enc)<<(24^i)
    return r&MASK
def swap32(x): return int.from_bytes((x&MASK).to_bytes(4,'little'),'big')
def prng(x,n):
    x=swap32(x)
    for _ in range(n):
        x=((x>>1)|(((x>>16)^(x>>18)^(x>>19)^(x>>21))&1)<<31)&MASK
    return swap32(x)
def bs(x): return swap32(x)
if __name__=='__main__':
    import itertools
    key=0x[clave-privada]
    uid=0xE18B9F34; nt=0x86D033C0; nre=0x6E34C788; are=0x37A5EA4A; ate=0x43453078
    cands={'uid':[uid,bs(uid)],'nt':[nt,bs(nt)],'nre':[nre,bs(nre)],'are':[are,bs(are)],'ate':[ate,bs(ate)]}
    for uidv,ntv,nrev,arev,atev in itertools.product(cands['uid'],cands['nt'],cands['nre'],cands['are'],cands['ate']):
        s=c1init(key)
        c1word(s,uidv^ntv,0)
        ks1=c1word(s,nrev,1)
        nr=nrev^ks1
        ks2=c1word(s,arev,1)
        ar=arev^ks2
        p64=prng(ntv,64)
        ok = (ar==p64)
        if ok:
            ks3=c1word(s,atev,1)
            atx=atev^ks3
            print('MATCH uid=%08x nt=%08x nre=%08x are=%08x ate=%08x'%(uidv,ntv,nrev,arev,atev))
            print(' nr=%08x p64=%08x at=??%08x  at96=%08x'%(nr,p64,atx,prng(ntv,96)))
