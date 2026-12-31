// SPDX-License-Identifier: GPL-3.0-only
/* osnd.c - FEV1(0x3D0000) + FSB4 이벤트 소리 부품. 설명은 osnd.h.
 * 짜임: 1 바탕  2 fev 읽기  3 fsb4  4 음성과 섞기(소리 스레드)  5 스트림 채우기  6 이벤트 계산(조종 쪽)  7 바깥에 내놓는 부름 */
#if !defined(_WIN32) && !defined(_GNU_SOURCE)
#define _GNU_SOURCE
#endif
#include "osnd.h"
#include <math.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#ifdef _WIN32
#include <windows.h>
typedef SRWLOCK Mtx;
#define mtx_init(m) InitializeSRWLock(m)
#define mtx_lock(m) AcquireSRWLockExclusive(m)
#define mtx_unlock(m) ReleaseSRWLockExclusive(m)
#define mtx_free(m) ((void)0)
#else
#include <pthread.h>
typedef pthread_mutex_t Mtx;
#define mtx_init(m) pthread_mutex_init(m, NULL)
#define mtx_lock(m) pthread_mutex_lock(m)
#define mtx_unlock(m) pthread_mutex_unlock(m)
#define mtx_free(m) pthread_mutex_destroy(m)
#endif
#define MINIMP3_ONLY_MP3
#define MINIMP3_FLOAT_OUTPUT
#define MINIMP3_IMPLEMENTATION
#if defined(__GNUC__)
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wunused-function"
#endif
#include "minimp3.h"
#if defined(__GNUC__)
#pragma GCC diagnostic pop
#endif

/* ==== 1 바탕 ======================================================================================= */
#define PI_F 3.14159265358979f
#define MIXN 1024            /* 한 번에 섞는 최대 프레임 */
#define SPF_MAX 1152         /* MP3 프레임 하나의 표본 수 */
#define RAMP 480             /* 크기가 바뀔 때 잇는 길이(프레임) */
#define CUT 144              /* 정지, 일시정지 때 줄이는 길이(3ms) */
#ifndef WARM
#define WARM 3               /* 반복점으로 돌아갈 때 미리 풀어 버리는 MP3 프레임 수 */
#endif
#define MAXPROJ 1024
#define MAXCAT 64
#define MAXBUS 128
#define NOCUT 22000.0f       /* 이 이상이면 저역 필터를 쓰지 않는다 */

#ifdef OSND_TEST                                       /* 비교 시험에서 무작위 값을 정해 준다 */
float osnd_test_vol[8] = { -1, -1, -1, -1, -1, -1, -1, -1 }, osnd_test_freq[8]; int osnd_test_nofilter = 0, osnd_test_ch = -1, osnd_test_loop = 0; const char *osnd_test_wave[8];
#endif
typedef _Atomic uint32_t AF;                     /* float 를 비트로 담는 원자값 */
static inline void af_set(AF *a, float f) { uint32_t u; memcpy(&u, &f, 4); atomic_store_explicit(a, u, memory_order_relaxed); }
static inline float af_get(AF *a) { uint32_t u = atomic_load_explicit(a, memory_order_relaxed); float f; memcpy(&f, &u, 4); return f; }
static inline float clampf(float x, float a, float b) { return x < a ? a : x > b ? b : x; }
static inline float raw2ratio(float raw) { return raw == 0.0f ? 1.0f : exp2f(4.0f * raw); }   /* FMOD 의 raw 1.0 = 4옥타브 */

typedef struct ABlk { struct ABlk *next; size_t used, cap; } ABlk;
typedef struct Arena { osnd_system *s; ABlk *b; } Arena;

/* ---- fev 자료 ---- */
typedef struct { float pos, val; uint32_t curve; } EnvPt;
enum { EK_NONE = 0, EK_VOL, EK_PAN, EK_LOWPASS, EK_REVERB, EK_ECHO };
typedef struct { uint8_t kind, idx, logmap; int16_t param; int npt; EnvPt *pt; } Env;
typedef struct { uint16_t sd, loop; float vol; } SInst;
typedef struct { uint16_t flags; int16_t param; uint16_t nsi, nenv; SInst *si; Env *env; } Layer;
typedef struct { const char *name; float lo, hi; uint8_t is_dist; } ParamT;
typedef struct { const char *name; uint32_t type; union { int32_t i; float f; const char *s; } v; } Prop;
typedef struct { uint32_t weight, idx, ms; uint16_t bank, type; } Wave;
typedef struct { const char *name; uint32_t mode; float vol, volrand, pitch, pitchrand; uint32_t nw, wsum; Wave *w; int last; } SDef;   /* 설정(cfg)을 풀어 넣음 */
typedef struct { float vol, volrand, pitch, pitchrand; int pri; uint32_t mode3d; float mind, maxd, cone[3], doppler, spread, panlevel, spk[8], dry, wet; int fadein, fadeout, oneshot, maxplay, behavior, steal; float spawn, spawnrand; } EvProps;

typedef struct Inst Inst;
typedef struct Proj Proj;
typedef struct EvT {
    const char *name; uint8_t guid[16]; EvProps p; uint32_t flags; int type;
    uint16_t nlay, nparam, nprop, nch; Layer *lay; ParamT *param; Prop *prop;
    Proj *proj; int cat, grp, idx; uint32_t projid, sysid; int len_ms;
    int ninst; Inst *fhead, *ftail, *phead, *ptail; void *user;
} EvT;
typedef struct { const char *name; int parent, nsub, nev, sub0, ev0; } Grp;                /* 하위 그룹은 한 덩어리로 이어져 있다 */
typedef struct Smp { uint32_t ofs, csize, len, ls, le, nfr; int freq; uint8_t ch, fmt, nst, ready; uint16_t spf, fstep; char name[32]; } Smp;  /* fmt 0 MP3, 1 PCM16, 2 PCM8 */
typedef struct Bank { struct Bank *next; char name[72]; int ref, stream, n, reg; const uint8_t *data; int owned; uint32_t size, bytes; Smp *smp; } Bank;
typedef struct { const char *name; uint32_t mode; Bank *b; } PBank;
struct Proj { uint16_t gen, slot; const char *name; uint8_t *file; uint32_t file_size; Arena a; int nbank, ngrp, ntop, nev, nsd, ncat; PBank *bank; Grp *grp; EvT *ev; SDef *sd; int *evgrp; uint32_t *hash, hmask; int *catmap; };

typedef struct Cat { char name[48]; int parent; float vol, pitch, bvol, bpitch; uint8_t paused, mute; float evol, epitch; uint8_t epause; } Cat;
typedef struct Bus { char name[48]; int used, parent; float vol; } Bus;

/* ---- 재생 하나 ---- */
typedef struct { int voice; uint32_t vgen; float vol, rate; const Layer *ly; int si; } Ch;
struct Inst {
    EvT *ev; uint16_t gen; uint32_t slot; Inst *prev, *next; uint8_t playing, fresh, paused, mute, stopping, ovr;
    EvProps p; float vol, pitch, fade, rvol, rpitch, gvol, send, ovl, ovr_r, envscale, aud, dist; int bus;
    osnd_vec3 pos, vel, orient; double tpos; float tscale; osnd_callback cb; void *cbuser, *user; float *par; Ch *ch;
};

/* ---- 음성 ---- */
enum { V_FREE = 0, V_PENDING, V_ACTIVE, V_ENDED };
typedef struct Stream { void *fh; int is_mem; uint8_t *ring; uint32_t nslots, fsz, k, klast, kloop, fpos, base; int loop, done, err; _Atomic uint32_t wr, rd; } Stream;
typedef struct Voice {
    _Atomic uint32_t st, stop, paused, svc_busy, starving, mixing; AF m[4], rate, cut, send;       /* 조종 쪽 -> 소리 쪽 */
    uint32_t gen, owner; int owner_ch; Bank *bank; float aud, pend[4]; int seen;            /* 조종 쪽 것 */
    Smp smp; const uint8_t *src; Stream *strm; int loop; uint32_t lstart, lend; int och; float dm[6][2]; mp3dec_t *dec, *decx;
    int first, eos, need_warm; float cm[4], csend, lp[2][2], fc; uint64_t pos; uint32_t have, fr, skip, warm; float *buf;   /* 소리 쪽 것 */
} Voice;

typedef struct { osnd_callback cb; osnd_event e; osnd_cbtype t; void *user; } CbQ;
typedef struct Reverb Reverb;
struct osnd_system {
    osnd_config cf; Mtx mtx; char media[512]; float sr;
    Proj *proj[MAXPROJ]; uint16_t pgen[MAXPROJ]; int porder[MAXPROJ], nproj;
    Bank *banks; Cat cat[MAXCAT]; int ncat; Bus bus[MAXBUS];
    EvT **sys; uint32_t nsys; int nev_total;                                 /* 시스템 ID -> 이벤트 */
    Inst **islot; uint16_t *igen; uint32_t nislot, *ifree, nifree; int ninst;
    osnd_vec3 lpos, lvel, lfwd, lup, lright; uint64_t clock_seen; uint32_t rng;
    Voice *v; int nv; uint8_t *vmem; CbQ *cbq; int ncbq, ccbq;
    int voices_peak, st_playing; uint32_t starved_seen, voices_failed; uint32_t mem, bank_bytes;
    uint32_t rev_owner;
    /* 소리 쪽 */
    AF master, peak, revvol; _Atomic uint32_t mpaused; _Atomic uint64_t clock; _Atomic uint32_t starved; float cmaster; Reverb *rev;
    float mix[MIXN * 2], rin[MIXN * 2], tl[MIXN], tr[MIXN], fr[SPF_MAX * 2 * 2];
};

static void *xalloc(osnd_system *s, size_t n) { size_t *p = (size_t *)s->cf.alloc(n + 16); if (!p) return NULL; memset(p, 0, n + 16); p[0] = n; s->mem += (uint32_t)n; return (uint8_t *)p + 16; }
static void xfree(osnd_system *s, void *q) { if (!q) return; size_t *p = (size_t *)((uint8_t *)q - 16); s->mem -= (uint32_t)p[0]; s->cf.dealloc(p); }
static void slog(osnd_system *s, const char *a, const char *b) { if (s->cf.log) { char t[256]; snprintf(t, sizeof t, "%s%s", a, b ? b : ""); s->cf.log(t); } }
static void *aalloc(Arena *a, size_t n) {
    n = (n + 7) & ~(size_t)7;
    if (!a->b || a->b->used + n > a->b->cap) { size_t cap = n > 65536 ? n : 65536; ABlk *b = (ABlk *)xalloc(a->s, sizeof(ABlk) + cap); if (!b) return NULL; b->cap = cap; b->next = a->b; a->b = b; }
    void *p = (uint8_t *)(a->b + 1) + a->b->used; a->b->used += n; return p;
}
static void afree(Arena *a) { while (a->b) { ABlk *n = a->b->next; xfree(a->s, a->b); a->b = n; } }
static float rnd01(osnd_system *s) { uint32_t x = s->rng; x ^= x << 13; x ^= x >> 17; x ^= x << 5; s->rng = x; return (float)(x >> 8) * (1.0f / 16777216.0f); }

/* 손잡이: 위 3비트 종류. 1 프로젝트  2 그룹  3 카테고리  4 이벤트 틀  5 재생  6 재생의 매개변수  7 묶음 */
#define KIND(h) ((h) >> 29)
#define H_PROJ(p) (1u << 29 | (uint32_t)((p)->gen & 0x1fff) << 16 | (p)->slot)
#define H_GRP(p, g) (2u << 29 | (uint32_t)((p)->gen & 0x7f) << 22 | (uint32_t)(p)->slot << 12 | (uint32_t)(g))
#define H_CAT(i) (3u << 29 | (uint32_t)(i))
#define H_TMPL(e) (4u << 29 | (uint32_t)((e)->proj->gen & 0xfff) << 17 | (e)->sysid)
#define H_INST(i) (5u << 29 | (uint32_t)((i)->gen & 0x1fff) << 16 | (i)->slot)
#define H_PAR(i, k) (6u << 29 | (uint32_t)((i)->gen & 0x1ff) << 20 | (uint32_t)(i)->slot << 4 | (uint32_t)(k))
#define H_BUS(i) (7u << 29 | (uint32_t)(i))
#define H_TPAR(e, k) (1u << 28 | (uint32_t)((e)->proj->gen & 0x7f) << 21 | (e)->sysid << 4 | (uint32_t)(k)) /* 틀(INFOONLY)의 매개변수. 진짜 FMOD 는 틀에도 이름과 범위를 준다(test/info_ref.c 로 잰 것) */

static osnd_result get_proj(osnd_system *s, osnd_project h, Proj **out) {
    if (!h) return OSND_ERR_INVALID_PARAM;
    uint32_t i = h & 0xffff; if (KIND(h) != 1 || i >= MAXPROJ || !s->proj[i] || H_PROJ(s->proj[i]) != h) return OSND_ERR_INVALID_HANDLE;
    *out = s->proj[i]; return OSND_OK;
}
static osnd_result get_grp(osnd_system *s, osnd_group h, Proj **p, Grp **g) {
    if (!h) return OSND_ERR_INVALID_PARAM;
    uint32_t i = h >> 12 & 0x3ff, k = h & 0xfff; if (KIND(h) != 2 || !s->proj[i] || (int)k >= s->proj[i]->ngrp || H_GRP(s->proj[i], k) != h) return OSND_ERR_INVALID_HANDLE;
    *p = s->proj[i]; *g = &s->proj[i]->grp[k]; return OSND_OK;
}
static osnd_result get_cat(osnd_system *s, osnd_category h, Cat **c) {
    if (!h) return OSND_ERR_INVALID_PARAM;
    uint32_t i = h & 0xffff; if (KIND(h) != 3 || (int)i >= s->ncat) return OSND_ERR_INVALID_HANDLE;
    *c = &s->cat[i]; return OSND_OK;
}
/* 이벤트 손잡이: 재생이면 *in, 틀이면 *in = NULL. */
static osnd_result get_ev(osnd_system *s, osnd_event h, EvT **e, Inst **in) {
    *in = NULL; *e = NULL; if (!h) return OSND_ERR_INVALID_PARAM;
    if (KIND(h) == 5) { uint32_t i = h & 0xffff; if (i >= s->nislot || !s->islot[i] || H_INST(s->islot[i]) != h) return OSND_ERR_INVALID_HANDLE; *in = s->islot[i]; *e = (*in)->ev; return OSND_OK; }
    if (KIND(h) == 4) { uint32_t i = h & 0x1ffff; if (i >= s->nsys || !s->sys[i] || H_TMPL(s->sys[i]) != h) return OSND_ERR_INVALID_HANDLE; *e = s->sys[i]; return OSND_OK; }
    return OSND_ERR_INVALID_HANDLE;
}
static osnd_result get_par(osnd_system *s, osnd_param h, EvT **e, Inst **in, int *k) {
    *in = NULL; *e = NULL; if (!h) return OSND_ERR_INVALID_PARAM;
    if (KIND(h) == 0) { uint32_t t = h >> 4 & 0x1ffff; *k = (int)(h & 15); if (t >= s->nsys || !s->sys[t] || *k >= s->sys[t]->nparam || H_TPAR(s->sys[t], *k) != h) return OSND_ERR_INVALID_HANDLE; *e = s->sys[t]; return OSND_OK; }
    uint32_t i = h >> 4 & 0xffff; *k = (int)(h & 15);
    if (KIND(h) != 6 || i >= s->nislot || !s->islot[i] || H_PAR(s->islot[i], *k) != h || *k >= s->islot[i]->ev->nparam) return OSND_ERR_INVALID_HANDLE;
    *in = s->islot[i]; *e = (*in)->ev; return OSND_OK;
}

/* ==== 2 fev 읽기 ===================================================================================== */
typedef struct { osnd_system *s; Proj *p; const uint8_t *b; uint32_t n, o; int bad; } Rd;
static const uint8_t *rn(Rd *r, uint32_t n) { if (r->bad || r->n - r->o < n) { r->bad = 1; return NULL; } const uint8_t *q = r->b + r->o; r->o += n; return q; }
static uint32_t ru32(Rd *r) { const uint8_t *q = rn(r, 4); uint32_t v = 0; if (q) memcpy(&v, q, 4); return v; }
static uint16_t ru16(Rd *r) { const uint8_t *q = rn(r, 2); uint16_t v = 0; if (q) memcpy(&v, q, 2); return v; }
static float rf32(Rd *r) { uint32_t u = ru32(r); float f; memcpy(&f, &u, 4); return f; }
static const char *rstr(Rd *r) { uint32_t n = ru32(r); if (!n) return ""; const uint8_t *q = rn(r, n); if (!q) return ""; if (q[n - 1]) { r->bad = 1; return ""; } return (const char *)q; }
static uint32_t rcnt(Rd *r, uint32_t minsize) { uint32_t n = ru32(r); if (r->bad || n > (r->n - r->o) / (minsize ? minsize : 1)) { r->bad = 1; return 0; } return n; }
static void *ra(Rd *r, size_t n, size_t sz) { if (r->bad) return NULL; void *p = aalloc(&r->p->a, n * sz + 1); if (!p) r->bad = 1; return p; }

