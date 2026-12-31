// NVIDIA frame generation on the game's graphics queue. Preserve the finished picture (including UI)
// before replacing the acquired image. For each remaining present acquire a fresh swapchain image.
// The driver meters the batch, so the render thread need not sleep between interpolated frames.
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <vulkan/vulkan.h>
#include <cfloat>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <vector>
#include "nvsdk_ngx_helpers_vk.h"
#include "nvsdk_ngx_helpers_dlssg_vk.h"
#include "frames.h"

namespace {
constexpr VkImageSubresourceRange color = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 };
constexpr auto general = VK_IMAGE_LAYOUT_GENERAL;
constexpr auto readOnly = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
constexpr auto present = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;

struct Image {
    VkImage image;
    VkImageView view;
    VkDeviceMemory memory;
};

// Command slots retire on GPU completion. Present semaphores instead retire on image reacquisition.
struct Slot {
    VkCommandBuffer commands;
    VkSemaphore acquired;
    VkFence done;
};

struct Generation {
    VkDevice device;
    VkSwapchainKHR window;
    VkExtent2D size;
    VkFormat format;
    uint32_t multiplier;
    VkCommandPool pool;
    Slot slots[16];
    unsigned next;
    std::vector<VkImage> images;
    std::vector<VkSemaphore> ready;
    Image real, interpolated;
    NVSDK_NGX_Handle* handle;
    NVSDK_NGX_Parameter* parameters;
    View view;
    bool prepared, history;
    uint64_t shown;
} g;

bool allocate(Image& out, VkPhysicalDevice physical) {
    VkImageCreateInfo info = { VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO };
    info.imageType = VK_IMAGE_TYPE_2D;
    info.format = g.format;
    info.extent = { g.size.width, g.size.height, 1 };
    info.mipLevels = info.arrayLayers = 1;
    info.samples = VK_SAMPLE_COUNT_1_BIT;
    info.usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
    if (vkCreateImage(g.device, &info, nullptr, &out.image)) return false;
    VkMemoryRequirements needs;
    vkGetImageMemoryRequirements(g.device, out.image, &needs);
    VkPhysicalDeviceMemoryProperties memory;
    vkGetPhysicalDeviceMemoryProperties(physical, &memory);
    uint32_t type = 0;
    while (type < memory.memoryTypeCount && !((needs.memoryTypeBits >> type & 1) && (memory.memoryTypes[type].propertyFlags & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT))) {
        type++;
    }
    VkMemoryAllocateInfo alloc = { VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, nullptr, needs.size, type };
    if (type == memory.memoryTypeCount || vkAllocateMemory(g.device, &alloc, nullptr, &out.memory)
        || vkBindImageMemory(g.device, out.image, out.memory, 0)) return false;
    VkImageViewCreateInfo view = { VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO };
    view.image = out.image;
    view.viewType = VK_IMAGE_VIEW_TYPE_2D;
    view.format = info.format;
    view.subresourceRange = color;
    return vkCreateImageView(g.device, &view, nullptr, &out.view) == VK_SUCCESS;
}

