// The thin layer between Candela and the vendors' upscalers. Java fills one of the structures below and passes its address.
// Every image arrives in VK_IMAGE_LAYOUT_GENERAL, which is what the game keeps all of them in, and leaves in it too.
#define VK_NO_PROTOTYPES
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <vulkan/vulkan.h>

#include <algorithm>
#include <cfloat>
#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <string>

#include "nvsdk_ngx_vk.h"
#include "nvsdk_ngx_helpers_vk.h"
#include "nvsdk_ngx_defs_dlssd.h"
#include "nvsdk_ngx_helpers_dlssd_vk.h"
#include "nvsdk_ngx_defs_dlssg.h"

#include "ffx_api.h"
#include "vk/ffx_api_vk.h"
#include "ffx_upscale.h"

#include "xess/xess_vk.h"

enum Method { DLSS = 1, RAY_RECONSTRUCTION = 2, FSR = 4, XESS = 8 };

#pragma pack(push, 8)
struct Setup {
    uint64_t instance, physicalDevice, device, getInstanceProc, getDeviceProc;
    const wchar_t* folder;
    uint32_t available;  // out: Method bits
    char message[1020];  // out
};

struct Picture {
    uint64_t image, view;
    uint32_t format, width, height, unused;
};

struct Frame {
    uint64_t commands;
    uint32_t method, reset, quality, hdr;  // quality: 0 native, 1 ultra quality ... 5 ultra performance
    float jitterX, jitterY, milliseconds, fov;
    Picture color, depth, motion, target, diffuse, specular, normals;
    float worldToView[16], viewToClip[16];
    char message[512];  // out
};
#pragma pack(pop)

static VkInstance instance;
static VkPhysicalDevice physicalDevice;
static VkDevice device;
static PFN_vkGetDeviceProcAddr getDeviceProc;
static std::wstring folder;
#define EACH(X) X(vkCreateImage) X(vkDestroyImage) X(vkGetImageMemoryRequirements) X(vkAllocateMemory) X(vkFreeMemory) X(vkBindImageMemory) \
    X(vkCreateImageView) X(vkDestroyImageView) X(vkCmdPipelineBarrier) X(vkCmdCopyImage)
#define DECLARE(name) static PFN_##name name;
EACH(DECLARE)
static PFN_vkGetPhysicalDeviceMemoryProperties vkGetPhysicalDeviceMemoryProperties;

static struct {
    VkImage image;
    VkDeviceMemory memory;
    VkImageView view;
    uint32_t width, height;
} output;

static struct { uint32_t method, width, height, fullWidth, fullHeight, quality, hdr; } made;

static bool ngxReady;
static NVSDK_NGX_Parameter* ngxParameters;
static NVSDK_NGX_Handle* ngxFeature;

static HMODULE fsrLibrary;
static PfnFfxCreateContext fsrCreate;
static PfnFfxDestroyContext fsrDestroy;
static PfnFfxDispatch fsrDispatch;
static PfnFfxQuery fsrQuery;
static ffxContext fsrContext;

static HMODULE xessLibrary;
static decltype(&xessVKCreateContext) xessCreate;
static decltype(&xessVKInit) xessInit;
static decltype(&xessVKExecute) xessExecute;
static decltype(&xessDestroyContext) xessDestroy;
static decltype(&xessSetVelocityScale) xessVelocity;
static xess_context_handle_t xessContext;

static void say(char* out, size_t size, const char* format, ...) {
    size_t used = strlen(out);
    va_list list;
    va_start(list, format);
    vsnprintf(out + used, size - used, format, list);
    va_end(list);
}

