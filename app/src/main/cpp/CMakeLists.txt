cmake_minimum_required(VERSION 3.22.1)
project(urumi C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

include(FetchContent)

# llama.cpp v1.1.1, pinned to an exact commit.
set(LLAMA_COMMIT 1579b02545274244eb159d204218d8dfab37baf0)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
foreach(opt LLAMA_BUILD_COMMON LLAMA_BUILD_TESTS LLAMA_BUILD_TOOLS LLAMA_BUILD_EXAMPLES
            LLAMA_BUILD_SERVER LLAMA_BUILD_APP LLAMA_BUILD_UI GGML_NATIVE GGML_OPENMP)
    set(${opt} OFF CACHE BOOL "" FORCE)
endforeach()

FetchContent_Declare(llama
    URL https://github.com/ggml-org/llama.cpp/archive/${LLAMA_COMMIT}.tar.gz)
FetchContent_MakeAvailable(llama)

add_library(urumi SHARED urumi_jni.cpp)
target_link_libraries(urumi PRIVATE llama)

if(ANDROID)
    target_link_libraries(urumi PRIVATE log)
    # 16 KB page size devices (Android 15+)
    target_link_options(urumi PRIVATE "-Wl,-z,max-page-size=16384")
endif()
