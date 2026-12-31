// Frame generation with FSR. AMD's library stands in for the window's swapchain, draws an extra picture between every two and paces them.
#define VK_NO_PROTOTYPES
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <vulkan/vulkan.h>

#include <cfloat>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>

#include "ffx_api.h"
#include "vk/ffx_api_vk.h"
#include "ffx_framegeneration.h"
#include "vk/ffx_api_framegeneration_vk.h"

#include "frames.h"

static VkDevice device;
static VkPhysicalDevice physicalDevice;
static PFN_vkGetDeviceProcAddr getDeviceProc;
static HMODULE library;
static PfnFfxCreateContext create;
static PfnFfxDestroyContext destroy;
static PfnFfxConfigure configure;
static PfnFfxQuery query;
static PfnFfxDispatch dispatch;
static ffxContext windowContext, frameContext;
static ffxQueryDescSwapchainReplacementFunctionsVK functions;
static VkSwapchainKHR current;
static VkSwapchainCreateInfoKHR made;
static uint32_t renderWidth, renderHeight, currentWorldFormat;
static uint64_t frame;
static FfxApiResource world;
static bool prepared;

static FfxApiResource resource(uint64_t image, VkFormat format, uint32_t width, uint32_t height) {
    VkImageCreateInfo info = { VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO };
    info.imageType = VK_IMAGE_TYPE_2D;
    info.format = format;
    info.extent = { width, height, 1 };
    info.mipLevels = info.arrayLayers = 1;
    info.usage = VK_IMAGE_USAGE_SAMPLED_BIT;
    // COMMON is VK_IMAGE_LAYOUT_GENERAL, which the game keeps everything in.
    return ffxApiGetResourceVK((void*) image, ffxApiGetImageResourceDescriptionVK((VkImage) image, info, 0), FFX_API_RESOURCE_STATE_COMMON);
}

static ffxReturnCode_t generate(ffxDispatchDescFrameGeneration* p, void*) {
    return dispatch(&frameContext, &p->header);
}

static ffxReturnCode_t settings(bool enabled) {
    ffxConfigureDescFrameGeneration p = {};
    p.header.type = FFX_API_CONFIGURE_DESC_TYPE_FRAMEGENERATION;
    p.swapChain = (void*) current;
    p.frameGenerationCallback = generate;
    p.frameGenerationEnabled = enabled;
    p.allowAsyncWorkloads = false;
    if (enabled) {
        p.HUDLessColor = world;
    }
    p.generationRect = { 0, 0, (int) made.imageExtent.width, (int) made.imageExtent.height };
    p.frameID = frame;
    return configure(&frameContext, &p.header);
}

static bool makeFrames(uint32_t width, uint32_t height, uint32_t worldFormat) {
    if (frameContext) {
        destroy(&frameContext, nullptr);
        frameContext = nullptr;
    }
    ffxCreateBackendVKDesc backend = {};
    backend.header.type = FFX_API_CREATE_CONTEXT_DESC_TYPE_BACKEND_VK;
    backend.deviceContext = { device, physicalDevice, getDeviceProc };

    ffxCreateContextDescFrameGenerationVersion version = {};
    version.header.type = FFX_API_CREATE_CONTEXT_DESC_TYPE_FRAMEGENERATION_VERSION;
    version.header.pNext = &backend.header;
    version.version = FFX_FRAMEGENERATION_VERSION;

    ffxCreateContextDescFrameGenerationHudless hudless = {};
    hudless.header.type = FFX_API_CREATE_CONTEXT_DESC_TYPE_FRAMEGENERATION_HUDLESS;
    hudless.header.pNext = &version.header;
    hudless.hudlessBackBufferFormat = ffxApiGetSurfaceFormatVK((VkFormat) worldFormat);

    ffxCreateContextDescFrameGeneration p = {};
    p.header.type = FFX_API_CREATE_CONTEXT_DESC_TYPE_FRAMEGENERATION;
    p.header.pNext = &hudless.header;
    p.flags = FFX_FRAMEGENERATION_ENABLE_DEPTH_INVERTED | FFX_FRAMEGENERATION_ENABLE_DEPTH_INFINITE;
    p.displaySize = { made.imageExtent.width, made.imageExtent.height };
    p.maxRenderSize = { width, height };
    p.backBufferFormat = ffxApiGetSurfaceFormatVK(made.imageFormat);
    renderWidth = width;
    renderHeight = height;
    currentWorldFormat = worldFormat;
    if (create(&frameContext, &p.header, nullptr) == FFX_API_RETURN_OK) {
        return true;
    }
    hudless.header.pNext = &backend.header;
    if (create(&frameContext, &p.header, nullptr) == FFX_API_RETURN_OK) {
        return true;
    }
    p.header.pNext = &backend.header;
    return create(&frameContext, &p.header, nullptr) == FFX_API_RETURN_OK;
}