static int cat_find(osnd_system *s, const char *name, int parent) { for (int i = 0; i < s->ncat; i++) if ((parent < -1 || s->cat[i].parent == parent) && !strcmp(s->cat[i].name, name)) return i; return -1; }
static void rd_cat(Rd *r, int parent, int depth) {
    const char *nm = rstr(r); float v = rf32(r), p = rf32(r); ru32(r); ru32(r); osnd_system *s = r->s; if (depth > 16 || r->bad) { r->bad = 1; return; }
    int i = cat_find(s, nm, parent);
    if (i < 0) { if (s->ncat >= MAXCAT) { r->bad = 1; return; } i = s->ncat++; Cat *c = &s->cat[i]; memset(c, 0, sizeof *c); snprintf(c->name, sizeof c->name, "%s", nm); c->parent = parent; c->vol = 1; c->bvol = v; c->bpitch = p; }
    uint32_t n = rcnt(r, 24); for (uint32_t k = 0; k < n && !r->bad; k++) rd_cat(r, i, depth + 1);
}
static void rd_prop(Rd *r, Prop *p) { p->name = rstr(r); p->type = ru32(r); if (p->type == 0) p->v.i = (int32_t)ru32(r); else if (p->type == 1) p->v.f = rf32(r); else if (p->type == 2) p->v.s = rstr(r); else r->bad = 1; }
static void rd_env(Rd *r, Env *e, Env *base, int n) {
    int32_t parent = (int32_t)ru32(r); const char *nm = rstr(r); int32_t idx = (int32_t)ru32(r); uint32_t fl = ru32(r); ru32(r);
    e->npt = (int)rcnt(r, 12); e->pt = (EnvPt *)ra(r, (size_t)e->npt, sizeof(EnvPt));
    for (int i = 0; i < e->npt && !r->bad; i++) { e->pt[i].pos = rf32(r); e->pt[i].val = rf32(r); e->pt[i].curve = ru32(r); }
    e->param = (int16_t)(int32_t)ru32(r); e->logmap = ru32(r) == 1; e->idx = (uint8_t)idx; e->kind = EK_NONE;
    if (parent >= 0 && parent < n) e->kind = base[parent].kind;                       /* 같은 이펙트의 두 번째 매개변수부터는 이름이 비어 있다 */
    else if (!nm[0]) e->kind = fl == 0xc ? EK_VOL : fl == 0x404 ? EK_PAN : EK_NONE;
    else if (!strcmp(nm, "FMOD Lowpass Simple")) e->kind = idx == 0 ? EK_LOWPASS : EK_NONE;
    else if (strstr(nm, "SFX Reverb")) e->kind = EK_REVERB; else if (!strcmp(nm, "FMOD Echo")) e->kind = EK_ECHO;
}
static void rd_si(Rd *r, SInst *q) { q->sd = ru16(r); rn(r, 12); q->loop = ru16(r); rn(r, 2 + 4 * 5); q->vol = rf32(r); rn(r, 16); }
static void rd_event(Rd *r, EvT *e, int grp, int idx) {
    Proj *P = r->p; EvProps *p = &e->p; e->proj = P; e->grp = grp; e->idx = idx;
    e->type = (int)ru32(r); e->name = rstr(r); const uint8_t *g = rn(r, 16); if (g) memcpy(e->guid, g, 16);
    p->vol = rf32(r); p->pitch = rf32(r); p->pitchrand = rf32(r); p->volrand = rf32(r); p->pri = ru16(r); ru16(r); p->maxplay = (int)ru32(r); p->steal = (int)ru32(r); p->mode3d = ru32(r); p->mind = rf32(r); p->maxd = rf32(r);
    e->flags = ru32(r); p->oneshot = (e->flags & 0x80000) != 0; for (int i = 0; i < 8; i++) p->spk[i] = rf32(r); for (int i = 0; i < 3; i++) p->cone[i] = rf32(r);
    p->behavior = (int)ru32(r); p->doppler = rf32(r); p->dry = rf32(r); p->wet = rf32(r); p->spread = rf32(r); p->fadein = (int)ru32(r); p->fadeout = (int)ru32(r); p->spawn = rf32(r); p->spawnrand = rf32(r); p->panlevel = rf32(r); ru32(r);
    if (e->type == 8) {
        e->nlay = (uint16_t)rcnt(r, 10); e->lay = (Layer *)ra(r, e->nlay, sizeof(Layer));
        for (int i = 0; i < e->nlay && !r->bad; i++) {
            Layer *l = &e->lay[i]; l->flags = ru16(r); ru16(r); l->param = (int16_t)ru16(r); l->nsi = ru16(r); l->nenv = ru16(r);
            l->si = (SInst *)ra(r, l->nsi, sizeof(SInst)); for (int k = 0; k < l->nsi && !r->bad; k++) rd_si(r, &l->si[k]);
            l->env = (Env *)ra(r, l->nenv, sizeof(Env)); for (int k = 0; k < l->nenv && !r->bad; k++) rd_env(r, &l->env[k], l->env, k);
            e->nch = (uint16_t)(e->nch + l->nsi);
        }
        e->nparam = (uint16_t)rcnt(r, 32); if (e->nparam > 15) { r->bad = 1; return; } e->param = (ParamT *)ra(r, e->nparam, sizeof(ParamT));
        for (int i = 0; i < e->nparam && !r->bad; i++) { ParamT *q = &e->param[i]; q->name = rstr(r); rf32(r); q->lo = rf32(r); q->hi = rf32(r); ru32(r); rf32(r); ru32(r); uint32_t n = rcnt(r, 4); rn(r, n * 4); q->is_dist = !strcmp(q->name, "(distance)"); }
        e->nprop = (uint16_t)rcnt(r, 12); e->prop = (Prop *)ra(r, e->nprop, sizeof(Prop)); for (int i = 0; i < e->nprop && !r->bad; i++) rd_prop(r, &e->prop[i]);
    } else if (e->type == 16) {
        ru32(r); e->nlay = 1; e->lay = (Layer *)ra(r, 1, sizeof(Layer)); if (r->bad) return; Layer *l = e->lay; l->flags = 2; l->param = -1; l->nsi = 1; l->si = (SInst *)ra(r, 1, sizeof(SInst)); if (r->bad) return; rd_si(r, l->si); e->nch = 1;
    } else { r->bad = 1; return; }
    uint32_t nc = rcnt(r, 4); e->cat = -1;
    for (uint32_t i = 0; i < nc && !r->bad; i++) { const char *c = rstr(r); if (e->cat < 0) { const char *b = strrchr(c, '/'); e->cat = cat_find(r->s, b ? b + 1 : c, -2); } }
    if (e->cat < 0) e->cat = 0;
}
/* 그룹 나무. 이벤트와 그룹 수를 미리 세지 않으므로 늘어나는 배열에 담는다. */
typedef struct { Grp *g; int ng, cg; EvT *e; int ne, ce; } Grow;
static void rd_group(Rd *r, Grow *w, int self, int parent, int depth) {
    osnd_system *s = r->s; if (depth > 32) { r->bad = 1; return; }
    const char *nm = rstr(r); uint32_t np = rcnt(r, 12); for (uint32_t i = 0; i < np && !r->bad; i++) { Prop q; rd_prop(r, &q); }
    uint32_t ns = rcnt(r, 16), ne = rcnt(r, 120); if (r->bad) return;
    int sub0 = w->ng; w->g[self].name = nm; w->g[self].parent = parent; w->g[self].nsub = (int)ns; w->g[self].sub0 = sub0;
    if (w->ng + (int)ns > w->cg) { int c = (w->ng + (int)ns) * 2; Grp *g = (Grp *)xalloc(s, sizeof(Grp) * (size_t)c); if (!g) { r->bad = 1; return; } memcpy(g, w->g, sizeof(Grp) * (size_t)w->ng); xfree(s, w->g); w->g = g; w->cg = c; }
    w->ng += (int)ns; if (w->ng > 4096) { r->bad = 1; return; }
    for (uint32_t i = 0; i < ns && !r->bad; i++) rd_group(r, w, sub0 + (int)i, self, depth + 1);
    if (r->bad) return;
    if (w->ne + (int)ne > w->ce) { int c = w->ne + (int)ne + (w->ce ? w->ce : 0); EvT *e = (EvT *)xalloc(s, sizeof(EvT) * (size_t)c); if (!e) { r->bad = 1; return; } if (w->e) memcpy(e, w->e, sizeof(EvT) * (size_t)w->ne); xfree(s, w->e); w->e = e; w->ce = c; }
    w->g[self].ev0 = w->ne; w->g[self].nev = (int)ne; w->ne += (int)ne;
    for (uint32_t i = 0; i < ne && !r->bad; i++) rd_event(r, &w->e[w->g[self].ev0 + (int)i], self, (int)i);
}
static uint32_t shash(const char *s) { uint32_t h = 2166136261u; for (; *s; s++) h = (h ^ (uint8_t)*s) * 16777619u; return h; }

static osnd_result parse_fev(osnd_system *s, Proj *p) {
    Rd R = { s, p, p->file, p->file_size, 0, 0 }, *r = &R; Grow w; memset(&w, 0, sizeof w); p->a.s = s;
    const uint8_t *m = rn(r, 4); if (!m || memcmp(m, "FEV1", 4)) return OSND_ERR_FORMAT;
    uint32_t ver = ru32(r); if (ver != 0x003D0000) return OSND_ERR_VERSION;
    ru32(r); ru32(r); p->name = rstr(r);
    p->nbank = (int)rcnt(r, 20); p->bank = (PBank *)ra(r, (size_t)p->nbank, sizeof(PBank)); for (int i = 0; i < p->nbank && !r->bad; i++) { p->bank[i].mode = ru32(r); rn(r, 12); p->bank[i].name = rstr(r); }
    if (!r->bad) rd_cat(r, -1, 0);
    p->ntop = (int)rcnt(r, 16); w.cg = p->ntop + 8; w.g = (Grp *)xalloc(s, sizeof(Grp) * (size_t)w.cg); if (!w.g) return OSND_ERR_MEMORY; w.ng = p->ntop;
    for (int i = 0; i < p->ntop && !r->bad; i++) rd_group(r, &w, i, -1, 0);
    p->grp = w.g; p->ngrp = w.ng; p->ev = w.e; p->nev = w.ne; if (r->bad) return OSND_ERR_FORMAT;
    uint32_t nc = rcnt(r, 64); const uint8_t *cfg = rn(r, nc * 64);
    p->nsd = (int)rcnt(r, 12); p->sd = (SDef *)ra(r, (size_t)p->nsd, sizeof(SDef));
    for (int i = 0; i < p->nsd && !r->bad; i++) {
        SDef *d = &p->sd[i]; d->name = rstr(r); uint32_t c = ru32(r); if (c >= nc) { r->bad = 1; break; } float f[16]; memcpy(f, cfg + c * 64, 64); memcpy(&d->mode, cfg + c * 64, 4);
        d->vol = f[4]; d->volrand = f[8]; d->pitch = f[9]; d->pitchrand = f[13]; d->last = -1; d->nw = rcnt(r, 8); d->w = (Wave *)ra(r, d->nw, sizeof(Wave));
        for (uint32_t k = 0; k < d->nw && !r->bad; k++) {
            Wave *q = &d->w[k]; q->type = (uint16_t)ru32(r); q->weight = ru32(r); d->wsum += q->weight; q->bank = 0xffff;
            if (q->type == 0) { rstr(r); const char *b = rstr(r); q->idx = ru32(r); q->ms = ru32(r); for (int j = 0; j < p->nbank; j++) if (!strcmp(p->bank[j].name, b)) { q->bank = (uint16_t)j; break; } }
            else if (q->type == 1) rn(r, 8); else if (q->type > 3) r->bad = 1;                 /* 1 발진기, 2, 3 은 이 게임에 없다 */
        }
    }
    uint32_t nrv = rcnt(r, 140); for (uint32_t i = 0; i < nrv && !r->bad; i++) { rstr(r); rn(r, 34 * 4); }
    if (r->bad) return OSND_ERR_FORMAT;
    uint32_t hn = 16; while (hn < (uint32_t)p->nev * 2) hn *= 2; p->hash = (uint32_t *)ra(r, hn, 4); if (r->bad) return OSND_ERR_MEMORY; p->hmask = hn - 1;
    for (int i = 0; i < p->nev; i++) {
        EvT *e = &p->ev[i]; e->projid = (uint32_t)i; int ms = 0;
        for (int l = 0; l < e->nlay; l++) for (int k = 0; k < e->lay[l].nsi; k++) { SInst *q = &e->lay[l].si[k]; if (q->sd >= p->nsd) return OSND_ERR_FORMAT; if (q->loop != 1) ms = -1; else if (ms >= 0) { SDef *d = &p->sd[q->sd]; for (uint32_t j = 0; j < d->nw; j++) if ((int)d->w[j].ms > ms) ms = (int)d->w[j].ms; } }
        e->len_ms = ms;
        for (int l = 0; l < e->nlay; l++) for (int k = 0; k < e->lay[l].nenv; k++) if (e->lay[l].env[k].param >= e->nparam) return OSND_ERR_FORMAT;
        uint32_t h = shash(e->name) & p->hmask; while (p->hash[h]) h = (h + 1) & p->hmask; p->hash[h] = (uint32_t)i + 1;
    }
    return OSND_OK;
}

/* ==== 3 fsb4 ========================================================================================= */
static int io_open_def(void *u, const char *name, void **h, uint32_t *size) {
    osnd_system *s = (osnd_system *)u; char p[800]; size_t n = strlen(s->media); snprintf(p, sizeof p, "%s%s%s", s->media, n && s->media[n - 1] != '/' && s->media[n - 1] != '\\' ? "/" : "", name);
    FILE *f = fopen(p, "rb"); if (!f) return -1; if (fseek(f, 0, SEEK_END)) { fclose(f); return -1; } long z = ftell(f); fseek(f, 0, SEEK_SET); *h = f; *size = (uint32_t)z; return 0;
}
static int64_t io_read_def(void *u, void *h, void *d, uint32_t n) { (void)u; return (int64_t)fread(d, 1, n, (FILE *)h); }
static int io_seek_def(void *u, void *h, uint32_t p) { (void)u; return fseek((FILE *)h, (long)p, SEEK_SET); }
static void io_close_def(void *u, void *h) { (void)u; fclose((FILE *)h); }
static int read_all(osnd_system *s, void *h, void *dst, uint32_t n) { uint8_t *d = (uint8_t *)dst; while (n) { int64_t k = s->cf.io.read(s->cf.io.user, h, d, n); if (k <= 0) return -1; d += k; n -= (uint32_t)k; } return 0; }

static int smp_probe(Smp *m, const uint8_t *h) {          /* 첫 MP3 머리로 프레임 크기를 정한다 */
    if (!hdr_valid(h)) return -1;
    int fb = hdr_frame_bytes(h, 0), al = m->ch > 2 ? 16 : 4; if (fb <= 0) return -1;
    m->spf = (uint16_t)hdr_frame_samples(h); m->nst = (uint8_t)(m->ch > 2 ? (m->ch + 1) / 2 : 1); m->fstep = (uint16_t)((fb + al - 1) / al * al);
    /* 채움 비트로 1바이트가 늘어도 같은 칸에 든다(전부 확인함). 아니면 한 칸 늘린다. */
    if (fb % al == 0 && m->freq == 44100) m->fstep = (uint16_t)(m->fstep + al);
    if (m->spf > SPF_MAX || m->nst > 3) return -1;
    uint32_t fz = (uint32_t)m->fstep * m->nst; m->nfr = m->csize / fz; uint32_t nl = (m->len + m->spf - 1) / m->spf; if (nl < m->nfr) m->nfr = nl;
    if (m->nfr * m->spf < m->len) m->len = m->nfr * m->spf;
    if (!m->nfr) return -1;
    m->ready = 1; return 0;
}
static osnd_result bank_parse(osnd_system *s, Bank *b, const uint8_t *h, uint32_t hn) {    /* h: 머리 전체(48 + 표본 머리) */
    uint32_t n, hs; memcpy(&n, h + 4, 4); memcpy(&hs, h + 8, 4); if (n > 65535 || hs + 48 > hn) return OSND_ERR_FORMAT;
    b->smp = (Smp *)xalloc(s, sizeof(Smp) * (n ? n : 1)); if (!b->smp) return OSND_ERR_MEMORY; b->n = (int)n; uint32_t o = 48, q = 48 + hs;
    for (uint32_t i = 0; i < n; i++) {
        if (o + 80 > 48 + hs) return OSND_ERR_FORMAT;
        const uint8_t *e = h + o; Smp *m = &b->smp[i]; uint16_t sz, ch; uint32_t mode; memcpy(&sz, e, 2); memcpy(m->name, e + 2, 30); memcpy(&m->len, e + 32, 4); memcpy(&m->csize, e + 36, 4); memcpy(&m->ls, e + 40, 4); memcpy(&m->le, e + 44, 4); memcpy(&mode, e + 48, 4); memcpy(&m->freq, e + 52, 4); memcpy(&ch, e + 62, 2);
        m->ch = (uint8_t)ch; m->ofs = q; q += (m->csize + 31) & ~31u; o += sz; if (sz < 80 || !ch || ch > 6 || m->freq < 100) { m->ready = 0; m->ch = 0; continue; }
        if (m->ofs > b->size || b->size - m->ofs < m->csize) { m->ch = 0; continue; }
        if (m->le >= m->len) m->le = m->len ? m->len - 1 : 0;
        if (mode & 0x200) { m->fmt = 0; if (b->data) { if (m->csize < 8 || smp_probe(m, b->data + m->ofs)) m->ch = 0; } }
        else { m->fmt = mode & 8 ? 2 : 1; if (ch > 2) { m->ch = 0; continue; } m->nst = 1; m->spf = SPF_MAX; m->fstep = (uint16_t)(SPF_MAX * ch * (m->fmt == 1 ? 2 : 1)); uint32_t t = m->csize / (ch * (m->fmt == 1 ? 2u : 1u)); if (m->len > t) m->len = t; m->nfr = (m->len + SPF_MAX - 1) / SPF_MAX; m->ready = 1; if (!m->nfr) m->ch = 0; }
    }
    return OSND_OK;
}
static Bank *bank_find(osnd_system *s, const char *name) { for (Bank *b = s->banks; b; b = b->next) if (!strcmp(b->name, name)) return b; return NULL; }
static void bank_unref(osnd_system *s, Bank *b) {
    if (!b || --b->ref > 0) return;
    for (Bank **q = &s->banks; *q; q = &(*q)->next) if (*q == b) { *q = b->next; break; }
    s->bank_bytes -= b->bytes; if (b->owned) xfree(s, (void *)b->data); xfree(s, b->smp); xfree(s, b);
}
static osnd_result bank_open(osnd_system *s, const char *name, int stream, Bank **out) {    /* 참조 하나를 넘겨준다 */
    Bank *b = bank_find(s, name); if (b) { b->ref++; *out = b; return OSND_OK; }
    char fn[96]; void *h = NULL; uint32_t size = 0; snprintf(fn, sizeof fn, "%s.fsb", name); if (s->cf.io.open(s->cf.io.user, fn, &h, &size)) { slog(s, "fsb 없음: ", fn); return OSND_ERR_FILE_NOTFOUND; }
    osnd_result e = OSND_ERR_FILE_BAD; uint8_t hd[48], *all = NULL; b = (Bank *)xalloc(s, sizeof(Bank)); if (!b) { s->cf.io.close(s->cf.io.user, h); return OSND_ERR_MEMORY; }
    snprintf(b->name, sizeof b->name, "%s", name); b->ref = 1; b->stream = stream; b->size = size;
    if (size >= 48 && !read_all(s, h, hd, 48) && !memcmp(hd, "FSB4", 4)) {
        uint32_t hs; memcpy(&hs, hd + 8, 4); uint32_t want = stream ? 48 + hs : size;
        if (hs <= size - 48) { all = (uint8_t *)xalloc(s, want); if (!all) e = OSND_ERR_MEMORY; else { memcpy(all, hd, 48); if (!read_all(s, h, all + 48, want - 48)) { if (!stream) { b->data = all; b->owned = 1; b->bytes = want; } e = bank_parse(s, b, all, 48 + hs); } } }
    } else e = OSND_ERR_FORMAT;
    s->cf.io.close(s->cf.io.user, h);
    if (stream || e) xfree(s, all);
    if (e) { xfree(s, b->smp); xfree(s, b); slog(s, "fsb 를 못 읽음: ", fn); return e; }
    b->next = s->banks; s->banks = b; s->bank_bytes += b->bytes; *out = b; return OSND_OK;
}
static osnd_result pbank_load(osnd_system *s, Proj *p, int i) {
    if (i >= p->nbank) return OSND_ERR_FILE_NOTFOUND; if (p->bank[i].b) return OSND_OK;
    return bank_open(s, p->bank[i].name, (p->bank[i].mode & 0x80) != 0, &p->bank[i].b);
}
static osnd_result ev_load_banks(osnd_system *s, EvT *e) {
    osnd_result r = OSND_OK; Proj *p = e->proj;
    for (int l = 0; l < e->nlay; l++) for (int k = 0; k < e->lay[l].nsi; k++) { SDef *d = &p->sd[e->lay[l].si[k].sd]; for (uint32_t j = 0; j < d->nw; j++) if (d->w[j].type == 0) { osnd_result q = pbank_load(s, p, d->w[j].bank); if (q) r = q; } }
    return r;
}

