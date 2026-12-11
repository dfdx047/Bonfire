#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Bonfire Mali layer: converts the pass dumps (dNNNN_pPPP_aA_WxH_fFMT.raw, BONFIRE_MALI_DUMP_DIR) to PNG.
# Usage: dump2png.py <dir>   (writes <name>.png next to each .raw; R8, 8-bit RGBA/BGRA, A2B10G10R10, RGBA16F, R11G11B10F)
import glob, os, re, struct, sys, zlib

def png(path, w, h, rgb):
    raw = b''.join(b'\0' + rgb[y * w * 3:(y + 1) * w * 3] for y in range(h))
    def chunk(t, d): return struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)
    open(path, 'wb').write(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0)) +
                           chunk(b'IDAT', zlib.compress(raw, 6)) + chunk(b'IEND', b''))

def half(u):
    e, m = (u >> 10) & 31, u & 1023
    v = (m / 1024.0) * 2 ** -14 if e == 0 else (float('inf') if e == 31 else (1 + m / 1024.0) * 2 ** (e - 15))
    return -v if u & 0x8000 else v

def tonemap(v): return 0 if v != v else int(255 * min(1.0, max(0.0, v / (1.0 + v)) ** (1 / 2.2) * 1.0))

for f in sorted(glob.glob(os.path.join(sys.argv[1], '*.raw'))):
    m = re.search(r'_(\d+)x(\d+)_f(\d+)\.raw$', f)
    if not m: continue
    w, h, fmt = map(int, m.groups())
    d = open(f, 'rb').read()
    out = bytearray(w * h * 3)
    if 9 <= fmt <= 15:  # R8 as grey
        for i in range(w * h):
            out[3 * i:3 * i + 3] = bytes((d[i],) * 3)
    elif 37 <= fmt <= 57:  # RGBA8 / BGRA8 (44..50 BGRA)
        bgr = 44 <= fmt <= 50
        for i in range(w * h):
            r, g, b = d[4 * i], d[4 * i + 1], d[4 * i + 2]
            out[3 * i:3 * i + 3] = bytes((b, g, r) if bgr else (r, g, b))
    elif fmt in (58, 59, 60, 61, 62, 63, 64):  # A2R10G10B10 / A2B10G10R10 (64)
        for i in range(w * h):
            v = struct.unpack_from('<I', d, 4 * i)[0]
            c = [(v >> 22) & 0xff, (v >> 12) & 0xff, (v >> 2) & 0xff]
            out[3 * i:3 * i + 3] = bytes(c if fmt >= 64 else c[::-1])
    elif fmt == 97:  # RGBA16F
        for i in range(w * h):
            r, g, b, _ = struct.unpack_from('<4H', d, 8 * i)
            out[3 * i:3 * i + 3] = bytes(tonemap(half(x)) for x in (r, g, b))
    elif fmt == 122:  # B10G11R11 ufloat
        def f11(x, mb): e, mm = x >> mb, x & ((1 << mb) - 1); return 0.0 if e == 0 else (1 + mm / (1 << mb)) * 2 ** (e - 15)
        for i in range(w * h):
            v = struct.unpack_from('<I', d, 4 * i)[0]
            out[3 * i:3 * i + 3] = bytes(tonemap(x) for x in (f11(v & 0x7ff, 6), f11((v >> 11) & 0x7ff, 6), f11(v >> 22, 5)))
    else:
        print('skip', os.path.basename(f), 'format', fmt); continue
    png(f[:-4] + '.png', w, h, bytes(out))
    nz = sum(1 for x in out[::97] if x)
    print(os.path.basename(f), 'non-black samples', nz, 'of', len(out[::97]))
