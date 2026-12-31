# Reprodutor de capturas .dfc no PC. Compilar com tools/dfc_replay/run.py (nunca com o NDK).
cmake_minimum_required(VERSION 3.25)
project(dfc_replay C CXX)
set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
add_subdirectory("${REXSDK}" sdk)
# O plugin esconde os simbolos porque ninguem o liga direto; aqui e preciso chegar ao processador de comandos.
set_target_properties(rexgpu-xenos PROPERTIES CXX_VISIBILITY_PRESET default VISIBILITY_INLINES_HIDDEN OFF)
add_executable(dfc_replay main.cpp)
target_link_libraries(dfc_replay PRIVATE rexgpu-xenos rexruntime)
set_target_properties(dfc_replay PROPERTIES RUNTIME_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}")
