package dev.candela.rt;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuBuffer;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuSampler;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTexture;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTextureView;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.util.vma.VmaAllocatorCreateInfo;
import org.lwjgl.util.vma.VmaVulkanFunctions;
import org.lwjgl.vulkan.KHRAccelerationStructure;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkBufferDeviceAddressInfo;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
import org.lwjgl.vulkan.VkDescriptorImageInfo;
import org.lwjgl.vulkan.VkDescriptorPoolCreateInfo;
import org.lwjgl.vulkan.VkDescriptorPoolSize;
import org.lwjgl.vulkan.VkDescriptorSetAllocateInfo;
import org.lwjgl.vulkan.VkDescriptorSetLayoutBinding;
import org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkImageCopy;
import org.lwjgl.vulkan.VkImageCreateInfo;
import org.lwjgl.vulkan.VkImageMemoryBarrier;
import org.lwjgl.vulkan.VkImageViewCreateInfo;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;
import org.lwjgl.vulkan.VkShaderModuleCreateInfo;
import org.lwjgl.vulkan.VkWriteDescriptorSet;
import org.lwjgl.vulkan.VkWriteDescriptorSetAccelerationStructureKHR;

/**
 * The few pieces of raw Vulkan that compute passes need and the game's own renderer has no words for. Device addresses and
 * acceleration structures are only asked for when the ray tracing features are on.
 */
public final class Vk {
	/** The game finishes a frame before starting the second one after it, so three of everything per frame is enough. */
	public static final int FRAMES = 3;
	private static final Pattern INCLUDE = Pattern.compile("#include <candela:(.+?)>");
	private static final Pattern SAMPLER = Pattern.compile("uniform sampler2D (\\w+);");

	public record Buffer(long handle, long allocation, long address, long size, @Nullable ByteBuffer mapped) {
	}

	public record Image(long handle, long allocation, long view, int width, int height) {
	}

	public record Pipeline(long handle, long layout, long setLayout) {
	}

	final VulkanDevice device;
	final VkDevice vk;
	private final long[] pools = new long[FRAMES];
	/** The game's own allocator does not allow buffers with a device address. */
	private final long vma;
	private int frame;
	private final boolean rays;

	/** {@code rays}: the device has buffer addresses and acceleration structures. */
	public Vk(VulkanDevice device, boolean rays) {
		this.rays = rays;
		this.device = device;
		this.vk = device.vkDevice();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			PointerBuffer allocator = stack.callocPointer(1);
			check(Vma.vmaCreateAllocator(VmaAllocatorCreateInfo.calloc(stack).flags(rays ? Vma.VMA_ALLOCATOR_CREATE_BUFFER_DEVICE_ADDRESS_BIT : 0)
				.instance(this.vk.getPhysicalDevice().getInstance()).vulkanApiVersion(VK12.VK_API_VERSION_1_2).device(this.vk).physicalDevice(this.vk.getPhysicalDevice())
				.pVulkanFunctions(VmaVulkanFunctions.calloc(stack).set(this.vk.getPhysicalDevice().getInstance(), this.vk)), allocator), "allocator");
			this.vma = allocator.get(0);
			VkDescriptorPoolSize.Buffer sizes = VkDescriptorPoolSize.calloc(rays ? 5 : 4, stack);
			sizes.get(0).type(VK12.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).descriptorCount(64);
			sizes.get(1).type(VK12.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER).descriptorCount(64);
			sizes.get(2).type(VK12.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(256);
			sizes.get(3).type(VK12.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(256);
			if (rays) sizes.get(4).type(KHRAccelerationStructure.VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR).descriptorCount(16);
			LongBuffer out = stack.callocLong(1);
			for (int i = 0; i < FRAMES; i++) {
				check(VK12.vkCreateDescriptorPool(this.vk, VkDescriptorPoolCreateInfo.calloc(stack).sType$Default().maxSets(32).pPoolSizes(sizes), null, out), "descriptor pool");
				this.pools[i] = out.get(0);
			}
		}
	}

	public static void check(int result, String what) {
		if (result != VK12.VK_SUCCESS) {
			throw new IllegalStateException("Vulkan error " + result + " while creating " + what);
		}
	}

	public VulkanCommandEncoder encoder() {
		return this.device.createCommandEncoder();
	}

	/** Moves on to the next frame's descriptors. Returns which of the {@link #FRAMES} it is. */
	public int nextFrame() {
		this.frame = (this.frame + 1) % FRAMES;
		check(VK12.vkResetDescriptorPool(this.vk, this.pools[this.frame], 0), "descriptors");
		return this.frame;
	}

	public Buffer buffer(long size, int usage, boolean fromCpu) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			LongBuffer handle = stack.callocLong(1);
			PointerBuffer allocation = stack.callocPointer(1);
			VmaAllocationInfo info = VmaAllocationInfo.calloc(stack);
			VmaAllocationCreateInfo create = VmaAllocationCreateInfo.calloc(stack).usage(fromCpu ? Vma.VMA_MEMORY_USAGE_AUTO : Vma.VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE)
				.flags(fromCpu ? Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT | Vma.VMA_ALLOCATION_CREATE_MAPPED_BIT : 0);
			if (fromCpu) {
				create.requiredFlags(VK12.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK12.VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
			}
			check(Vma.vmaCreateBuffer(this.vma, VkBufferCreateInfo.calloc(stack).sType$Default().size(Math.max(size, 16))
				.usage(usage | (this.rays ? VK12.VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT : 0)), create, handle, allocation, info), "buffer");
			long address = !this.rays ? 0L : VK12.vkGetBufferDeviceAddress(this.vk, VkBufferDeviceAddressInfo.calloc(stack).sType$Default().buffer(handle.get(0)));
			return new Buffer(handle.get(0), allocation.get(0), address, size, fromCpu ? MemoryUtil.memByteBuffer(info.pMappedData(), (int) Math.max(size, 16)) : null);
		}
	}