static void setUpNgx(Setup* s) {
    const wchar_t* paths[] = { folder.c_str() };
    NVSDK_NGX_FeatureCommonInfo info = {};
    info.PathListInfo.Path = paths;
    info.PathListInfo.Length = 1;
    NVSDK_NGX_Result result = NVSDK_NGX_VULKAN_Init_with_ProjectID("5b0a4a9e-6f0c-4d57-9f3e-c0a11de1a001", NVSDK_NGX_ENGINE_TYPE_CUSTOM, "0.1", folder.c_str(), instance, physicalDevice,
        device, (PFN_vkGetInstanceProcAddr) s->getInstanceProc, getDeviceProc, &info, NVSDK_NGX_Version_API);
    if (NVSDK_NGX_FAILED(result)) {
        say(s->message, sizeof s->message, "DLSS: start %08x. ", result);
        return;
    }
    ngxReady = true;
    result = NVSDK_NGX_VULKAN_GetCapabilityParameters(&ngxParameters);
    if (NVSDK_NGX_FAILED(result)) {
        say(s->message, sizeof s->message, "DLSS: capabilities %08x. ", result);
        return;
    }
    int upscaling = 0, rays = 0, why = 0;
    ngxParameters->Get(NVSDK_NGX_Parameter_SuperSampling_Available, &upscaling);
    ngxParameters->Get(NVSDK_NGX_Parameter_SuperSamplingDenoising_Available, &rays);
    s->available |= (upscaling ? DLSS : 0) | (rays ? RAY_RECONSTRUCTION : 0);
    // Bits 8..15 hold the largest output multiplier. Older DLSS-G versions only generate one frame.
    int generation = 0;
    ngxParameters->Get(NVSDK_NGX_Parameter_FrameGeneration_Available, &generation);
    if (generation) {
        unsigned int count = 1;
        ngxParameters->Get(NVSDK_NGX_DLSSG_Parameter_MultiFrameCountMax, &count);
        s->available |= (1u + std::clamp(count, 1u, 7u)) << 8;
    }
    if (!upscaling) {
        ngxParameters->Get(NVSDK_NGX_Parameter_SuperSampling_FeatureInitResult, &why);
        say(s->message, sizeof s->message, "DLSS: not available %08x. ", why);
    }
    if (!rays) {
        ngxParameters->Get(NVSDK_NGX_Parameter_SuperSamplingDenoising_FeatureInitResult, &why);
        say(s->message, sizeof s->message, "Ray Reconstruction: not available %08x. ", why);
    }
}

extern "C" __declspec(dllexport) int candela_setup(Setup* s) {
    s->available = 0;
    s->message[0] = 0;
    instance = (VkInstance) s->instance;
    physicalDevice = (VkPhysicalDevice) s->physicalDevice;
    device = (VkDevice) s->device;
    getDeviceProc = (PFN_vkGetDeviceProcAddr) s->getDeviceProc;
    folder = s->folder;
#define LOAD(name) name = (PFN_##name) getDeviceProc(device, #name);
    EACH(LOAD)
    auto getInstanceProc = (PFN_vkGetInstanceProcAddr) s->getInstanceProc;
    vkGetPhysicalDeviceMemoryProperties = (PFN_vkGetPhysicalDeviceMemoryProperties) getInstanceProc(instance, "vkGetPhysicalDeviceMemoryProperties");
    auto getProperties = (PFN_vkGetPhysicalDeviceProperties) getInstanceProc(instance, "vkGetPhysicalDeviceProperties");
    VkPhysicalDeviceProperties properties;
    getProperties(physicalDevice, &properties);
    if (properties.vendorID == 0x10DE) {
        setUpNgx(s);
    }
    fsrLibrary = LoadLibraryExW((folder + L"\\amd_fidelityfx_loader_vk.dll").c_str(), nullptr, LOAD_WITH_ALTERED_SEARCH_PATH);
    if (fsrLibrary) {
        fsrCreate = (PfnFfxCreateContext) GetProcAddress(fsrLibrary, "ffxCreateContext");
        fsrDestroy = (PfnFfxDestroyContext) GetProcAddress(fsrLibrary, "ffxDestroyContext");
        fsrDispatch = (PfnFfxDispatch) GetProcAddress(fsrLibrary, "ffxDispatch");
        fsrQuery = (PfnFfxQuery) GetProcAddress(fsrLibrary, "ffxQuery");
        if (fsrCreate && fsrDestroy && fsrDispatch) {
            s->available |= FSR;
        }
    } else {
        say(s->message, sizeof s->message, "FSR: load error %lu. ", GetLastError());
    }
    xessLibrary = LoadLibraryExW((folder + L"\\libxess.dll").c_str(), nullptr, LOAD_WITH_ALTERED_SEARCH_PATH);
    if (xessLibrary) {
        xessCreate = (decltype(xessCreate)) GetProcAddress(xessLibrary, "xessVKCreateContext");
        xessInit = (decltype(xessInit)) GetProcAddress(xessLibrary, "xessVKInit");
        xessExecute = (decltype(xessExecute)) GetProcAddress(xessLibrary, "xessVKExecute");
        xessDestroy = (decltype(xessDestroy)) GetProcAddress(xessLibrary, "xessDestroyContext");
        xessVelocity = (decltype(xessVelocity)) GetProcAddress(xessLibrary, "xessSetVelocityScale");
        xess_context_handle_t test = nullptr;
        xess_result_t result = xessCreate && xessInit && xessExecute && xessDestroy && xessVelocity ? xessCreate(instance, physicalDevice, device, &test) : XESS_RESULT_ERROR_UNKNOWN;
        if (result >= XESS_RESULT_SUCCESS) {
            xessDestroy(test);
            s->available |= XESS;
        } else {
            say(s->message, sizeof s->message, "XeSS: not available %d. ", (int) result);
        }
    } else {
        say(s->message, sizeof s->message, "XeSS: load error %lu. ", GetLastError());
    }
    return 0;
}