/* ==== 4 음성과 섞기 (소리 스레드) ====================================================================== */
/* ---- 울림: 이른 반사 하나와 늦은 울림(콤 8 + 올패스 4, 좌우 따로). FMOD SFX Reverb 의 매개변수 뜻(dB, 초, Hz)을 받아 맞춘다. ---- */
#define NCOMB 8
#define NAPF 4
struct Reverb { AF on, gain, refl, refl_dly, late_dly, decay, hfratio, hfref, roomhf, echo_ms, echo_fb, echo_wet, lpcut; float *mem; int cl[2][NCOMB], al[2][NAPF], ci[2][NCOMB], ai[2][NAPF]; float *cb[2][NCOMB], *ab[2][NAPF]; float cf[2][NCOMB], lp1[2], lp2[2], g, rg; float *pd[2]; int pdn, pdi; float *ec[2]; int ecn, eci; int tail; };
static Reverb *rev_new(osnd_system *s) {
    static const int C[NCOMB] = { 1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617 }, A[NAPF] = { 556, 441, 341, 225 };
    Reverb *v = (Reverb *)xalloc(s, sizeof *v); if (!v) return NULL; float k = s->sr / 44100.0f; int tot = 0; v->pdn = (int)(s->sr * 0.45f) + 1; v->ecn = (int)(s->sr * 1.0f) + 1;
    for (int c = 0; c < 2; c++) { for (int i = 0; i < NCOMB; i++) tot += v->cl[c][i] = (int)((float)(C[i] + c * 23) * k); for (int i = 0; i < NAPF; i++) tot += v->al[c][i] = (int)((float)(A[i] + c * 23) * k); }
    tot += 2 * (v->pdn + v->ecn); v->mem = (float *)xalloc(s, sizeof(float) * (size_t)tot); if (!v->mem) { xfree(s, v); return NULL; } float *m = v->mem;
    for (int c = 0; c < 2; c++) { for (int i = 0; i < NCOMB; i++) { v->cb[c][i] = m; m += v->cl[c][i]; } for (int i = 0; i < NAPF; i++) { v->ab[c][i] = m; m += v->al[c][i]; } v->pd[c] = m; m += v->pdn; v->ec[c] = m; m += v->ecn; }
    af_set(&v->decay, 1); af_set(&v->hfratio, 0.5f); af_set(&v->hfref, 5000); af_set(&v->lpcut, NOCUT); return v;
}
static void rev_run(osnd_system *s, const float *in, float *out, int n, int fed) {
    Reverb *v = s->rev; float on = af_get(&v->on); if (fed && on > 0) v->tail = (int)(s->sr * (af_get(&v->decay) + 1.5f)); if (v->tail <= 0) return; v->tail -= n;
    float dec = fmaxf(af_get(&v->decay), 0.1f), hfr = clampf(af_get(&v->hfratio), 0.1f, 2.0f), sr = s->sr, g1 = af_get(&v->gain) * on * af_get(&s->revvol), r1 = af_get(&v->refl) * on * af_get(&s->revvol), wc = 1.0f - expf(-2.0f * PI_F * clampf(af_get(&v->hfref), 200, 20000) / sr), hf = af_get(&v->roomhf), dl = 0;
    float ew = af_get(&v->echo_wet), ef = clampf(af_get(&v->echo_fb), 0, 0.95f), fb[2][NCOMB], damp; int ed = (int)clampf(af_get(&v->echo_ms) * sr * 0.001f, 1, (float)(v->ecn - 1)), d1 = (int)clampf(af_get(&v->refl_dly) * sr, 0, (float)(v->pdn - 1)), d2 = (int)clampf((af_get(&v->refl_dly) + af_get(&v->late_dly)) * sr, 0, (float)(v->pdn - 1)); (void)dl;
    float lc = af_get(&v->lpcut), la = lc >= NOCUT ? 1.0f : 1.0f - expf(-2.0f * PI_F * lc / sr); damp = clampf(1.0f - hfr, 0.0f, 0.9f) * (1.0f - wc * 0.5f);
    for (int c = 0; c < 2; c++) for (int i = 0; i < NCOMB; i++) fb[c][i] = powf(10.0f, -3.0f * (float)v->cl[c][i] / (sr * dec));
    float dg = (g1 - v->g) / (float)n, drg = (r1 - v->rg) / (float)n;
    for (int k = 0; k < n; k++) {
        v->g += dg; v->rg += drg; float mono = (in[2 * k] + in[2 * k + 1]) * 0.5f;
        for (int c = 0; c < 2; c++) {
            v->pd[c][v->pdi] = in[2 * k + c]; int a = v->pdi - d1, b = v->pdi - d2; if (a < 0) a += v->pdn; if (b < 0) b += v->pdn; float er = v->pd[c][a], x = (v->pd[0][b] + v->pd[1][b]) * 0.5f, y = 0;
            for (int i = 0; i < NCOMB; i++) { float *p = &v->cb[c][i][v->ci[c][i]]; float o = *p; v->cf[c][i] = o + (v->cf[c][i] - o) * damp; *p = x + v->cf[c][i] * fb[c][i] + 1e-20f; if (++v->ci[c][i] >= v->cl[c][i]) v->ci[c][i] = 0; y += o; }
            for (int i = 0; i < NAPF; i++) { float *p = &v->ab[c][i][v->ai[c][i]]; float o = *p; *p = y + o * 0.5f; y = o - y * 0.5f; if (++v->ai[c][i] >= v->al[c][i]) v->ai[c][i] = 0; }
            y = y * 0.125f * v->g + er * v->rg; v->lp1[c] += (y - v->lp1[c]) * wc; y = v->lp1[c] + (y - v->lp1[c]) * hf;       /* 고역은 따로 줄인다 */
            v->lp2[c] += (y - v->lp2[c]) * la; y = v->lp2[c];
            if (ew > 0) { int e = v->eci - ed; if (e < 0) e += v->ecn; float o = v->ec[c][e]; v->ec[c][v->eci] = y + o * ef; y += o * ew; } else v->ec[c][v->eci] = 0;
            out[2 * k + c] += y;
        }
        (void)mono; if (++v->pdi >= v->pdn) v->pdi = 0; if (++v->eci >= v->ecn) v->eci = 0;
    }
}

/* MP3 프레임 묶음 하나를 풀어 och 채널로 접는다. */
static void dec_super(osnd_system *s, Voice *v, const uint8_t *p, float *out) {
    const Smp *m = &v->smp; int spf = m->spf; float *t = s->fr + SPF_MAX * 2 * 0;
    if (m->fmt) {
        int c = m->ch; if (!out) return;
        if (m->fmt == 1) for (int i = 0; i < spf * c; i++) { int16_t q; memcpy(&q, p + 2 * i, 2); out[i] = (float)q * (1.0f / 32768.0f); }
        else for (int i = 0; i < spf * c; i++) out[i] = (float)((int8_t)p[i]) * (1.0f / 128.0f);
        return;
    }
    if (m->nst == 1) {
        mp3dec_frame_info_t fi; float *o = out ? out : t; int fb = hdr_valid(p) ? hdr_frame_bytes(p, 0) + hdr_padding(p) : 0, n = fb > 0 && fb <= m->fstep + 1 ? mp3dec_decode_frame(v->dec, p, fb, o, &fi) : 0;
        if (n != spf) memset(o, 0, sizeof(float) * (size_t)(spf * m->ch));
        return;
    }
    if (out) memset(out, 0, sizeof(float) * (size_t)spf * 2);
    for (int k = 0; k < m->nst; k++) {
        mp3dec_t *d = k ? v->decx + (k - 1) : v->dec; mp3dec_frame_info_t fi; const uint8_t *q = p + k * m->fstep; int fb = hdr_valid(q) ? hdr_frame_bytes(q, 0) + hdr_padding(q) : 0;
        if (fb <= 0 || fb > m->fstep + 1 || mp3dec_decode_frame(d, q, fb, t, &fi) != spf || !out) continue;
        float a = v->dm[2 * k][0], b = v->dm[2 * k][1], c = v->dm[2 * k + 1][0], e = v->dm[2 * k + 1][1];
        if (fi.channels == 2) for (int i = 0; i < spf; i++) { out[2 * i] += t[2 * i] * a + t[2 * i + 1] * c; out[2 * i + 1] += t[2 * i] * b + t[2 * i + 1] * e; }
        else for (int i = 0; i < spf; i++) { out[2 * i] += t[i] * a; out[2 * i + 1] += t[i] * b; }
    }
}
static void dec_reset(Voice *v) { if (v->smp.fmt) return; mp3dec_init(v->dec); for (int i = 0; i + 1 < v->smp.nst && v->decx; i++) mp3dec_init(&v->decx[i]); }
static const uint8_t *frame_at(Voice *v) {
    uint32_t fz = (uint32_t)v->smp.fstep * v->smp.nst; if (!v->strm) return v->src + (size_t)v->fr * fz;
    uint32_t r = atomic_load_explicit(&v->strm->rd, memory_order_relaxed); if (r == atomic_load_explicit(&v->strm->wr, memory_order_acquire)) return NULL;
    return v->strm->ring + (size_t)(r % v->strm->nslots) * fz;
}
static void frame_done(Voice *v) { if (v->strm) atomic_fetch_add_explicit(&v->strm->rd, 1, memory_order_release); }

