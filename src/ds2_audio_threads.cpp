// DS2: threads do FMOD com prioridade de audio.
// Portado do ds2-sotfs-recomp (GPL-3.0, app/src/ds2_audio_threads.cpp), reports/02 item 3.
//
// O FMOD Ex 4.40 do DS2 roda as threads dele (o mixer, que consulta a saida a cada ~1 ms e mixa blocos de 256
// amostras, e as threads de stream e de carga) por FMOD::Thread::callback, sub_8285C200, a entrada de cada thread
// (so chamada pela chamada indireta do trampolim de thread; ds2_register.cpp a registra, entao este hook ve todas as
// threads do FMOD). O Android ignora as prioridades do guest: em cenas pesadas o mixer disputava os mesmos nucleos com
// os workers do jogo, e um mix atrasado se ouve (o XAudio2 repete um bloco do anel de 4 blocos do FMOD). O mixer sobe
// a prioridade uma vez (ds2_fmod_thread_nice -10, como o audio_thread_nice do SDK), o stream de musica um pouco
// (ds2_fmod_stream_nice -4); as threads de carga de banco e de arquivo ficam no padrao, para uma carga de banco nao
// passar a frente da thread principal do jogo. Todas se chamam "FMOD thread" nos perfis.

#include "generated/ds2/ds2_init.h"

#include <rex/cvar.h>
#include <rex/hook.h>
#include <rex/logging.h>

#include <cerrno>
#include <cstring>
#if defined(__ANDROID__) || defined(__linux__)
#include <sys/prctl.h>
#include <sys/resource.h>
#include <sys/syscall.h>
#include <unistd.h>
#endif

REXCVAR_DEFINE_INT32(ds2_fmod_thread_nice, -10, "DS2",
                     "Scheduler nice value of FMOD's mixer thread (Android/Linux; 0 = unchanged)")
    .range(-20, 19);
REXCVAR_DEFINE_INT32(ds2_fmod_stream_nice, -4, "DS2",
                     "Scheduler nice value of FMOD's stream thread (music; Android/Linux; 0 = unchanged); the bank "
                     "loader and file threads keep the default")
    .range(-20, 19);

REX_HOOK_RAW(sub_8285C200) {
#if defined(__ANDROID__) || defined(__linux__)
  thread_local bool raised = false;
  if (!raised) {
    raised = true;
    prctl(PR_SET_NAME, "FMOD thread", 0, 0, 0);
    const int tid = int(syscall(SYS_gettid));
    // O FMOD guarda o nome da thread em +5 do objeto: "FMOD mixer thread", "FMOD stream thread",
    // "FMOD nonblocking thread (0)" (carga de banco), "FMOD file thread".
    char fmod_name[40] = {};
    if (const uint32_t obj = ctx.r3.u32) {
      for (int i = 0; i < 39; ++i) {
        const uint8_t c = base[obj + 5 + i];
        if (c < 0x20 || c >= 0x7F) break;
        fmod_name[i] = char(c);
      }
    }
    const bool mixer = std::strncmp(fmod_name, "FMOD mixer", 10) == 0;
    const bool stream = std::strncmp(fmod_name, "FMOD stream", 11) == 0;
    const int nice = mixer ? REXCVAR_GET(ds2_fmod_thread_nice) : stream ? REXCVAR_GET(ds2_fmod_stream_nice) : 0;
    if (nice != 0) {
      if (setpriority(PRIO_PROCESS, id_t(tid), nice) == 0) {
        REXLOG_INFO("ds2: {} ({}, object {:08X}): nice {}", fmod_name, tid, ctx.r3.u32, nice);
      } else {
        REXLOG_WARN("ds2: FMOD thread {}: nice {} refused ({})", tid, nice, std::strerror(errno));
      }
    } else {
      REXLOG_INFO("ds2: {} ({}, object {:08X})", fmod_name, tid, ctx.r3.u32);
    }
  }
#endif
  __imp__sub_8285C200(ctx, base);
}
