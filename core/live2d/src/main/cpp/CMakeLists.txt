cmake_minimum_required(VERSION 3.22.1)
project(alive2d)

include(Live2D/cmake/Live2D.cmake)

add_library(alive2d SHARED Live2D.cpp Live2DModel.cpp)
target_link_libraries(alive2d PRIVATE android Live2D::Main log)
