#include <stdio.h>
#include <stdint.h>
#include <stdlib.h>
#include "crypto01.h"
int main(int argc,char**argv){
    uint64_t key=strtoull(argv[1],0,16);
    uint32_t uid=strtoul(argv[2],0,16), nt0=strtoul(argv[3],0,16), C=strtoul(argv[4],0,16);
    uint32_t x=nt0; int hits=0;
    for(uint32_t d=0; d<65535; d++){
        struct Crypto1State s; crypto1_init(&s,key);
        uint32_t ks=crypto1_word(&s,uid^x,0);
        if((x^ks)==C){ printf("HIT d=%u Nt2=%08x ks=%08x\n",d,x,ks); if(++hits>10) break; }
        x=prng_successor(x,1);
    }
    printf("hits=%d\n",hits);
    return 0;
}