	/** Frees it once the frames that may still use it are done. */
	public void free(@Nullable Buffer buffer) {
		if (buffer != null) {
			this.encoder().queueForDestroy(() -> Vma.vmaDestroyBuffer(this.vma, buffer.handle, buffer.allocation));
		}
	}

	public Image image(VkCommandBuffer commands, int width, int height, int format) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkImageCreateInfo create = VkImageCreateInfo.calloc(stack).sType$Default().imageType(VK12.VK_IMAGE_TYPE_2D).format(format).mipLevels(1).arrayLayers(1)
				.samples(VK12.VK_SAMPLE_COUNT_1_BIT).tiling(VK12.VK_IMAGE_TILING_OPTIMAL).initialLayout(VK12.VK_IMAGE_LAYOUT_UNDEFINED)
				.usage(VK12.VK_IMAGE_USAGE_STORAGE_BIT | VK12.VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK12.VK_IMAGE_USAGE_TRANSFER_DST_BIT);
			create.extent().set(width, height, 1);
			LongBuffer handle = stack.callocLong(1);
			PointerBuffer allocation = stack.callocPointer(1);
			check(Vma.vmaCreateImage(this.vma, create, VmaAllocationCreateInfo.calloc(stack).usage(Vma.VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE), handle, allocation, null), "image");
			VkImageViewCreateInfo view = VkImageViewCreateInfo.calloc(stack).sType$Default().image(handle.get(0)).viewType(VK12.VK_IMAGE_VIEW_TYPE_2D).format(format);
			view.subresourceRange().aspectMask(VK12.VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
			LongBuffer viewHandle = stack.callocLong(1);
			check(VK12.vkCreateImageView(this.vk, view, null, viewHandle), "image view");
			VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack).sType$Default().oldLayout(VK12.VK_IMAGE_LAYOUT_UNDEFINED).newLayout(VK12.VK_IMAGE_LAYOUT_GENERAL)
				.dstAccessMask(VK12.VK_ACCESS_MEMORY_READ_BIT | VK12.VK_ACCESS_MEMORY_WRITE_BIT).srcQueueFamilyIndex(-1).dstQueueFamilyIndex(-1).image(handle.get(0));
			barrier.subresourceRange().aspectMask(VK12.VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
			VK12.vkCmdPipelineBarrier(commands, VK12.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK12.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, null, null, barrier);
			org.lwjgl.vulkan.VkImageSubresourceRange all = org.lwjgl.vulkan.VkImageSubresourceRange.calloc(stack).aspectMask(VK12.VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
			VK12.vkCmdClearColorImage(commands, handle.get(0), VK12.VK_IMAGE_LAYOUT_GENERAL, org.lwjgl.vulkan.VkClearColorValue.calloc(stack), all);
			return new Image(handle.get(0), allocation.get(0), viewHandle.get(0), width, height);
		}
	}

