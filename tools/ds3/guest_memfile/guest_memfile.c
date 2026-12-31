// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

// guest_memfile: LD_PRELOAD do bb-probe do DS3 Recomp (v0.2) que troca o memfd da memória do jogo
// ("bb-guest-memory") por um arquivo sem nome (O_TMPFILE) em $BB_GUEST_MEMORY_DIR.
//
// Por quê: no Mi A3 (3,6 GB de RAM, zram de 3 GB) as páginas do memfd só podiam ir para a zram, que enchia no
// carregamento do mundo, e o lmkd matava o jogo. Páginas de arquivo voltam para o armazenamento e liberam a RAM.
// É o mesmo comportamento do patch patches/ds3/0004 (BB_GUEST_MEMORY_DIR no runtime_memory.c do bb-full), para o
// runtime do APK v0.2, que não tem o patch. Sem a variável, ou se o diretório não serve, o memfd fica como antes.
//
// lseek(SEEK_DATA/SEEK_HOLE) no arquivo: o runtime usa para pular cópias de memória "nunca escrita" (buracos).
// No f2fs, páginas escritas pelo mmap e ainda sem bloco gravado podem aparecer como buraco (954 MiB "pulados" no
// Cemitério contra 42 com o memfd). Por precaução, no arquivo da memória do jogo tudo é dado: SEEK_DATA devolve o
// próprio offset e SEEK_HOLE o fim do arquivo. (A imagem errada do mundo no Mi A3 continuou sem os pulos: não é isso.)
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static int pool_fd = -1;

off_t lseek(int fd, off_t offset, int whence) {
    static off_t (*real)(int, off_t, int);
    if (!real) real = (off_t (*)(int, off_t, int))dlsym(RTLD_NEXT, "lseek");
    if (fd >= 0 && fd == __atomic_load_n(&pool_fd, __ATOMIC_RELAXED) && (whence == SEEK_DATA || whence == SEEK_HOLE)) {
        const off_t end = real(fd, 0, SEEK_END);
        if (end < 0) return end;
        if (offset >= end) {
            errno = ENXIO;
            return -1;
        }
        return whence == SEEK_DATA ? offset : end;
    }
    return real(fd, offset, whence);
}

int memfd_create(const char *name, unsigned int flags) {
    static int (*real)(const char *, unsigned int);
    if (!real) real = (int (*)(const char *, unsigned int))dlsym(RTLD_NEXT, "memfd_create");
    const char *dir = getenv("BB_GUEST_MEMORY_DIR");
    if (name && !strcmp(name, "bb-guest-memory") && dir && *dir) {
        int fd = open(dir, O_TMPFILE | O_RDWR | O_CLOEXEC, 0600);
        if (fd < 0) {
            char path[PATH_MAX];
            if (snprintf(path, sizeof(path), "%s/bb-guest-memory.XXXXXX", dir) < (int)sizeof(path)) {
                fd = mkostemp(path, O_CLOEXEC);
                if (fd >= 0) unlink(path);
            }
        }
        if (fd >= 0) {
            __atomic_store_n(&pool_fd, fd, __ATOMIC_RELAXED);
            printf("Guest memory: backed by a file in %s (guest_memfile, BB_GUEST_MEMORY_DIR), not the memfd; all of it data for hole lookups\n", dir);
            return fd;
        }
        printf("Guest memory: BB_GUEST_MEMORY_DIR=%s unusable (%s): the memfd\n", dir, strerror(errno));
    }
    if (!real) {
        errno = ENOSYS;
        return -1;
    }
    return real(name, flags);
}
