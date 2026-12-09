cmake_minimum_required(VERSION 3.22.1)
project(elfdetect LANGUAGES C)

add_library(elfdetect SHARED elfdetect.c)

target_include_directories(elfdetect PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}
)

set_target_properties(elfdetect PROPERTIES
    OUTPUT_NAME "elfdetect"
    ANDROID_SO_UNDEFINED OFF
)

target_link_libraries(elfdetect
    log
    dl
)