/* 다음 프레임을 buf 뒤에 붙인다. 1 됨, 0 끝, -1 스트림이 아직 안 옴 */
static int refill(osnd_system *s, Voice *v, int decode) {
    uint32_t drop = (uint32_t)(v->pos >> 32); int c = v->och; const Smp *m = &v->smp; if (drop > v->have) drop = v->have;
    if (drop) { memmove(v->buf, v->buf + drop * (uint32_t)c, sizeof(float) * (v->have - drop) * (uint32_t)c); v->have -= drop; v->pos -= (uint64_t)drop << 32; }
    if (v->eos) return 0;
    if (!v->loop && v->fr >= m->nfr) { memset(v->buf + v->have * (uint32_t)c, 0, sizeof(float) * (size_t)c); v->have++; v->eos = 1; return 1; }
    if (decode && v->need_warm) { v->need_warm = 0; if (!v->strm && !m->fmt) { uint32_t w = v->fr < WARM ? v->fr : WARM; dec_reset(v); if (!v->warm) { v->fr -= w; v->warm = w; } } }
    while (v->warm) { const uint8_t *p = frame_at(v); if (!p) return -1; if (decode) dec_super(s, v, p, NULL); frame_done(v); v->warm--; v->fr++; }
    const uint8_t *p = frame_at(v); if (!p) return -1;
    uint32_t base = v->fr * m->spf, end = v->loop ? v->lend + 1 : m->len, a = v->skip, b = m->spf; int last = 0; if (base + b >= end) { b = end - base; last = 1; } if (a > b) a = b;
    float *o = v->buf + v->have * (uint32_t)c;
    if (!decode) { memset(o, 0, sizeof(float) * (b - a) * (uint32_t)c); v->need_warm = 1; }
    else {
        float *t = s->fr + SPF_MAX * 2;
        if (m->fmt && (v->fr + 1) * m->spf > m->len) { memset(t, 0, sizeof(float) * SPF_MAX * 2); uint32_t k = m->len - base; if (m->fmt == 1) for (uint32_t i = 0; i < k * m->ch; i++) { int16_t q; memcpy(&q, p + 2 * i, 2); t[i] = (float)q * (1.0f / 32768.0f); } else for (uint32_t i = 0; i < k * m->ch; i++) t[i] = (float)((int8_t)p[i]) * (1.0f / 128.0f); }
        else dec_super(s, v, p, t);
        memcpy(o, t + a * (uint32_t)c, sizeof(float) * (b - a) * (uint32_t)c);
    }
    frame_done(v); v->have += b - a; v->skip = 0; v->fr++;
    if (last) { if (v->loop) { uint32_t fs = v->lstart / m->spf, w = m->fmt ? 0 : fs < WARM ? fs : WARM; v->fr = fs - w; v->warm = w; v->skip = m->fmt || v->strm ? v->lstart % m->spf : 0;   /* 스트림은 반복점 표본으로 정확히, 메모리에 든 MP3 는 프레임 처음으로 돌아간다(진짜 FMOD 로 잰 것) */
#ifdef OSND_TEST
        if (osnd_test_loop & 1) memset(v->dec->mdct_overlap, 0, sizeof v->dec->mdct_overlap); if (osnd_test_loop & 2) memset(v->dec->qmf_state, 0, sizeof v->dec->qmf_state);
#endif
 } else v->fr = m->nfr; }
    return 1;
}
/* n 프레임을 재표본해서 tl, tr 에. 돌려주는 값: 실제로 나온 수. *end 1 끝남, 2 스트림 굶음 */
static int resample(osnd_system *s, Voice *v, int n, uint64_t step, int decode, int *end) {
    int k = 0; float *L = s->tl, *R = s->tr; *end = 0;
    while (k < n) {
        uint32_t i = (uint32_t)(v->pos >> 32); if (i + 1 >= v->have) { int r = refill(s, v, decode); if (r == 1) continue; *end = r ? 2 : 1; break; }
        uint64_t lim = (uint64_t)(v->have - 1) << 32, c = (lim - v->pos + step - 1) / step; if (c > (uint64_t)(n - k)) c = (uint64_t)(n - k); int e = k + (int)c; uint64_t p = v->pos;
        if (!decode) p += step * c;
        else if (v->och == 1) for (int j = k; j < e; j++) { const float *q = v->buf + (p >> 32); float f = (float)((uint32_t)p >> 8) * (1.0f / 16777216.0f); L[j] = q[0] + (q[1] - q[0]) * f; p += step; }
        else for (int j = k; j < e; j++) { const float *q = v->buf + 2 * (p >> 32); float f = (float)((uint32_t)p >> 8) * (1.0f / 16777216.0f); L[j] = q[0] + (q[2] - q[0]) * f; R[j] = q[1] + (q[3] - q[1]) * f; p += step; }
        v->pos = p; k = e;
    }
    return k;
}
static int mix_voice_in(osnd_system *s, Voice *v, float *out, float *rin, int frames) {      /* 돌려주는 값: 울림으로 보낸 것이 있나 */
    uint32_t st = atomic_load_explicit(&v->st, memory_order_acquire); if (st != V_ACTIVE) return 0;
    uint32_t stop = atomic_load_explicit(&v->stop, memory_order_relaxed), pause = atomic_load_explicit(&v->paused, memory_order_relaxed);
    float t[4], ts = af_get(&v->send), sum = 0, csum = 0; int n = frames; for (int i = 0; i < 4; i++) t[i] = af_get(&v->m[i]);
    if (stop || pause) { if (v->first) { if (stop) atomic_store_explicit(&v->st, V_ENDED, memory_order_release); return 0; } for (int i = 0; i < 4; i++) t[i] = 0; if (n > CUT) n = CUT; }
    if (v->first) { v->first = 0; for (int i = 0; i < 4; i++) v->cm[i] = t[i]; v->csend = ts; }
    for (int i = 0; i < 4; i++) { sum += fabsf(t[i]); csum += fabsf(v->cm[i]); }
    if ((stop || pause) && csum == 0) { if (stop) atomic_store_explicit(&v->st, V_ENDED, memory_order_release); return 0; }
    int aud = sum + csum > 1e-7f, end; float rate = af_get(&v->rate); uint64_t step = (uint64_t)((double)clampf(rate, 1e-4f, 16.0f) * 4294967296.0); if (!step) step = 1;
    int got = resample(s, v, n, step, aud, &end), rp = n < RAMP ? n : RAMP, fed = 0;
    if (aud && got > 0) {
        float *L = s->tl, *R = s->tr, fc = af_get(&v->cut);
        if (fc < NOCUT || v->fc < NOCUT) {                                                /* Lowpass Simple: RC 두 단 */
            float w = 2.0f * PI_F * fc / s->sr, a = w / (w + 1.0f), b = 1.0f - (NOCUT - fc) * 5e-5f; if (b > a) a = b > 1.0f ? 1.0f : b;   /* 15kHz 위에서는 곧게 1 로 간다(잰 값) */
            for (int c = 0; c < v->och; c++) { float *x = c ? R : L, y0 = v->lp[c][0], y1 = v->lp[c][1]; for (int i = 0; i < got; i++) { y0 += (x[i] - y0) * a; y1 += (y0 - y1) * a; x[i] = y1; } v->lp[c][0] = y0 + 1e-20f; v->lp[c][1] = y1 + 1e-20f; }
        }
        v->fc = fc;
        float g[4], d[4]; for (int i = 0; i < 4; i++) { g[i] = v->cm[i]; d[i] = (t[i] - g[i]) / (float)rp; }
        int mid = got < rp ? got : rp, send = v->csend > 0 || ts > 0; float sg = v->csend, sd = (ts - sg) / (float)rp;
        for (int part = 0, i = 0; part < 2; part++) {
            int e = part ? got : mid; if (part) { for (int j = 0; j < 4; j++) { g[j] = t[j]; d[j] = 0; } sg = ts; sd = 0; }
            if (send) { fed = 1; for (; i < e; i++) { float l, r; if (v->och == 1) { l = L[i] * g[0]; r = L[i] * g[2]; } else { l = L[i] * g[0] + R[i] * g[1]; r = L[i] * g[2] + R[i] * g[3]; } out[2 * i] += l; out[2 * i + 1] += r; rin[2 * i] += l * sg; rin[2 * i + 1] += r * sg; sg += sd; for (int j = 0; j < 4; j++) g[j] += d[j]; } }
            else if (v->och == 1) for (; i < e; i++) { out[2 * i] += L[i] * g[0]; out[2 * i + 1] += L[i] * g[2]; g[0] += d[0]; g[2] += d[2]; }
            else for (; i < e; i++) { out[2 * i] += L[i] * g[0] + R[i] * g[1]; out[2 * i + 1] += L[i] * g[2] + R[i] * g[3]; for (int j = 0; j < 4; j++) g[j] += d[j]; }
        }
    } else if (aud) v->fc = NOCUT;
    for (int i = 0; i < 4; i++) v->cm[i] = t[i];
    v->csend = ts;
    if (end == 2) { atomic_fetch_add_explicit(&s->starved, 1, memory_order_relaxed); atomic_store_explicit(&v->starving, 1, memory_order_relaxed); } else if (v->strm) atomic_store_explicit(&v->starving, 0, memory_order_relaxed);
    if (end == 1 || stop) atomic_store_explicit(&v->st, V_ENDED, memory_order_release);
    return fed;
}
/* mixing: 소리 쪽이 이 음성을 만지는 동안 1. 조종 쪽이 st 를 ENDED 로 바꾸고 mixing 이 0 이 되기를 기다리면, 그 뒤로는 소리 쪽이 자료를 보지 않는다. */
static int mix_voice(osnd_system *s, Voice *v, float *out, float *rin, int frames) {
    if (atomic_load_explicit(&v->st, memory_order_relaxed) != V_ACTIVE) return 0;
    atomic_store(&v->mixing, 1); int r = atomic_load(&v->st) == V_ACTIVE ? mix_voice_in(s, v, out, rin, frames) : 0; atomic_store(&v->mixing, 0); return r;
}
void osnd_mix(osnd_system *s, float *out, int frames) {
    while (frames > 0) {
        int n = frames < MIXN ? frames : MIXN, fed = 0; float g = atomic_load_explicit(&s->mpaused, memory_order_relaxed) ? 0.0f : af_get(&s->master);
        if (atomic_load_explicit(&s->mpaused, memory_order_relaxed) && s->cmaster == 0) { memset(out, 0, sizeof(float) * 2 * (size_t)n); out += 2 * n; frames -= n; continue; }
        memset(s->mix, 0, sizeof(float) * 2 * (size_t)n); memset(s->rin, 0, sizeof(float) * 2 * (size_t)n);
        for (int i = 0; i < s->nv; i++) fed |= mix_voice(s, &s->v[i], s->mix, s->rin, n);
        rev_run(s, s->rin, s->mix, n, fed);
        float c = s->cmaster, d = (g - c) / (float)n, pk = af_get(&s->peak); for (int i = 0; i < n; i++) { c += d; float l = s->mix[2 * i] * c, r = s->mix[2 * i + 1] * c, a = fabsf(l), b = fabsf(r); out[2 * i] = l; out[2 * i + 1] = r; if (a > pk) pk = a; if (b > pk) pk = b; }
        s->cmaster = g; af_set(&s->peak, pk); atomic_fetch_add_explicit(&s->clock, (uint64_t)n, memory_order_release); out += 2 * n; frames -= n;
    }
}
void osnd_mix_s16(osnd_system *s, int16_t *out, int frames) {
    float t[512]; while (frames > 0) { int n = frames < 256 ? frames : 256; osnd_mix(s, t, n); for (int i = 0; i < 2 * n; i++) { float x = t[i] * 32767.0f; out[i] = (int16_t)lrintf(clampf(x, -32768.0f, 32767.0f)); } out += 2 * n; frames -= n; }
}

/* ==== 5 스트림 채우기 ================================================================================== */
static void strm_fill(osnd_system *s, Stream *t, uint32_t budget) {
    uint32_t fz = t->fsz;
    while (budget && !t->done && !t->err) {
        uint32_t w = atomic_load_explicit(&t->wr, memory_order_relaxed), sp = t->nslots - (w - atomic_load_explicit(&t->rd, memory_order_acquire)), run = t->klast + 1 - t->k, wrap = t->nslots - w % t->nslots; if (!sp) break;
        if (run > sp) run = sp; if (run > wrap) run = wrap; if (run > budget) run = budget;
        uint32_t o = t->base + t->k * fz; uint8_t *d = t->ring + (size_t)(w % t->nslots) * fz;
        if ((t->fpos != o && s->cf.io.seek(s->cf.io.user, t->fh, o)) || read_all(s, t->fh, d, run * fz)) { t->err = 1; memset(d, 0, (size_t)run * fz); }
        t->fpos = o + run * fz; t->k += run; budget -= run; atomic_store_explicit(&t->wr, w + run, memory_order_release);
        if (t->k > t->klast) { if (t->loop) t->k = t->kloop; else t->done = 1; }
    }
    if (t->err && t->fh) {   /* 읽기에 실패하면 빈 프레임을 넣어 소리 쪽이 멈추지 않고 끝까지 가게 한다 */
        uint32_t w = atomic_load_explicit(&t->wr, memory_order_relaxed), sp = t->nslots - (w - atomic_load_explicit(&t->rd, memory_order_acquire));
        while (sp--) { memset(t->ring + (size_t)(w % t->nslots) * fz, 0, fz); w++; } atomic_store_explicit(&t->wr, w, memory_order_release);
    }
}
osnd_result osnd_service(osnd_system *s) {
    if (!s) return OSND_ERR_INVALID_PARAM;
    for (int i = 0; i < s->nv; i++) {
        Voice *v = &s->v[i]; uint32_t z = 0, st = atomic_load_explicit(&v->st, memory_order_acquire); if (st != V_PENDING && st != V_ACTIVE) continue;
        if (!atomic_compare_exchange_strong(&v->svc_busy, &z, 1)) continue;
        st = atomic_load_explicit(&v->st, memory_order_acquire); if ((st == V_PENDING || st == V_ACTIVE) && v->strm) strm_fill(s, v->strm, 0xffffffffu);
        atomic_store_explicit(&v->svc_busy, 0, memory_order_release);
    }
    return OSND_OK;
}

/* ==== 6 이벤트 계산 (조종 쪽) =========================================================================== */
static void cb_push(osnd_system *s, Inst *in, osnd_cbtype t) {
    if (!in->cb) return;
    if (s->ncbq == s->ccbq) { int c = s->ccbq ? s->ccbq * 2 : 32; CbQ *q = (CbQ *)xalloc(s, sizeof(CbQ) * (size_t)c); if (!q) return; if (s->cbq) memcpy(q, s->cbq, sizeof(CbQ) * (size_t)s->ncbq); xfree(s, s->cbq); s->cbq = q; s->ccbq = c; }
    CbQ *q = &s->cbq[s->ncbq++]; q->cb = in->cb; q->e = H_INST(in); q->t = t; q->user = in->cbuser;
}
/* 잠금을 풀고, 모아 둔 콜백을 부른다(콜백 안에서 이 부품을 다시 불러도 된다). */
static void unlock(osnd_system *s) {
    CbQ q[16]; int n;
    do { n = s->ncbq < 16 ? s->ncbq : 16; if (n) { memcpy(q, s->cbq, sizeof(CbQ) * (size_t)n); memmove(s->cbq, s->cbq + n, sizeof(CbQ) * (size_t)(s->ncbq - n)); s->ncbq -= n; } mtx_unlock(&s->mtx); for (int i = 0; i < n; i++) q[i].cb(s, q[i].e, q[i].t, NULL, NULL, q[i].user); if (n) mtx_lock(&s->mtx); } while (n);
}
#define LOCK(s) do { if (!(s)) return OSND_ERR_INVALID_PARAM; mtx_lock(&(s)->mtx); } while (0)
#define RET(s, e) do { osnd_result e_ = (e); unlock(s); return e_; } while (0)

static float env_eval(const Env *e, float x) {        /* 곡선 모양은 뒤 점의 값이 정한다 */
    const EnvPt *p = e->pt; int n = e->npt; if (!n) return 1.0f; if (x <= p[0].pos) return p[0].val; if (x >= p[n - 1].pos) return p[n - 1].val;
    int i = 1; while (i < n - 1 && x > p[i].pos) i++;
    float w = p[i].pos - p[i - 1].pos, t = w > 0 ? (x - p[i - 1].pos) / w : 1.0f, a = p[i - 1].val, b = p[i].val;
    if (p[i].curve & 1) t = t * t * (3.0f - 2.0f * t); else if (p[i].curve & 8) { float q = t - 0.5f; t = 0.5f + 4.0f * q * q * q; }
    return a + (b - a) * t;
}
static void list_add(Inst **h, Inst **t, Inst *i) { i->prev = *t; i->next = NULL; if (*t) (*t)->next = i; else *h = i; *t = i; }
static void list_del(Inst **h, Inst **t, Inst *i) { if (i->prev) i->prev->next = i->next; else *h = i->next; if (i->next) i->next->prev = i->prev; else *t = i->prev; i->prev = i->next = NULL; }

static void strm_free(osnd_system *s, Stream *t) { if (!t) return; if (t->fh) s->cf.io.close(s->cf.io.user, t->fh); xfree(s, t->ring); xfree(s, t); }
static int voice_reclaim(osnd_system *s, Voice *v) {      /* 끝난 음성을 거둔다. 스트림을 채우는 중이면 다음에 */
    uint32_t z = 0; if (atomic_load_explicit(&v->st, memory_order_acquire) != V_ENDED) return 0; if (!atomic_compare_exchange_strong(&v->svc_busy, &z, 1)) return 0;
    strm_free(s, v->strm); v->strm = NULL; xfree(s, v->decx); v->decx = NULL; bank_unref(s, v->bank); v->bank = NULL; v->owner = 0; v->gen++;
    atomic_store_explicit(&v->st, V_FREE, memory_order_release); atomic_store_explicit(&v->svc_busy, 0, memory_order_release); return 1;
}
static void voice_stop(osnd_system *s, Inst *in, Ch *c) {
    if (c->voice < 0) return; Voice *v = &s->v[c->voice]; c->voice = -1; if (v->gen != c->vgen) return; v->owner = 0; (void)in;
    if (atomic_load(&v->st) == V_PENDING) { atomic_store(&v->st, V_ENDED); voice_reclaim(s, v); } else atomic_store_explicit(&v->stop, 1, memory_order_relaxed);
}
/* 스피커 8개 크기(파일 순서 L R C LFE LR RR LS RS)를 스테레오로 접는다 */
static void spk_gain(const EvProps *p, float *l, float *r) { const float *q = p->spk; *l = sqrtf(q[0] * q[0] + 0.5f * q[2] * q[2] + 0.25f * q[4] * q[4]); *r = sqrtf(q[1] * q[1] + 0.5f * q[2] * q[2] + 0.25f * q[5] * q[5]); }   /* 진짜 FMOD 로 잰 식. 옆(LS RS)과 LFE 는 버려진다 */

static int pick_wave(osnd_system *s, SDef *d, int restart) {
    if (d->nw < 2) { return d->nw ? 0 : -1; } int k = 0;
#ifdef OSND_TEST
    (void)restart;
#endif
    if (d->mode == 0) k = (d->last + 1) % (int)d->nw;
    else if (d->mode == 3) k = restart ? 0 : (d->last + 1) % (int)d->nw;
    else { uint32_t sum = d->wsum, ex = d->mode == 2 && d->last >= 0 ? (uint32_t)d->last : d->nw; if (ex < d->nw) sum -= d->w[ex].weight; float x = rnd01(s) * (float)sum; int pick = -1; for (uint32_t i = 0; i < d->nw; i++) { if (i == ex) continue; pick = (int)i; x -= (float)d->w[i].weight; if (x < 0) break; } k = pick < 0 ? 0 : pick; }
    d->last = k; return k;
}
static osnd_result voice_start(osnd_system *s, Inst *in, Ch *c, const Layer *ly, int sii) {
    EvT *e = in->ev; Proj *p = e->proj; const SInst *si = &ly->si[sii]; SDef *d = &p->sd[si->sd]; c->voice = -1; c->ly = ly; c->si = sii;
    int w = pick_wave(s, d, 1); if (w < 0 || d->w[w].type != 0) return OSND_OK;
    osnd_result r = pbank_load(s, p, d->w[w].bank); if (r) return r;
    Bank *b = p->bank[d->w[w].bank].b; if (d->w[w].idx >= (uint32_t)b->n) return OSND_ERR_FORMAT; Smp *m = &b->smp[d->w[w].idx];
#ifdef OSND_TEST
    int tk = (int)(c - in->ch) & 7; if (osnd_test_wave[tk]) for (uint32_t i = 0; i < d->nw; i++) if (!strcmp(b->smp[d->w[i].idx].name, osnd_test_wave[tk])) m = &b->smp[d->w[i].idx];
#endif
    if (!m->ch) return OSND_ERR_FORMAT;
    int vi = -1; for (int i = 0; i < s->nv; i++) if (atomic_load_explicit(&s->v[i].st, memory_order_acquire) == V_FREE) { vi = i; break; }
    if (vi < 0) { s->voices_failed++; return OSND_ERR_EVENT_FAILED; }
    Voice *v = &s->v[vi]; Stream *t = NULL; mp3dec_t *dx = NULL;
    if (!b->data) {                                       /* 스트림 */
        char fn[96]; uint32_t size; t = (Stream *)xalloc(s, sizeof *t); if (!t) return OSND_ERR_MEMORY; snprintf(fn, sizeof fn, "%s.fsb", b->name);
        if (s->cf.io.open(s->cf.io.user, fn, &t->fh, &size)) { xfree(s, t); return OSND_ERR_FILE_NOTFOUND; }
        if (!m->ready) { uint8_t h[4]; if (s->cf.io.seek(s->cf.io.user, t->fh, m->ofs) || read_all(s, t->fh, h, 4) || smp_probe(m, h)) { strm_free(s, t); return OSND_ERR_FORMAT; } t->fpos = m->ofs + 4; }
    }
    if (m->nst > 1 && !(dx = (mp3dec_t *)xalloc(s, sizeof(mp3dec_t) * (size_t)(m->nst - 1)))) { strm_free(s, t); return OSND_ERR_MEMORY; }
    v->smp = *m; v->loop = si->loop != 1; v->lstart = m->ls; v->lend = m->le; if (v->lend >= m->len) v->lend = m->len - 1; if (v->lstart >= v->lend) v->lstart = 0; if (v->lend < 32) v->loop = 0;
    if (t) {
        t->fsz = (uint32_t)m->fstep * m->nst; t->nslots = s->cf.stream_ring_bytes / t->fsz; if (t->nslots < 8) t->nslots = 8; t->ring = (uint8_t *)xalloc(s, (size_t)t->nslots * t->fsz); if (!t->ring) { strm_free(s, t); xfree(s, dx); return OSND_ERR_MEMORY; }
        t->base = m->ofs; t->loop = v->loop; t->klast = v->loop ? v->lend / m->spf : m->nfr - 1; uint32_t fs = v->lstart / m->spf; t->kloop = fs - (m->fmt ? 0 : fs < WARM ? fs : WARM);
        strm_fill(s, t, 16384 / t->fsz + 4);
    }
    v->strm = t; v->decx = dx; v->src = b->data ? b->data + m->ofs : NULL; v->bank = b; b->ref++; v->och = m->ch > 1 ? 2 : 1;
    { const float *q = in->p.spk, A = 1.0f, B = 0.5f, D[6][2] = { { A * q[0], 0 }, { 0, A * q[1] }, { B * q[2], B * q[2] }, { B * q[3], B * q[3] }, { B * q[4], 0 }, { 0, B * q[5] } }; memcpy(v->dm, D, sizeof D); }   /* 6채널 -> 스테레오 (진짜 FMOD 로 잰 값) */
#ifdef OSND_TEST
    if (osnd_test_ch >= 0) { memset(v->dm, 0, sizeof v->dm); v->dm[osnd_test_ch][0] = v->dm[osnd_test_ch][1] = 1; }
#endif
    v->first = 1; v->eos = 0; v->need_warm = 0; v->csend = 0; memset(v->lp, 0, sizeof v->lp); v->fc = NOCUT; v->pos = 0; v->have = 0; v->fr = 0; v->skip = 0; v->warm = 0; dec_reset(v); v->owner = H_INST(in); v->owner_ch = (int)(c - in->ch);
    atomic_store(&v->stop, 0); atomic_store(&v->paused, 0); atomic_store(&v->starving, 0); v->aud = 0; v->seen = 0;
    float vr = d->volrand + (1.0f - d->volrand) * rnd01(s); c->vol = d->vol * vr * si->vol; c->rate = (float)m->freq * raw2ratio(d->pitch + d->pitchrand * (2.0f * rnd01(s) - 1.0f));
#ifdef OSND_TEST
    if (osnd_test_vol[tk] >= 0) c->vol = osnd_test_vol[tk]; if (osnd_test_freq[tk] > 0) c->rate = osnd_test_freq[tk];
#endif
    c->voice = vi; c->vgen = v->gen; atomic_store_explicit(&v->st, V_PENDING, memory_order_release); return OSND_OK;
}

