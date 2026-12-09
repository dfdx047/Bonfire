cmake_minimum_required(VERSION 3.22)
project(ds1_pc_recomp LANGUAGES CXX C)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(DFDRECOMP_ROOT "/home/dfdx047/AndroidStudioProjects/DFDRecomp")
set(DXVK2_NATIVE_INC "/home/dfdx047/AndroidStudioProjects/ProjectSwordMan/PC Version/build/lab/pc/dxvk2/include/native")

set(DFD_RT_SOURCES
    "${DFDRECOMP_ROOT}/runtime/src/memory.cpp"
    "${DFDRECOMP_ROOT}/runtime/src/heap.cpp"
    "${DFDRECOMP_ROOT}/runtime/src/runtime.cpp"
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
        runtime/ds1_fmod.cpp
        runtime/ds1_d3d9.cpp
        runtime/ds1_overrides.cpp
    )
    target_include_directories(ds1pc PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}/runtime"
        "${DFDRECOMP_ROOT}/runtime/include"
        "${DXVK2_NATIVE_INC}/directx"
        "${DXVK2_NATIVE_INC}/windows"
        "${CMAKE_CURRENT_SOURCE_DIR}/../external/adrenotools/include"
    )
    target_link_libraries(ds1pc PRIVATE
        ds1_gen
        dfd_rt_ds1
        adrenotools
        log android dl m
    )
else()
    add_executable(ds1_pc_host
        runtime/ds1_main.cpp
        runtime/ds1_win32.cpp
        runtime/ds1_steam.cpp
        runtime/ds1_fmod.cpp
        runtime/ds1_d3d9.cpp
        runtime/ds1_overrides.cpp
    )
    target_include_directories(ds1_pc_host PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}/runtime"
        "${DFDRECOMP_ROOT}/runtime/include"
        "${DXVK2_NATIVE_INC}/directx"
        "${DXVK2_NATIVE_INC}/windows"
    )
    target_link_libraries(ds1_pc_host PRIVATE
        ds1_gen
        dfd_rt_ds1
        pthread dl m
    )
endif()