extern "C" __declspec(dllexport) int candela_window_close(void*) {
    if (!windowContext) {
        return 0;
    }
    if (frameContext) {
        prepared = false;
        settings(false);
    }
    ffxDispatchDescFrameGenerationSwapChainWaitForPresentsVK wait = {};
    wait.header.type = FFX_API_DISPATCH_DESC_TYPE_FGSWAPCHAIN_WAIT_FOR_PRESENTS_VK;
    dispatch(&windowContext, &wait.header);
    auto idle = (PFN_vkDeviceWaitIdle) getDeviceProc(device, "vkDeviceWaitIdle");
    idle(device);
    if (frameContext) {
        destroy(&frameContext, nullptr);
        frameContext = nullptr;
    }
    destroy(&windowContext, nullptr);
    windowContext = nullptr;
    functions.pOutDestroySwapchainFFXAPI(device, current, nullptr, nullptr);
    current = VK_NULL_HANDLE;
    return 0;
}

extern "C" __declspec(dllexport) int candela_window_open(Window* w) {
    w->message[0] = 0;
    device = (VkDevice) w->device;
    physicalDevice = (VkPhysicalDevice) w->physicalDevice;
    getDeviceProc = (PFN_vkGetDeviceProcAddr) w->getDeviceProc;
    if (!library) {
        library = LoadLibraryExW((std::wstring(w->folder) + L"\\amd_fidelityfx_loader_vk.dll").c_str(), nullptr, LOAD_WITH_ALTERED_SEARCH_PATH);
        if (!library) {
            snprintf(w->message, sizeof w->message, "load error %lu", GetLastError());
            return 1;
        }
        create = (PfnFfxCreateContext) GetProcAddress(library, "ffxCreateContext");
        destroy = (PfnFfxDestroyContext) GetProcAddress(library, "ffxDestroyContext");
        configure = (PfnFfxConfigure) GetProcAddress(library, "ffxConfigure");
        query = (PfnFfxQuery) GetProcAddress(library, "ffxQuery");
        dispatch = (PfnFfxDispatch) GetProcAddress(library, "ffxDispatch");
    }
    auto getQueue = (PFN_vkGetDeviceQueue) getDeviceProc(device, "vkGetDeviceQueue");
    ffxCreateContextDescFrameGenerationSwapChainVersionVK version = {};
    version.header.type = FFX_API_CREATE_CONTEXT_DESC_TYPE_FRAMEGENERATIONSWAPCHAIN_VERSION_VK;
    version.version = FFX_FRAMEGENERATION_SWAPCHAIN_VK_VERSION;
    ffxCreateContextDescFrameGenerationSwapChainVK p = {};
    p.header.type = FFX_API_CREATE_CONTEXT_DESC_TYPE_FGSWAPCHAIN_VK;
    p.header.pNext = &version.header;
    p.physicalDevice = physicalDevice;
    p.device = device;
    current = VK_NULL_HANDLE;
    p.swapchain = &current;
    p.createInfo = made = *w->info;
    getQueue(device, w->gameFamily, w->gameIndex, &p.gameQueue.queue);
    p.gameQueue.familyIndex = w->gameFamily;
    getQueue(device, w->asyncFamily, w->asyncIndex, &p.asyncComputeQueue.queue);
    p.asyncComputeQueue.familyIndex = w->asyncFamily;
    getQueue(device, w->presentFamily, w->presentIndex, &p.presentQueue.queue);
    p.presentQueue.familyIndex = w->presentFamily;
    getQueue(device, w->acquireFamily, w->acquireIndex, &p.imageAcquireQueue.queue);
    p.imageAcquireQueue.familyIndex = w->acquireFamily;
    int result = create(&windowContext, &p.header, nullptr);
    if (result != FFX_API_RETURN_OK) {
        windowContext = nullptr;
        snprintf(w->message, sizeof w->message, "the window could not be taken over: %d", result);
        return 1;
    }
    functions = {};
    functions.header.type = FFX_API_QUERY_DESC_TYPE_FGSWAPCHAIN_FUNCTIONS_VK;
    result = query(&windowContext, &functions.header);
    if (result != FFX_API_RETURN_OK || !functions.pOutQueuePresentKHR || !functions.pOutAcquireNextImageKHR || !functions.pOutGetSwapchainImagesKHR || !functions.pOutDestroySwapchainFFXAPI) {
        snprintf(w->message, sizeof w->message, "functions missing: %d", result);
        destroy(&windowContext, nullptr);
        windowContext = nullptr;
        return 1;
    }
    w->swapchain = (uint64_t) current;
    prepared = false;
    return 0;
}

