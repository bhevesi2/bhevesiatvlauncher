# Distributed under the OSI-approved BSD 3-Clause License.  See accompanying
# file Copyright.txt or https://cmake.org/licensing for details.

cmake_minimum_required(VERSION 3.22.1-g37088a8)

# We name the project and the target for the ExternalProject_Add() call
# to something that will highlight to the user what we are working on if
# something goes wrong and an error message is produced.

project(modplug-populate NONE)



include(ExternalProject)
ExternalProject_Add(modplug-populate
                     "UPDATE_DISCONNECTED" "False" "URL" "https://github.com/Konstanty/libmodplug/archive/53044711db8c073ff2d25b07eccf42e321b02038.zip"
                    SOURCE_DIR          "/home/user/bhevesiatvlauncher/app/.cxx/Debug/2s4k1c2d/armeabi-v7a/_deps/modplug-src"
                    BINARY_DIR          "/home/user/bhevesiatvlauncher/app/.cxx/Debug/2s4k1c2d/armeabi-v7a/_deps/modplug-build"
                    CONFIGURE_COMMAND   ""
                    BUILD_COMMAND       ""
                    INSTALL_COMMAND     ""
                    TEST_COMMAND        ""
                    USES_TERMINAL_DOWNLOAD  YES
                    USES_TERMINAL_UPDATE    YES
)