static float cat_calc(osnd_system *s) {           /* 부모가 항상 먼저 온다 */
    for (int i = 0; i < s->ncat; i++) { Cat *c = &s->cat[i], *q = c->parent >= 0 ? &s->cat[c->parent] : NULL; c->evol = c->bvol * c->vol * (c->mute ? 0.0f : 1.0f) * (q ? q->evol : 1.0f); c->epitch = c->bpitch + c->pitch + (q ? q->epitch : 0.0f); c->epause = (uint8_t)(c->paused || (q && q->epause)); }
    return 0;
}
static float bus_vol(osnd_system *s, int b) { float g = 1; for (int n = 0; b > 0 && b < MAXBUS && n < 16; n++) { g *= s->bus[b].vol; b = s->bus[b].parent; } return g; }
static float v3dot(const osnd_vec3 *a, const osnd_vec3 *b) { return a->x * b->x + a->y * b->y + a->z * b->z; }

static void rev_params(osnd_system *s, Inst *in, float x) {      /* 울림 이펙트가 달린 이벤트가 울림의 성질을 정한다 */
    static const float LO[15] = { -10000, -10000, -10000, 0, 0.1f, 0.1f, -10000, 0, -10000, 0, 0, 0, 20, -10000, 20 }, HI[15] = { 0, 0, 0, 10, 20, 2, 1000, 0.3f, 2000, 0.1f, 100, 100, 20000, 0, 1000 };
    float q[15] = { 0, 0, 0, 10, 1, 0.5f, -10000, 0.02f, 0, 0.04f, 100, 100, 5000, 0, 250 }, ec[5] = { 500, 0.5f, 0, 1, 0 }, lp = NOCUT; Reverb *v = s->rev; int has = 0;
    static const float EL[5] = { 10, 0, 0, 0, 0 }, EH[5] = { 5000, 1, 16, 1, 1 };
    for (int l = 0; l < in->ev->nlay; l++) for (int k = 0; k < in->ev->lay[l].nenv; k++) {
        const Env *e = &in->ev->lay[l].env[k]; float y = env_eval(e, x);
        if (e->kind == EK_REVERB && e->idx < 15) { has = 1; q[e->idx] = e->logmap ? LO[e->idx] * powf(HI[e->idx] / LO[e->idx], y) : LO[e->idx] + (HI[e->idx] - LO[e->idx]) * y; }
        else if (e->kind == EK_ECHO && e->idx < 5) ec[e->idx] = EL[e->idx] + (EH[e->idx] - EL[e->idx]) * y; else if (e->kind == EK_LOWPASS) lp = 10.0f * powf(2200.0f, y);
    }
    if (!has) return;
#define MB(m) ((m) <= -10000.0f ? 0.0f : powf(10.0f, (m) / 2000.0f))
    af_set(&v->gain, MB(q[1]) * MB(q[8])); af_set(&v->refl, MB(q[1]) * MB(q[6])); af_set(&v->refl_dly, q[7]); af_set(&v->late_dly, q[9]); af_set(&v->decay, q[4]); af_set(&v->hfratio, q[5]); af_set(&v->hfref, q[12]); af_set(&v->roomhf, MB(q[2]));
    af_set(&v->echo_ms, ec[0]); af_set(&v->echo_fb, ec[1]); af_set(&v->echo_wet, ec[4]); af_set(&v->lpcut, lp); af_set(&v->on, in->paused || in->mute ? 0.0f : in->vol * in->p.vol * in->gvol * in->fade); s->rev_owner = H_INST(in);
}
static int has_reverb(const EvT *e) { for (int l = 0; l < e->nlay; l++) for (int k = 0; k < e->lay[l].nenv; k++) if (e->lay[l].env[k].kind == EK_REVERB) return 1; return 0; }

/* 거리, 볼륨, 좌우, 피치를 계산해 음성에 넘긴다 */
static void inst_apply(osnd_system *s, Inst *in) {
    EvT *e = in->ev; EvProps *p = &in->p; int is3d = (p->mode3d & 0x10) != 0; float d = 0, L3 = 1, R3 = 1, dop = 1, roll = 1, pr0 = raw2ratio(p->pitch + in->pitch + in->rpitch);
    const Cat *c = &s->cat[e->cat < s->ncat ? e->cat : 0];
    {   /* 거리 곡선은 2D 이벤트에도 걸린다(진짜 FMOD 로 확인). 좌우와 도플러는 3D 만 */
        osnd_vec3 r = in->pos; float x, z; if (!(p->mode3d & 0x40000)) { r.x -= s->lpos.x; r.y -= s->lpos.y; r.z -= s->lpos.z; x = v3dot(&r, &s->lright); z = v3dot(&r, &s->lfwd); } else { x = r.x; z = r.z; }
        d = sqrtf(v3dot(&r, &r)); float t = fabsf(x) + fabsf(z), k = t > 1e-9f ? 90.0f * x / t : 0.0f; L3 = sqrtf(clampf((90.0f - k) / 180.0f, 0, 1)); R3 = sqrtf(clampf((90.0f + k) / 180.0f, 0, 1)); if (t <= 1e-6f) L3 = R3 = 0.93541435f;   /* 바로 위나 같은 자리: 방향이 없을 때의 값(sqrt 7/8) */
        if (is3d && (p->mode3d & 0x100000)) { float q = clampf(d, p->mind, p->maxd > p->mind ? p->maxd : p->mind); roll = q > 0 ? p->mind / q : 1.0f; }
        else if (is3d && (p->mode3d & 0x200000)) roll = p->maxd > p->mind ? 1.0f - (clampf(d, p->mind, p->maxd) - p->mind) / (p->maxd - p->mind) : 1.0f;
        if (is3d && p->doppler > 0 && d > 1e-4f) { float vs = v3dot(&in->vel, &r) / d, vl = v3dot(&s->lvel, &r) / d; if (vs != 0 || vl != 0) dop = clampf((340.0f + vl * p->doppler) / fmaxf(340.0f + vs * p->doppler, 1.0f), 0.1f, 8.0f); }
    }
    in->dist = d; in->tscale = pr0; float ev = p->vol * in->rvol * in->vol * in->fade * c->evol * in->gvol * bus_vol(s, in->bus) * (in->mute ? 0.0f : 1.0f), pr = pr0 * raw2ratio(c->epitch), a = 0; int pause = in->paused || c->epause;
    for (int i = 0; i < e->nparam; i++) if (e->param[i].is_dist) in->par[i] = clampf(d, e->param[i].lo, e->param[i].hi * (in->envscale > 0 ? in->envscale : 1.0f));
    for (int i = 0; i < e->nch; i++) {
        Ch *h = &in->ch[i]; if (h->voice < 0) continue; Voice *v = &s->v[h->voice]; if (v->gen != h->vgen) { h->voice = -1; continue; }
        float g = 1, P = p->panlevel, fc = NOCUT, m[4] = { 0, 0, 0, 0 };
        for (int k = 0; k < h->ly->nenv; k++) {
            const Env *q = &h->ly->env[k]; if (q->param < 0) continue; const ParamT *t = &e->param[q->param]; float w = t->hi - t->lo, x = w > 0 ? (in->par[q->param] - t->lo) / w : 0.0f; if (t->is_dist && in->envscale > 0) x /= in->envscale;
            if (q->kind == EK_VOL) g *= env_eval(q, x); else if (q->kind == EK_PAN) P *= env_eval(q, x); else if (q->kind == EK_LOWPASS) fc = q->logmap ? 10.0f * powf(2200.0f, env_eval(q, x)) : 10.0f + 21990.0f * env_eval(q, x);
        }
#ifdef OSND_TEST
        if (osnd_test_nofilter) fc = NOCUT;
#endif
        float gg = h->vol * g * ev, sl, sr; spk_gain(p, &sl, &sr); if (v->smp.ch > 2) sl = sr = 1;
        if (in->ovr) { if (v->och == 1) { m[0] = in->ovl; m[2] = in->ovr_r; } else { m[0] = in->ovl; m[3] = in->ovr_r; } }
        else if (!is3d) { m[0] = sl; if (v->och == 1) m[2] = sr; else m[3] = sr; }
        else if (v->och == 1) { m[0] = (1 - P) * sl + P * L3; m[2] = (1 - P) * sr + P * R3; }
        else { m[0] = (1 - P) * sl + P * L3; m[1] = P * L3; m[2] = P * R3; m[3] = (1 - P) * sr + P * R3; }
        gg *= is3d ? (1 - P) + P * roll : 1.0f; float mx = 0; for (int k = 0; k < 4; k++) { m[k] *= gg; if (fabsf(m[k]) > mx) mx = fabsf(m[k]); v->pend[k] = m[k]; }
        v->aud = pause ? 0 : mx; if (gg > a) a = gg;
        af_set(&v->rate, h->rate * pr * dop / s->sr); af_set(&v->cut, fc); af_set(&v->send, in->send); atomic_store_explicit(&v->paused, (uint32_t)pause, memory_order_relaxed);
    }
    in->aud = a;
    if (s->rev && e->nparam && has_reverb(e)) { const ParamT *t = &e->param[0]; rev_params(s, in, t->hi > t->lo ? (in->par[0] - t->lo) / (t->hi - t->lo) : 0); }
}
static int cmp_desc(const void *a, const void *b) { float x = *(const float *)a, y = *(const float *)b; return x < y ? 1 : x > y ? -1 : 0; }
static void voices_commit(osnd_system *s, int start) {      /* 들리는 소리가 너무 많으면 작은 것부터 0 으로(위치는 계속 흐른다) */
    float a[1024], th = 0; int n = 0, used = 0;
    for (int i = 0; i < s->nv; i++) { Voice *v = &s->v[i]; uint32_t st = atomic_load_explicit(&v->st, memory_order_acquire); if (st == V_PENDING || st == V_ACTIVE) { used++; if (v->aud > 0 && n < 1024) a[n++] = v->aud; } }
    if (used > s->voices_peak) s->voices_peak = used;
    if (n > s->cf.max_voices) { qsort(a, (size_t)n, sizeof *a, cmp_desc); th = a[s->cf.max_voices - 1]; }
    for (int i = 0; i < s->nv; i++) {
        Voice *v = &s->v[i]; uint32_t st = atomic_load_explicit(&v->st, memory_order_acquire); if ((st != V_PENDING && st != V_ACTIVE) || !v->owner) continue;
        for (int k = 0; k < 4; k++) af_set(&v->m[k], v->aud < th ? 0.0f : v->pend[k]);
        if (start && st == V_PENDING) atomic_store_explicit(&v->st, V_ACTIVE, memory_order_release);
    }
}
static void inst_finish(osnd_system *s, Inst *in, int cb) {      /* 재생을 끝내고 쉬는 줄로 */
    if (!in->playing) return; EvT *e = in->ev; for (int i = 0; i < e->nch; i++) voice_stop(s, in, &in->ch[i]);
    in->playing = 0; in->stopping = 0; list_del(&e->phead, &e->ptail, in); list_add(&e->fhead, &e->ftail, in); s->st_playing--;
    if (s->rev_owner == H_INST(in)) { if (s->rev) af_set(&s->rev->on, 0); s->rev_owner = 0; }
    if (cb) cb_push(s, in, OSND_CB_EVENTFINISHED);
}
static osnd_result inst_start(osnd_system *s, Inst *in) {
    EvT *e = in->ev; EvProps *p = &in->p; if (in->playing) { if (!in->stopping) return OSND_OK; inst_finish(s, in, 0); }
    list_del(&e->fhead, &e->ftail, in); list_add(&e->phead, &e->ptail, in); in->playing = 1; in->fresh = 1; in->tpos = 0; in->tscale = 1; in->stopping = 0; in->fade = p->fadein > 0 ? 0.0f : 1.0f; s->st_playing++;
    in->rvol = p->volrand > 0 ? 1.0f - p->volrand * rnd01(s) : 1.0f; in->rpitch = p->pitchrand > 0 ? p->pitchrand * (2.0f * rnd01(s) - 1.0f) : 0.0f;
    osnd_result r = OSND_OK; int n = 0; for (int l = 0; l < e->nlay; l++) for (int k = 0; k < e->lay[l].nsi; k++) { osnd_result q = voice_start(s, in, &in->ch[n++], &e->lay[l], k); if (q) r = q; }
    if (r) slog(s, "소리를 못 엶: ", e->name);
    cat_calc(s); inst_apply(s, in); cb_push(s, in, OSND_CB_EVENTSTARTED); return OSND_OK;
}
static void inst_reset(Inst *in) {
    EvT *e = in->ev; in->p = e->p; in->vol = 1; in->pitch = 0; in->fade = 1; in->rvol = 1; in->rpitch = 0; in->gvol = 1; in->send = 0; in->ovr = 0; in->envscale = 0; in->bus = 0; in->paused = in->mute = 0; in->aud = 0; in->dist = 0; in->tpos = 0; in->cb = NULL; in->cbuser = in->user = NULL;
    memset(&in->pos, 0, sizeof in->pos); memset(&in->vel, 0, sizeof in->vel); memset(&in->orient, 0, sizeof in->orient); for (int i = 0; i < e->nparam; i++) in->par[i] = e->param[i].lo; for (int i = 0; i < e->nch; i++) in->ch[i].voice = -1;
}
static Inst *inst_new(osnd_system *s, EvT *e) {
    if (!s->nifree) {
        uint32_t n = s->nislot ? s->nislot * 2 : 256; if (n > 65536) n = 65536; if (n <= s->nislot) return NULL;
        Inst **a = (Inst **)xalloc(s, sizeof(Inst *) * n); uint16_t *g = (uint16_t *)xalloc(s, 2 * n); uint32_t *f = (uint32_t *)xalloc(s, 4 * n); if (!a || !g || !f) { xfree(s, a); xfree(s, g); xfree(s, f); return NULL; }
        if (s->nislot) { memcpy(a, s->islot, sizeof(Inst *) * s->nislot); memcpy(g, s->igen, 2 * s->nislot); } xfree(s, s->islot); xfree(s, s->igen); xfree(s, s->ifree); s->islot = a; s->igen = g; s->ifree = f;
        for (uint32_t i = n; i > s->nislot; i--) s->ifree[s->nifree++] = i - 1; s->nislot = n;
    }
    Inst *in = (Inst *)xalloc(s, sizeof(Inst) + sizeof(Ch) * e->nch + sizeof(float) * e->nparam); if (!in) return NULL;
    in->ev = e; in->ch = (Ch *)(in + 1); in->par = (float *)(in->ch + e->nch); in->slot = s->ifree[--s->nifree]; in->gen = s->igen[in->slot]; s->islot[in->slot] = in; s->ninst++; e->ninst++; inst_reset(in); list_add(&e->fhead, &e->ftail, in); return in;
}
static void inst_free(osnd_system *s, Inst *in) { EvT *e = in->ev; inst_finish(s, in, 0); list_del(&e->fhead, &e->ftail, in); e->ninst--; s->ninst--; s->igen[in->slot] = (uint16_t)(in->gen + 1); s->islot[in->slot] = NULL; s->ifree[s->nifree++] = in->slot; xfree(s, in); }

