// Dedicated NFC session: write magic_image, smash, then serve commands over
// stdin while holding /dev/sec-nfc (closing it powers the chip down and the
// bootloader refuses the modified app). Commands:
//   init | act [ms] | auth <block> <key12hex> | readblk <block>
//   rd <addr> <len> | dump <addr> <len> [chunk] | w <hex> | rf [ms] | sleep <ms> | q
#include <errno.h>
#include "sec_nfc.h"
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <time.h>
#include <unistd.h>
#include "crypto01.h"

static int f;
static uint8_t frame[512];
static int frame_len, hdr0, hdr1, iwant;

static int rd_exact(uint8_t *b, int n, int timeout_ms) {
  for (int t = 0; t < timeout_ms / 10; t++) {
    usleep(10000);
    if (read(f, b, n) == n) return 0;
  }
  return -1;
}

/* one NCI frame, header + payload; prints it; returns payload len or -1 */
static int readFrame(int timeout_ms) {
  for (int t = 0; t < timeout_ms / 10; t++) {
    usleep(10000);
    uint8_t h[3];
    if (read(f, h, 3) != 3) continue;
    hdr0 = h[0]; hdr1 = h[1];
    int len = h[2];
    printf("RD %02x %02x len=%d", hdr0, hdr1, len);
    frame_len = 0;
    if (len > 0 && len < 500) {
      if (rd_exact(frame, len, 500) < 0) { printf(" (short)\n"); return -1; }
      frame_len = len;
      printf(" |");
      for (int i = 0; i < len; i++) printf(" %02x", frame[i]);
    }
    printf("\n");
    return len;
  }
  return -1;
}

static int w(const uint8_t *d, int n) {
  int last = 0;
  for (int t = 0; t < 20; t++) {
    errno = 0;
    int r = write(f, d, n);
    if (r == n) return 0;
    last = errno;
    usleep(10000);
  }
  printf("WR failed n=%d errno=%d\n", n, last);
  return -1;
}

static void pulse(void) {
  ioctl(f, SEC_NFC_WAKEUP, SEC_NFC_WAKE_UP);
  usleep(2000);
}

static void drain(int ms) {
  uint8_t b[512];
  for (int t = 0; t < ms / 10; t++) {
    usleep(10000);
    int r = read(f, b, sizeof(b));
    if (r > 0) {
      printf("DRAIN %d:", r);
      for (int i = 0; i < r; i++) printf(" %02x", b[i]);
      printf("\n");
    }
  }
}

static int sendCmd(const uint8_t *src, int len, int gid, int oid, int timeout_ms) {
  if (w(src, len) < 0) return -1;
  for (int t = 0; t < timeout_ms / 50; t++) {
    int l = readFrame(50);
    if (l < 0) continue;
    if (hdr0 == 0x40 + gid && hdr1 == oid) return 0;
    if (hdr0 == 0x60 && hdr1 == 0x07 && frame_len > 0)
      printf("!! CORE_GENERIC_ERROR %02x\n", frame[0]);
  }
  printf("(no rsp %02x %02x)\n", gid, oid);
  return -1;
}