// What the device has to be created with. Prints one extension per line, then the types of the feature structures XeSS asks for.
extern "C" __declspec(dllexport) int candela_requirements(Setup* s) {
    s->message[0] = 0;
    HMODULE library = LoadLibraryExW((std::wstring(s->folder) + L"\\libxess.dll").c_str(), nullptr, LOAD_WITH_ALTERED_SEARCH_PATH);
    if (library) {
        auto extensions = (decltype(&xessVKGetRequiredDeviceExtensions)) GetProcAddress(library, "xessVKGetRequiredDeviceExtensions");
        auto features = (decltype(&xessVKGetRequiredDeviceFeatures)) GetProcAddress(library, "xessVKGetRequiredDeviceFeatures");
        uint32_t count = 0;
        const char* const* names = nullptr;
        int result = extensions((VkInstance) s->instance, (VkPhysicalDevice) s->physicalDevice, &count, &names);
        say(s->message, sizeof s->message, "xess %d\n", result);
        for (uint32_t i = 0; i < count; i++) {
            say(s->message, sizeof s->message, "%s\n", names[i]);
        }
        void* chain = nullptr;
        result = features((VkInstance) s->instance, (VkPhysicalDevice) s->physicalDevice, &chain);
        for (auto next = (VkBaseOutStructure*) chain; next; next = next->pNext) {
            say(s->message, sizeof s->message, "feature structure %u:", (unsigned) next->sType);
            // 55 switches in the core structure, 47 in the one of Vulkan 1.2 and 15 in that of 1.3.
            VkBool32* values = (VkBool32*) (next + 1);
            int length = next->sType == 1000059000 ? 55 : next->sType == 51 ? 47 : next->sType == 53 ? 15 : 1;
            for (int i = 0; i < length; i++) {
                if (values[i]) {
                    say(s->message, sizeof s->message, " %d", i);
                }
            }
            say(s->message, sizeof s->message, "\n");
        }
    }
    for (NVSDK_NGX_Feature feature : { NVSDK_NGX_Feature_SuperSampling, NVSDK_NGX_Feature_RayReconstruction, NVSDK_NGX_Feature_FrameGeneration }) {
        NVSDK_NGX_FeatureDiscoveryInfo info = {};
        NVSDK_NGX_FeatureCommonInfo common = {};
        common.PathListInfo.Path = &s->folder;
        common.PathListInfo.Length = 1;
        info.SDKVersion = NVSDK_NGX_Version_API;
        info.FeatureID = feature;
        info.Identifier.IdentifierType = NVSDK_NGX_Application_Identifier_Type_Project_Id;
        info.Identifier.v.ProjectDesc.ProjectId = "5b0a4a9e-6f0c-4d57-9f3e-c0a11de1a001";
        info.Identifier.v.ProjectDesc.EngineType = NVSDK_NGX_ENGINE_TYPE_CUSTOM;
        info.Identifier.v.ProjectDesc.EngineVersion = "0.1";
        info.ApplicationDataPath = s->folder;
        info.FeatureInfo = &common;
        uint32_t count = 0;
        VkExtensionProperties* list = nullptr;
        auto result = NVSDK_NGX_VULKAN_GetFeatureDeviceExtensionRequirements((VkInstance) s->instance, (VkPhysicalDevice) s->physicalDevice, &info, &count, &list);
        say(s->message, sizeof s->message, "ngx %d %08x\n", feature, result);
        for (uint32_t i = 0; i < count; i++) {
            say(s->message, sizeof s->message, "%s\n", list[i].extensionName);
        }
    }
    return 0;
}