/* getEvent: 쉬는 것 가운데 가장 오래된 것을 준다. 다 쓰고 있으면 이벤트가 정한 방법으로 뺏는다. */
static osnd_result ev_acquire(osnd_system *s, EvT *e, uint32_t mode, osnd_event *out) {
    if (mode & OSND_EVENT_INFOONLY) { *out = H_TMPL(e); return OSND_OK; }
    int want = e->p.maxplay > 0 ? e->p.maxplay : 1; while (e->ninst < want) if (!inst_new(s, e)) return OSND_ERR_MEMORY;
    Inst *in = e->fhead;
    if (!in) {
        int b = e->p.behavior; if (b == 4) return OSND_ERR_EVENT_FAILED;
        in = b == 2 ? e->ptail : e->phead; if (b == 3 || b == 5) for (Inst *q = e->phead; q; q = q->next) if (q->aud < in->aud) in = q;
        cb_push(s, in, OSND_CB_STOLEN); inst_finish(s, in, 0);
    }
    list_del(&e->fhead, &e->ftail, in); list_add(&e->fhead, &e->ftail, in); in->gen = (uint16_t)((in->gen + 1) & 0x1fff); inst_reset(in);
    osnd_result r = ev_load_banks(s, e); if (r) return r;
    *out = H_INST(in); return OSND_OK;
}

/* ==== 7 바깥에 내놓는 부름 ============================================================================== */
osnd_result osnd_create(const osnd_config *cfg, osnd_system **out) {
    if (!out) return OSND_ERR_INVALID_PARAM; *out = NULL; osnd_config c; memset(&c, 0, sizeof c); if (cfg) memcpy(&c, cfg, cfg->size && cfg->size < sizeof c ? cfg->size : sizeof c);
    if (!c.alloc || !c.dealloc) { c.alloc = malloc; c.dealloc = free; } if (c.sample_rate <= 0) c.sample_rate = 48000; if (c.max_voices <= 0) c.max_voices = 64; if (c.max_voices > 256) c.max_voices = 256; if (!c.stream_ring_bytes) c.stream_ring_bytes = 65536; if (c.stream_ring_bytes < 16384) c.stream_ring_bytes = 16384;
    osnd_system *s = (osnd_system *)c.alloc(sizeof *s); if (!s) return OSND_ERR_MEMORY; memset(s, 0, sizeof *s); s->cf = c; s->sr = (float)c.sample_rate; s->mem = sizeof *s; mtx_init(&s->mtx);
    if (!c.io.open) { s->cf.io.user = s; s->cf.io.open = io_open_def; s->cf.io.read = io_read_def; s->cf.io.seek = io_seek_def; s->cf.io.close = io_close_def; }
    s->nv = c.max_voices * 2; size_t db = (sizeof(mp3dec_t) + 63) & ~(size_t)63, bb = sizeof(float) * 2 * (SPF_MAX + 8);
    s->v = (Voice *)xalloc(s, sizeof(Voice) * (size_t)s->nv); s->vmem = (uint8_t *)xalloc(s, (db + bb) * (size_t)s->nv); s->rev = rev_new(s); if (!s->v || !s->vmem || !s->rev) { osnd_release(s); return OSND_ERR_MEMORY; }
    for (int i = 0; i < s->nv; i++) { s->v[i].dec = (mp3dec_t *)(s->vmem + (db + bb) * (size_t)i); s->v[i].buf = (float *)(s->vmem + (db + bb) * (size_t)i + db); }
    af_set(&s->master, 1); s->cmaster = 1; af_set(&s->revvol, 1); s->lfwd.z = 1; s->lup.y = 1; s->lright.x = c.right_handed ? -1.0f : 1.0f; s->rng = (uint32_t)time(NULL) * 2654435761u | 1u; s->bus[0].used = 1; s->bus[0].vol = 1; *out = s; return OSND_OK;
}
static void proj_free(osnd_system *s, Proj *p) {
    for (int i = 0; i < p->nev; i++) { EvT *e = &p->ev[i]; while (e->phead) inst_free(s, e->phead); while (e->fhead) inst_free(s, e->fhead); if (e->sysid < s->nsys && s->sys[e->sysid] == e) { s->sys[e->sysid] = NULL; s->nev_total--; } }
    for (int i = 0; i < p->nbank; i++) if (p->bank[i].b) bank_unref(s, p->bank[i].b);
    for (int i = 0; i < s->nproj; i++) if (s->porder[i] == p->slot && s->proj[p->slot] == p) { memmove(&s->porder[i], &s->porder[i + 1], sizeof(int) * (size_t)(s->nproj - i - 1)); s->nproj--; break; }
    if (s->proj[p->slot] == p) { s->proj[p->slot] = NULL; s->pgen[p->slot]++; }
    xfree(s, p->grp); xfree(s, p->ev); afree(&p->a); xfree(s, p->file); xfree(s, p);
}
osnd_result osnd_release(osnd_system *s) {      /* 소리 스레드와 스트림 스레드를 먼저 멈춘 뒤에 부를 것 */
    if (!s) return OSND_ERR_INVALID_PARAM;
    while (s->nproj) proj_free(s, s->proj[s->porder[0]]);
    for (int i = 0; s->v && i < s->nv; i++) if (atomic_load(&s->v[i].st) != V_FREE) { atomic_store(&s->v[i].st, V_ENDED); atomic_store(&s->v[i].svc_busy, 0); voice_reclaim(s, &s->v[i]); }
    while (s->banks) { s->banks->ref = 1; bank_unref(s, s->banks); }
    if (s->rev) { xfree(s, s->rev->mem); xfree(s, s->rev); } xfree(s, s->v); xfree(s, s->vmem); xfree(s, s->sys); xfree(s, s->islot); xfree(s, s->igen); xfree(s, s->ifree); xfree(s, s->cbq);
    uint32_t left = s->mem - (uint32_t)sizeof *s; if (left) slog(s, "돌려주지 않은 메모리가 있음", NULL); mtx_free(&s->mtx); void (*fr)(void *) = s->cf.dealloc; fr(s); return left ? OSND_ERR_INTERNAL : OSND_OK;
}
osnd_result osnd_set_media_path(osnd_system *s, const char *path) { if (!s || !path) return OSND_ERR_INVALID_PARAM; snprintf(s->media, sizeof s->media, "%s", path); return OSND_OK; }

osnd_result osnd_update(osnd_system *s) {
    LOCK(s); uint64_t now = atomic_load_explicit(&s->clock, memory_order_acquire), dt = now - s->clock_seen; s->clock_seen = now; cat_calc(s);
    for (int i = 0; i < s->nv; i++) {                                       /* 끝난 음성 거두기 */
        Voice *v = &s->v[i]; if (atomic_load_explicit(&v->st, memory_order_acquire) != V_ENDED) continue; uint32_t o = v->owner; int oc = v->owner_ch; Inst *in = NULL; EvT *e; if (o && !get_ev(s, o, &e, &in) && in && oc < e->nch && in->ch[oc].voice == i) in->ch[oc].voice = -1; v->owner = 0; voice_reclaim(s, v);
    }
    for (uint32_t k = 0, left = (uint32_t)s->st_playing; k < s->nislot && left; k++) {
        Inst *in = s->islot[k]; if (!in || !in->playing) continue; left--; EvT *e = in->ev; int alive = 0; int paused = in->paused || s->cat[e->cat].epause;
        if (in->fresh) in->fresh = 0; else if (!paused) {
            in->tpos += (double)dt * in->tscale; float ms = (float)dt * 1000.0f / s->sr;
            if (in->stopping) { in->fade -= ms / (float)(in->p.fadeout > 0 ? in->p.fadeout : 1); if (in->fade <= 0) { inst_finish(s, in, 1); continue; } }
            else if (in->fade < 1) { in->fade += ms / (float)(in->p.fadein > 0 ? in->p.fadein : 1); if (in->fade > 1) in->fade = 1; }
        }
        for (int i = 0; i < e->nch; i++) if (in->ch[i].voice >= 0) alive++;
        if (!alive && in->p.oneshot) { inst_finish(s, in, 1); continue; }
        inst_apply(s, in);
    }
    voices_commit(s, 1); unlock(s); if (!s->cf.manual_service) osnd_service(s); return OSND_OK;
}
osnd_result osnd_set_listener(osnd_system *s, const osnd_vec3 *pos, const osnd_vec3 *vel, const osnd_vec3 *f, const osnd_vec3 *u) {
    LOCK(s); if (pos) s->lpos = *pos; if (vel) s->lvel = *vel; if (f) s->lfwd = *f; if (u) s->lup = *u; osnd_vec3 a = s->lup, b = s->lfwd, r = { a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x }; float n = sqrtf(v3dot(&r, &r)); if (n > 1e-9f) { n = (s->cf.right_handed ? -1.0f : 1.0f) / n; s->lright.x = r.x * n; s->lright.y = r.y * n; s->lright.z = r.z * n; } RET(s, OSND_OK);
}
osnd_result osnd_get_listener(osnd_system *s, osnd_vec3 *pos, osnd_vec3 *vel, osnd_vec3 *f, osnd_vec3 *u) { LOCK(s); if (pos) *pos = s->lpos; if (vel) *vel = s->lvel; if (f) *f = s->lfwd; if (u) *u = s->lup; RET(s, OSND_OK); }
osnd_result osnd_set_master_volume(osnd_system *s, float v) { if (!s) return OSND_ERR_INVALID_PARAM; af_set(&s->master, v); return OSND_OK; }
osnd_result osnd_set_master_paused(osnd_system *s, int p) { if (!s) return OSND_ERR_INVALID_PARAM; atomic_store(&s->mpaused, (uint32_t)(p != 0)); return OSND_OK; }
osnd_result osnd_get_num_projects(osnd_system *s, int *n) { LOCK(s); if (n) *n = s->nproj; RET(s, OSND_OK); }
osnd_result osnd_get_project_by_index(osnd_system *s, int i, osnd_project *out) { LOCK(s); if (i < 0 || i >= s->nproj || !out) RET(s, OSND_ERR_INVALID_PARAM); *out = H_PROJ(s->proj[s->porder[i]]); RET(s, OSND_OK); }
static Proj *proj_by_name(osnd_system *s, const char *n, size_t len) { for (int i = 0; i < s->nproj; i++) { Proj *p = s->proj[s->porder[i]]; if (strlen(p->name) == len && !memcmp(p->name, n, len)) return p; } return NULL; }
osnd_result osnd_get_project(osnd_system *s, const char *name, osnd_project *out) { if (!name || !out) return OSND_ERR_INVALID_PARAM; LOCK(s); Proj *p = proj_by_name(s, name, strlen(name)); *out = p ? H_PROJ(p) : 0; RET(s, p ? OSND_OK : OSND_ERR_INVALID_PARAM); }
osnd_result osnd_get_num_events(osnd_system *s, int *n) { LOCK(s); if (n) *n = s->nev_total; RET(s, OSND_OK); }
osnd_result osnd_get_stats(osnd_system *s, osnd_stats *st) {
    if (!st) return OSND_ERR_INVALID_PARAM; LOCK(s); memset(st, 0, sizeof *st); for (int i = 0; i < s->nv; i++) { uint32_t q = atomic_load(&s->v[i].st); if (q == V_ACTIVE || q == V_PENDING) { if (s->v[i].aud > 0) st->voices_active++; if (s->v[i].strm) st->streams++; } }
    st->voices_peak = s->voices_peak; st->events_playing = s->st_playing; st->instances = s->ninst; st->mem_bytes = s->mem; st->bank_bytes = s->bank_bytes; st->stream_starved = atomic_load(&s->starved); st->voices_failed = s->voices_failed; st->peak = af_get(&s->peak); af_set(&s->peak, 0); RET(s, OSND_OK);
}

/* ---- 프로젝트 ---- */
static osnd_result proj_add(osnd_system *s, uint8_t *file, uint32_t n, osnd_project *out) {      /* file 은 xalloc 한 것. 실패하면 여기서 지운다 */
    Proj *p = (Proj *)xalloc(s, sizeof *p); int slot = 0; while (slot < MAXPROJ && s->proj[slot]) slot++; if (!p || slot == MAXPROJ) { xfree(s, p); xfree(s, file); return OSND_ERR_MEMORY; }
    p->file = file; p->file_size = n; p->slot = (uint16_t)slot; p->gen = s->pgen[slot]; osnd_result r = parse_fev(s, p);
    if (!r && proj_by_name(s, p->name, strlen(p->name))) r = OSND_ERR_EVENT_ALREADY_LOADED;
    if (!r) {
        uint32_t id = 0; int i = 0;                                          /* 시스템 ID: 비어 있는 가장 작은 번호부터 (FMOD 와 같음) */
        for (; i < p->nev; i++) { while (id < s->nsys && s->sys[id]) id++; if (id >= s->nsys) { uint32_t c = s->nsys ? s->nsys * 2 : 4096; if (c > 0x20000) c = 0x20000; EvT **a = id < c ? (EvT **)xalloc(s, sizeof(EvT *) * c) : NULL; if (!a) { r = OSND_ERR_MEMORY; break; } if (s->nsys) memcpy(a, s->sys, sizeof(EvT *) * s->nsys); xfree(s, s->sys); s->sys = a; s->nsys = c; } s->sys[id] = &p->ev[i]; p->ev[i].sysid = id; s->nev_total++; }
        for (; r && i < p->nev; i++) p->ev[i].sysid = 0xffffffffu;
    } else for (int i = 0; i < p->nev; i++) p->ev[i].sysid = 0xffffffffu;
    if (r) { proj_free(s, p); return r; }
    s->proj[slot] = p; s->porder[s->nproj++] = slot; if (out) *out = H_PROJ(p); return OSND_OK;
}
osnd_result osnd_load_project_memory(osnd_system *s, const void *fev, uint32_t n, osnd_project *out) { if (!fev) return OSND_ERR_INVALID_PARAM; LOCK(s); uint8_t *f = (uint8_t *)xalloc(s, n); if (!f) RET(s, OSND_ERR_MEMORY); memcpy(f, fev, n); osnd_result r = proj_add(s, f, n, out); RET(s, r); }
osnd_result osnd_load_project(osnd_system *s, const char *name, osnd_project *out) {
    if (!name) return OSND_ERR_INVALID_PARAM; LOCK(s); void *h; uint32_t n; if (s->cf.io.open(s->cf.io.user, name, &h, &n)) RET(s, OSND_ERR_FILE_NOTFOUND);
    uint8_t *f = (uint8_t *)xalloc(s, n); int bad = !f || read_all(s, h, f, n); s->cf.io.close(s->cf.io.user, h); if (bad) { xfree(s, f); RET(s, f ? OSND_ERR_FILE_BAD : OSND_ERR_MEMORY); } osnd_result r = proj_add(s, f, n, out); RET(s, r);
}
osnd_result osnd_release_project(osnd_system *s, osnd_project h) { LOCK(s); Proj *p; osnd_result r = get_proj(s, h, &p); if (!r) proj_free(s, p); RET(s, r); }
osnd_result osnd_unload_all(osnd_system *s) { LOCK(s); while (s->nproj) proj_free(s, s->proj[s->porder[0]]); RET(s, OSND_OK); }
osnd_result osnd_project_get_info(osnd_system *s, osnd_project h, int *index, const char **name) { LOCK(s); Proj *p; osnd_result r = get_proj(s, h, &p); if (!r) { if (name) *name = p->name; if (index) for (int i = 0; i < s->nproj; i++) if (s->porder[i] == p->slot) *index = i; } RET(s, r); }
osnd_result osnd_project_get_num_groups(osnd_system *s, osnd_project h, int *n) { LOCK(s); Proj *p; osnd_result r = get_proj(s, h, &p); if (!r && n) *n = p->ntop; RET(s, r); }
osnd_result osnd_project_get_group_by_index(osnd_system *s, osnd_project h, int i, osnd_group *out) { LOCK(s); Proj *p; osnd_result r = get_proj(s, h, &p); if (!r && (i < 0 || i >= p->ntop || !out)) r = OSND_ERR_INVALID_PARAM; if (!r) *out = H_GRP(p, i); RET(s, r); }
static int grp_path(Proj *p, int from, const char *path, size_t len) {      /* from -1 = 맨 위. 못 찾으면 -1 */
    int cur = from; const char *q = path, *end = path + len;
    while (q < end) { const char *z = (const char *)memchr(q, '/', (size_t)(end - q)); size_t n = (size_t)((z ? z : end) - q); int a = cur < 0 ? 0 : p->grp[cur].sub0, k = cur < 0 ? p->ntop : p->grp[cur].nsub, hit = -1; for (int i = a; i < a + k; i++) if (strlen(p->grp[i].name) == n && !memcmp(p->grp[i].name, q, n)) { hit = i; break; } if (hit < 0) return -1; cur = hit; q += n + (z != NULL); }
    return cur;
}
static EvT *ev_by_name(Proj *p, const char *n, int grp) { for (uint32_t h = shash(n) & p->hmask; p->hash[h]; h = (h + 1) & p->hmask) { EvT *e = &p->ev[p->hash[h] - 1]; if (!strcmp(e->name, n) && (grp < 0 || e->grp == grp)) return e; } return NULL; }
static EvT *ev_by_path(Proj *p, int grp, const char *path) { const char *z = strrchr(path, '/'); if (z) { grp = grp_path(p, grp, path, (size_t)(z - path)); if (grp < 0) return NULL; path = z + 1; } else if (grp < 0) return NULL; return ev_by_name(p, path, grp); }
osnd_result osnd_project_get_group(osnd_system *s, osnd_project h, const char *path, osnd_group *out) { if (!path || !out) return OSND_ERR_INVALID_PARAM; LOCK(s); Proj *p; osnd_result r = get_proj(s, h, &p); if (!r) { int g = grp_path(p, -1, path, strlen(path)); if (g < 0) r = OSND_ERR_EVENT_NOTFOUND; else *out = H_GRP(p, g); } RET(s, r); }
osnd_result osnd_project_get_num_events(osnd_system *s, osnd_project h, int *n) { LOCK(s); Proj *p; osnd_result r = get_proj(s, h, &p); if (!r && n) *n = p->nev; RET(s, r); }
osnd_result osnd_project_get_event(osnd_system *s, osnd_project h, const char *path, uint32_t mode, osnd_event *out) { if (!path || !out) return OSND_ERR_INVALID_PARAM; LOCK(s); *out = 0; Proj *p; osnd_result r = get_proj(s, h, &p); if (!r) { EvT *e = ev_by_path(p, -1, path); r = e ? ev_acquire(s, e, mode, out) : OSND_ERR_EVENT_NOTFOUND; } RET(s, r); }
osnd_result osnd_project_get_event_by_project_id(osnd_system *s, osnd_project h, uint32_t id, uint32_t mode, osnd_event *out) { if (!out) return OSND_ERR_INVALID_PARAM; LOCK(s); *out = 0; Proj *p; osnd_result r = get_proj(s, h, &p); if (!r) r = id < (uint32_t)p->nev ? ev_acquire(s, &p->ev[id], mode, out) : OSND_ERR_INVALID_PARAM; RET(s, r); }
static osnd_result ev_stop(osnd_system *s, Inst *in, int imm) { if (in->playing) { if (imm || in->p.fadeout <= 0) inst_finish(s, in, 1); else in->stopping = 1; } return OSND_OK; }
osnd_result osnd_project_stop_all(osnd_system *s, osnd_project h, int imm) { LOCK(s); Proj *p; osnd_result r = get_proj(s, h, &p); for (int i = 0; !r && i < p->nev; i++) for (Inst *q = p->ev[i].phead, *n; q; q = n) { n = q->next; ev_stop(s, q, imm); } RET(s, r); }
osnd_result osnd_register_bank_memory(osnd_system *s, const char *name, const void *fsb, uint32_t n) {
    if (!name || !fsb || n < 48 || memcmp(fsb, "FSB4", 4)) return OSND_ERR_INVALID_PARAM; LOCK(s); if (bank_find(s, name)) RET(s, OSND_ERR_EVENT_ALREADY_LOADED); Bank *b = (Bank *)xalloc(s, sizeof *b); if (!b) RET(s, OSND_ERR_MEMORY);
    snprintf(b->name, sizeof b->name, "%s", name); b->ref = 1; b->reg = 1; b->data = (const uint8_t *)fsb; b->size = n; osnd_result r = bank_parse(s, b, b->data, n); if (r) { xfree(s, b->smp); xfree(s, b); RET(s, r); } b->next = s->banks; s->banks = b; RET(s, OSND_OK);
}