static int init_nci(void) {
  const struct { const uint8_t *b; int n, gid, oid; } cmds[] = {
      {(const uint8_t[]){0x22,0x01,0x02,0x01,0x00},5,2,1},
      {(const uint8_t[]){0x22,0x01,0x02,0x02,0x00},5,2,1},
      {(const uint8_t[]){0x21,0x06,0x01,0x00},4,1,6},
      {(const uint8_t[]){0x20,0x05,0x01,0x01},4,0,5},
      {(const uint8_t[]){0x2f,0x28,0x01,0x12},4,0xf,0x28},
      {(const uint8_t[]){0x20,0x00,0x01,0x01},4,0,0},
      {(const uint8_t[]){0x20,0x01,0x00},3,0,1},
      {(const uint8_t[]){0x21,0x01,0x02,0x00,0x00},5,1,1},
      {(const uint8_t[]){0x21,0x00,0x07,0x02,0x04,0x03,0x02,0x05,0x03,0x03},10,1,0},
      {(const uint8_t[]){0x20,0x02,0x0e,0x02,0x51,0x08,0x01,0xfe,0xff,0xff,
                         0xff,0xff,0xff,0xff,0x58,0x01,0x07},17,0,2},
      {(const uint8_t[]){0x22,0x00,0x01,0x01},4,2,0},
      {(const uint8_t[]){0x22,0x01,0x02,0x01,0x01},5,2,1},
      {(const uint8_t[]){0x20,0x04,0x06,0x03,0x01,0x01,0x02,0x01,0x01},9,0,4},
      {(const uint8_t[]){0x20,0x02,0x04,0x01,0x19,0x01,0x01},7,0,2},
      {(const uint8_t[]){0x20,0x02,0x10,0x05,0x30,0x01,0x04,0x31,0x01,0x00,0x32,
                         0x01,0x20,0x38,0x01,0x00,0x50,0x01,0x00},19,0,2},
      {(const uint8_t[]){0x20,0x02,0x05,0x01,0x00,0x02,0xf4,0x01},8,0,2},
      {(const uint8_t[]){0x21,0x03,0x0f,0x07,0x00,0x01,0x01,0x01,0x02,0x01,
                         0x80,0x01,0x82,0x01,0x06,0x01,0x70,0x01},18,1,3},
  };
  for (unsigned i = 0; i < sizeof(cmds)/sizeof(cmds[0]); i++)
    if (sendCmd(cmds[i].b, cmds[i].n, cmds[i].gid, cmds[i].oid, 800) < 0) {
      printf("init step %u failed\n", i);
      return -1;
    }
  return 0;
}

static int wait_activation(int timeout_ms) {
  for (int t = 0; t < timeout_ms / 100; t++) {
    int l = readFrame(100);
    if (l < 0) continue;
    if (hdr0 == 0x61 && hdr1 == 0x03 && frame_len >= 4) {
      uint8_t sel[6] = {0x21, 0x04, 0x03, frame[0], frame[1], 0x01};
      printf("-- select disc=%02x proto=%02x intf=01\n", frame[0], frame[1]);
      sendCmd(sel, sizeof(sel), 1, 4, 800);
      continue;
    }
    if (hdr0 == 0x61 && hdr1 == 0x05 && frame_len >= 10) {
      printf("ACTIVATED disc=%02x intf=%02x proto=%02x mode=%02x\n",
             frame[0], frame[1], frame[2], frame[3]);
      return 0;
    }
  }
  return -1;
}

static int send_data(const uint8_t *p, int n, int wait_ms) {
  uint8_t buf[300];
  buf[0] = 0x00; buf[1] = 0x00; buf[2] = (uint8_t)n;
  memcpy(buf + 3, p, n);
  printf("-- data %d bytes\n", n);
  if (w(buf, n + 3) < 0) return -1;
  static uint8_t last[64]; static int last_len;
  last_len = 0;
  for (int i = 0; i < wait_ms / 100; i++) {
    int l = readFrame(100);
    if (l < 0) continue;
    if (hdr0 == 0x60 && hdr1 == 0x07 && frame_len > 0)
      printf("!! CORE_GENERIC_ERROR %02x\n", frame[0]);
    if (hdr0 == 0x61 && hdr1 == 0x06) { printf("!! deactivated\n"); continue; }
    if ((hdr0 & 0xf0) == 0x00) {
      last_len = frame_len < 64 ? frame_len : 64;
      memcpy(last, frame, last_len);
      printf("RSP:");
      for (int i = 0; i < last_len; i++) printf(" %02x", last[i]);
      printf("\n");
      return 0;
    }
  }
  printf("(no data rsp)\n");
  return -1;
}

/* ---- firmware write + smash (from nfc_magic_test / nfc_decoy) ---- */
static int on_off = 0, mode_on = 1;

static int wdata(uint8_t *d, int n) {
  usleep(10000);
  if (!mode_on) on_off = 0;
  d[0] = (d[0] & 0x7f) | on_off;
  on_off ^= 0x80;
  return w(d, n);
}

static int rdata(uint8_t *d) {
  usleep(10000);
  int n = mode_on ? 4 : 3;
  if (read(f, d, n) != n) return -1;
  int len = mode_on ? (d[2] | (d[3] << 8)) : d[2];
  if (len > 0 && len < 5000) {
    for (int got = 0, t = 0; got < len && t < 100; t++) {
      int r = read(f, d + 3 + got, len - got);
      if (r > 0) got += r; else usleep(2000);
    }
  }
  return len;
}

