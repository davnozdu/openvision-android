cmake_minimum_required(VERSION 3.22.1)
project(openvision_speech C CXX)
set(CMAKE_C_STANDARD 11)

# Built before Gradle by tools/build_tinyasr.sh
set(TINYASR_LIB "${CMAKE_CURRENT_LIST_DIR}/../../../../native-libs/${ANDROID_ABI}/libtinyasr.a")
if(NOT EXISTS "${TINYASR_LIB}")
    message(FATAL_ERROR "libtinyasr.a not found, run tools/build_tinyasr.sh first")
endif()

add_library(speech SHARED asr_jni.c tts_jni.c)
# The engine is unusable without optimisation, also in debug builds.
target_compile_options(speech PRIVATE -O3 -Wall)
target_link_libraries(speech PRIVATE "${TINYASR_LIB}" unwind m log)
target_link_options(speech PRIVATE "-Wl,-z,max-page-size=16384")

# Built before Gradle by tools/build_llama.sh
set(LLAMA "${CMAKE_CURRENT_LIST_DIR}/../../../../native-libs/${ANDROID_ABI}/llama")
if(NOT EXISTS "${LLAMA}/libllama.a")
    message(FATAL_ERROR "libllama.a not found, run tools/build_llama.sh first")
endif()
add_library(commands SHARED llama_jni.c)
target_include_directories(commands PRIVATE "${LLAMA}")
target_compile_options(commands PRIVATE -O3 -Wall)
target_link_libraries(commands PRIVATE -Wl,--start-group "${LLAMA}/libllama.a" "${LLAMA}/libggml.a" "${LLAMA}/libggml-cpu.a" "${LLAMA}/libggml-base.a" -Wl,--end-group m log)
set_target_properties(commands PROPERTIES LINKER_LANGUAGE CXX)
target_link_options(commands PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,--exclude-libs,ALL")
