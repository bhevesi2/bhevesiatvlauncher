# libpre2.so: Prehistorik 2's engine for the Games screen (Pre2Activity).
#
# The engine is Gregory Montoir's rewrite ("blues", github.com/cyxx/blues), its music player
# libmodplug (public domain): both are fetched at build time, at fixed commits, as the FreeBSD port
# does, and not kept in this repository. Only the Android side (pre2_android.c) is ours.
# The game's own data files are not part of the app: they come from the Games folder on the NAS.
cmake_minimum_required(VERSION 3.18.1)
project(pre2 C CXX)

if(POLICY CMP0135)
    cmake_policy(SET CMP0135 NEW)
endif()
# a static library linked into the shared one
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
include(FetchContent)
set(FETCHCONTENT_QUIET OFF)

FetchContent_Declare(blues
    URL https://github.com/cyxx/blues/archive/d4b94bbc15d04273b3aa7d04f320c9a60c5c1e0e.zip)
FetchContent_Declare(modplug
    URL https://github.com/Konstanty/libmodplug/archive/53044711db8c073ff2d25b07eccf42e321b02038.zip)
FetchContent_GetProperties(blues)
if(NOT blues_POPULATED)
    FetchContent_Populate(blues)
endif()
FetchContent_GetProperties(modplug)
if(NOT modplug_POPULATED)
    FetchContent_Populate(modplug)
endif()

# ---------- libmodplug: the .TRK music (ProTracker modules) ----------
file(GLOB MODPLUG_SOURCES ${modplug_SOURCE_DIR}/src/*.cpp)
add_library(modplug STATIC ${MODPLUG_SOURCES})
target_include_directories(modplug PRIVATE ${modplug_SOURCE_DIR}/src ${modplug_SOURCE_DIR}/src/libmodplug)
target_compile_definitions(modplug PRIVATE MODPLUG_BUILD MODPLUG_STATIC HAVE_STDINT_H HAVE_STRINGS_H HAVE_SINF)
target_compile_options(modplug PRIVATE -w -O2)
# the engine includes <libmodplug/modplug.h>, as installed
configure_file(${modplug_SOURCE_DIR}/src/modplug.h ${CMAKE_CURRENT_BINARY_DIR}/inc/libmodplug/modplug.h COPYONLY)

# ---------- the engine (Prehistorik 2 only) and its Android side ----------
set(P2 ${blues_SOURCE_DIR}/p2)
add_library(pre2 SHARED
    ${P2}/bosses.c ${P2}/game.c ${P2}/level.c ${P2}/monsters.c ${P2}/resource.c
    ${P2}/screen.c ${P2}/sound.c ${P2}/staticres.c ${P2}/unpack.c
    ${blues_SOURCE_DIR}/util.c ${blues_SOURCE_DIR}/mixer.c
    pre2_android.c)
target_include_directories(pre2 PRIVATE ${blues_SOURCE_DIR} ${CMAKE_CURRENT_BINARY_DIR}/inc ${CMAKE_CURRENT_SOURCE_DIR})
# the engine's exit() (a data file missing) ends its thread, not the app
target_compile_definitions(pre2 PRIVATE exit=pre2_exit MODPLUG_STATIC)
target_compile_options(pre2 PRIVATE -std=gnu11 -O2 -Wno-unused-parameter -Wno-sign-compare -Wno-unused-result)
# libmodplug is C++: linked as C++ (the NDK's static C++ library, set in build.gradle.kts)
set_target_properties(pre2 PROPERTIES LINKER_LANGUAGE CXX)
target_link_libraries(pre2 modplug m)
if(ANDROID)
    target_link_libraries(pre2 log)
endif()