bool initialize(Window* w) {
    auto physical = (VkPhysicalDevice) w->physicalDevice;
    g.device = (VkDevice) w->device;
    g.multiplier = w->gameIndex; // Unused queue index in this path.
    auto info = *w->info;
    g.size = info.imageExtent;
    g.format = info.imageFormat;
    VkSurfaceCapabilitiesKHR caps;
    if (vkGetPhysicalDeviceSurfaceCapabilitiesKHR(physical, info.surface, &caps)
        || !(caps.supportedUsageFlags & VK_IMAGE_USAGE_TRANSFER_SRC_BIT)
        || g.multiplier < 2 || g.multiplier > 8) return false;
    info.imageUsage |= VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
    if (NVSDK_NGX_FAILED(NVSDK_NGX_VULKAN_AllocateParameters(&g.parameters))
        || !allocate(g.real, physical) || !allocate(g.interpolated, physical)) return false;
    VkCommandPoolCreateInfo pool = { VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO };
    pool.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    pool.queueFamilyIndex = w->gameFamily;
    if (vkCreateCommandPool(g.device, &pool, nullptr, &g.pool)) return false;
    VkCommandBufferAllocateInfo alloc = { VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO };
    alloc.commandPool = g.pool;
    alloc.commandBufferCount = 1;
    alloc.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
    VkFenceCreateInfo fence = { VK_STRUCTURE_TYPE_FENCE_CREATE_INFO };
    fence.flags = VK_FENCE_CREATE_SIGNALED_BIT;
    VkSemaphoreCreateInfo semaphore = { VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO };
    for (Slot& slot : g.slots) {
        if (vkAllocateCommandBuffers(g.device, &alloc, &slot.commands)
            || vkCreateFence(g.device, &fence, nullptr, &slot.done)
            || vkCreateSemaphore(g.device, &semaphore, nullptr, &slot.acquired)) return false;
    }
    if (vkCreateSwapchainKHR(g.device, &info, nullptr, &g.window)) return false;
    uint32_t count = 0;
    if (vkGetSwapchainImagesKHR(g.device, g.window, &count, nullptr) || !count) return false;
    g.images.resize(count);
    g.ready.resize(count);
    if (vkGetSwapchainImagesKHR(g.device, g.window, &count, g.images.data())) return false;
    for (auto& ready : g.ready) {
        if (vkCreateSemaphore(g.device, &semaphore, nullptr, &ready)) return false;
    }
    return true;
}

void transition(VkCommandBuffer cmd, VkImage image, VkImageLayout from, VkImageLayout to) {
    VkImageMemoryBarrier b = { VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER };
    b.srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT;
    b.dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;
    b.oldLayout = from;
    b.newLayout = to;
    b.srcQueueFamilyIndex = b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.image = image;
    b.subresourceRange = color;
    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, nullptr, 0, nullptr, 1, &b);
}

void copy(VkCommandBuffer cmd, VkImage src, VkImage dst) {
    VkImageCopy region = {};
    region.srcSubresource = region.dstSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 };
    region.extent = { g.size.width, g.size.height, 1 };
    vkCmdCopyImage(cmd, src, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, dst, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &region);
}

