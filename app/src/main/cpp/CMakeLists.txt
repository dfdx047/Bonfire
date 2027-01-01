# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 DFD (dfdx047)
# Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

cmake_minimum_required(VERSION 3.25)
project(darksouls_android LANGUAGES C CXX)

get_filename_component(DS_ROOT "${CMAKE_CURRENT_LIST_DIR}/../../../.." ABSOLUTE)
set(REXSDK_ROOT "${DS_ROOT}/external/rexglue-sdk")
set(ADRENO_ROOT "${DS_ROOT}/external/adrenotools")
set(ZEROFG_ROOT "${DS_ROOT}/external/zerofg")

if(NOT EXISTS "${REXSDK_ROOT}/CMakeLists.txt")
    message(FATAL_ERROR "SDK ReXGlue nao encontrado em ${REXSDK_ROOT}")
endif()

set(REXGLUE_OUTPUT_DIR "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}" CACHE STRING "" FORCE)
set(REXGLUE_USE_VULKAN ON CACHE BOOL "" FORCE)
set(REXGLUE_ENABLE_TRACY OFF CACHE BOOL "" FORCE)
set(REXGLUE_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(REXGLUE_ENABLE_DLSS OFF CACHE BOOL "" FORCE)
set(REXGLUE_ENABLE_FSR_SDK OFF CACHE BOOL "" FORCE)
set(REXGLUE_ENABLE_FIDELITYFX OFF CACHE BOOL "" FORCE)

if(NOT DS_MARCH)
    set(DS_MARCH "armv8.2-a")
endif()
option(DS_BUILD_DS1 "Compilar libgame_ds1.so (Dark Souls 1)" ON)
option(DS_BUILD_DS2 "Compilar libgame_ds2.so (Dark Souls II)" OFF)

string(APPEND CMAKE_C_FLAGS " -march=armv8-a")
string(APPEND CMAKE_CXX_FLAGS " -march=armv8-a")
add_subdirectory("${REXSDK_ROOT}" rexglue-sdk)

# libadrenotools (cache local em external/adrenotools)
if(NOT CMAKE_ANDROID_ARCH_ABI)
    set(CMAKE_ANDROID_ARCH_ABI "${ANDROID_ABI}")
endif()
if(EXISTS "${ADRENO_ROOT}/CMakeLists.txt")
    add_subdirectory("${ADRENO_ROOT}" adrenotools)
else()
    include(FetchContent)
    FetchContent_Declare(adrenotools
        GIT_REPOSITORY https://github.com/bylaws/libadrenotools.git
        GIT_TAG 8fae8ce254dfc1344527e05301e43f37dea2df80
        GIT_SUBMODULES_RECURSE TRUE
    )
    FetchContent_MakeAvailable(adrenotools)
endif()
target_link_libraries(rexui PRIVATE adrenotools)
target_compile_definitions(rexui PRIVATE REX_HAS_ADRENOTOOLS=1)
target_link_libraries(rexruntime PRIVATE adrenotools)

# ZeroFG v1.1.0 (optical-flow frame generation on Vulkan 1.3)
if(EXISTS "${ZEROFG_ROOT}/CMakeLists.txt")
    set(ZEROFG_PREBUILT_SHADERS "ON" CACHE STRING "" FORCE)
    set(ZEROFG_VULKAN_HEADERS_DIR "${REXSDK_ROOT}/thirdparty/vulkan-headers/include" CACHE PATH "" FORCE)
    add_subdirectory("${ZEROFG_ROOT}" zerofg)
    target_link_libraries(rexui PRIVATE zerofg::zerofg)
    target_compile_definitions(rexui PRIVATE REX_HAS_ZEROFG=1)
endif()

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

function(ds_add_game TARGET MAIN_CPP GEN_DIR PCH_NAME)
    if(NOT EXISTS "${GEN_DIR}/sources.cmake")
        message(FATAL_ERROR "Falta ${GEN_DIR}/sources.cmake. Rode bash tools/codegen.sh")
    endif()
    set(GENERATED_SOURCES "")
    include("${GEN_DIR}/sources.cmake")
    set_source_files_properties(${GENERATED_SOURCES} PROPERTIES
        COMPILE_OPTIONS "-gline-tables-only;-ffp-contract=off;-fno-strict-aliasing")

    set(RECOMP "${TARGET}_recomp")
    add_library(${RECOMP} OBJECT ${GENERATED_SOURCES})
    target_include_directories(${RECOMP} PRIVATE "${DS_ROOT}" "${DS_ROOT}/src" "${GEN_DIR}")
    target_link_libraries(${RECOMP} PRIVATE rex::runtime)
    target_precompile_headers(${RECOMP} PRIVATE "${GEN_DIR}/${PCH_NAME}")
    target_compile_options(${RECOMP} PRIVATE -march=${DS_MARCH} -ffp-contract=off -fomit-frame-pointer)

    add_library(${TARGET} SHARED
        "${MAIN_CPP}"
        "${CMAKE_CURRENT_LIST_DIR}/android_hooks.cpp"
        "${CMAKE_CURRENT_LIST_DIR}/game_state_jni.cpp"
        $<TARGET_OBJECTS:${RECOMP}>
    )
    target_include_directories(${TARGET} PRIVATE
        "${DS_ROOT}"
        "${DS_ROOT}/src"
        "${GEN_DIR}"
        "${REXSDK_ROOT}/thirdparty/imgui"
        "${REXSDK_ROOT}/thirdparty/xxHash"
        "${CMAKE_BINARY_DIR}/rexglue-sdk/include"
    )
    target_compile_options(${TARGET} PRIVATE -fno-strict-aliasing -ffp-contract=off)
    target_link_libraries(${TARGET} PRIVATE rex::runtime rex::gpu-xenos imgui::imgui android log)
    rexglue_configure_target(${TARGET} GPU_PLUGINS xenos)
    target_compile_options(${TARGET} PRIVATE -march=${DS_MARCH})
    target_link_options(${TARGET} PRIVATE -Wl,-Bsymbolic-functions)
endfunction()

# Renderizador nativo de Direct3D, em estudo: desligado por padrao e fora dos APK publicos.
option(DS_RENUT "Inclui o renderizador nativo de Direct3D (external/renut)" OFF)
if(DS_RENUT)
    include("${DS_ROOT}/cmake/renut.cmake")
endif()

if(DS_BUILD_DS1)
    ds_add_game(game_ds1 "${DS_ROOT}/src/ds1_main.cpp" "${DS_ROOT}/generated/ds1" "ds1_pch.h")
    # Resolucao de tela do proprio jogo (ds1_render_height), para o 1080p (960x540 a 2x).
    target_sources(game_ds1 PRIVATE "${DS_ROOT}/src/ds1_render_size.cpp"
                                     "${DS_ROOT}/src/ds1_frame_skip.cpp")
    if(DS_RENUT)
        ds_add_renut(game_ds1 ds1)
    endif()
endif()

if(DS_BUILD_DS2)
    ds_add_game(game_ds2 "${DS_ROOT}/src/ds2_main.cpp" "${DS_ROOT}/generated/ds2" "ds2_pch.h")
    # Hooks de jogo do DS2 (portados do ds2-sotfs-recomp, GPL-3.0).
    target_sources(game_ds2 PRIVATE "${DS_ROOT}/src/ds2_audio_threads.cpp"
                                     "${DS_ROOT}/src/ds2_render_size.cpp"
    )
    if(NOT DS_RENUT)
        target_sources(game_ds2 PRIVATE "${DS_ROOT}/src/ds2_gpu_wait.cpp")
    else()
        # O motor nativo ja intercepta a mesma funcao de espera (sub_829E9E28).
        ds_add_renut(game_ds2 ds2)
    endif()
endif()

# Biblioteca leve (sem runtime) usada pela launcher e overlay para ler conquistas XDBF + icones PNG dos XEX.
add_library(souls_meta SHARED
    "${CMAKE_CURRENT_LIST_DIR}/souls_meta_jni.cpp"
    "${DS_ROOT}/src/xex_image.cpp"
)
target_include_directories(souls_meta PRIVATE "${DS_ROOT}/src" "${REXSDK_ROOT}/thirdparty" "${ADRENO_ROOT}/src")
target_link_libraries(souls_meta PRIVATE mspack log)
target_compile_options(souls_meta PRIVATE -march=armv8-a)