// The graphics card must be done with everything recorded before.
extern "C" __declspec(dllexport) int candela_release(Setup*) {
    if (ngxFeature) {
        NVSDK_NGX_VULKAN_ReleaseFeature(ngxFeature);
        ngxFeature = nullptr;
    }
    if (fsrContext) {
        fsrDestroy(&fsrContext, nullptr);
        fsrContext = nullptr;
    }
    if (xessContext) {
        xessDestroy(xessContext);
        xessContext = nullptr;
    }
    if (output.image) {
        vkDestroyImageView(device, output.view, nullptr);
        vkDestroyImage(device, output.image, nullptr);
        vkFreeMemory(device, output.memory, nullptr);
        output = {};
    }
    made = {};
    return 0;
}

extern "C" __declspec(dllexport) int candela_window_close(void*);
extern "C" __declspec(dllexport) int candela_dlssg_close(void*);

// The last call, while the device still exists.
extern "C" __declspec(dllexport) int candela_shutdown(Setup*) {
    candela_window_close(nullptr);
    candela_dlssg_close(nullptr);
    candela_release(nullptr);
    if (ngxParameters) {
        NVSDK_NGX_VULKAN_DestroyParameters(ngxParameters);
        ngxParameters = nullptr;
    }
    if (ngxReady) {
        NVSDK_NGX_VULKAN_Shutdown1(device);
        ngxReady = false;
    }
    return 0;
}

static VkImageMemoryBarrier change(uint64_t image, VkImageLayout from, VkImageLayout to, VkImageAspectFlags aspect) {
    VkImageMemoryBarrier b = { VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER };
    b.srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT;
    b.dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;
    b.oldLayout = from;
    b.newLayout = to;
    b.srcQueueFamilyIndex = b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.image = (VkImage) image;
    b.subresourceRange = { aspect, 0, 1, 0, 1 };
    return b;
}

static bool makeOutput(VkCommandBuffer commands, uint32_t width, uint32_t height) {
    VkImageCreateInfo info = { VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO };
    info.imageType = VK_IMAGE_TYPE_2D;
    info.format = VK_FORMAT_R16G16B16A16_SFLOAT;
    info.extent = { width, height, 1 };
    info.mipLevels = info.arrayLayers = 1;
    info.samples = VK_SAMPLE_COUNT_1_BIT;
    info.usage = VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
    if (vkCreateImage(device, &info, nullptr, &output.image)) {
        return false;
    }
    VkMemoryRequirements needs;
    vkGetImageMemoryRequirements(device, output.image, &needs);
    VkPhysicalDeviceMemoryProperties memory;
    vkGetPhysicalDeviceMemoryProperties(physicalDevice, &memory);
    uint32_t type = 0;
    while (type < memory.memoryTypeCount && !((needs.memoryTypeBits >> type & 1) && (memory.memoryTypes[type].propertyFlags & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT))) {
        type++;
    }
    VkMemoryAllocateInfo allocate = { VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, nullptr, needs.size, type };
    if (type == memory.memoryTypeCount || vkAllocateMemory(device, &allocate, nullptr, &output.memory) || vkBindImageMemory(device, output.image, output.memory, 0)) {
        return false;
    }
    VkImageViewCreateInfo view = { VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO };
    view.image = output.image;
    view.viewType = VK_IMAGE_VIEW_TYPE_2D;
    view.format = info.format;
    view.subresourceRange = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 };
    if (vkCreateImageView(device, &view, nullptr, &output.view)) {
        return false;
    }
    output.width = width;
    output.height = height;
    auto barrier = change((uint64_t) output.image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_ASPECT_COLOR_BIT);
    vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, nullptr, 0, nullptr, 1, &barrier);
    return true;
}

static NVSDK_NGX_Resource_VK ngx(const Picture& p, bool depth = false, bool write = false) {
    VkImageSubresourceRange range = { (VkImageAspectFlags) (depth ? VK_IMAGE_ASPECT_DEPTH_BIT : VK_IMAGE_ASPECT_COLOR_BIT), 0, 1, 0, 1 };
    return NVSDK_NGX_Create_ImageView_Resource_VK((VkImageView) p.view, (VkImage) p.image, range, (VkFormat) p.format, p.width, p.height, write);
}

