cmake_minimum_required(VERSION 3.18)
project(jpsubs)

set(CMAKE_CXX_STANDARD 17)
# whisper.cpp source is cloned here by the build (see .github/workflows/build.yml)
set(W ${CMAKE_SOURCE_DIR}/whisper.cpp)

add_library(jpsubs SHARED
    ${CMAKE_SOURCE_DIR}/captions_jni.cpp
    ${W}/src/whisper.cpp
    ${W}/ggml/src/ggml.c
    ${W}/ggml/src/ggml-alloc.c
    ${W}/ggml/src/ggml-backend.cpp
    ${W}/ggml/src/ggml-backend-reg.cpp
    ${W}/ggml/src/ggml-quants.c
    ${W}/ggml/src/ggml-threading.cpp
    ${W}/ggml/src/ggml-cpu/ggml-cpu.c
    ${W}/ggml/src/ggml-cpu/ggml-cpu.cpp
    ${W}/ggml/src/ggml-cpu/ggml-cpu-aarch64.cpp
    ${W}/ggml/src/ggml-cpu/ggml-cpu-hbm.cpp
    ${W}/ggml/src/ggml-cpu/ggml-cpu-quants.c
    ${W}/ggml/src/ggml-cpu/ggml-cpu-traits.cpp
    ${W}/ggml/src/ggml-cpu/unary-ops.cpp
    ${W}/ggml/src/ggml-cpu/binary-ops.cpp
)

target_include_directories(jpsubs PRIVATE
    ${W} ${W}/src ${W}/include ${W}/ggml/include ${W}/ggml/src ${W}/ggml/src/ggml-cpu)

target_compile_definitions(jpsubs PRIVATE GGML_USE_CPU)

# Snapdragon 8 Gen 2 (S23 Ultra) supports fp16 + dot-product instructions: big speed-up.
target_compile_options(jpsubs PRIVATE -O3 -march=armv8.2-a+fp16+dotprod
    -fvisibility=hidden -ffunction-sections -fdata-sections)
target_link_options(jpsubs PRIVATE -Wl,--gc-sections)

find_library(LOG_LIB log)
target_link_libraries(jpsubs ${LOG_LIB} android)
