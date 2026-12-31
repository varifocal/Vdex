cmake_minimum_required(VERSION 3.22.1)

project(dextop_input LANGUAGES C CXX ASM)

option(DEXTOP_STRIP_LOGS "Write nothing to logcat (release builds)" OFF)

add_library(
    dextop_input
    SHARED
    input_engine.cpp
    raw_mouse_grabber.cpp
    jni_bridge.cpp
)

if(DEXTOP_STRIP_LOGS)
    target_compile_options(dextop_input PRIVATE
        "$<$<COMPILE_LANGUAGE:C,CXX>:SHELL:-include ${CMAKE_CURRENT_SOURCE_DIR}/dextop_no_log.h>"
    )
endif()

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

# Standalone C11 hardware panic watchdog bundled as libvdex_panicd.so for su execution.
add_executable(vdex_panicd vdex_panicd.c)

set_target_properties(vdex_panicd PROPERTIES
    C_STANDARD 11
    C_STANDARD_REQUIRED ON
    C_EXTENSIONS OFF
    PREFIX "lib"
    OUTPUT_NAME "vdex_panicd"
    SUFFIX ".so"
    RUNTIME_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}"
)

target_compile_options(vdex_panicd PRIVATE
    -O2
    -Wall
    -Wextra
    -Wpedantic
    -Werror
    -fPIE
    -ffunction-sections
    -fdata-sections
)

target_link_options(vdex_panicd PRIVATE
    -pie
    -Wl,--gc-sections
)

# Lean C11 JNI helper for Root Plasma frame pacing metrics and zero-alloc geometry.
add_library(vdex_native SHARED vdex_native.c)

set_target_properties(vdex_native PROPERTIES
    C_STANDARD 11
    C_STANDARD_REQUIRED ON
    C_EXTENSIONS OFF
)

target_compile_options(vdex_native PRIVATE
    -O3
    -Wall
    -Wextra
    -Wpedantic
    -Werror
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
)

target_link_options(vdex_native PRIVATE
    -Wl,--gc-sections
)

target_link_libraries(vdex_native log)