static FfxApiResource ffx(const Picture& p, uint32_t state, VkImageUsageFlags usage) {
    VkImageCreateInfo info = { VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO };
    info.imageType = VK_IMAGE_TYPE_2D;
    info.format = (VkFormat) p.format;
    info.extent = { p.width, p.height, 1 };
    info.mipLevels = info.arrayLayers = 1;
    info.usage = usage;
    return ffxApiGetResourceVK((void*) p.image, ffxApiGetImageResourceDescriptionVK((VkImage) p.image, info, 0), state);
}

static xess_vk_image_view_info intel(const Picture& p, VkImageAspectFlags aspect = VK_IMAGE_ASPECT_COLOR_BIT) {
    xess_vk_image_view_info i = {};
    i.imageView = (VkImageView) p.view;
    i.image = (VkImage) p.image;
    i.subresourceRange = { aspect, 0, 1, 0, 1 };
    i.format = (VkFormat) p.format;
    i.width = p.width;
    i.height = p.height;
    return i;
}

static long long create(Frame* f, VkCommandBuffer commands) {
    static const NVSDK_NGX_PerfQuality_Value NVIDIA[] = { NVSDK_NGX_PerfQuality_Value_DLAA, NVSDK_NGX_PerfQuality_Value_MaxQuality, NVSDK_NGX_PerfQuality_Value_MaxQuality,
        NVSDK_NGX_PerfQuality_Value_Balanced, NVSDK_NGX_PerfQuality_Value_MaxPerf, NVSDK_NGX_PerfQuality_Value_UltraPerformance };
    static const xess_quality_settings_t INTEL[] = { XESS_QUALITY_SETTING_AA, XESS_QUALITY_SETTING_ULTRA_QUALITY_PLUS, XESS_QUALITY_SETTING_ULTRA_QUALITY, XESS_QUALITY_SETTING_QUALITY,
        XESS_QUALITY_SETTING_BALANCED, XESS_QUALITY_SETTING_PERFORMANCE };
    int flags = NVSDK_NGX_DLSS_Feature_Flags_MVLowRes | NVSDK_NGX_DLSS_Feature_Flags_DepthInverted | (f->hdr ? NVSDK_NGX_DLSS_Feature_Flags_IsHDR : 0);
    if (f->method == DLSS) {
        NVSDK_NGX_DLSS_Create_Params p = {};
        p.Feature = { f->color.width, f->color.height, f->target.width, f->target.height, NVIDIA[f->quality] };
        p.InFeatureCreateFlags = flags;
        auto result = NGX_VULKAN_CREATE_DLSS_EXT(commands, 1, 1, &ngxFeature, ngxParameters, &p);
        return NVSDK_NGX_FAILED(result) ? result : 0;
    }
    if (f->method == RAY_RECONSTRUCTION) {
        NVSDK_NGX_DLSSD_Create_Params p = {};
        p.InDenoiseMode = NVSDK_NGX_DLSS_Denoise_Mode_DLUnified;
        p.InRoughnessMode = NVSDK_NGX_DLSS_Roughness_Mode_Packed;
        p.InUseHWDepth = NVSDK_NGX_DLSS_Depth_Type_HW;
        p.InWidth = f->color.width;
        p.InHeight = f->color.height;
        p.InTargetWidth = f->target.width;
        p.InTargetHeight = f->target.height;
        p.InPerfQualityValue = NVIDIA[f->quality];
        p.InFeatureCreateFlags = flags;
        auto result = NGX_VULKAN_CREATE_DLSSD_EXT1(device, commands, 1, 1, &ngxFeature, ngxParameters, &p);
        return NVSDK_NGX_FAILED(result) ? result : 0;
    }
    if (f->method == FSR) {
        ffxCreateBackendVKDesc backend = {};
        backend.header.type = FFX_API_CREATE_CONTEXT_DESC_TYPE_BACKEND_VK;
        backend.deviceContext = { device, physicalDevice, getDeviceProc };
        ffxCreateContextDescUpscale p = {};
        p.header.type = FFX_API_CREATE_CONTEXT_DESC_TYPE_UPSCALE;
        p.header.pNext = &backend.header;
        p.flags = FFX_UPSCALE_ENABLE_DEPTH_INVERTED | FFX_UPSCALE_ENABLE_DEPTH_INFINITE | (f->hdr ? FFX_UPSCALE_ENABLE_HIGH_DYNAMIC_RANGE : FFX_UPSCALE_ENABLE_NON_LINEAR_COLORSPACE);
        p.maxRenderSize = { f->color.width, f->color.height };
        p.maxUpscaleSize = { f->target.width, f->target.height };
        int result = fsrCreate(&fsrContext, &p.header, nullptr);
        if (result == FFX_API_RETURN_OK && fsrQuery) {
            ffxQueryGetProviderVersion version = {};
            version.header.type = FFX_API_QUERY_DESC_TYPE_GET_PROVIDER_VERSION;
            if (fsrQuery(&fsrContext, &version.header) == FFX_API_RETURN_OK && version.versionName) {
                say(f->message, sizeof f->message, "FSR %s", version.versionName);
            }
        }
        return result;
    }
    xess_result_t result = xessCreate(instance, physicalDevice, device, &xessContext);
    if (result < XESS_RESULT_SUCCESS) {
        return result;
    }
    xess_vk_init_params_t p = {};
    p.outputResolution = { f->target.width, f->target.height };
    p.qualitySetting = INTEL[f->quality];
    p.initFlags = XESS_INIT_FLAG_INVERTED_DEPTH | (f->hdr ? 0 : XESS_INIT_FLAG_LDR_INPUT_COLOR);
    p.creationNodeMask = p.visibleNodeMask = 1;
    result = xessInit(xessContext, &p);
    if (result >= XESS_RESULT_SUCCESS) {
        xessVelocity(xessContext, 1.0f, 1.0f);
    }
    return result < XESS_RESULT_SUCCESS ? result : 0;
}

