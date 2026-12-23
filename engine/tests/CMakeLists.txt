set(CATCH_INSTALL_DOCS OFF CACHE BOOL "" FORCE)
set(CATCH_INSTALL_EXTRAS OFF CACHE BOOL "" FORCE)
add_subdirectory("${ORCA_SOURCE_DIR}/tests/catch2" catch2 EXCLUDE_FROM_ALL)

add_executable(engine_tests test_engine.cpp test_stdlib_compat.cpp test_bridge.cpp test_obj_input.cpp test_calibration.cpp test_step.cpp)
target_include_directories(engine_tests PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../compat" "${CMAKE_CURRENT_SOURCE_DIR}/../src")
target_link_libraries(engine_tests PRIVATE pocketslicer_engine pocketslicer_bridge Catch2::Catch2WithMain)
target_compile_definitions(engine_tests PRIVATE
    PS_CORPUS_DIR="${CMAKE_CURRENT_SOURCE_DIR}/../../tests/corpus"
    PS_RESOURCES_DIR="${SLIC3R_RESOURCES_DIR}"
    PS_CALIBRATION_DIR="${CMAKE_CURRENT_SOURCE_DIR}/../resources/calib")
add_test(NAME engine_tests COMMAND engine_tests)