NVSDK_NGX_Result evaluate(VkCommandBuffer cmd, uint32_t index) {
    const View& v = g.view;
    if (!g.handle) {
        NVSDK_NGX_DLSSG_Create_Params create = { g.size.width, g.size.height, (unsigned) g.format, v.width, v.height, true };
        g.parameters->Set(NVSDK_NGX_DLSSG_Parameter_DynamicResolution, 1u);
        g.parameters->Set(NVSDK_NGX_DLSSG_Parameter_InternalWidth, v.width);
        g.parameters->Set(NVSDK_NGX_DLSSG_Parameter_InternalHeight, v.height);
        auto result = NGX_VK_CREATE_DLSSG(cmd, 1, 1, &g.handle, g.parameters, &create);
        if (NVSDK_NGX_FAILED(result)) return result;
    }
    auto real = NVSDK_NGX_Create_ImageView_Resource_VK(g.real.view, g.real.image, color, g.format, v.fullWidth, v.fullHeight, false);
    auto out = NVSDK_NGX_Create_ImageView_Resource_VK(g.interpolated.view, g.interpolated.image, color, g.format, v.fullWidth, v.fullHeight, true);
    auto depth = NVSDK_NGX_Create_ImageView_Resource_VK((VkImageView) v.depthView, (VkImage) v.depth, color, VK_FORMAT_R32_SFLOAT, v.width, v.height, false);
    auto mv = NVSDK_NGX_Create_ImageView_Resource_VK((VkImageView) v.motionView, (VkImage) v.motion, color, VK_FORMAT_R16G16_SFLOAT, v.width, v.height, false);
    auto hudless = NVSDK_NGX_Create_ImageView_Resource_VK((VkImageView) v.worldView, (VkImage) v.world, color, (VkFormat) v.worldFormat, v.fullWidth, v.fullHeight, false);
    NVSDK_NGX_VK_DLSSG_Eval_Params inputs = {};
    inputs.pBackbuffer = &real;
    inputs.pOutputInterpFrame = &out;
    inputs.pDepth = &depth;
    inputs.pMVecs = &mv;
    inputs.pHudless = &hudless;
    NVSDK_NGX_DLSSG_Opt_Eval_Params p = {};
    p.multiFrameCount = g.multiplier - 1;
    p.multiFrameIndex = index;
    p.reset = !g.history || v.reset;
    p.depthInverted = p.cameraMotionIncluded = true;
    p.cameraNear = 0.05f;
    p.cameraFar = FLT_MAX;
    p.cameraAspectRatio = (float) v.fullWidth / v.fullHeight;
    p.cameraFOV = v.fov;
    p.jitterOffset[0] = v.jitterX;
    p.jitterOffset[1] = v.jitterY;
    p.mvecScale[0] = 1.0f / v.width;
    p.mvecScale[1] = 1.0f / v.height;
    p.motionVectorsInvalidValue = -FLT_MAX;
    p.mvecsSubrectSize = p.depthSubrectSize = { v.width, v.height };
    p.backbufferSubrectSize = p.hudLessSubrectSize = p.outputInterpSubrectSize = { v.fullWidth, v.fullHeight };
    memcpy(p.cameraPos, v.position, sizeof v.position);
    memcpy(p.cameraRight, v.right, sizeof v.right);
    memcpy(p.cameraUp, v.up, sizeof v.up);
    memcpy(p.cameraFwd, v.forward, sizeof v.forward);
    memcpy(p.cameraViewToClip, v.projection, sizeof v.projection);
    memcpy(p.clipToCameraView, v.inverse, sizeof v.inverse);
    memcpy(p.clipToPrevClip, v.previous, sizeof v.previous);
    memcpy(p.prevClipToClip, v.current, sizeof v.current);
    for (int i = 0; i < 4; i++) p.clipToLensClip[i][i] = 1.0f;
    for (auto image : { v.depth, v.motion, v.world }) transition(cmd, (VkImage) image, general, readOnly);
    transition(cmd, g.interpolated.image, VK_IMAGE_LAYOUT_UNDEFINED, general);
    auto result = NGX_VK_EVALUATE_DLSSG(cmd, g.handle, g.parameters, &inputs, &p);
    for (auto image : { v.depth, v.motion, v.world }) transition(cmd, (VkImage) image, readOnly, general);
    return result;
}

