add_subdirectory(src)

aux_source_directory(${CMAKE_CURRENT_SOURCE_DIR}/src/fine-grained FINE_GRAINED_SRCS)

target_sources(Main PRIVATE ${FINE_GRAINED_SRCS})