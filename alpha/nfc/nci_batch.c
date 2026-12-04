#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <sys/ioctl.h>
#define SEC_NFC_SET_MODE _IOW('S', 1, unsigned int)
#define SEC_NFC_WAKEUP _IOW('S', 3, unsigned int)
static int f;
static long now_ms(void){ struct timespec ts; clock_gettime(CLOCK_MONOTONIC,&ts); return ts.tv_sec*1000L+ts.tv_nsec/1000000L; }
static int wr(const uint8_t*d,int n){ for(int t=0;t<10;t++){ if(write(f,d,n)==n) return 0; if(errno!=EAGAIN&&errno!=ERESTART) return -1; usleep(1000);} return -1; }
static int rd(uint8_t*h,uint8_t*pl,int*plen,int ms){
    long end=now_ms()+ms;
    while(now_ms()<=end){
        uint8_t hd[3]; int r=read(f,hd,3);
        if(r==3){
            h[0]=hd[0];h[1]=hd[1];h[2]=hd[2]; int n=hd[2]; *plen=n;
            if(n>0&&n<300){ int got=0; long e2=now_ms()+200; while(got<n&&now_ms()<=e2){ int m=read(f,pl+got,n-got); if(m>0) got+=m; else usleep(200);} if(got<n) return -1; }
            return 0;
        }
        if(r<0&&errno!=EAGAIN&&errno!=ERESTART) return -1;
        usleep(200);
    }
    return -1;
}
static int wait_hdr(uint8_t w0,uint8_t w1,int ms,uint8_t*pl,int*plen){
    long end=now_ms()+ms;
    while(now_ms()<=end){
        uint8_t h[3]; int l;
        int rem=(int)(end-now_ms()); if(rem<1) rem=1;
        if(rd(h,pl,&l,rem)<0) break;
        if(h[0]==w0&&h[1]==w1) { *plen=l; return 0; }
    }
    return -1;
}
static int sendcmd(const uint8_t*b,int n,int g0,int g1,int ms){
    if(wr(b,n)<0) return -1;
    uint8_t h[3],pl[300]; int l;
    for(int t=0;t<ms/10;t++){ if(wait_hdr(0x40+g0,g1,10,pl,&l)==0) return 0; }
    return -1;
}
static int init_nci(void){
    const struct { const uint8_t *b; int n,g0,g1; } cmds[] = {
      {(const uint8_t[]){0x22,0x01,0x02,0x01,0x00},5,2,1},
      {(const uint8_t[]){0x22,0x01,0x02,0x02,0x00},5,2,1},
      {(const uint8_t[]){0x21,0x06,0x01,0x00},4,1,6},
      {(const uint8_t[]){0x20,0x05,0x01,0x01},4,0,5},
      {(const uint8_t[]){0x2f,0x28,0x01,0x12},4,0xf,0x28},
      {(const uint8_t[]){0x20,0x00,0x01,0x01},4,0,0},
      {(const uint8_t[]){0x20,0x01,0x00},3,0,1},
      {(const uint8_t[]){0x21,0x01,0x02,0x00,0x00},5,1,1},
      {(const uint8_t[]){0x21,0x00,0x07,0x02,0x04,0x03,0x02,0x05,0x03,0x03},10,1,0},
      {(const uint8_t[]){0x20,0x02,0x0e,0x02,0x51,0x08,0x01,0xfe,0xff,0xff,0xff,0xff,0xff,0xff,0x58,0x01,0x07},17,0,2},
      {(const uint8_t[]){0x22,0x00,0x01,0x01},4,2,0},
      {(const uint8_t[]){0x22,0x01,0x02,0x01,0x01},5,2,1},
      {(const uint8_t[]){0x20,0x04,0x06,0x03,0x01,0x01,0x02,0x01,0x01},9,0,4},
      {(const uint8_t[]){0x20,0x02,0x04,0x01,0x19,0x01,0x01},7,0,2},
      {(const uint8_t[]){0x20,0x02,0x10,0x05,0x30,0x01,0x04,0x31,0x01,0x00,0x32,0x01,0x20,0x38,0x01,0x00,0x50,0x01,0x00},19,0,2},
      {(const uint8_t[]){0x20,0x02,0x05,0x01,0x00,0x02,0xf4,0x01},8,0,2},
      {(const uint8_t[]){0x21,0x03,0x0f,0x07,0x00,0x01,0x01,0x01,0x02,0x01,0x80,0x01,0x82,0x01,0x06,0x01,0x70,0x01},18,1,3},
    };
    for(unsigned i=0;i<sizeof(cmds)/sizeof(cmds[0]);i++) if(sendcmd(cmds[i].b,cmds[i].n,cmds[i].g0,cmds[i].g1,800)<0) return -1;
    return 0;
}
static int replay(const char*path){
    FILE*fp=fopen(path,"r"); if(!fp) return -1; char line[2048]; int n=0;
    while(fgets(line,sizeof(line),fp)){
        uint8_t b[400]; int m=0; char*p=line;
        while(*p&&m<400){ unsigned v; if(sscanf(p,"%2x",&v)!=1) break; b[m++]=v; p+=2; while(*p==' ')p++; }
        if(m<=0) continue;
        uint8_t en[]={0x2f,0x28,0x03,0x01,0xff,0xff};
        wr(en,sizeof(en)); { uint8_t h[3],pl[300]; int l; rd(h,pl,&l,100); }
        wr(b,m); { uint8_t h[3],pl[300]; int l; rd(h,pl,&l,100); }
        n++;
    }
    fclose(fp); return n;
}
static int g_nodeact=0; static int g_nowait=0; static int g_delay_us=3000; static int g_poll_ms=120; static int g_nopoll=0; static int g_resetmode=0; static int g_debug=0; static int g_deacttype=1; static int g_fails=0; static long g_tact=0; static long g_tauth0=0; static int g_att=0; static long g_tdeact=0; static long g_tpoll=0; static int g_deact_to=0; static int g_poll_to=0;
static int activate(void){
    if(!g_nodeact){ long td=now_ms(); uint8_t d[]={0x21,0x06,0x01,(uint8_t)g_deacttype}; wr(d,4);
      uint8_t h0[3],pl0[300]; int l0; if(wait_hdr(0x41,0x06,30,pl0,&l0)<0) g_deact_to++;
      if(g_resetmode==3){ uint8_t z[]={0x21,0x03,0x01,0x00}; wr(z,4); wait_hdr(0x41,0x03,30,pl0,&l0); usleep(3000); }
      g_tdeact+=now_ms()-td; }
    if(g_nopoll) return 0;
    if(g_resetmode==3){ usleep(g_delay_us); return 0; }
    long tp=now_ms(); uint8_t p[]={0x21,0x03,0x03,0x01,0x00,0x01}; wr(p,6);
    uint8_t h[3],pl[300]; int l; int r=0;
    if(g_nowait){ usleep(g_delay_us); } else { r=wait_hdr(0x61,0x05,g_poll_ms,pl,&l); }
    g_tpoll+=now_ms()-tp; if(r<0) g_poll_to++;
    return 0;
}
static int auth_cmd(int sector,const uint8_t*k,int ms,int *st){ if(g_debug) printf("  auth sector %d key %02x%02x..\n",sector,k[0],k[1]);
    uint8_t b[12]={0x00,0x00,0x09,0x40,(uint8_t)sector,0x10,k[0],k[1],k[2],k[3],k[4],k[5]};
    if(wr(b,12)<0) return -1;
    long end=now_ms()+ms;
    while(now_ms()<=end){
        uint8_t h[3],pl[300]; int l; int rem=(int)(end-now_ms()); if(rem<1)rem=1;
        if(rd(h,pl,&l,rem)<0) break;
        if(g_debug) printf("  auth frame %02x %02x len=%d pl0=%02x pl1=%02x\n",h[0],h[1],l,l?pl[0]:0,l>1?pl[1]:0);
        if(h[0]==0x00&&h[1]==0x00&&l>=2&&pl[0]==0x40){ *st=pl[1]; return 0; }
    }
    return -1;
}
static int g_target=1;
static int read_block4(void){
    uint8_t b[6]={0x00,0x00,0x03,0x10,0x30,(uint8_t)(g_target*4)}; wr(b,6);
    long end=now_ms()+200;
    while(now_ms()<=end){
        uint8_t h[3],pl[300]; int l; int rem=(int)(end-now_ms()); if(rem<1)rem=1;
        if(rd(h,pl,&l,rem)<0) break;
        if(h[0]==0x00&&h[1]==0x00&&l>=18&&pl[0]==0x10){
            printf("READ4:"); for(int i=0;i<l;i++) printf(" %02x",pl[i]); printf("\n"); return 0;
        }
    }
    return -1;
}
static int hex2bin(const char*s,uint8_t*out){ int n=0; while(*s&&n<6){ unsigned v; if(sscanf(s,"%2x",&v)!=1)break; out[n++]=v; s+=2;} return n; }
int main(int argc,char**argv){
    setvbuf(stdout,NULL,_IONBF,0);
    if(argc<5){fprintf(stderr,"usage: %s keyfile start count progressfile\n",argv[0]);return 1;}
    const char*kf=argv[1]; long start=atol(argv[2]); long count=atol(argv[3]); const char*pf=argv[4]; if(argc>5) g_nodeact=atoi(argv[5]); if(argc>6) g_nowait=atoi(argv[6]); if(argc>7) g_target=atoi(argv[7]); if(argc>8) g_delay_us=atoi(argv[8]); if(argc>9) g_poll_ms=atoi(argv[9]); if(argc>10) g_nopoll=atoi(argv[10]); if(argc>11) g_resetmode=atoi(argv[11]); if(argc>12) g_debug=atoi(argv[12]); if(argc>13) g_deacttype=atoi(argv[13]);
    f=open("/dev/sec-nfc",O_RDWR); if(f<0){perror("open");return 1;}
    fcntl(f,F_SETFL,fcntl(f,F_GETFL,0)|O_NONBLOCK);
    if(ioctl(f,SEC_NFC_SET_MODE,1)<0){perror("setmode");return 1;}
    usleep(120000); ioctl(f,SEC_NFC_WAKEUP,1); usleep(20000);
    if(init_nci()<0){printf("init failed\n");return 1;}
    int nr=replay("/data/local/tmp/rfinit36.txt"); printf("replayed %d\n",nr);
    /* load keys */
    FILE*fp=fopen(kf,"r"); if(!fp){perror(kf);return 1;}
    char line[64]; long idx=0; long done=0; long t_start=now_ms();
    long t_reset=0,t_auth0=0,t_cand=0;
    static uint8_t key[6]; const uint8_t K0[6]={0x9f,0xae,0xc3,0xb4,0xf7,0x2d};
    long found=-1;
    while(fgets(line,sizeof(line),fp)){
        if(idx<start){ idx++; continue; }
        if(done>=count) break;
        if(hex2bin(line,key)!=6){ idx++; continue; }
        long t0=now_ms();
        int ok=0;
        for(int attempt=0;attempt<3 && !ok;attempt++){
            long ta=now_ms();
            if(activate()<0) { g_tact+=now_ms()-ta; continue; }
            g_tact+=now_ms()-ta; g_att++;
            long tb=now_ms(); int st=0;
            if(auth_cmd(0,K0,150,&st)==0&&st==0x00) ok=1;
            g_tauth0+=now_ms()-tb;
        }
        long t1=now_ms();
        if(!ok){ printf("session fail at idx %ld, skip\n",idx); g_fails++; idx++; done++; continue; }
        int st=0; int r=auth_cmd(g_target,key,200,&st);
        long t2=now_ms();
        t_reset+=t1-t0; t_auth0+=t1-t0; t_cand+=t2-t1;
        if(r==0&&st==0x00){
            printf("FOUND idx=%ld key=%02x%02x%02x%02x%02x%02x\n",idx,key[0],key[1],key[2],key[3],key[4],key[5]);
            read_block4(); found=idx; break;
        }
        idx++; done++;
        if(done%10==0){
            long el=now_ms()-t_start;
            FILE*g=fopen(pf,"w"); if(g){fprintf(g,"%ld\n",idx);fclose(g);}
            printf("progress idx=%ld done=%ld elapsed=%ldms rate=%.1f/s reset=%ld auth0=%ld cand=%ld act=%ld auth0only=%ld attempts=%d deact=%ld(dto=%d) poll=%ld(pto=%d)\n",
                   idx,done,el,1000.0*done/el,t_reset,t_auth0,t_cand,g_tact,g_tauth0,g_att,g_tdeact,g_deact_to,g_tpoll,g_poll_to);
        }
    }
    fclose(fp);
    if(found<0){ FILE*g=fopen(pf,"w"); if(g){fprintf(g,"%ld\n",idx);fclose(g);} }
    printf("END idx=%ld done=%ld fails=%d found=%ld elapsed=%ldms deact=%ld poll=%ld auth0=%ld cand=%ld attempts=%d\n",idx,done,g_fails,found,now_ms()-t_start,g_tdeact,g_tpoll,g_tauth0,t_cand,g_att);
    close(f); return found>=0?0:2;
}
