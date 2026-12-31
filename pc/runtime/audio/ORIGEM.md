# Origem

- `osnd.c`, `osnd.h`: https://github.com/baey825-gif/darksouls-odin-lite, commit `746dad780ff94841b856ce57971a5d5f65634d51`,
  pasta `fast/`, GPL-3.0-only, sem mudanças. O autor autorizou o uso na issue #27 do Bonfire. O formato FEV/FSB4 foi
  estudado por ele nos projetos listados no `NOTICE.md` daquele repositório.
- `minimp3.h`: https://github.com/lieff/minimp3, CC0 1.0, sem mudanças.
- `../ds1_fmod_host.cpp`: camada FMOD reescrita para o runtime do DFDRecomp a partir de `fast/fmodhost.c` do mesmo
  repositório (GPL-3.0-only). Lá ela se pendura no `libds1pc.so` pronto; aqui registra as funções pelo `register_api`.
