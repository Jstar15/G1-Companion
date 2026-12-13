cmake_minimum_required(VERSION 3.22.1)

# 1. Trick SentencePiece by naming the root project after it.
# This prevents their internal scripts from crashing.
project("sentencepiece")

# Android 15+ devices can run with 16 KB memory pages; every shared object needs 16 KB-aligned LOAD
# segments or the system flags the app as incompatible. Third-party .so files come from their AARs,
# but our own libraries must be linked with the larger page size.
set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -Wl,-z,max-page-size=16384")

include_directories(include)
include_directories(sentencepiece/src)

# 2. Build SentencePiece first
add_subdirectory(sentencepiece)

# 3. Build your LC3 library explicitly (unaffected by the project name)
add_library(lc3 SHARED
        liblc3.cpp

        liblc3/attdet.c
        liblc3/bits.c
        liblc3/bwdet.c
        liblc3/energy.c
        liblc3/lc3.c
        liblc3/ltpf.c
        liblc3/mdct.c
        liblc3/plc.c
        liblc3/sns.c
        liblc3/spec.c
        liblc3/tables.c
        liblc3/tns.c
        sentencepiece/src/SentencePieceProcessorInterface.cpp
)

# 4. Link everything explicitly to the "lc3" target
target_link_libraries(lc3
        android
        log
        sentencepiece-static
)

# 5. Build llama.cpp (LFM3-1.7B GGUF local assistant runtime) as liblfm_llama.so
# Always optimize llama.cpp/ggml with -O3 (even in Debug APKs!) - unoptimized -O0 ggml is ~100x slower.
set(_SAVED_C_FLAGS_DEBUG "${CMAKE_C_FLAGS_DEBUG}")
set(_SAVED_CXX_FLAGS_DEBUG "${CMAKE_CXX_FLAGS_DEBUG}")
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(CMAKE_C_FLAGS_DEBUG "-O3 -DNDEBUG -march=armv8.2-a+dotprod+fp16")
    set(CMAKE_CXX_FLAGS_DEBUG "-O3 -DNDEBUG -march=armv8.2-a+dotprod+fp16")
    set(CMAKE_C_FLAGS_RELWITHDEBINFO "${CMAKE_C_FLAGS_RELWITHDEBINFO} -O3 -march=armv8.2-a+dotprod+fp16")
    set(CMAKE_CXX_FLAGS_RELWITHDEBINFO "${CMAKE_CXX_FLAGS_RELWITHDEBINFO} -O3 -march=armv8.2-a+dotprod+fp16")
else()
    set(CMAKE_C_FLAGS_DEBUG "-O3 -DNDEBUG")
    set(CMAKE_CXX_FLAGS_DEBUG "-O3 -DNDEBUG")
endif()

set(LLAMA_LOCAL_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/llama.cpp")
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_CPU ON CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
set(GGML_CUDA OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)

if(EXISTS "${LLAMA_LOCAL_DIR}/CMakeLists.txt")
    add_subdirectory("${LLAMA_LOCAL_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama.cpp" EXCLUDE_FROM_ALL)
else()
    include(FetchContent)
    FetchContent_Declare(
            llama_cpp
            GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
            GIT_TAG 5e2a182d83913362371493031fe8f3a0c3aa1d82
            GIT_SHALLOW TRUE
    )
    FetchContent_MakeAvailable(llama_cpp)
    set(LLAMA_LOCAL_DIR "${llama_cpp_SOURCE_DIR}")
endif()

add_library(lfm_llama SHARED
        lfm_llama_jni.cpp
)

target_include_directories(lfm_llama PRIVATE
        "${LLAMA_LOCAL_DIR}/include"
        "${LLAMA_LOCAL_DIR}/ggml/include"
)

target_link_libraries(lfm_llama
        llama
        android
        log
)