static long long run(Frame* f, VkCommandBuffer commands, const Picture& out) {
    if (f->method == DLSS) {
        auto color = ngx(f->color), depth = ngx(f->depth, true), motion = ngx(f->motion), target = ngx(out, false, true);
        NVSDK_NGX_VK_DLSS_Eval_Params p = {};
        p.Feature.pInColor = &color;
        p.Feature.pInOutput = &target;
        p.pInDepth = &depth;
        p.pInMotionVectors = &motion;
        p.InJitterOffsetX = f->jitterX;
        p.InJitterOffsetY = f->jitterY;
        p.InRenderSubrectDimensions = { f->color.width, f->color.height };
        p.InReset = f->reset;
        p.InMVScaleX = p.InMVScaleY = 1.0f;
        p.InFrameTimeDeltaInMsec = f->milliseconds;
        auto result = NGX_VULKAN_EVALUATE_DLSS_EXT(commands, ngxFeature, ngxParameters, &p);
        return NVSDK_NGX_FAILED(result) ? result : 0;
    }
    if (f->method == RAY_RECONSTRUCTION) {
        auto color = ngx(f->color), depth = ngx(f->depth, true), motion = ngx(f->motion), target = ngx(out, false, true);
        auto diffuse = ngx(f->diffuse), specular = ngx(f->specular), normals = ngx(f->normals);
        NVSDK_NGX_VK_DLSSD_Eval_Params p = {};
        p.pInColor = &color;
        p.pInOutput = &target;
        p.pInDepth = &depth;
        p.pInMotionVectors = &motion;
        p.pInDiffuseAlbedo = &diffuse;
        p.pInSpecularAlbedo = &specular;
        p.pInNormals = &normals;
        p.pInRoughness = &normals;
        p.InJitterOffsetX = f->jitterX;
        p.InJitterOffsetY = f->jitterY;
        p.InRenderSubrectDimensions = { f->color.width, f->color.height };
        p.InReset = f->reset;
        p.InMVScaleX = p.InMVScaleY = 1.0f;
        p.pInWorldToViewMatrix = f->worldToView;
        p.pInViewToClipMatrix = f->viewToClip;
        p.InFrameTimeDeltaInMsec = f->milliseconds;
        auto result = NGX_VULKAN_EVALUATE_DLSSD_EXT(commands, ngxFeature, ngxParameters, &p);
        return NVSDK_NGX_FAILED(result) ? result : 0;
    }
    if (f->method == FSR) {
        ffxDispatchDescUpscale p = {};
        p.header.type = FFX_API_DISPATCH_DESC_TYPE_UPSCALE;
        p.commandList = commands;
        p.color = ffx(f->color, FFX_API_RESOURCE_STATE_COMPUTE_READ, VK_IMAGE_USAGE_SAMPLED_BIT);
        p.depth = ffx(f->depth, FFX_API_RESOURCE_STATE_COMPUTE_READ, VK_IMAGE_USAGE_SAMPLED_BIT);
        p.motionVectors = ffx(f->motion, FFX_API_RESOURCE_STATE_COMPUTE_READ, VK_IMAGE_USAGE_SAMPLED_BIT);
        p.output = ffx(out, FFX_API_RESOURCE_STATE_UNORDERED_ACCESS, VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_STORAGE_BIT);
        p.jitterOffset = { f->jitterX, f->jitterY };
        p.motionVectorScale = { 1.0f, 1.0f };
        p.renderSize = { f->color.width, f->color.height };
        p.upscaleSize = { f->target.width, f->target.height };
        p.frameTimeDelta = f->milliseconds;
        p.preExposure = 1.0f;
        p.reset = f->reset != 0;
        p.cameraNear = FLT_MAX;
        p.cameraFar = 0.05f;
        p.cameraFovAngleVertical = f->fov;
        p.viewSpaceToMetersFactor = 1.0f;
        p.flags = f->hdr ? 0 : FFX_UPSCALE_FLAG_NON_LINEAR_COLOR_SRGB;
        return fsrDispatch(&fsrContext, &p.header);
    }
    xess_vk_execute_params_t p = {};
    p.colorTexture = intel(f->color);
    p.velocityTexture = intel(f->motion);
    p.depthTexture = intel(f->depth, VK_IMAGE_ASPECT_DEPTH_BIT);
    p.outputTexture = intel(out);
    p.jitterOffsetX = f->jitterX;
    p.jitterOffsetY = f->jitterY;
    p.exposureScale = 1.0f;
    p.resetHistory = f->reset;
    p.inputWidth = f->color.width;
    p.inputHeight = f->color.height;
    xess_result_t result = xessExecute(xessContext, commands, &p);
    return result < XESS_RESULT_SUCCESS ? result : 0;
}