static void nap(void) {
#ifdef _WIN32
    Sleep(1);
#else
    struct timespec t = { 0, 1000000 }; nanosleep(&t, NULL);
#endif
}
/* 등록한 메모리를 뺀다. 쓰던 이벤트를 끝내고, 소리 쪽이 줄여 끄기를 잠깐(최대 25ms) 기다린 다음, 아직이면 뺏는다.
 * 소리 스레드가 서 있어도 돌아온다. 돌아온 뒤에는 그 메모리를 보지 않는다. */
osnd_result osnd_unregister_bank_memory(osnd_system *s, const char *name) {
    if (!name) return OSND_ERR_INVALID_PARAM; LOCK(s); Bank *b = bank_find(s, name); if (!b || !b->reg) RET(s, OSND_ERR_EVENT_NOTFOUND);
    for (int i = 0; i < s->nv; i++) { Voice *v = &s->v[i]; if (atomic_load(&v->st) == V_FREE || v->bank != b || !v->owner) continue; EvT *e; Inst *in; if (!get_ev(s, v->owner, &e, &in) && in && in->playing) inst_finish(s, in, 1); }
    for (int t = 0, busy = 1; busy && t < 25; t++) { busy = 0; for (int i = 0; i < s->nv; i++) if (s->v[i].bank == b && atomic_load(&s->v[i].st) == V_ACTIVE) busy = 1; if (busy) nap(); }
    for (int i = 0; i < s->nv; i++) {
        Voice *v = &s->v[i]; if (v->bank != b || atomic_load(&v->st) == V_FREE) continue;
        atomic_store(&v->st, V_ENDED); while (atomic_load(&v->mixing)) nap(); while (!voice_reclaim(s, v)) nap();
    }
    for (int i = 0; i < s->nproj; i++) { Proj *p = s->proj[s->porder[i]]; for (int k = 0; k < p->nbank; k++) if (p->bank[k].b == b) { p->bank[k].b = NULL; b->ref--; } }
    b->ref = 1; bank_unref(s, b); RET(s, OSND_OK);
}

/* ---- 그룹 ---- */
#define GRP_(body) LOCK(s); Proj *p; Grp *g; osnd_result r = get_grp(s, h, &p, &g); if (!r) { body } RET(s, r)
osnd_result osnd_group_get_info(osnd_system *s, osnd_group h, int *index, const char **name) { GRP_(if (name) *name = g->name; if (index) *index = (int)(g - p->grp) - (g->parent < 0 ? 0 : p->grp[g->parent].sub0);); }
osnd_result osnd_group_get_num_events(osnd_system *s, osnd_group h, int *n) { GRP_(if (n) *n = g->nev;); }
osnd_result osnd_group_get_num_groups(osnd_system *s, osnd_group h, int *n) { GRP_(if (n) *n = g->nsub;); }
osnd_result osnd_group_get_group_by_index(osnd_system *s, osnd_group h, int i, osnd_group *out) { GRP_(if (i < 0 || i >= g->nsub || !out) r = OSND_ERR_INVALID_PARAM; else *out = H_GRP(p, g->sub0 + i);); }
osnd_result osnd_group_get_group(osnd_system *s, osnd_group h, const char *path, osnd_group *out) { if (!path || !out) return OSND_ERR_INVALID_PARAM; GRP_(int k = grp_path(p, (int)(g - p->grp), path, strlen(path)); if (k < 0) r = OSND_ERR_EVENT_NOTFOUND; else *out = H_GRP(p, k);); }
osnd_result osnd_group_get_event_by_index(osnd_system *s, osnd_group h, int i, uint32_t mode, osnd_event *out) { if (!out) return OSND_ERR_INVALID_PARAM; GRP_(*out = 0; if (i < 0 || i >= g->nev) r = OSND_ERR_INVALID_PARAM; else r = ev_acquire(s, &p->ev[g->ev0 + i], mode, out);); }
osnd_result osnd_group_get_event(osnd_system *s, osnd_group h, const char *name, uint32_t mode, osnd_event *out) { if (!name || !out) return OSND_ERR_INVALID_PARAM; GRP_(*out = 0; EvT *e = ev_by_path(p, (int)(g - p->grp), name); r = e ? ev_acquire(s, e, mode, out) : OSND_ERR_EVENT_NOTFOUND;); }
osnd_result osnd_group_get_parent_group(osnd_system *s, osnd_group h, osnd_group *out) { GRP_(if (out) *out = g->parent < 0 ? 0 : H_GRP(p, g->parent);); }
osnd_result osnd_group_get_parent_project(osnd_system *s, osnd_group h, osnd_project *out) { GRP_(if (out) *out = H_PROJ(p);); }
static osnd_result grp_load(osnd_system *s, Proj *p, Grp *g) { osnd_result r = OSND_OK; for (int i = 0; i < g->nev; i++) { osnd_result q = ev_load_banks(s, &p->ev[g->ev0 + i]); if (q) r = q; } for (int i = 0; i < g->nsub; i++) { osnd_result q = grp_load(s, p, &p->grp[g->sub0 + i]); if (q) r = q; } return r; }
static void grp_free(osnd_system *s, Proj *p, Grp *g) {
    for (int i = 0; i < g->nev; i++) { EvT *e = &p->ev[g->ev0 + i]; while (e->phead) inst_finish(s, e->phead, 1); for (int l = 0; l < e->nlay; l++) for (int k = 0; k < e->lay[l].nsi; k++) { SDef *d = &p->sd[e->lay[l].si[k].sd]; for (uint32_t j = 0; j < d->nw; j++) if (d->w[j].bank < p->nbank && p->bank[d->w[j].bank].b) { bank_unref(s, p->bank[d->w[j].bank].b); p->bank[d->w[j].bank].b = NULL; } } }
    for (int i = 0; i < g->nsub; i++) grp_free(s, p, &p->grp[g->sub0 + i]);
}
osnd_result osnd_group_load_event_data(osnd_system *s, osnd_group h) { GRP_(r = grp_load(s, p, g);); }
osnd_result osnd_group_free_event_data(osnd_system *s, osnd_group h) { GRP_(grp_free(s, p, g);); }

/* ---- 카테고리 ---- */
osnd_result osnd_get_category(osnd_system *s, const char *name, osnd_category *out) {
    if (!name || !out) return OSND_ERR_INVALID_PARAM; LOCK(s); *out = 0; if (!s->ncat) RET(s, OSND_ERR_EVENT_NOTFOUND); if (!strcmp(name, "master")) { *out = H_CAT(0); RET(s, OSND_OK); } if (!strncmp(name, "master/", 7)) name += 7; int cur = 0; const char *q = name;
    while (*q) { char t[48]; const char *z = strchr(q, '/'); size_t n = z ? (size_t)(z - q) : strlen(q); if (n >= sizeof t) RET(s, OSND_ERR_EVENT_NOTFOUND); memcpy(t, q, n); t[n] = 0; cur = cat_find(s, t, cur); if (cur < 0) RET(s, OSND_ERR_EVENT_NOTFOUND); q += n + (z != NULL); }
    *out = H_CAT(cur); RET(s, OSND_OK);
}
#define CAT_(body) LOCK(s); Cat *c; osnd_result r = get_cat(s, h, &c); if (!r) { body } RET(s, r)
static int cat_nth(osnd_system *s, int parent, int i) { for (int k = 0; k < s->ncat; k++) if (s->cat[k].parent == parent && i-- == 0) return k; return -1; }
osnd_result osnd_get_category_by_index(osnd_system *s, int i, osnd_category *out) { if (!out) return OSND_ERR_INVALID_PARAM; LOCK(s); int k = i < 0 ? -1 : cat_nth(s, 0, i); *out = k < 0 ? 0 : H_CAT(k); RET(s, k < 0 ? OSND_ERR_INVALID_PARAM : OSND_OK); }
osnd_result osnd_get_num_categories(osnd_system *s, int *n) { LOCK(s); int k = 0; while (cat_nth(s, 0, k) >= 0) k++; if (n) *n = k; RET(s, OSND_OK); }
osnd_result osnd_category_get_info(osnd_system *s, osnd_category h, int *index, const char **name) { CAT_(if (name) *name = c->name; if (index) { int k = 0; for (int i = 0; i < (int)(c - s->cat); i++) if (s->cat[i].parent == c->parent) k++; *index = k; }); }
osnd_result osnd_category_set_volume(osnd_system *s, osnd_category h, float v) { CAT_(c->vol = v;); }
osnd_result osnd_category_get_volume(osnd_system *s, osnd_category h, float *v) { CAT_(if (v) *v = c->vol;); }
osnd_result osnd_category_set_pitch(osnd_system *s, osnd_category h, float raw) { CAT_(c->pitch = raw;); }
osnd_result osnd_category_set_paused(osnd_system *s, osnd_category h, int p) { CAT_(c->paused = p != 0;); }
osnd_result osnd_category_get_paused(osnd_system *s, osnd_category h, int *p) { CAT_(if (p) *p = c->paused;); }
osnd_result osnd_category_set_mute(osnd_system *s, osnd_category h, int m) { CAT_(c->mute = m != 0;); }
static int cat_under(osnd_system *s, int c, int top) { while (c >= 0 && c != top) c = s->cat[c].parent; return c == top; }
osnd_result osnd_category_stop_all(osnd_system *s, osnd_category h) { CAT_(int t = (int)(c - s->cat); for (uint32_t i = 0; i < s->nislot; i++) if (s->islot[i] && s->islot[i]->playing && cat_under(s, s->islot[i]->ev->cat, t)) inst_finish(s, s->islot[i], 1);); }
osnd_result osnd_category_get_num_events(osnd_system *s, osnd_category h, int *n) { CAT_(int k = 0; for (uint32_t i = 0; i < s->nsys; i++) if (s->sys[i] && &s->cat[s->sys[i]->cat] == c) k++; if (n) *n = k;); }
osnd_result osnd_category_get_num_categories(osnd_system *s, osnd_category h, int *n) { CAT_(int k = 0; while (cat_nth(s, (int)(c - s->cat), k) >= 0) k++; if (n) *n = k;); }
osnd_result osnd_category_get_category_by_index(osnd_system *s, osnd_category h, int i, osnd_category *out) { CAT_(int k = i < 0 ? -1 : cat_nth(s, (int)(c - s->cat), i); if (k < 0 || !out) r = OSND_ERR_INVALID_PARAM; else *out = H_CAT(k);); }

/* ---- 이벤트 ---- */
osnd_result osnd_get_event(osnd_system *s, const char *path, uint32_t mode, osnd_event *out) {
    if (!path || !out) return OSND_ERR_INVALID_PARAM; LOCK(s); *out = 0; const char *z = strchr(path, '/'); if (!z) RET(s, OSND_ERR_EVENT_NOTFOUND); Proj *p = proj_by_name(s, path, (size_t)(z - path)); EvT *e = p ? ev_by_path(p, -1, z + 1) : NULL; osnd_result r = e ? ev_acquire(s, e, mode, out) : OSND_ERR_EVENT_NOTFOUND; RET(s, r);
}
osnd_result osnd_event_get(osnd_system *s, uint32_t id, uint32_t mode, osnd_event *out) { if (!out) return OSND_ERR_INVALID_PARAM; LOCK(s); *out = 0; osnd_result r = id < s->nsys && s->sys[id] ? ev_acquire(s, s->sys[id], mode, out) : OSND_ERR_INVALID_PARAM; RET(s, r); }
osnd_result osnd_get_event_by_guid(osnd_system *s, const uint8_t g[16], uint32_t mode, osnd_event *out) { if (!g || !out) return OSND_ERR_INVALID_PARAM; LOCK(s); *out = 0; for (uint32_t i = 0; i < s->nsys; i++) if (s->sys[i] && !memcmp(s->sys[i]->guid, g, 16)) { osnd_result r = ev_acquire(s, s->sys[i], mode, out); RET(s, r); } RET(s, OSND_ERR_EVENT_NOTFOUND); }
osnd_result osnd_find_event(osnd_system *s, const char *name, uint32_t mode, osnd_event *out) { if (!name || !out) return OSND_ERR_INVALID_PARAM; LOCK(s); *out = 0; for (int i = 0; i < s->nproj; i++) { EvT *e = ev_by_name(s->proj[s->porder[i]], name, -1); if (e) { osnd_result r = ev_acquire(s, e, mode, out); RET(s, r); } } RET(s, OSND_ERR_EVENT_NOTFOUND); }

