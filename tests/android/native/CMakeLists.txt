cmake_minimum_required(VERSION 3.22)
project(OrbitInterop C)

get_filename_component(root "${CMAKE_CURRENT_SOURCE_DIR}/../../.." ABSOLUTE)
set(moon "${root}/android/app/src/main/jni/moonlight-core/moonlight-common-c")
set(native "${root}/.build/oss-native")

# Use the very same source folders selected for ndk-build by prepare-native.ps1.
file(STRINGS "${native}/sources.mk" sources)
foreach(entry IN LISTS sources)
    if(NOT entry MATCHES "^(ORBIT_MBEDTLS|ORBIT_OPUS) := ([a-z0-9.-]+)$")
        message(FATAL_ERROR "Unexpected native source entry: ${entry}")
    endif()
    set(${CMAKE_MATCH_1} "${native}/${CMAKE_MATCH_2}")
endforeach()

set(ENABLE_PROGRAMS OFF CACHE BOOL "" FORCE)
set(ENABLE_TESTING OFF CACHE BOOL "" FORCE)
set(OPUS_BUILD_TESTING OFF CACHE BOOL "" FORCE)
add_subdirectory("${ORBIT_MBEDTLS}" mbedtls)
add_subdirectory("${ORBIT_OPUS}" opus)

add_executable(orbit_interop interop.c "${moon}/src/PlatformCrypto.c")
set_target_properties(orbit_interop PROPERTIES C_STANDARD 11)
target_compile_definitions(orbit_interop PRIVATE USE_MBEDTLS _CRT_SECURE_NO_WARNINGS)
target_include_directories(orbit_interop PRIVATE
    "${moon}/src" "${moon}/reedsolomon" "${moon}/enet/include"
    "${ORBIT_MBEDTLS}/include" "${ORBIT_OPUS}/include")
target_link_libraries(orbit_interop PRIVATE mbedcrypto opus ws2_32 bcrypt)
