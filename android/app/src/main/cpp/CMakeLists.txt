cmake_minimum_required(VERSION 3.22.1)
project(iina_mpv LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(JNILIBS_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}")
set(NATIVE_INC_DIR "${CMAKE_CURRENT_SOURCE_DIR}/include")

add_library(mpv SHARED IMPORTED)
set_target_properties(mpv PROPERTIES IMPORTED_LOCATION "${JNILIBS_DIR}/libmpv.so")

add_library(avcodec SHARED IMPORTED)
set_target_properties(avcodec PROPERTIES IMPORTED_LOCATION "${JNILIBS_DIR}/libavcodec.so")

add_library(iina_mpv SHARED
    mpv_jni.cpp
)

target_include_directories(iina_mpv PRIVATE
    "${NATIVE_INC_DIR}"
)

target_link_options(iina_mpv PRIVATE
    "-Wl,-z,max-page-size=16384"
)

target_link_libraries(iina_mpv
    mpv
    avcodec
    android
    log
)