#define EV_(body) LOCK(s); EvT *e; Inst *in; osnd_result r = get_ev(s, h, &e, &in); if (!r) { body } RET(s, r)
#define IN_(body) LOCK(s); EvT *e; Inst *in; osnd_result r = get_ev(s, h, &e, &in); (void)e; if (!r && !in) r = OSND_ERR_EVENT_INFOONLY; if (!r) { body } RET(s, r)
/* 틀(INFOONLY)에 불러도 조용히 넘어가는 것들 (FMOD 와 같음) */
#define INS_(body) LOCK(s); EvT *e; Inst *in; osnd_result r = get_ev(s, h, &e, &in); (void)e; if (!r && in) { body } RET(s, r)
osnd_result osnd_event_start(osnd_system *s, osnd_event h) { IN_(r = inst_start(s, in);); }
osnd_result osnd_event_stop(osnd_system *s, osnd_event h, int imm) { IN_(r = ev_stop(s, in, imm);); }
osnd_result osnd_event_release(osnd_system *s, osnd_event h) { IN_(inst_finish(s, in, 1);); }
osnd_result osnd_event_get_info(osnd_system *s, osnd_event h, int *index, const char **name, osnd_event_info *q) {
    EV_(if (index) *index = e->idx; if (name) *name = e->name; if (q) { memset(q, 0, sizeof *q); q->length_ms = e->len_ms; q->project_id = e->projid; q->system_id = e->sysid; memcpy(q->guid, e->guid, 16); for (Inst *i = e->phead; i; i = i->next) q->instances_active++; if (in) { double t = in->tpos; if (in->playing && !in->fresh && !in->paused && !s->cat[e->cat].epause) t += (double)(atomic_load_explicit(&s->clock, memory_order_relaxed) - s->clock_seen) * in->tscale; q->position_ms = (int)(t * 1000.0 / s->sr); q->audibility = in->playing ? in->aud : 0; for (int i = 0; i < e->nch; i++) if (in->ch[i].voice >= 0) q->channels_playing++; } });
}
osnd_result osnd_event_get_state(osnd_system *s, osnd_event h, uint32_t *st) {
    EV_(uint32_t q = OSND_STATE_READY; if (!in) q = OSND_STATE_INFOONLY; else if (in->playing) { q = OSND_STATE_PLAYING; for (int i = 0; i < e->nch; i++) if (in->ch[i].voice >= 0) { q |= OSND_STATE_CHANNELSACTIVE; if (atomic_load_explicit(&s->v[in->ch[i].voice].starving, memory_order_relaxed)) q |= OSND_STATE_STARVING; } } if (st) *st = q;);
}
osnd_result osnd_event_get_banks(osnd_system *s, osnd_event h, osnd_bank_info *out, int max, int *n) {
    EV_(int k = 0; Proj *p = e->proj; for (int i = 0; i < p->nbank; i++) { int hit = 0; for (int l = 0; l < e->nlay && !hit; l++) for (int j = 0; j < e->lay[l].nsi && !hit; j++) { SDef *d = &p->sd[e->lay[l].si[j].sd]; for (uint32_t w = 0; w < d->nw; w++) if (d->w[w].type == 0 && d->w[w].bank == i) hit = 1; }
        if (hit) { if (out && k < max) { memset(&out[k], 0, sizeof *out); snprintf(out[k].name, sizeof out[k].name, "%s", p->bank[i].name); out[k].type = p->bank[i].mode & 0x80 ? 0 : p->bank[i].mode & 0x100 ? 2 : 1; } k++; } } if (n) *n = k;);
}
osnd_result osnd_event_get_parent_group(osnd_system *s, osnd_event h, osnd_group *out) { EV_(if (out) *out = H_GRP(e->proj, e->grp);); }
osnd_result osnd_event_get_category(osnd_system *s, osnd_event h, osnd_category *out) { EV_(if (out) *out = H_CAT(e->cat);); }
osnd_result osnd_event_set_callback(osnd_system *s, osnd_event h, osnd_callback cb, void *u) { INS_(in->cb = cb; in->cbuser = u;); }
osnd_result osnd_event_set_volume(osnd_system *s, osnd_event h, float v) { INS_(in->vol = v;); }
osnd_result osnd_event_get_volume(osnd_system *s, osnd_event h, float *v) { EV_(if (v) *v = in ? in->vol : 1.0f;); }
static float pu(int u) { return u == OSND_PITCH_OCTAVES ? 0.25f : u == OSND_PITCH_SEMITONES ? 1.0f / 48.0f : u == OSND_PITCH_TONES ? 1.0f / 24.0f : 1.0f; }
osnd_result osnd_event_set_pitch(osnd_system *s, osnd_event h, float v, int u) { INS_(in->pitch = v * pu(u);); }
osnd_result osnd_event_get_pitch(osnd_system *s, osnd_event h, float *v, int u) { EV_(if (v) *v = in ? in->pitch / pu(u) : 0;); }
osnd_result osnd_event_set_paused(osnd_system *s, osnd_event h, int p) { INS_(in->paused = p != 0;); }
osnd_result osnd_event_get_paused(osnd_system *s, osnd_event h, int *p) { EV_(if (p) *p = in ? in->paused : 0;); }
osnd_result osnd_event_set_mute(osnd_system *s, osnd_event h, int m) { INS_(in->mute = m != 0;); }
osnd_result osnd_event_get_mute(osnd_system *s, osnd_event h, int *m) { EV_(if (m) *m = in ? in->mute : 0;); }
osnd_result osnd_event_set_3d_attributes(osnd_system *s, osnd_event h, const osnd_vec3 *p, const osnd_vec3 *v, const osnd_vec3 *o) { INS_(if (p) in->pos = *p; if (v) in->vel = *v; if (o) in->orient = *o;); }
osnd_result osnd_event_get_3d_attributes(osnd_system *s, osnd_event h, osnd_vec3 *p, osnd_vec3 *v, osnd_vec3 *o) { IN_(if (p) *p = in->pos; if (v) *v = in->vel; if (o) *o = in->orient;); }
osnd_result osnd_event_set_user_data(osnd_system *s, osnd_event h, void *u) { EV_(if (in) in->user = u; else e->user = u;); }
osnd_result osnd_event_get_user_data(osnd_system *s, osnd_event h, void **u) { EV_(if (u) *u = in ? in->user : e->user;); }
osnd_result osnd_event_override_pan(osnd_system *s, osnd_event h, int on, float l, float rr) { IN_(in->ovr = on != 0; in->ovl = l; in->ovr_r = rr;); }
osnd_result osnd_event_set_group_volume(osnd_system *s, osnd_event h, float v) { INS_(in->gvol = v;); }
osnd_result osnd_event_get_group_volume(osnd_system *s, osnd_event h, float *v) { IN_(if (v) *v = in->gvol;); }
osnd_result osnd_event_set_reverb_send(osnd_system *s, osnd_event h, float v) { INS_(in->send = v > 0 ? v : 0;); }
osnd_result osnd_set_reverb_volume(osnd_system *s, float v) { if (!s) return OSND_ERR_INVALID_PARAM; af_set(&s->revvol, v); return OSND_OK; }

/* ---- 묶음 ---- */
static int get_bus(osnd_system *s, osnd_bus h) { int i = (int)(h & 0xffff); return KIND(h) == 7 && i > 0 && i < MAXBUS && s->bus[i].used ? i : -1; }
osnd_result osnd_bus_create(osnd_system *s, const char *name, osnd_bus *out) { if (!out) return OSND_ERR_INVALID_PARAM; LOCK(s); *out = 0; for (int i = 1; i < MAXBUS; i++) if (!s->bus[i].used) { Bus *b = &s->bus[i]; b->used = 1; b->parent = 0; b->vol = 1; snprintf(b->name, sizeof b->name, "%s", name ? name : ""); *out = H_BUS(i); RET(s, OSND_OK); } RET(s, OSND_ERR_MEMORY); }
osnd_result osnd_bus_release(osnd_system *s, osnd_bus h) { LOCK(s); int i = get_bus(s, h); if (i < 0) RET(s, OSND_ERR_INVALID_HANDLE); for (int k = 1; k < MAXBUS; k++) if (s->bus[k].used && s->bus[k].parent == i) s->bus[k].parent = s->bus[i].parent; for (uint32_t k = 0; k < s->nislot; k++) if (s->islot[k] && s->islot[k]->bus == i) s->islot[k]->bus = 0; s->bus[i].used = 0; RET(s, OSND_OK); }
osnd_result osnd_bus_set_volume(osnd_system *s, osnd_bus h, float v) { LOCK(s); int i = get_bus(s, h); if (i < 0) RET(s, OSND_ERR_INVALID_HANDLE); s->bus[i].vol = v; RET(s, OSND_OK); }
osnd_result osnd_bus_get_volume(osnd_system *s, osnd_bus h, float *v) { LOCK(s); int i = get_bus(s, h); if (i < 0) RET(s, OSND_ERR_INVALID_HANDLE); if (v) *v = s->bus[i].vol; RET(s, OSND_OK); }
osnd_result osnd_bus_set_parent(osnd_system *s, osnd_bus h, osnd_bus ph) { LOCK(s); int i = get_bus(s, h), p = ph ? get_bus(s, ph) : 0; if (i < 0 || p < 0) RET(s, OSND_ERR_INVALID_HANDLE); for (int k = p; k > 0; k = s->bus[k].parent) if (k == i) RET(s, OSND_ERR_INVALID_PARAM); s->bus[i].parent = p; RET(s, OSND_OK); }
osnd_result osnd_event_set_bus(osnd_system *s, osnd_event h, osnd_bus b) { IN_(int i = b ? get_bus(s, b) : 0; if (i < 0) r = OSND_ERR_INVALID_HANDLE; else in->bus = i;); }

/* ---- 속성 ---- */
static osnd_result prop_rw(EvT *e, Inst *in, EvProps *p, int n, void *v, int set) {
    float *f = NULL; int *i = NULL; float k = 1;
    switch (n) {
    case OSND_PROP_NAME: if (set) return OSND_ERR_INVALID_PARAM; *(const char **)v = e->name; return OSND_OK;
    case OSND_PROP_VOLUME: f = &p->vol; break; case OSND_PROP_VOLUME_RANDOM: f = &p->volrand; break;
    case OSND_PROP_PITCH: f = &p->pitch; break; case OSND_PROP_PITCH_OCTAVES: f = &p->pitch; k = 4; break; case OSND_PROP_PITCH_SEMITONES: f = &p->pitch; k = 48; break; case OSND_PROP_PITCH_TONES: f = &p->pitch; k = 24; break;
    case OSND_PROP_PITCH_RANDOM: f = &p->pitchrand; break; case OSND_PROP_PITCH_RANDOM_OCTAVES: f = &p->pitchrand; k = 4; break; case OSND_PROP_PITCH_RANDOM_SEMITONES: f = &p->pitchrand; k = 48; break; case OSND_PROP_PITCH_RANDOM_TONES: f = &p->pitchrand; k = 24; break;
    case OSND_PROP_PRIORITY: i = &p->pri; break; case OSND_PROP_MAX_PLAYBACKS: i = &p->maxplay; break; case OSND_PROP_MAX_PLAYBACKS_BEHAVIOR: i = &p->behavior; break;
    case OSND_PROP_MODE: if (set) p->mode3d = (p->mode3d & ~0x18u) | (*(uint32_t *)v & 0x18u); else *(uint32_t *)v = p->mode3d & 0x18u; return OSND_OK;
    case OSND_PROP_3D_IGNORE_GEOMETRY: if (!set) *(int *)v = (p->mode3d & 0x40000000u) != 0; return OSND_OK;
    case OSND_PROP_3D_ROLLOFF: if (set) p->mode3d = (p->mode3d & ~0x04300000u) | (*(uint32_t *)v & 0x04300000u); else *(uint32_t *)v = p->mode3d & 0x04300000u; return OSND_OK;
    case OSND_PROP_3D_MIN: f = &p->mind; break; case OSND_PROP_3D_MAX: f = &p->maxd; break;
    case OSND_PROP_3D_POSITION: if (set) p->mode3d = (p->mode3d & ~0xC0000u) | (*(uint32_t *)v & 0xC0000u); else *(uint32_t *)v = p->mode3d & 0xC0000u; return OSND_OK;
    case OSND_PROP_CONE_IN: f = &p->cone[0]; break; case OSND_PROP_CONE_OUT: f = &p->cone[1]; break; case OSND_PROP_CONE_OUTVOL: f = &p->cone[2]; break; case OSND_PROP_DOPPLER: f = &p->doppler; break; case OSND_PROP_SPREAD: f = &p->spread; break; case OSND_PROP_3D_PANLEVEL: f = &p->panlevel; break;
    case OSND_PROP_SPK_L: f = &p->spk[0]; break; case OSND_PROP_SPK_R: f = &p->spk[1]; break; case OSND_PROP_SPK_C: f = &p->spk[2]; break; case OSND_PROP_SPK_LFE: f = &p->spk[3]; break; case OSND_PROP_SPK_LR: f = &p->spk[4]; break; case OSND_PROP_SPK_RR: f = &p->spk[5]; break; case OSND_PROP_SPK_LS: f = &p->spk[6]; break; case OSND_PROP_SPK_RS: f = &p->spk[7]; break;
    case OSND_PROP_REVERB_WET: f = &p->wet; break; case OSND_PROP_REVERB_DRY: f = &p->dry; break; case OSND_PROP_ONESHOT: i = &p->oneshot; break; case OSND_PROP_FADEIN: i = &p->fadein; break; case OSND_PROP_FADEOUT: i = &p->fadeout; break;
    case OSND_PROP_SPAWN: f = &p->spawn; break; case OSND_PROP_SPAWN_RANDOM: f = &p->spawnrand; break; case OSND_PROP_STEAL_PRIORITY: i = &p->steal; break;
    case OSND_PROP_EVENTTYPE: if (!set) *(int *)v = e->type == 16; return OSND_OK; case OSND_PROP_WILL_TERMINATE: if (!set) *(int *)v = p->oneshot && e->len_ms >= 0; return OSND_OK;
    case OSND_PROP_TIMEOFFSET: case OSND_PROP_POS_RANDOM: case OSND_PROP_WII: case OSND_PROP_EFFECTS_AFFECT_REVERB: if (!set) *(int *)v = 0; return OSND_OK;
    default: n -= OSND_PROP_USER_BASE; if (n < 0 || n >= e->nprop) return OSND_ERR_INVALID_PARAM; if (set) memcpy(&e->prop[n].v, v, e->prop[n].type == 2 ? sizeof(char *) : 4); else memcpy(v, &e->prop[n].v, e->prop[n].type == 2 ? sizeof(char *) : 4); return OSND_OK;
    }
    if (f) { if (set) { *f = *(const float *)v / k; if ((n == OSND_PROP_3D_MIN || n == OSND_PROP_3D_MAX) && in) in->envscale = p->maxd; } else *(float *)v = *f * k; }      /* envscale: FMOD 가 그렇게 움직인다(거리 곡선이 maxd 배로 늘어남) */
    else { if (set) *i = *(const int *)v; else *(int *)v = *i; }
    return OSND_OK;
}
osnd_result osnd_event_get_num_properties(osnd_system *s, osnd_event h, int *n) { EV_(if (n) *n = OSND_PROP_USER_BASE + e->nprop;); }
osnd_result osnd_event_get_property_by_index(osnd_system *s, osnd_event h, int k, void *v, int inst) { if (!v) return OSND_ERR_INVALID_PARAM; EV_(r = prop_rw(e, in, in && inst ? &in->p : &e->p, k, v, 0);); }
osnd_result osnd_event_set_property_by_index(osnd_system *s, osnd_event h, int k, const void *v, int inst) { if (!v) return OSND_ERR_INVALID_PARAM; EV_(if (in) r = prop_rw(e, in, &in->p, k, (void *)(uintptr_t)v, 1); if (!r && (!in || !inst)) r = prop_rw(e, NULL, &e->p, k, (void *)(uintptr_t)v, 1);); }
static int ieq(const char *a, const char *b) { for (;; a++, b++) { int x = (uint8_t)*a, y = (uint8_t)*b; if (x >= 'A' && x <= 'Z') x += 32; if (y >= 'A' && y <= 'Z') y += 32; if (x != y) return 0; if (!x) return 1; } }
static int prop_named(EvT *e, const char *n) { for (int i = 0; i < e->nprop; i++) if (ieq(e->prop[i].name, n)) return OSND_PROP_USER_BASE + i; return -1; }
osnd_result osnd_event_get_property(osnd_system *s, osnd_event h, const char *n, void *v, int inst) { if (!v || !n) return OSND_ERR_INVALID_PARAM; (void)inst; EV_(int k = prop_named(e, n); r = k < 0 ? OSND_ERR_INVALID_PARAM : prop_rw(e, in, &e->p, k, v, 0);); }
osnd_result osnd_event_set_property(osnd_system *s, osnd_event h, const char *n, const void *v, int inst) { if (!v || !n) return OSND_ERR_INVALID_PARAM; (void)inst; EV_(int k = prop_named(e, n); r = k < 0 ? OSND_ERR_INVALID_PARAM : prop_rw(e, in, &e->p, k, (void *)(uintptr_t)v, 1);); }
osnd_result osnd_event_get_property_info(osnd_system *s, osnd_event h, int *k, const char **name, int *type) {
    EV_(int q = -1; if (name && *name) q = prop_named(e, *name); else if (k && *k >= OSND_PROP_USER_BASE && *k < OSND_PROP_USER_BASE + e->nprop) q = *k; if (q < 0) r = OSND_ERR_INVALID_PARAM; else { if (k) *k = q; if (name) *name = e->prop[q - OSND_PROP_USER_BASE].name; if (type) *type = (int)e->prop[q - OSND_PROP_USER_BASE].type; });
}

/* ---- 매개변수 ---- */
osnd_result osnd_event_get_num_parameters(osnd_system *s, osnd_event h, int *n) { EV_(if (n) *n = e->nparam;); }
osnd_result osnd_event_get_parameter_by_index(osnd_system *s, osnd_event h, int i, osnd_param *out) { if (!out) return OSND_ERR_INVALID_PARAM; EV_(*out = 0; if (i < 0 || i >= e->nparam) r = OSND_ERR_INVALID_PARAM; else *out = (in ? H_PAR(in, i) : H_TPAR(e, i));); }
osnd_result osnd_event_get_parameter(osnd_system *s, osnd_event h, const char *n, osnd_param *out) { if (!n || !out) return OSND_ERR_INVALID_PARAM; EV_(*out = 0; r = OSND_ERR_EVENT_NOTFOUND; for (int i = 0; i < e->nparam; i++) if (!strcmp(e->param[i].name, n)) { *out = (in ? H_PAR(in, i) : H_TPAR(e, i)); r = OSND_OK; break; }); }
#define PAR_(body) LOCK(s); EvT *e; Inst *in; int k; osnd_result r = get_par(s, h, &e, &in, &k); if (!r) { const ParamT *q = &e->param[k]; (void)q; body } RET(s, r)
osnd_result osnd_param_get_info(osnd_system *s, osnd_param h, int *index, const char **name) { PAR_(if (index) *index = k; if (name) *name = q->name;); }
osnd_result osnd_param_get_range(osnd_system *s, osnd_param h, float *lo, float *hi) { PAR_(if (lo) *lo = q->lo; if (hi) *hi = q->hi;); }
osnd_result osnd_param_set_value(osnd_system *s, osnd_param h, float v) { PAR_(if (in && !q->is_dist) in->par[k] = clampf(v, q->lo, q->hi);); }
osnd_result osnd_param_get_value(osnd_system *s, osnd_param h, float *v) { PAR_(if (!in) r = OSND_ERR_INVALID_HANDLE; else if (v) *v = in->par[k];); }
