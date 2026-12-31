# Renderizador nativo de Direct3D (reNut/mgr-nx-deko + plume, GPL-3.0; pasta external/renut, fora do git). So entra com
# -DDS_RENUT=ON (Gradle: -Pds.renut=true). Os shaders sao traduzidos do jogo no PC (external/renut/out/<jogo>) e nunca
# vao para o git nem para um APK publico. Baseado no cmake/renut.cmake do Zandatsu.
set(RENUT_ROOT    "${DS_ROOT}/external/renut")
set(RENUT_APP_DIR "${RENUT_ROOT}/app")
set(RENUT_GPU_DIR "${RENUT_APP_DIR}/src/renut_engine/gpu")
set(RENUT_XR_DIR  "${RENUT_APP_DIR}/thirdparty/reblue-XenosRecomp")
if(NOT EXISTS "${RENUT_GPU_DIR}/gpu.cmake")
    message(FATAL_ERROR "Falta external/renut")
endif()
add_subdirectory("${RENUT_APP_DIR}/thirdparty/plume" "${CMAKE_BINARY_DIR}/plume")

file(GLOB renut_zstd_sources "${RENUT_XR_DIR}/thirdparty/zstd/lib/common/*.c" "${RENUT_XR_DIR}/thirdparty/zstd/lib/decompress/*.c")
add_library(renut_zstd STATIC ${renut_zstd_sources})
target_include_directories(renut_zstd PUBLIC "${RENUT_XR_DIR}/thirdparty/zstd/lib")
target_compile_definitions(renut_zstd PRIVATE ZSTD_DISABLE_ASM)
add_library(renut_xxhash STATIC "${RENUT_XR_DIR}/thirdparty/xxHash/xxhash.c")
target_include_directories(renut_xxhash PUBLIC "${RENUT_XR_DIR}/thirdparty/xxHash")
add_library(renut_smolv STATIC "${RENUT_XR_DIR}/thirdparty/smol-v/source/smolv.cpp")
target_include_directories(renut_smolv PUBLIC "${RENUT_XR_DIR}/thirdparty/smol-v/source")
set_target_properties(renut_zstd renut_xxhash renut_smolv PROPERTIES POSITION_INDEPENDENT_CODE ON)
if(TARGET o1heap AND NOT TARGET rex::o1heap)
    add_library(rex::o1heap ALIAS o1heap)
endif()

# Biblioteca OBJECT: os hooks tem de vencer as definicoes fracas sub_X do codigo gerado.
function(ds_add_renut GAME ID)
    set(OUT "${RENUT_ROOT}/out/${ID}")
    if(NOT EXISTS "${OUT}/shader_cache.cpp")
        message(FATAL_ERROR "Faltam os shaders traduzidos em ${OUT}")
    endif()
    string(TOUPPER "${ID}" ID_UPPER)
    set(LIB "${GAME}_renut")
    set(SRC
        backend/backend backend/gpu_profile backend/memory_report backend/native_window backend/present backend/queued
        backend/render_thread backend/video d3d/d3d_native_state d3d/hooks/device d3d/hooks/draw d3d/hooks/resource
        d3d/hooks/shader guest/callbacks guest/command_buffers guest/guest_records guest/sa2_screen
        overlay/app_integration overlay/overlay_drawer overlay/overlay_ui render/draw render/format
        render/graphics_options render/pipeline render/shader_library render/surfaces render/texture_layout
        render/textures render/upload_ring render/vertex_format banjo_renut_select banjo_renut_tuning
        banjo_renut_checks banjo_renut_record sa2_renut_pacing)
    list(TRANSFORM SRC PREPEND "${RENUT_GPU_DIR}/")
    list(TRANSFORM SRC APPEND ".cpp")
    add_library(${LIB} OBJECT ${SRC}
        "${RENUT_APP_DIR}/src/renut_engine/display_sync.cpp"
        "${RENUT_APP_DIR}/src/renut_engine/perf/frame_stats.cpp"
        "${RENUT_APP_DIR}/src/renut_engine/sa2_compat/frame_latency.cpp"
        "${RENUT_APP_DIR}/src/renut_engine/sa2_compat/sa2_compat.cpp"
        "${RENUT_APP_DIR}/src/glue/renut_gpu_markers.cpp"
        "${RENUT_APP_DIR}/src/glue/renut_frame_dump.cpp"
        "${DS_ROOT}/src/renut/renut_glue.cpp"
        "${OUT}/shader_cache.cpp")
    target_include_directories(${LIB} BEFORE PRIVATE "${RENUT_XR_DIR}/thirdparty/xxHash")
    target_include_directories(${LIB} PRIVATE
        "${RENUT_APP_DIR}" "${RENUT_APP_DIR}/src" "${RENUT_APP_DIR}/src/glue"
        "${RENUT_APP_DIR}/src/renut_engine/sa2_compat" "${RENUT_GPU_DIR}/shaders" "${RENUT_XR_DIR}/XenosRecomp"
        "${RENUT_ROOT}/out" "${REXSDK_ROOT}/src/core" "${REXSDK_ROOT}/thirdparty/imgui"
        "${ADRENO_ROOT}/include" "${CMAKE_BINARY_DIR}/rexglue-sdk/include")
    target_compile_definitions(${LIB} PRIVATE MGR_RENUT_RENDERER=1 SA2_RENUT_RENDERER=1 RENUT_RECOMP SM_HAS_ZEROFG=0
        SOULS_RENUT_${ID_UPPER}=1)
    # Os enderecos do jogo no lugar dos do Metal Gear, antes de qualquer cabecalho.
    target_compile_options(${LIB} PRIVATE "SHELL:-include ${DS_ROOT}/src/renut/map_${ID}.h"
        -march=${DS_MARCH} -ffp-contract=off -fno-strict-aliasing)
    target_link_libraries(${LIB} PRIVATE rex::runtime plume renut_zstd renut_smolv renut_xxhash rex::o1heap android)
    target_link_libraries(${GAME} PRIVATE ${LIB} adrenotools)
    target_compile_definitions(${GAME} PRIVATE SOULS_RENUT=1 MGR_RENUT_RENDERER=1 SA2_RENUT_RENDERER=1)
    target_include_directories(${GAME} PRIVATE "${RENUT_APP_DIR}" "${RENUT_APP_DIR}/src")
endfunction()
