#include <stdio.h>
#include <stdint.h>
#include <stdlib.h>
#include "crypto01.h"
int main(int argc,char**argv){
    if(argc<6){fprintf(stderr,"usage: %s uid nt0 NtEnc knownkey | d\n",argv[0]);return 1;}
    uint32_t uid=strtoul(argv[1],0,16), nt0=strtoul(argv[2],0,16), Enc=strtoul(argv[3],0,16);
    uint64_t want=strtoull(argv[4],0,16);
    long only=argc>5?atol(argv[5]):-1;
    uint32_t x=nt0; int found=0; long d;
    for(d=0; d<65535; d++){
        if(only>=0 && d!=only){ x=prng_successor(x,1); continue; }
        uint32_t Ks1=Enc^x;
        struct Crypto1State *rev=lfsr_recovery32(Ks1, x^uid);
        struct Crypto1State *start=rev;
        if(rev){
            for(; rev->odd||rev->even; rev++){
                struct Crypto1State st=*rev;
                lfsr_rollback_word(&st, x^uid, 0);
                uint64_t key; crypto1_get_lfsr(&st,&key);
                if(key==want){ printf("FOUND d=%ld Nt2=%08x key=%012llx\n",d,x,(unsigned long long)key); found=1; }
            }
            free(start);
        }
        if(found) break;
        x=prng_successor(x,1);
    }
    printf("done found=%d\n",found);
    return 0;
}