// A single real frame is presented after a history reset. Feed the entire pair to NGX to prime it.
VkResult batch(Call* c) {
    auto queue = (VkQueue) c->queue;
    const auto& info = *c->present;
    uint32_t index = *info.pImageIndices;
    VkResult status = VK_SUCCESS;
    bool prime = !g.history || g.view.reset;
    uint32_t count = prime ? 1 : g.multiplier;
    for (uint32_t i = 0; i < count; i++) {
        Slot& slot = g.slots[g.next++ % 16];
        VkResult r = vkWaitForFences(g.device, 1, &slot.done, VK_TRUE, UINT64_MAX);
        if (r) return r;
        if (i) {
            r = vkAcquireNextImageKHR(g.device, g.window, UINT64_MAX, slot.acquired, VK_NULL_HANDLE, &index);
            if (r == VK_SUBOPTIMAL_KHR) status = r;
            else if (r) return r;
        }
        VkImage back = g.images[index];
        auto cmd = slot.commands;
        VkCommandBufferBeginInfo begin = { VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO };
        begin.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        if ((r = vkBeginCommandBuffer(cmd, &begin))) return r;
        if (i == 0) {
            transition(cmd, back, present, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
            transition(cmd, g.real.image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
            copy(cmd, back, g.real.image);
            transition(cmd, g.real.image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, readOnly);
        }
        if (i + 1 < g.multiplier) {
            uint32_t end = prime ? g.multiplier - 1 : i + 1;
            for (uint32_t j = i + 1; j <= end; j++) {
                auto result = evaluate(cmd, j);
                if (NVSDK_NGX_FAILED(result)) {
                    c->failure = (uint32_t) result;
                    count = i + 1; // Finish with the saved real frame, then let Java switch back.
                    break;
                }
            }
        }
        bool last = i + 1 == count;
        VkImage src = last ? g.real.image : g.interpolated.image;
        transition(cmd, src, last ? readOnly : general, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
        transition(cmd, back, i ? VK_IMAGE_LAYOUT_UNDEFINED : VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
        copy(cmd, src, back);
        transition(cmd, back, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, present);
        if ((r = vkEndCommandBuffer(cmd))) return r;
        VkPipelineStageFlags wait = VK_PIPELINE_STAGE_ALL_COMMANDS_BIT;
        VkSubmitInfo submit = { VK_STRUCTURE_TYPE_SUBMIT_INFO };
        submit.waitSemaphoreCount = submit.commandBufferCount = submit.signalSemaphoreCount = 1;
        submit.pWaitSemaphores = i ? &slot.acquired : info.pWaitSemaphores;
        submit.pWaitDstStageMask = &wait;
        submit.pCommandBuffers = &cmd;
        submit.pSignalSemaphores = &g.ready[index];
        if ((r = vkResetFences(g.device, 1, &slot.done))) return r;
        if ((r = vkQueueSubmit(queue, 1, &submit, slot.done))) return r;

        VkSetPresentConfigNV meter = { VK_STRUCTURE_TYPE_SET_PRESENT_CONFIG_NV };
        meter.numFramesPerBatch = count;
        VkPresentInfoKHR picture = info;
        picture.pWaitSemaphores = &g.ready[index];
        picture.pImageIndices = &index;
        // Only the real frame carries the simulation's present ID.
        if (!last) picture.pNext = i == 0 ? &meter : nullptr;
        r = vkQueuePresentKHR(queue, &picture);
        if (r == VK_SUBOPTIMAL_KHR) status = r;
        else if (r) return r;
        g.shown++;
    }
    g.history = !c->failure;
    return status;
}
} // namespace

extern "C" __declspec(dllexport) int candela_dlssg_close(void*) {
    if (!g.device) return 0;
    vkDeviceWaitIdle(g.device);
    if (g.handle) NVSDK_NGX_VULKAN_ReleaseFeature(g.handle);
    if (g.parameters) NVSDK_NGX_VULKAN_DestroyParameters(g.parameters);
    for (Slot& slot : g.slots) {
        vkDestroyFence(g.device, slot.done, nullptr);
        vkDestroySemaphore(g.device, slot.acquired, nullptr);
    }
    for (auto ready : g.ready) vkDestroySemaphore(g.device, ready, nullptr);
    for (Image image : { g.real, g.interpolated }) {
        vkDestroyImageView(g.device, image.view, nullptr);
        vkDestroyImage(g.device, image.image, nullptr);
        vkFreeMemory(g.device, image.memory, nullptr);
    }
    vkDestroyCommandPool(g.device, g.pool, nullptr);
    vkDestroySwapchainKHR(g.device, g.window, nullptr);
    g = {};
    return 0;
}

extern "C" __declspec(dllexport) int candela_dlssg_open(Window* w) {
    if (!initialize(w)) {
        candela_dlssg_close(nullptr);
        snprintf(w->message, sizeof w->message, "could not create the DLSS-G swapchain or interpolation resources");
        return 1;
    }
    w->swapchain = (uint64_t) g.window;
    return 0;
}

extern "C" __declspec(dllexport) int candela_dlssg_frame(View* v) {
    g.view = *v;
    g.prepared = v->fullWidth == g.size.width && v->fullHeight == g.size.height;
    return 0;
}

extern "C" __declspec(dllexport) int candela_dlssg_present(Call* c) {
    VkResult result;
    if (g.prepared && c->present->swapchainCount == 1 && c->present->waitSemaphoreCount == 1) {
        result = batch(c);
    } else {
        g.history = false;
        result = vkQueuePresentKHR((VkQueue) c->queue, c->present);
        if (result == VK_SUCCESS || result == VK_SUBOPTIMAL_KHR) g.shown++;
    }
    g.prepared = false;
    c->presents = g.shown;
    return result;
}
