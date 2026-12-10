cmake_minimum_required(VERSION 3.22.1)
project("sheru_wakeword")

add_library(
    sheru_wakeword
    SHARED
    wake_word_engine.cpp
)

find_library(
    log-lib
    log
)

target_link_libraries(
    sheru_wakeword
    ${log-lib}
)