static void resetDevice(void) {
  uint8_t d[8] = {0x00, 0x01, 0x00, 0x00}, buf[512];
  on_off = 0; mode_on = 1;
  ioctl(f, SEC_NFC_SET_MODE, SEC_NFC_MODE_OFF);
  ioctl(f, SEC_NFC_SET_MODE, SEC_NFC_MODE_BOOTLOADER);
  ioctl(f, SEC_NFC_WAKEUP, SEC_NFC_WAKE_UP);
  wdata(d, 4);
  rdata(buf);
}

static int write_image(const char *path) {
  uint8_t dat2[] = {0x80,0x02,0x04,0x00,0x20,0x00,0x80,0x00};
  uint8_t sha1[] = {0x02,0x00,0x20,0x00,0xdb,0xd0,0x46,0xe0,0xb7,0xae,0x07,0x9f,
                    0x59,0x2b,0xd2,0x45,0x03,0x92,0x23,0xb6,0xb3,0x9c,0x0c,0xd5,
                    0x00,0x96,0x30,0x57,0xfd,0xb2,0x9a,0x64,0x44,0x90,0xa7,0x75};
  uint8_t sig[] = {0x82,0x00,0x80,0x00,
      0x0c,0xb8,0x78,0xa4,0xda,0xa5,0x66,0x6e,0xd9,0x14,0x12,0xf0,0x06,0x50,
      0x71,0x10,0xc8,0xe8,0x3d,0x40,0xc5,0x67,0x3c,0x52,0xf5,0xd1,0xfc,0x73,
      0x83,0x18,0xae,0x68,0xef,0xe2,0x53,0xb9,0xca,0xfa,0xe7,0xb2,0x4b,0x4d,
      0x5b,0xf3,0x3f,0x05,0x7e,0xb9,0xf2,0xf5,0x37,0x19,0x10,0x24,0x41,0x48,
      0xde,0x83,0xde,0x51,0xdd,0x9b,0x71,0x82,0x44,0xf6,0x1f,0x20,0x3c,0x08,
      0xd7,0xe2,0x2b,0xd3,0x34,0xf0,0x77,0xf9,0xd6,0xbd,0x9e,0x89,0xd1,0xde,
      0x36,0x13,0x8a,0x76,0x41,0x32,0xcd,0x88,0xe2,0x4c,0x12,0xe5,0x95,0xbd,
      0x4b,0xcd,0x1c,0x96,0x81,0x70,0xb0,0xf3,0x17,0xfd,0x1c,0x77,0x4d,0xda,
      0x31,0x60,0x38,0x03,0x35,0xd7,0xb5,0x7b,0xba,0xf7,0x61,0xfa,0x65,0x28,
      0xb4,0x04};
  uint8_t buf[521];
  wdata(dat2, sizeof(dat2)); rdata(buf);
  wdata(sha1, sizeof(sha1)); rdata(buf);
  wdata(sig, sizeof(sig)); rdata(buf);

  int rf = open(path, O_RDONLY);
  if (rf < 0) { perror(path); return -1; }
  uint32_t inc = 0x2000, end = 0x2000 + 0x25000;
  while (inc < end) {
    uint8_t sa[] = {0x00,0x04,0x04,0x00,0x00,0x30,0x00,0x00};
    sa[4] = inc; sa[5] = inc >> 8; sa[6] = inc >> 16;
    wdata(sa, sizeof(sa)); rdata(buf);
    for (int j = 0; j < 16; j++) {
      uint8_t pkt[260] = {0x02, 0x00, 0x00, 0x01};
      if (read(rf, pkt + 4, 256) != 256) { close(rf); return -1; }
      wdata(pkt, 260); rdata(buf);
      inc += 256;
    }
  }
  close(rf);
  uint8_t t[] = {0x80, 0x05, 0x00, 0x00};
  wdata(t, 4); rdata(buf);
  return 0;
}

