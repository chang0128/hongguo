cmake_minimum_required(VERSION 3.22)
project(hongguo_zygisk CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(hongguo_zygisk SHARED main.cpp)
target_link_libraries(hongguo_zygisk log)
target_compile_options(hongguo_zygisk PRIVATE -Wall -Wextra -fvisibility=hidden)

set_target_properties(hongguo_zygisk PROPERTIES PREFIX "")
