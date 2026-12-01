cmake_minimum_required(VERSION 3.18)
project(jpsubs)

set(CMAKE_CXX_STANDARD 17)
# whisper.cpp source is cloned here by the build (see .github/workflows/build.yml)
set(W ${CMAKE_SOURCE_DIR}/whisper.cpp)

# Build ggml (the maths library under Whisper) with one CPU backend per phone-chip generation.
# At runtime the fastest one the phone supports is picked (e.g. int8 matrix instructions on
# Snapdragon 8 Gen 1/2/3), while older phones still get a compatible version.
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)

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
target_compile_definitions(jpsubs PRIVATE WHISPER_VERSION="${WHISPER_VERSION}")
target_compile_options(jpsubs PRIVATE -O3 -ffunction-sections -fdata-sections)
if (ANDROID)
    target_link_options(jpsubs PRIVATE -Wl,--gc-sections)
    find_library(LOG_LIB log)
    target_link_libraries(jpsubs ${LOG_LIB} android ggml ggml-base)
else()
    target_link_libraries(jpsubs ggml ggml-base)   # host build, used only for checking the code compiles
endif()