static void smash(void) {
  uint8_t buf[512];
  uint8_t head[] = {0x80,0x02,0x04,0x00,0xa0,0x02,0x80,0x00};
  wdata(head, sizeof(head)); rdata(buf);
  uint8_t sha1[] = {0x02,0x00,0x14,0x00,0x80,0x6c,0xfe,0x9a,0xab,0xfc,0xb4,0x73,
                    0x1c,0x7a,0x39,0x80,0xbf,0x1d,0xad,0x6f,0x44,0x24,0x01,0x6f};
  wdata(sha1, sizeof(sha1)); rdata(buf);
  uint8_t sig[] = {0x82,0x00,0x80,0x00,
      0x53,0x23,0xE5,0xA0,0x6B,0x88,0x9F,0x46,0xA8,0x41,0xAD,0x82,0xD2,0x25,
      0x68,0xB4,0x46,0x41,0x25,0x78,0x18,0xE4,0x12,0x4B,0x07,0x67,0x1A,0x02,
      0x13,0xDD,0x29,0xC8,0x64,0x5A,0x7E,0x3E,0x03,0x11,0x4C,0x3B,0xC6,0x41,
      0xD4,0xC3,0x2C,0x9D,0x03,0x42,0xE7,0xA7,0x9A,0x88,0x3B,0xA0,0x36,0x3E,
      0x8F,0x2C,0xB0,0x59,0xEF,0x46,0x1C,0xAD,0xAC,0x74,0xD5,0xFB,0xB5,0xAA,
      0x89,0x5C,0x59,0x27,0x65,0xFE,0x85,0xF6,0xB2,0xA9,0xF7,0x1C,0xF5,0xAD,
      0x81,0xD8,0x22,0x46,0x5A,0x6D,0x0F,0x08,0x74,0x71,0xEE,0xF8,0xFD,0x1A,
      0xC0,0x1B,0x07,0xD7,0xF3,0x81,0xB6,0x7B,0xDA,0xA5,0x8F,0x07,0x3D,0xE6,
      0x0A,0x90,0x6F,0x20,0x4D,0xE8,0xEF,0xAB,0x48,0x11,0xD2,0xF6,0xCF,0x79,
      0x12,0x77};
  wdata(sig, sizeof(sig)); rdata(buf);
  uint8_t s1[260];
  memset(s1, 0, sizeof(s1));
  s1[0]=0x02; s1[1]=0x00; s1[2]=0x00; s1[3]=0x01;
  for (int i = 4; i < 260; i += 2) { s1[i] = 0xFA; s1[i+1] = 0xCE; }
  wdata(s1, 260); rdata(buf); wdata(s1, 260); rdata(buf);
  uint8_t s2[144];
  s2[0]=0x02; s2[1]=0x00; s2[2]=0x8c; s2[3]=0x00;
  for (int i = 4; i < 144; i += 4) {
    s2[i]=0x65; s2[i+1]=0x01; s2[i+2]=0x00; s2[i+3]=0x00;
  }
  wdata(s2, sizeof(s2)); rdata(buf);
  mode_on = 0;  /* post-smash framing */
}

/* arbitrary read through the handler: 2f 28 06 05 addr32 len */
static int hread(uint32_t addr, int len) {
  uint8_t cmd[9] = {0x2f,0x28,0x06,0x05,0,0,0,0,(uint8_t)len};
  cmd[4]=addr; cmd[5]=addr>>8; cmd[6]=addr>>16; cmd[7]=addr>>24;
  if (w(cmd, 9) < 0) return -1;
  for (int t = 0; t < 200; t++) {
    uint8_t h[3];
    usleep(5000);
    if (read(f, h, 3) != 3) continue;
    int n = h[2];
    printf("RD %02x %02x len=%d", h[0], h[1], n);
    if (h[0] == 0x4f && h[1] == 0x28 && n > 0 && n < 280) {
      uint8_t b[280];
      if (rd_exact(b, n, 500) < 0) { printf(" (short)\n"); return -1; }
      printf(" |");
      for (int i = 0; i < n; i++) printf(" %02x", b[i]);
      printf("\n");
      return n;
    }
    printf(" |");
    uint8_t b[280];
    int m = rd_exact(b, n, 500);
    if (m == 0) { for (int i = 0; i < n; i++) printf(" %02x", b[i]); }
    printf("\n");
    return -1;
  }
  printf("(no rsp)\n");
  return -1;
}

