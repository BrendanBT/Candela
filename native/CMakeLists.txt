cmake_minimum_required(VERSION 3.20)
project(candela_upscalers CXX)

# Where tools/vendor files were downloaded to: dlss/, fsr/ and xess/. See PLAN.md.
set(VENDOR "$ENV{USERPROFILE}/.candela-vendor" CACHE PATH "Vendor SDK files")
find_package(Vulkan REQUIRED)

add_library(candela_upscalers SHARED bridge.cpp frames.cpp dlssg.cpp)
target_compile_features(candela_upscalers PRIVATE cxx_std_17)
target_compile_options(candela_upscalers PRIVATE /W3 /wd4244 /wd4267)
target_include_directories(candela_upscalers PRIVATE ${Vulkan_INCLUDE_DIRS} "${VENDOR}/dlss/include" "${VENDOR}/xess/sdk/inc"
    "${VENDOR}/fsr/Kits/FidelityFX/api/include" "${VENDOR}/fsr/Kits/FidelityFX/upscalers/include"
    "${VENDOR}/fsr/Kits/FidelityFX/framegeneration/include")
target_link_libraries(candela_upscalers PRIVATE Vulkan::Vulkan "${VENDOR}/dlss/lib/Windows_x86_64/x64/nvsdk_ngx_d.lib")
