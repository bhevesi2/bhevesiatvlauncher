# The engines of Prehistorik 2 and the two Blues Brothers games for the Games screen (Pre2Activity).
#
# The engine is Gregory Montoir's rewrite ("blues", github.com/cyxx/blues) in twojstaryzdomu's
# maintained version (github.com/twojstaryzdomu/blues-sdl1, master), which fixed it for screens
# larger than the original: more sprites and items on a wider screen, scrolling, gates. Its music
# player is libmodplug (public domain). Both are fetched at build time, at fixed commits, and not
# kept in this repository. Only the Android side (pre2_android.c) is ours.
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
    URL https://github.com/twojstaryzdomu/blues-sdl1/archive/a12e0a8cc4b3a8ce9d9f411592037b1ee27fc751.zip)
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
target_compile_options(modplug PRIVATE -w -O2 -fvisibility=hidden)
# the engine includes <libmodplug/modplug.h>, as installed
configure_file(${modplug_SOURCE_DIR}/src/modplug.h ${CMAKE_CURRENT_BINARY_DIR}/inc/libmodplug/modplug.h COPYONLY)

# ---------- the engine (Prehistorik 2 only) and its Android side ----------
# a copy of the engine's sources, changed for the wide screen (patch_engine.cmake)
set(ENGINE ${CMAKE_CURRENT_BINARY_DIR}/engine)
file(REMOVE_RECURSE ${ENGINE})
file(COPY ${blues_SOURCE_DIR}/ DESTINATION ${ENGINE})
include(${CMAKE_CURRENT_SOURCE_DIR}/patch_engine.cmake)
set(blues_SOURCE_DIR ${ENGINE})
set(P2 ${blues_SOURCE_DIR}/p2)
set(BB ${blues_SOURCE_DIR}/bb)
set(JA ${blues_SOURCE_DIR}/ja)
# the engine's print_error() ends the process: pre2_android.c has its own, which ends the game
set_source_files_properties(${blues_SOURCE_DIR}/util.c PROPERTIES COMPILE_DEFINITIONS print_error=blues_print_error)

# One library for each game (their sources share names, as the original's one program per game):
# libpre2.so Prehistorik 2, libblues.so The Blues Brothers, libbbja.so Jukebox Adventure. Each has
# the same Android side and the same JNI names (hu.otthon.launcher.games.Pre2Native); a game's
# process loads only its own.
function(engine_library name)
    add_library(${name} SHARED ${ARGN} ${blues_SOURCE_DIR}/util.c ${blues_SOURCE_DIR}/sys_sine.c pre2_android.c)
    target_include_directories(${name} PRIVATE ${blues_SOURCE_DIR} ${CMAKE_CURRENT_BINARY_DIR}/inc ${CMAKE_CURRENT_SOURCE_DIR})
    target_compile_definitions(${name} PRIVATE _GNU_SOURCE MODPLUG_STATIC)
    target_compile_options(${name} PRIVATE -std=gnu11 -O2 -fcommon -fvisibility=hidden -Wno-unused-parameter -Wno-sign-compare
        -Wno-unused-result -Wno-unused-function -Wno-unused-variable -Wno-pointer-sign)
    # libmodplug is C++: linked as C++ (the NDK's static C++ library, set in build.gradle.kts)
    set_target_properties(${name} PROPERTIES LINKER_LANGUAGE CXX)
    target_link_libraries(${name} modplug m)
    if(ANDROID)
        target_link_libraries(${name} log)
    endif()
endfunction()

engine_library(pre2
    ${P2}/bosses.c ${P2}/game.c ${P2}/level.c ${P2}/monsters.c ${P2}/resource.c
    ${P2}/screen.c ${P2}/sound.c ${P2}/staticres.c ${P2}/unpack.c)
engine_library(blues
    ${BB}/decode.c ${BB}/game.c ${BB}/level.c ${BB}/objects.c ${BB}/resource.c
    ${BB}/screen.c ${BB}/sound.c ${BB}/staticres.c ${BB}/tiles.c ${BB}/unpack.c)
engine_library(bbja
    ${JA}/game.c ${JA}/level.c ${JA}/resource.c ${JA}/screen.c ${JA}/sound.c ${JA}/staticres.c ${JA}/unpack.c)
