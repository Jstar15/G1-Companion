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

        rnnoise/celt_lpc.c
        rnnoise/denoise.c
        rnnoise/kiss_fft.c
        rnnoise/pitch.c
        rnnoise/rnn.c
        rnnoise/rnn_data.c
        rnnoise/rnn_reader.c
        sentencepiece/src/SentencePieceProcessorInterface.cpp
)

# 4. Link everything explicitly to the "lc3" target
target_link_libraries(lc3
        android
        log
        sentencepiece-static
)