	public void free(@Nullable Image image) {
		if (image != null) {
			this.encoder().queueForDestroy(() -> {
				VK12.vkDestroyImageView(this.vk, image.view, null);
				Vma.vmaDestroyImage(this.vma, image.handle, image.allocation);
			});
		}
	}

	public void copy(VkCommandBuffer commands, Image from, GpuTexture to) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkImageCopy.Buffer region = VkImageCopy.calloc(1, stack);
			region.srcSubresource().aspectMask(VK12.VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
			region.dstSubresource().aspectMask(VK12.VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
			region.extent().set(from.width, from.height, 1);
			VK12.vkCmdCopyImage(commands, from.handle, VK12.VK_IMAGE_LAYOUT_GENERAL, ((VulkanGpuTexture) to).vkImage(), VK12.VK_IMAGE_LAYOUT_GENERAL, region);
		}
	}

	public void copy(VkCommandBuffer commands, Buffer from, Buffer to) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VK12.vkCmdCopyBuffer(commands, from.handle, to.handle, org.lwjgl.vulkan.VkBufferCopy.calloc(1, stack).size(Math.min(from.size, to.size)));
		}
	}

	/** Everything before is finished and visible to everything after. */
	public static void barrier(VkCommandBuffer commands) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VulkanCommandEncoder.memoryBarrier(commands, stack);
		}
	}

	/** {@code bindings} are descriptor types; samplers are found by name, in the order given in {@code samplers}, after them. */
	public Pipeline pipeline(String shader, int[] bindings, List<String> samplers, List<String> defines, int pushBytes) {
		ByteBuffer code = compile(shader, bindings.length, samplers, defines);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			LongBuffer out = stack.callocLong(1);
			VkDescriptorSetLayoutBinding.Buffer slots = VkDescriptorSetLayoutBinding.calloc(bindings.length + samplers.size(), stack);
			for (int i = 0; i < slots.capacity(); i++) {
				slots.get(i).binding(i).descriptorCount(1).stageFlags(VK12.VK_SHADER_STAGE_COMPUTE_BIT)
					.descriptorType(i < bindings.length ? bindings[i] : VK12.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER);
			}
			check(VK12.vkCreateDescriptorSetLayout(this.vk, VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default().pBindings(slots), null, out), "descriptor layout");
			long setLayout = out.get(0);
			VkPipelineLayoutCreateInfo layoutInfo = VkPipelineLayoutCreateInfo.calloc(stack).sType$Default().pSetLayouts(stack.longs(setLayout));
			if (pushBytes > 0) {
				layoutInfo.pPushConstantRanges(VkPushConstantRange.calloc(1, stack).stageFlags(VK12.VK_SHADER_STAGE_COMPUTE_BIT).size(pushBytes));
			}
			check(VK12.vkCreatePipelineLayout(this.vk, layoutInfo, null, out), "pipeline layout");
			long layout = out.get(0);
			check(VK12.vkCreateShaderModule(this.vk, VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(code), null, out), "shader " + shader);
			long module = out.get(0);
			VkComputePipelineCreateInfo.Buffer create = VkComputePipelineCreateInfo.calloc(1, stack).sType$Default().layout(layout);
			create.stage().sType$Default().stage(VK12.VK_SHADER_STAGE_COMPUTE_BIT).module(module).pName(stack.UTF8("main"));
			check(VK12.vkCreateComputePipelines(this.vk, 0L, create, null, out), "pipeline " + shader);
			VK12.vkDestroyShaderModule(this.vk, module, null);
			return new Pipeline(out.get(0), layout, setLayout);
		} finally {
			MemoryUtil.memFree(code);
		}
	}

	public void free(@Nullable Pipeline pipeline) {
		if (pipeline != null) {
			this.encoder().queueForDestroy(() -> {
				VK12.vkDestroyPipeline(this.vk, pipeline.handle, null);
				VK12.vkDestroyPipelineLayout(this.vk, pipeline.layout, null);
				VK12.vkDestroyDescriptorSetLayout(this.vk, pipeline.setLayout, null);
			});
		}
	}

	private static String source(String path, Set<String> included) {
		try (InputStream in = Vk.class.getResourceAsStream("/assets/candela/shaders/" + path)) {
			if (in == null) {
				throw new IllegalStateException("Missing shader " + path);
			}
			Matcher includes = INCLUDE.matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8));
			return includes.replaceAll(match -> included.add(match.group(1)) ? Matcher.quoteReplacement(source("include/" + match.group(1), included)) : "");
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	private static ByteBuffer compile(String shader, int firstSampler, List<String> samplers, List<String> defines) {
		// The shared includes leave bindings to the game. Here they have to be spelled out.
		String code = source((shader.indexOf('/') < 0 ? "rt/" : "") + shader + ".comp", new HashSet<>());
		code = SAMPLER.matcher(code).replaceAll(match -> {
			int index = samplers.indexOf(match.group(1));
			// The physical sky's include is compiled out without its define, but is still in the text.
			if (index < 0 && (match.group(1).equals("SkySampler") || match.group(1).equals("SkyAmbSampler")) && !defines.contains("CANDELA_SKY")) {
				return match.group();
			}
			if (index < 0) {
				throw new IllegalStateException(shader + " uses " + match.group(1) + " without a binding");
			}
			return "layout(set = 0, binding = " + (firstSampler + index) + ") uniform sampler2D " + match.group(1) + ";";
		}).replace("layout(std140) uniform Lighting", "layout(std140, set = 0, binding = 0) uniform Lighting")
			.replace("layout(std140) uniform LocalWind", "layout(std140, set = 0, binding = 1) uniform LocalWind")
			// The cloud shade block takes the last of the given bindings.
			.replace("layout(std140) uniform CloudShade", "layout(std140, set = 0, binding = " + (firstSampler - 1) + ") uniform CloudShade");
		long compiler = Shaderc.shaderc_compiler_initialize();
		long options = Shaderc.shaderc_compile_options_initialize();
		try {
			Shaderc.shaderc_compile_options_set_target_env(options, Shaderc.shaderc_target_env_vulkan, Shaderc.shaderc_env_version_vulkan_1_2);
			Shaderc.shaderc_compile_options_set_optimization_level(options, Shaderc.shaderc_optimization_level_performance);
			Shaderc.shaderc_compile_options_add_macro_definition(options, "RENDERPEARL_DEPTH_IS_ZERO_TO_ONE", "");
			for (String define : defines) {
				Shaderc.shaderc_compile_options_add_macro_definition(options, define, "");
			}
			// The source is too long for the thread's small stack.
			ByteBuffer text = MemoryUtil.memUTF8(code, false), name = MemoryUtil.memUTF8(shader), main = MemoryUtil.memUTF8("main");
			long result = Shaderc.shaderc_compile_into_spv(compiler, text, Shaderc.shaderc_compute_shader, name, main, options);
			MemoryUtil.memFree(text);
			MemoryUtil.memFree(name);
			MemoryUtil.memFree(main);
			try {
				if (Shaderc.shaderc_result_get_compilation_status(result) != Shaderc.shaderc_compilation_status_success) {
					throw new IllegalStateException("Shader " + shader + ": " + Shaderc.shaderc_result_get_error_message(result));
				}
				ByteBuffer spirv = Shaderc.shaderc_result_get_bytes(result);
				ByteBuffer copy = MemoryUtil.memAlloc(spirv.remaining());
				copy.put(spirv).flip();
				return copy;
			} finally {
				Shaderc.shaderc_result_release(result);
			}
		} finally {
			Shaderc.shaderc_compile_options_release(options);
			Shaderc.shaderc_compiler_release(compiler);
		}
	}

	/** Fills one descriptor set. Call in binding order. */
	public final class Bindings implements AutoCloseable {
		private final MemoryStack stack = MemoryStack.stackPush();
		private final VkWriteDescriptorSet.Buffer writes;
		private final Pipeline pipeline;
		private final long set;
		private int count;

		public Bindings(Pipeline pipeline, int total) {
			this.pipeline = pipeline;
			LongBuffer out = this.stack.callocLong(1);
			check(VK12.vkAllocateDescriptorSets(Vk.this.vk, VkDescriptorSetAllocateInfo.calloc(this.stack).sType$Default()
				.descriptorPool(Vk.this.pools[Vk.this.frame]).pSetLayouts(this.stack.longs(pipeline.setLayout)), out), "descriptor set");
			this.set = out.get(0);
			this.writes = VkWriteDescriptorSet.calloc(total, this.stack);
		}

		private VkWriteDescriptorSet next(int type) {
			int binding = this.count++;
			return this.writes.get(binding).sType$Default().dstSet(this.set).dstBinding(binding).descriptorCount(1).descriptorType(type);
		}

		public Bindings uniform(GpuBuffer buffer) {
			return this.uniform(((VulkanGpuBuffer) buffer).vkBuffer());
		}

		public Bindings uniform(long buffer) {
			this.next(VK12.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).pBufferInfo(VkDescriptorBufferInfo.calloc(1, this.stack).buffer(buffer).range(VK12.VK_WHOLE_SIZE));
			return this;
		}

		public Bindings storage(Buffer buffer) {
			this.next(VK12.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER).pBufferInfo(VkDescriptorBufferInfo.calloc(1, this.stack).buffer(buffer.handle).range(VK12.VK_WHOLE_SIZE));
			return this;
		}

		public Bindings scene(long structure) {
			this.next(KHRAccelerationStructure.VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR)
				.pNext(VkWriteDescriptorSetAccelerationStructureKHR.calloc(this.stack).sType$Default().pAccelerationStructures(this.stack.longs(structure)));
			return this;
		}

		public Bindings image(Image image) {
			this.next(VK12.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).pImageInfo(VkDescriptorImageInfo.calloc(1, this.stack).imageView(image.view).imageLayout(VK12.VK_IMAGE_LAYOUT_GENERAL));
			return this;
		}

		public Bindings texture(GpuTextureView view, GpuSampler sampler) {
			this.next(VK12.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).pImageInfo(VkDescriptorImageInfo.calloc(1, this.stack)
				.sampler(((VulkanGpuSampler) sampler).vkSampler()).imageView(((VulkanGpuTextureView) view).vkImageView()).imageLayout(VK12.VK_IMAGE_LAYOUT_GENERAL));
			return this;
		}

		public void dispatch(VkCommandBuffer commands, int width, int height, int... push) {
			if (this.count != this.writes.capacity()) {
				throw new IllegalStateException("Bound " + this.count + " of " + this.writes.capacity());
			}
			VK12.vkUpdateDescriptorSets(Vk.this.vk, this.writes, null);
			this.again(commands, width, height, push);
		}

		/** The same set once more, after {@link #dispatch}. */
		public void again(VkCommandBuffer commands, int width, int height, int... push) {
			VK12.vkCmdBindPipeline(commands, VK12.VK_PIPELINE_BIND_POINT_COMPUTE, this.pipeline.handle);
			VK12.vkCmdBindDescriptorSets(commands, VK12.VK_PIPELINE_BIND_POINT_COMPUTE, this.pipeline.layout, 0, this.stack.longs(this.set), null);
			if (push.length > 0) {
				VK12.vkCmdPushConstants(commands, this.pipeline.layout, VK12.VK_SHADER_STAGE_COMPUTE_BIT, 0, push);
			}
			VK12.vkCmdDispatch(commands, (width + 7) / 8, (height + 7) / 8, 1);
			barrier(commands);
		}

		@Override
		public void close() {
			this.stack.pop();
		}
	}
}
