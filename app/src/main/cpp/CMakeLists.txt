cmake_minimum_required(VERSION 3.22.1)
project("terminal")

add_library(terminal SHARED native-lib.cpp)

find_library(log-lib log)

target_link_libraries(terminal ${log-lib})