// 0: done. 1: call candela_release first, then again. Anything else: it does not work here, see the message.
extern "C" __declspec(dllexport) int candela_upscale(Frame* f) {
    f->message[0] = 0;
    auto commands = (VkCommandBuffer) f->commands;
    bool same = made.method == f->method && made.width == f->color.width && made.height == f->color.height && made.fullWidth == f->target.width && made.fullHeight == f->target.height
        && made.quality == f->quality && made.hdr == f->hdr;
    if (!same) {
        if (made.method || output.image) {
            return 1;
        }
        made = { f->method, f->color.width, f->color.height, f->target.width, f->target.height, f->quality, f->hdr };
        if (!makeOutput(commands, f->target.width, f->target.height)) {
            say(f->message, sizeof f->message, "no memory for the picture");
            return 2;
        }
        long long result = create(f, commands);
        if (result) {
            say(f->message, sizeof f->message, " could not be created: %llx", result);
            return 2;
        }
        f->reset = 1;
    }
    Picture out = { (uint64_t) output.image, (uint64_t) output.view, VK_FORMAT_R16G16B16A16_SFLOAT, output.width, output.height };
    Picture* in[] = { &f->color, &f->motion, &f->depth, &f->diffuse, &f->specular, &f->normals };
    int count = f->method == RAY_RECONSTRUCTION ? 6 : 3;
    VkImageMemoryBarrier barriers[7];
    for (int i = 0; i < count; i++) {
        barriers[i] = change(in[i]->image, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, i == 2 ? VK_IMAGE_ASPECT_DEPTH_BIT : VK_IMAGE_ASPECT_COLOR_BIT);
    }
    barriers[count] = change(out.image, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_ASPECT_COLOR_BIT);
    vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, nullptr, 0, nullptr, count + 1, barriers);
    long long result = run(f, commands, out);
    for (int i = 0; i < count; i++) {
        std::swap(barriers[i].oldLayout, barriers[i].newLayout);
    }
    vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, nullptr, 0, nullptr, count + 1, barriers);
    if (result) {
        say(f->message, sizeof f->message, " failed: %llx", result);
        return 2;
    }
    VkImageCopy region = {};
    region.srcSubresource = region.dstSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 };
    region.extent = { output.width, output.height, 1 };
    vkCmdCopyImage(commands, output.image, VK_IMAGE_LAYOUT_GENERAL, (VkImage) f->target.image, VK_IMAGE_LAYOUT_GENERAL, 1, &region);
    auto done = change(f->target.image, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_ASPECT_COLOR_BIT);
    vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, nullptr, 0, nullptr, 1, &done);
    return 0;
}
