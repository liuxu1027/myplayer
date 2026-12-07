cmake_minimum_required(VERSION 3.22.1)
project(myplayer_jni LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(NATIVE_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../native")
set(JNI_LIBS "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/arm64-v8a")

foreach(name mpv avcodec avfilter avformat avutil avdevice swresample swscale)
    add_library(${name} SHARED IMPORTED)
    set_target_properties(${name} PROPERTIES
        IMPORTED_LOCATION "${JNI_LIBS}/lib${name}.so")
endforeach()

add_library(player SHARED MpvJni.cpp)
target_include_directories(player PRIVATE "${NATIVE_ROOT}/include")
find_library(log-lib log)
find_library(android-lib android)
find_library(dl-lib dl)
find_library(m-lib m)

target_link_libraries(player
    mpv avcodec avfilter avformat avutil avdevice swresample swscale
    ${log-lib} ${android-lib} ${dl-lib} ${m-lib})
