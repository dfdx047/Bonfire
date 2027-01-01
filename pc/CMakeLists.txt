# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 DFD (dfdx047)
# Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

cmake_minimum_required(VERSION 3.22)
project(ds1_pc_recomp LANGUAGES CXX C)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Dependencias externas (sem caminhos absolutos):
#   DFDRECOMP_ROOT    checkout do DFDRecomp (padrao: projeto irmao ../../DFDRecomp)
#   DXVK_NATIVE_INC   cabecalhos nativos D3D9/COM do DXVK 2.7.1 (padrao: external/dxvk2/include/native,
#                     criado por pc/ports/dxvk2_android/build.sh)
get_filename_component(_DS1_REPO_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/.." ABSOLUTE)
set(DFDRECOMP_ROOT "${_DS1_REPO_ROOT}/../DFDRecomp" CACHE PATH "Checkout do DFDRecomp")
set(DXVK_NATIVE_INC "${_DS1_REPO_ROOT}/external/dxvk2/include/native" CACHE PATH "include/native do DXVK 2.7.1")
get_filename_component(DFDRECOMP_ROOT "${DFDRECOMP_ROOT}" ABSOLUTE)
foreach(_req "${DFDRECOMP_ROOT}/runtime/include" "${DXVK_NATIVE_INC}/directx")
    if(NOT EXISTS "${_req}")
        message(FATAL_ERROR "Dependencia ausente: ${_req} (ajuste -DDFDRECOMP_ROOT / -DDXVK_NATIVE_INC "
                            "ou rode bash pc/ports/dxvk2_android/build.sh)")
    endif()
endforeach()

set(DFD_RT_SOURCES
    "${DFDRECOMP_ROOT}/runtime/src/memory.cpp"
    "${DFDRECOMP_ROOT}/runtime/src/heap.cpp"
    "${DFDRECOMP_ROOT}/runtime/src/runtime.cpp"
    "${DFDRECOMP_ROOT}/runtime/src/guest_setjmp.cpp"
    "${DFDRECOMP_ROOT}/runtime/src/kernel.cpp"
    "${DFDRECOMP_ROOT}/runtime/src/win32_hle.cpp"
    "${DFDRECOMP_ROOT}/runtime/src/env.cpp"
    "${DFDRECOMP_ROOT}/runtime/src/dxt_etc2.cpp"
)

if(NOT ANDROID)
    list(APPEND DFD_RT_SOURCES "${DFDRECOMP_ROOT}/runtime/src/unicorn_fallback.cpp")
endif()

add_library(dfd_rt_ds1 STATIC ${DFD_RT_SOURCES})
target_include_directories(dfd_rt_ds1 PUBLIC
    "${DFDRECOMP_ROOT}/runtime/include"
    "${DFDRECOMP_ROOT}/third_party/sse2neon"
)
if(NOT ANDROID)
    target_include_directories(dfd_rt_ds1 PUBLIC "${DFDRECOMP_ROOT}/third_party/unicorn/include")
    target_link_libraries(dfd_rt_ds1 PUBLIC
        "${DFDRECOMP_ROOT}/build/linux-release/third_party/unicorn/libunicorn.a"
        "${DFDRECOMP_ROOT}/build/linux-release/third_party/unicorn/libx86_64-softmmu.a"
        "${DFDRECOMP_ROOT}/build/linux-release/third_party/unicorn/libunicorn-common.a"
        pthread dl m
    )
else()
    target_link_libraries(dfd_rt_ds1 PUBLIC log android dl m)
endif()

# Todos os shards gerados pelo DFDRecomp (91.252 funcoes)
file(GLOB DS1_GEN_SOURCES "${CMAKE_CURRENT_SOURCE_DIR}/generated/dfd_gen_*.cpp")
list(SORT DS1_GEN_SOURCES)

add_library(ds1_gen STATIC ${DS1_GEN_SOURCES})
target_include_directories(ds1_gen PUBLIC
    "${CMAKE_CURRENT_SOURCE_DIR}/generated"
    "${DFDRECOMP_ROOT}/runtime/include"
    "${DFDRECOMP_ROOT}/third_party/sse2neon"
)
if(ANDROID)
    target_compile_options(ds1_gen PRIVATE
        -O2
        -fno-strict-aliasing
        -fwrapv
        -fno-math-errno
        -fno-trapping-math
        -Wno-unused-label
        -Wno-unused-variable
        -Wno-unused-but-set-variable
    )
else()
    target_compile_options(ds1_gen PRIVATE
        -O1
        -fno-strict-aliasing
        -fwrapv
        -Wno-unused-label
        -Wno-unused-variable
        -Wno-unused-but-set-variable
    )
endif()

if(ANDROID)
    if(NOT DEFINED CMAKE_ANDROID_ARCH_ABI)
        set(CMAKE_ANDROID_ARCH_ABI "${ANDROID_ABI}")
    endif()
    add_subdirectory("${CMAKE_CURRENT_SOURCE_DIR}/../external/adrenotools" adrenotools)
    add_library(ds1pc SHARED
        runtime/ds1_android_jni.cpp
        runtime/ds1_win32.cpp
        runtime/ds1_steam.cpp
        runtime/ds1_fmod_host.cpp
        runtime/audio/osnd.c
        runtime/ds1_d3d9.cpp
        runtime/ds1_overrides.cpp
        runtime/ds1_selftest.cpp
        runtime/ds1_ptbr_overlay.cpp
        runtime/ds1_game_state.cpp
        runtime/ds1_save_guard.cpp
        runtime/ds1_exe_check.cpp
    )
    target_include_directories(ds1pc PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}/runtime"
        "${DFDRECOMP_ROOT}/runtime/include"
        "${DXVK_NATIVE_INC}/directx"
        "${DXVK_NATIVE_INC}/windows"
        "${CMAKE_CURRENT_SOURCE_DIR}/../external/adrenotools/include"
    )
    target_link_options(ds1pc PRIVATE "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/runtime/ds1pc.map")
    set_property(TARGET ds1pc APPEND PROPERTY LINK_DEPENDS "${CMAKE_CURRENT_SOURCE_DIR}/runtime/ds1pc.map")
    target_link_libraries(ds1pc PRIVATE
        ds1_gen
        dfd_rt_ds1
        adrenotools
        log android aaudio dl m z
    )
else()
    add_executable(ds1_pc_host
        runtime/ds1_main.cpp
        runtime/ds1_win32.cpp
        runtime/ds1_steam.cpp
        runtime/ds1_fmod_host.cpp
        runtime/audio/osnd.c
        runtime/ds1_d3d9.cpp
        runtime/ds1_overrides.cpp
        runtime/ds1_selftest.cpp
        runtime/ds1_ptbr_overlay.cpp
        runtime/ds1_game_state.cpp
        runtime/ds1_save_guard.cpp
        runtime/ds1_exe_check.cpp
    )
    target_include_directories(ds1_pc_host PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}/runtime"
        "${DFDRECOMP_ROOT}/runtime/include"
        "${DXVK_NATIVE_INC}/directx"
        "${DXVK_NATIVE_INC}/windows"
    )
    target_link_libraries(ds1_pc_host PRIVATE
        ds1_gen
        dfd_rt_ds1
        pthread dl m z
    )
endif()
