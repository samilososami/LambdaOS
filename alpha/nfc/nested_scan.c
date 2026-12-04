#include <stdio.h>
#include <stdint.h>
#include <stdlib.h>
#include "crypto01.h"
int main(int argc,char**argv){
    if(argc<6){fprintf(stderr,"usage: %s key uid nt nr_enc D [maxoff]\n",argv[0]);return 1;}
    uint64_t key=strtoull(argv[1],0,16);
    uint32_t uid=strtoul(argv[2],0,16), nt=strtoul(argv[3],0,16);
    uint32_t nre=strtoul(argv[4],0,16), D=strtoul(argv[5],0,16);
    int maxoff=argc>6?atoi(argv[6]):256;
    struct Crypto1State st; crypto1_init(&st,key);
    crypto1_word(&st,uid^nt,0);
    uint32_t ks1=crypto1_word(&st,nre,1);
    uint32_t nr=nre^ks1;
    printf("nr=%08x\n",nr);
    crypto1_word(&st,0,0); crypto1_word(&st,0,0);
    uint32_t *ks=malloc(sizeof(uint32_t)*(maxoff+4));
    struct Crypto1State s2=st;
    for(int k=0;k<=maxoff;k++){
        struct Crypto1State s3=s2;
        uint32_t w=0;
        for(int i=0;i<4;i++){ uint8_t b=crypto1_byte(&s3,0,0); w=(w<<8)|b; }
        ks[k]=w;
        crypto1_byte(&s2,0,0);
    }
    int hits=0; uint32_t x=nt;
    for(uint32_t d=0; d<65535; d++){
        struct Crypto1State sl; crypto1_init(&sl,key);
        uint32_t ksload=crypto1_word(&sl,uid^x,0);
        uint32_t C=x^ksload;
        uint32_t obs=D^C;
        for(int k=0;k<=maxoff;k++){
            if(obs==ks[k]){
                printf("HIT d=%u Nt2=%08x C=%08x ctrl_ks=%08x off=%d\n",d,x,C,obs,k);
                if(++hits>20) goto done;
            }
        }
        x=prng_successor(x,1);
    }
done:
    printf("hits=%d\n",hits);
    return 0;
}
