package dev.candela.gpu;

import com.mojang.renderpearl.backend.vulkan.VulkanFeatureSets;
import com.mojang.renderpearl.backend.vulkan.init.FeatureSet;
import com.mojang.renderpearl.backend.vulkan.init.VulkanFeature;
import com.mojang.renderpearl.backend.vulkan.init.VulkanPNextStruct;
import java.util.List;
import java.util.Set;
import org.lwjgl.vulkan.VkPhysicalDevicePresentIdFeaturesKHR;
import org.lwjgl.vulkan.VkPhysicalDevicePresentMeteringFeaturesNV;
import org.lwjgl.vulkan.VkPhysicalDeviceMutableDescriptorTypeFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceShaderIntegerDotProductFeatures;
import org.lwjgl.vulkan.VkPhysicalDeviceSubgroupSizeControlFeatures;

/** What DLSS, FSR and XeSS want the device to be created with, as they report it themselves (candela_requirements in native/bridge.cpp). */
public final class UpscalerFeatures {
	private static final VulkanFeature DOT_PRODUCT = new VulkanFeature(new VulkanPNextStruct(VkPhysicalDeviceShaderIntegerDotProductFeatures.class), "shaderIntegerDotProduct");
	private static final VulkanFeature INT8 = new VulkanFeature(VulkanFeatureSets.VK12_FEATURES_STRUCT, "shaderInt8");
	private static final VulkanFeature WRITE_ANY = new VulkanFeature(VulkanFeatureSets.VK10_FEATURES_STRUCT, "shaderStorageImageWriteWithoutFormat");

	/** Each is optional and only enabled where all of it is supported. */
	public static final List<FeatureSet> ALL = List.of(
		new FeatureSet("Candela low latency", Set.of("VK_NV_low_latency2", "VK_KHR_present_id"),
			Set.of(new VulkanFeature(new VulkanPNextStruct(VkPhysicalDevicePresentIdFeaturesKHR.class), "presentId"),
				new VulkanFeature(VulkanFeatureSets.VK12_FEATURES_STRUCT, "timelineSemaphore"))),
		new FeatureSet("Candela present metering", Set.of("VK_NV_present_metering"),
			Set.of(new VulkanFeature(new VulkanPNextStruct(VkPhysicalDevicePresentMeteringFeaturesNV.class), "presentMetering"))),
		new FeatureSet("Candela DLSS", Set.of("VK_NVX_binary_import", "VK_NVX_image_view_handle", "VK_KHR_push_descriptor", "VK_KHR_buffer_device_address"),
			Set.of(new VulkanFeature(VulkanFeatureSets.VK12_FEATURES_STRUCT, "bufferDeviceAddress"))),
		new FeatureSet("Candela XeSS", Set.of("VK_EXT_mutable_descriptor_type", "VK_KHR_shader_integer_dot_product"),
			Set.of(new VulkanFeature(new VulkanPNextStruct(VkPhysicalDeviceMutableDescriptorTypeFeaturesEXT.class), "mutableDescriptorType"), DOT_PRODUCT, INT8, WRITE_ANY,
				new VulkanFeature(VulkanFeatureSets.VK12_FEATURES_STRUCT, "scalarBlockLayout"))),
		new FeatureSet("Candela FSR", Set.of("VK_KHR_shader_integer_dot_product", "VK_EXT_subgroup_size_control"),
			Set.of(DOT_PRODUCT, INT8, WRITE_ANY, new VulkanFeature(VulkanFeatureSets.VK12_FEATURES_STRUCT, "shaderFloat16"),
				new VulkanFeature(VulkanFeatureSets.VK10_FEATURES_STRUCT, "shaderInt16"), new VulkanFeature(VulkanFeatureSets.VK10_FEATURES_STRUCT, "shaderStorageImageReadWithoutFormat"),
				new VulkanFeature(VulkanFeatureSets.VK11_FEATURES_STRUCT, "storageBuffer16BitAccess"), new VulkanFeature(VulkanFeatureSets.VK12_FEATURES_STRUCT, "storageBuffer8BitAccess"),
				new VulkanFeature(VulkanFeatureSets.VK12_FEATURES_STRUCT, "shaderSubgroupExtendedTypes"),
				new VulkanFeature(new VulkanPNextStruct(VkPhysicalDeviceSubgroupSizeControlFeatures.class), "subgroupSizeControl")))
	);

	private UpscalerFeatures() {
	}
}
