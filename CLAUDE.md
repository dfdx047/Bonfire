# CLAUDE.md — Bonfire (DarkSoulsAndroid)

## REGRA CRÍTICA INEGOCIÁVEL

> **É ESTRITAMENTE PROIBIDO compilar, promover para `APK/versao-jogavel/` ou subir para o GitHub qualquer release/atualização de port ou recomp sem o motor/runtime e recompilado completo de TODOS os jogos suportados devidamente empacotado dentro do APK (DS1 Xbox, DS2 Xbox, DS1 PC + DXVK e DS3 + `libbbaot.so` + `libc++_bbrt.so` + `libVkLayer_bonfire_mali.so`). Todo APK Release DEVE passar por auditoria de `unzip -l` confirmando cada `.so`/binário antes de qualquer upload.**

## Verificação Obrigatória de Release

1. Todo build Release (`./gradlew :app:assembleRelease`) executa automaticamente a task `verifyReleaseEngines`, que inspeciona o APK gerado e **falha o build** se qualquer biblioteca obrigatória de `lib/arm64-v8a/` ou asset obrigatório do DS3 estiver ausente:
   - **DS1 & DS2 Xbox 360:** `libgame_ds1.so`, `libgame_ds2.so`, `librexruntime.so`, `librexgpu-xenos.so`, `libSDL3.so`, `libsouls_meta.so`, `libc++_shared.so`
   - **DS1 PC (DFDRecomp + DXVK):** `libds1pc.so`, `libdxvk_android.so`, `libdxvk2_android.so`
   - **DS3 (PS4 Runtime + AOT + Extrator PKG + Camada Mali):** `libbbaot.so`, `libbbaot103.so`, `libpkgtool.so`, `libbbprobe.so`, `libbbprepare.so`, `libbbgpu.so`, `libbbcpu.so`, `libbbpresent.so`, `libc++_bbrt.so`, `libVkLayer_bonfire_mali.so` + `assets/ds3/libbbaot.json`, `assets/ds3/libbbaot103.json`, `assets/ds3/ptbr.bin`, `assets/ds3/run-bionic.sh`, `assets/ds3/bbport.default.ini`, `assets/ds3/drivers/Turnip_Gen8_V39_Patched.zip`, `assets/ds3/drivers/Turnip_v27.0.0-R3.zip`
2. Antes de promover qualquer APK para `APK/versao-jogavel/` ou publicar no GitHub Releases, rodar obrigatoriamente:
   ```bash
   unzip -l APK/versao-jogavel/Bonfire-vX.Y.Z.apk | grep "lib/arm64-v8a/"
   ```
3. Nunca commitar logs/mensagens de usuários (`discord/` deve permanecer sempre no `.gitignore`).
