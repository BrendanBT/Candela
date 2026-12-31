#pragma once

#pragma pack(push, 8)
struct Window {
    uint64_t instance, physicalDevice, device, getInstanceProc, getDeviceProc;
    const wchar_t* folder;
    const VkSwapchainCreateInfoKHR* info;
    uint32_t gameFamily, gameIndex, asyncFamily, asyncIndex, presentFamily, presentIndex, acquireFamily, acquireIndex;
    uint64_t swapchain;  // out
    char message[512];   // out
};

struct Call {
    uint64_t swapchain, timeout, semaphore, fence, queue;
    uint32_t* count;
    VkImage* images;
    uint32_t* index;
    const VkPresentInfoKHR* present;
    uint64_t presents;  // out: how many pictures the window has shown
    uint64_t failure;
};

struct View {
    uint64_t commands;
    uint64_t depth, motion, world;
    uint32_t width, height, fullWidth, fullHeight, worldFormat, reset;
    float jitterX, jitterY, milliseconds, fov;
    float position[3], up[3], right[3], forward[3];
    uint64_t depthView, motionView, worldView;
    float projection[16], inverse[16], previous[16], current[16];
};
#pragma pack(pop)

static_assert(sizeof(Window) == 608 && sizeof(Call) == 88 && sizeof(View) == 400);