/* read via the handler, returning the payload after the status byte */
static int hread_raw(uint32_t addr, int len, uint8_t *out) {
  uint8_t cmd[9] = {0x2f,0x28,0x06,0x05,0,0,0,0,(uint8_t)len};
  cmd[4]=addr; cmd[5]=addr>>8; cmd[6]=addr>>16; cmd[7]=addr>>24;
  if (w(cmd, 9) < 0) return -1;
  for (int t = 0; t < 200; t++) {
    uint8_t h[3]; usleep(5000);
    if (read(f, h, 3) != 3) continue;
    int n = h[2];
    if (h[0] == 0x4f && h[1] == 0x28 && n > 0 && n < 280) {
      uint8_t b[280];
      if (rd_exact(b, n, 500) < 0) return -1;
      memcpy(out, b + 1, n - 1);
      return n - 1;
    }
    uint8_t b[280]; rd_exact(b, n, 500);
    return -1;
  }
  return -1;
}

/* tight-poll one NCI frame (1 ms) for the fast auth path */
static int fast_frame(uint8_t *h, uint8_t *pl, int *plen, int ms) {
  for (int t = 0; t < ms; t++) {
    if (read(f, h, 3) == 3) {
      int n = h[2]; *plen = n;
      if (n > 0 && n < 280) {
        for (int k = 0; k < 60; k++) {
          int r = read(f, pl, n);
          if (r == n) return 0;
          usleep(500);
        }
        return -1;
      }
      return 0;
    }
    usleep(1000);
  }
  return -1;
}

static int hex2bin(const char *s, uint8_t *out, int max) {
  int n = 0;
  while (*s && n < max) {
    unsigned v; if (sscanf(s, "%2x", &v) != 1) break;
    out[n++] = v; s += 2;
    if (*s == ' ') s++;
  }
  return n;
}

