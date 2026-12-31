// kgslctl <1|0>: 1 devolve o relogio ao governador, 0 pede o maximo (o que o adrenotools_set_turbo faz).
// Compilar: <ndk>/aarch64-linux-android30-clang -O2 -I external/adrenotools/src tools/kgslctl.c -o build/lab/063/kgsl/kgslctl
// Usar: adb push para /data/local/tmp/kgslctl e chmod 755.
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <errno.h>
#include <sys/ioctl.h>
#include "hook/kgsl.h"
int main(int c, char** v) {
    for (int i = 1; i < c; ++i) {
        uint32_t enable = (uint32_t)atoi(v[i]);
        struct kgsl_device_getproperty p = {.type = KGSL_PROP_PWRCTRL, .value = &enable, .sizebytes = sizeof enable};
        int fd = open("/dev/kgsl-3d0", O_RDWR);
        int r = ioctl(fd, IOCTL_KGSL_SETPROPERTY, &p);
        printf("fd=%d enable=%u r=%d %s\n", fd, enable, r, r ? strerror(errno) : "ok");
    }
    return 0;
}
