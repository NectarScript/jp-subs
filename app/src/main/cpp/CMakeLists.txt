cmake_minimum_required(VERSION 3.18)
project(jpsubs)

set(CMAKE_CXX_STANDARD 17)
# whisper.cpp source is cloned here by the build (see .github/workflows/build.yml)
set(W ${CMAKE_SOURCE_DIR}/whisper.cpp)

# Build ggml (the maths library under Whisper) statically, tuned for modern phone CPUs.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
if (ANDROID)
    # Snapdragon 8 Gen 2 (S23 Ultra) and most 2020+ phones: fp16 + dot-product + int8 matmul.
    set(GGML_CPU_ARM_ARCH "armv8.2-a+fp16+dotprod" CACHE STRING "" FORCE)
endif()

file(READ "${W}/CMakeLists.txt" MAIN_CMAKE)
string(REGEX MATCH "project\\(\"whisper\\.cpp\" VERSION ([0-9]+\\.[0-9]+\\.[0-9]+)\\)" _m "${MAIN_CMAKE}")
set(WHISPER_VERSION "${CMAKE_MATCH_1}")

include(FetchContent)
FetchContent_Declare(ggml SOURCE_DIR ${W}/ggml)
FetchContent_MakeAvailable(ggml)

add_library(jpsubs SHARED
    ${CMAKE_SOURCE_DIR}/captions_jni.cpp
    ${W}/src/whisper.cpp)

target_include_directories(jpsubs PRIVATE ${W} ${W}/src ${W}/include ${W}/ggml/include)
target_compile_definitions(jpsubs PRIVATE GGML_USE_CPU WHISPER_VERSION="${WHISPER_VERSION}")
target_compile_options(jpsubs PRIVATE -O3 -ffunction-sections -fdata-sections)
if (ANDROID)
    target_compile_options(jpsubs PRIVATE -march=armv8.2-a+fp16+dotprod)
    target_link_options(jpsubs PRIVATE -Wl,--gc-sections)
    find_library(LOG_LIB log)
    target_link_libraries(jpsubs ${LOG_LIB} android ggml)
else()
    target_link_libraries(jpsubs ggml)   # host build, used only for checking the code compiles
endif()
