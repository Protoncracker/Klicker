cmake_minimum_required(VERSION 3.22.1)
project(klicker_root LANGUAGES C)

add_executable(klicker_uinput
    uinput_helper.c
    frame_protocol.c
)
set_target_properties(klicker_uinput PROPERTIES
    PREFIX "lib"
    SUFFIX ".so"
    RUNTIME_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}"
)
target_compile_options(klicker_uinput PRIVATE
    -std=c11
    -Wall
    -Wextra
    -Werror
    -fPIE
)
target_link_options(klicker_uinput PRIVATE
    -pie
    -Wl,-z,max-page-size=16384
    -Wl,-z,common-page-size=16384
)

add_library(klicker_frame_jni SHARED
    frame_protocol.c
    frame_protocol_jni.c
)
target_compile_options(klicker_frame_jni PRIVATE
    -std=c11
    -Wall
    -Wextra
    -Werror
)
target_link_options(klicker_frame_jni PRIVATE
    -Wl,-z,max-page-size=16384
    -Wl,-z,common-page-size=16384
)
