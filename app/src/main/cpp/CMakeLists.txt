cmake_minimum_required(VERSION 3.22.1)

project("o0Ooo0O0")

add_library(
    o0Ooo0O0
    SHARED
    security_guard_native.cpp
)

add_library(
    OoO0o00o
    SHARED
    security_sentinel_native.cpp
)

find_library(
    log-lib
    log
)

find_library(
    dl-lib
    dl
)

target_compile_options(o0Ooo0O0 PRIVATE
    -O2
    -fvisibility=hidden
    -fvisibility-inlines-hidden
    -ffunction-sections
    -fdata-sections
    -fstack-protector-strong
    -D_FORTIFY_SOURCE=2
)

target_compile_options(OoO0o00o PRIVATE
    -O2
    -fvisibility=hidden
    -fvisibility-inlines-hidden
    -ffunction-sections
    -fdata-sections
    -fstack-protector-strong
    -D_FORTIFY_SOURCE=2
)

target_link_options(o0Ooo0O0 PRIVATE
    -Wl,--gc-sections
    -Wl,--exclude-libs,ALL
    -Wl,-z,relro
    -Wl,-z,now
)

target_link_options(OoO0o00o PRIVATE
    -Wl,--gc-sections
    -Wl,--exclude-libs,ALL
    -Wl,-z,relro
    -Wl,-z,now
)

target_link_libraries(o0Ooo0O0 ${log-lib} ${dl-lib})
target_link_libraries(OoO0o00o ${log-lib} ${dl-lib})