extern "C" __declspec(dllexport) int candela_window_images(Call* c) {
    return functions.pOutGetSwapchainImagesKHR(device, (VkSwapchainKHR) c->swapchain, c->count, c->images);
}

extern "C" __declspec(dllexport) int candela_window_acquire(Call* c) {
    return functions.pOutAcquireNextImageKHR(device, (VkSwapchainKHR) c->swapchain, c->timeout, (VkSemaphore) c->semaphore, (VkFence) c->fence, c->index);
}

// Called with the finished world, before the hand and the menus are drawn over it.
extern "C" __declspec(dllexport) int candela_frame(View* v) {
    if (!windowContext) {
        return 0;
    }
    if (!frameContext || v->width != renderWidth || v->height != renderHeight || v->worldFormat != currentWorldFormat) {
        if (frameContext) {
            settings(false);
            auto idle = (PFN_vkDeviceWaitIdle) getDeviceProc(device, "vkDeviceWaitIdle");
            idle(device);
        }
        if (!makeFrames(v->width, v->height, v->worldFormat)) {
            frameContext = nullptr;
            return 1;
        }
        v->reset = 1;
    }
    frame++;
    world = resource(v->world, (VkFormat) v->worldFormat, v->fullWidth, v->fullHeight);
    ffxDispatchDescFrameGenerationPrepareV2 p = {};
    p.header.type = FFX_API_DISPATCH_DESC_TYPE_FRAMEGENERATION_PREPARE_V2;
    p.frameID = frame;
    p.commandList = (void*) v->commands;
    p.renderSize = { v->width, v->height };
    p.jitterOffset = { v->jitterX, v->jitterY };
    p.motionVectorScale = { 1.0f, 1.0f };
    p.frameTimeDelta = v->milliseconds;
    p.reset = v->reset != 0;
    p.cameraNear = FLT_MAX;
    p.cameraFar = 0.05f;
    p.cameraFovAngleVertical = v->fov;
    p.viewSpaceToMetersFactor = 1.0f;
    p.depth = resource(v->depth, VK_FORMAT_R32_SFLOAT, v->width, v->height);
    p.motionVectors = resource(v->motion, VK_FORMAT_R16G16_SFLOAT, v->width, v->height);
    memcpy(p.cameraPosition, v->position, sizeof p.cameraPosition);
    memcpy(p.cameraUp, v->up, sizeof p.cameraUp);
    memcpy(p.cameraRight, v->right, sizeof p.cameraRight);
    memcpy(p.cameraForward, v->forward, sizeof p.cameraForward);
    int result = settings(true);
    if (result == FFX_API_RETURN_OK) {
        result = dispatch(&frameContext, &p.header);
    }
    prepared = result == FFX_API_RETURN_OK;
    return result;
}

extern "C" __declspec(dllexport) int candela_window_present(Call* c) {
    // Loading screens and the like have no world to work with.
    if (frameContext && !prepared) {
        settings(false);
    }
    prepared = false;
    int result = functions.pOutQueuePresentKHR((VkQueue) c->queue, c->present);
    c->presents = functions.pOutGetLastPresentCountFFXAPI ? functions.pOutGetLastPresentCountFFXAPI(current) : 0;
    return result;
}
