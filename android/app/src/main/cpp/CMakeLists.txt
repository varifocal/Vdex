cmake_minimum_required(VERSION 3.22.1)

project(dextop_input LANGUAGES C CXX ASM)

option(DEXTOP_STRIP_LOGS "Write nothing to logcat (release builds)" OFF)
if(DEXTOP_STRIP_LOGS)
    add_compile_options("$<$<COMPILE_LANGUAGE:C,CXX>:SHELL:-include ${CMAKE_CURRENT_SOURCE_DIR}/dextop_no_log.h>")
endif()

add_library(
    dextop_input
    SHARED
    input_engine.cpp
    raw_mouse_grabber.cpp
    jni_bridge.cpp
)

target_compile_features(dextop_input PRIVATE cxx_std_20)

target_compile_options(dextop_input PRIVATE
    -O3
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
    -fno-exceptions
    -fno-rtti
    -Wall
    -Wextra
    -Wno-unused-parameter
)

target_link_options(dextop_input PRIVATE
    -Wl,--gc-sections
)

target_link_libraries(
    dextop_input
    android
    log
)