int main(int argc, char **argv) {
  setvbuf(stdout, NULL, _IONBF, 0);
  const char *img = argc > 1 ? argv[1] : "magic_image.bin";
  f = open("/dev/sec-nfc", O_RDWR);
  if (f < 0) { perror("open"); return 1; }
  fcntl(f, F_SETFL, fcntl(f, F_GETFL, 0) | O_NONBLOCK);

  printf("== write %s\n", img);
  resetDevice();
  if (write_image(img) < 0) { printf("write failed\n"); return 1; }
  printf("== smash\n");
  resetDevice();
  smash();
  printf("== session open\n");
  drain(200);

  char line[512];
  while (fgets(line, sizeof(line), stdin)) {
    char *s = line; while (*s == ' ' || *s == '\t') s++;
    if (!*s || *s == '\n' || *s == '#') continue;
    if (!strncmp(s, "init", 4)) { init_nci(); }
    else if (!strncmp(s, "act", 3)) { int ms = s[3] ? atoi(s + 3) : 20000; printf("act => %d\n", wait_activation(ms)); }
    else if (!strncmp(s, "auth", 4)) {
      int blk = 4; char key[32] = "[clave-privada]";
      sscanf(s + 4, "%d %12s", &blk, key);
      uint8_t k[6]; hex2bin(key, k, 6);
      uint8_t a[9] = {0x40, (uint8_t)(blk / 4), 0x10};
      memcpy(a + 3, k, 6);
      send_data(a, 9, 800);
    }
    else if (!strncmp(s, "readblk", 7)) {
      int blk = atoi(s + 7); uint8_t r[3] = {0x10, 0x30, (uint8_t)blk};
      send_data(r, 3, 800);
    }
    else if (!strncmp(s, "mfcauth", 7)) {
      int blk = 4; char keyhex[32] = "[clave-privada]"; int nto = 0, cho = 0;
      sscanf(s + 7, "%d %12s %d %d", &blk, keyhex, &nto, &cho);
      uint8_t k6[6]; hex2bin(keyhex, k6, 6);
      uint64_t key = 0; for (int i = 0; i < 6; i++) key = (key << 8) | k6[i];
      uint32_t uid = 0xebcc6665;
      uint8_t frame3[3] = {0x00, 0x00, 0x03};
      uint8_t auth3[3] = {0x10, 0x60, (uint8_t)blk};
      w(frame3, 3); w(auth3, 3); readFrame(1200);
      uint8_t rx[16];
      if (hread_raw(0x40020200, 16, rx) < 0) { printf("rx read failed\n"); continue; }
      uint32_t nt = nto
          ? ((uint32_t)rx[0] | ((uint32_t)rx[1] << 8) | ((uint32_t)rx[2] << 16) | ((uint32_t)rx[3] << 24))
          : (((uint32_t)rx[0] << 24) | ((uint32_t)rx[1] << 16) | ((uint32_t)rx[2] << 8) | (uint32_t)rx[3]);
      printf("rx=%02x %02x %02x %02x nt=%08x uid=%08x key=%012llx nto=%d cho=%d\n",
             rx[0],rx[1],rx[2],rx[3], nt, uid, (unsigned long long)key, nto, cho);
      uint32_t p64 = prng_successor(nt, 64);
      struct Crypto1State st; crypto1_init(&st, key);
      crypto1_word(&st, uid ^ nt, 0);
      uint32_t nr = 0x12345678;
      uint32_t ks1 = crypto1_word(&st, nr, 0);   uint32_t nr_enc = nr ^ ks1;
      uint32_t ks2 = crypto1_word(&st, p64, 0);  uint32_t ar_enc = p64 ^ ks2;
      printf("p64=%08x nr_enc=%08x ar_enc=%08x\n", p64, nr_enc, ar_enc);
      uint8_t ch[12] = {0x00,0x00,0x09,0x10};
      if (cho) {
        ch[4]=nr_enc; ch[5]=nr_enc>>8; ch[6]=nr_enc>>16; ch[7]=nr_enc>>24;
        ch[8]=ar_enc; ch[9]=ar_enc>>8; ch[10]=ar_enc>>16; ch[11]=ar_enc>>24;
      } else {
        ch[4]=nr_enc>>24; ch[5]=nr_enc>>16; ch[6]=nr_enc>>8; ch[7]=nr_enc;
        ch[8]=ar_enc>>24; ch[9]=ar_enc>>16; ch[10]=ar_enc>>8; ch[11]=ar_enc;
      }
      w(ch, 12);
      readFrame(1500);
      readFrame(500);
    }
    else if (!strncmp(s, "mfcfast", 7)) {
      int blk = 4; char keyhex[32] = "[clave-privada]"; int nto = 0, cho = 0;
      sscanf(s + 7, "%d %12s %d %d", &blk, keyhex, &nto, &cho);
      uint8_t k6[6]; hex2bin(keyhex, k6, 6);
      uint64_t key = 0; for (int i = 0; i < 6; i++) key = (key << 8) | k6[i];
      uint32_t uid = 0xebcc6665;
      uint8_t auth[3] = {0x10, 0x60, (uint8_t)blk};
      uint8_t rcmd[9] = {0x2f,0x28,0x06,0x05,0x00,0x02,0x02,0x40,0x10};
      uint8_t h[3], pl[300]; int n;
      w(auth, 3);
      fast_frame(h, pl, &n, 500);   /* AUTH response */
      w(rcmd, 9);
      int got = 0;
      for (int t = 0; t < 6; t++) {
        if (fast_frame(h, pl, &n, 500) < 0) break;
        if (h[0] == 0x4f && h[1] == 0x28) { got = 1; break; }
      }
      if (!got) { printf("fast rx read failed\n"); continue; }
      uint8_t *rx = pl + 1;
      uint32_t nt = nto
          ? ((uint32_t)rx[0] | ((uint32_t)rx[1] << 8) | ((uint32_t)rx[2] << 16) | ((uint32_t)rx[3] << 24))
          : (((uint32_t)rx[0] << 24) | ((uint32_t)rx[1] << 16) | ((uint32_t)rx[2] << 8) | (uint32_t)rx[3]);
      printf("rx=%02x %02x %02x %02x nt=%08x nto=%d cho=%d\n", rx[0],rx[1],rx[2],rx[3], nt, nto, cho);
      uint32_t p64 = prng_successor(nt, 64);
      struct Crypto1State st; crypto1_init(&st, key);
      crypto1_word(&st, uid ^ nt, 0);
      uint32_t nr = 0x12345678;
      uint32_t ks1 = crypto1_word(&st, nr, 0);  uint32_t nr_enc = nr ^ ks1;
      uint32_t ks2 = crypto1_word(&st, p64, 0); uint32_t ar_enc = p64 ^ ks2;
      uint8_t ch[12] = {0x00,0x00,0x09,0x10};
      if (cho) {
        ch[4]=nr_enc; ch[5]=nr_enc>>8; ch[6]=nr_enc>>16; ch[7]=nr_enc>>24;
        ch[8]=ar_enc; ch[9]=ar_enc>>8; ch[10]=ar_enc>>16; ch[11]=ar_enc>>24;
      } else {
        ch[4]=nr_enc>>24; ch[5]=nr_enc>>16; ch[6]=nr_enc>>8; ch[7]=nr_enc;
        ch[8]=ar_enc>>24; ch[9]=ar_enc>>16; ch[10]=ar_enc>>8; ch[11]=ar_enc;
      }
      w(ch, 12);
      if (fast_frame(h, pl, &n, 800) == 0) {
        printf("chal rsp %02x %02x len=%d:", h[0],h[1],n);
        for (int i=0;i<n;i++) printf(" %02x", pl[i]);
        printf("\n");
      } else printf("chal no rsp\n");
    }
    else if (!strncmp(s, "rd", 2)) {
      unsigned addr; int len;
      if (sscanf(s + 2, "%x %d", &addr, &len) == 2) hread(addr, len);
    }
    else if (!strncmp(s, "dump", 4)) {
      unsigned addr; int len, chunk = 200;
      int n = sscanf(s + 4, "%x %d %d", &addr, &len, &chunk);
      if (n >= 2) for (int off = 0; off < len; off += chunk) {
        int c = len - off < chunk ? len - off : chunk;
        printf("@%08x ", addr + off);
        if (hread(addr + off, c) < 0) break;
        usleep(20000);
      }
    }
    else if (!strncmp(s, "w ", 2)) {
      uint8_t b[400]; int n = hex2bin(s + 2, b, sizeof(b));
      if (n > 0) { printf("WR %d\n", n); w(b, n); }
    }
    else if (!strncmp(s, "replayw ", 8)) { iwant = 1; goto do_replay; }
    else if (!strncmp(s, "replay ", 7)) { iwant = 0;
do_replay: {
      char path[128]; int pi = 0;
      for (char *q = s + (iwant ? 8 : 7); *q && *q != '\n' && *q != ' ' && pi < 127; q++) path[pi++] = *q;
      path[pi] = 0;
      FILE *fp = fopen(path, "r");
      if (!fp) { printf("no file [%s]\n", path); continue; }
      char l2[1024]; int n2 = 0;
      while (fgets(l2, sizeof(l2), fp)) {
        uint8_t b[400]; int n = hex2bin(l2, b, sizeof(b));
        if (n <= 0) continue;
        if (iwant) {
          uint8_t en[] = {0x2f, 0x28, 0x03, 0x01, 0xff, 0xff};
          w(en, sizeof(en));
          readFrame(10);
        }
        if (w(b, n) < 0) break;
        n2++;
        readFrame(50);  /* one frame only: extra empty reads deafen the chip */
      }
      fclose(fp);
      printf("replayed %d cmds\n", n2);
    } }
    else if (!strncmp(s, "rf", 2)) { readFrame(s[2] ? atoi(s + 2) : 500); }
    else if (!strncmp(s, "deact", 5)) { uint8_t d[] = {0x21,0x06,0x01,0x01}; w(d,4); readFrame(300); }
    else if (!strncmp(s, "sel", 3)) { uint8_t d[] = {0x21,0x04,0x03,0x01,0x81,0x80}; w(d,6); readFrame(1500); }
    else if (!strncmp(s, "wake", 4)) { pulse(); printf("pulsed\n"); }
    else if (!strncmp(s, "sleep", 5)) { usleep(atoi(s + 5) * 1000); }
    else if (!strncmp(s, "q", 1)) break;
    else printf("?\n");
  }
  printf("== end (chip powers down on close; restore stock after)\n");
  close(f);
  return 0;
}
