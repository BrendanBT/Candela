package dev.candela.render;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.api.textures.FilterMode;
import dev.candela.Candela;
import dev.candela.Feature;
import dev.candela.world.ShadowGeometry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Orthographic depth from the sun or moon. Redrawn only when the light, the blocks or the camera's area change. */
final class ShadowMap {
	private static final float HALF_DEPTH = 512.0F;
	private static final int CENTER_GRID = 8;
	private static final RenderPipeline PIPELINE = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/shadow"))
		.withVertexShader(Candela.id("core/shadow"))
		.withFragmentShader(Candela.id("core/shadow"))
		.withBindGroupLayout(BindGroupLayout.builder().withUniform("Shadow", UniformType.UNIFORM_BUFFER).build())
		.withVertexBinding(0, DefaultVertexFormat.POSITION)
		.withPrimitiveTopology(PrimitiveTopology.QUADS)
		.withCull(false)
		.withDepthStencilState(DepthStencilState.DEFAULT)
		.build();

	/** Plants, doors, fences and other blocks with holes, drawn from their real model and texture. */
	private static final RenderPipeline TEXTURED = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/shadow_textured"))
		.withVertexShader(Candela.id("core/entity_shadow"))
		.withFragmentShader(Candela.id("core/entity_shadow"))
		.withShaderDefine("TEXTURED")
		.withShaderDefine("UV_LOCATION", 1)
		.withBindGroupLayout(BindGroupLayout.builder().withUniform("Shadow", UniformType.UNIFORM_BUFFER).withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER).build())
		.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)
		.withPrimitiveTopology(PrimitiveTopology.QUADS)
		.withCull(false)
		.withDepthStencilState(DepthStencilState.DEFAULT)
		.build();

	private record Key(int x, int y, int z, Vector3f light, int geometry, float plants, float blocks) {
	}

	final int size;
	final float radius;
	private final GpuTexture texture;
	private final GpuTextureView view;
	private final MappableRingBuffer ubo = new MappableRingBuffer(
		() -> "Candela shadow", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, new Std140SizeCalculator().putMat4f().get());
	private final Matrix4f matrix = new Matrix4f();
	private Key drawn;
	int redraws;

	ShadowMap(int size, float radius) {
		this.size = size;
		this.radius = radius;
		this.texture = RenderSystem.getDevice().createTexture("Candela shadow map",
			GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_DST, GpuFormat.D32_FLOAT, size, size, 1, 1);
		this.view = RenderSystem.getDevice().createTextureView(this.texture);
	}

	private static void draw(RenderPass pass, ShadowGeometry.Column column, int layer) {
		if (column.buffer(layer) != null) {
			pass.setVertexBuffer(0, column.buffer(layer).slice());
			pass.drawIndexed(column.quads(layer) * 6, 1, 0, 0, 0);
		}
	}

	private static float reach(Feature feature) {
		return switch (feature.get()) {
			case OFF -> 0.0F;
			case LOW -> 24.0F;
			case MEDIUM -> 48.0F;
			case HIGH, ULTRA -> 1000.0F;
		};
	}

	void close() {
		this.view.close();
		this.texture.close();
		this.ubo.close();
	}

	GpuTextureView view() {
		return this.view;
	}

	/** Distance covered in every direction, whatever the camera's position inside its grid cell. */
	float range() {
		return this.radius - CENTER_GRID;
	}

	float texelSize() {
		return 2.0F * this.radius / this.size;
	}

	float depthPerBlock() {
		return 1.0F / (2.0F * HALF_DEPTH);
	}

	/** Camera-relative world position to shadow texture coordinate and depth. */
	Matrix4f sampleMatrix(Vec3 camera, ShadowGeometry geometry) {
		boolean zeroToOne = RenderSystem.getDevice().getDeviceInfo().isZZeroToOne();
		return new Matrix4f()
			.translation(0.5F, 0.5F, zeroToOne ? 0.0F : 0.5F)
			.scale(0.5F, 0.5F, zeroToOne ? 1.0F : 0.5F)
			.mul(this.matrix)
			.translate((float) (camera.x - geometry.anchor().getX()), (float) camera.y, (float) (camera.z - geometry.anchor().getZ()));
	}

	void draw(Vec3 camera, Vector3f light, ShadowGeometry geometry) {
		Key key = new Key(
			Math.floorDiv((int) Math.floor(camera.x), CENTER_GRID),
			Math.floorDiv((int) Math.floor(camera.y), CENTER_GRID),
			Math.floorDiv((int) Math.floor(camera.z), CENTER_GRID), new Vector3f(light), geometry.version(),
			reach(Feature.PLANT_SHADOWS), reach(Feature.BLOCK_SHADOWS));
		if (key.equals(this.drawn)) {
			return;
		}
		this.drawn = key;
		this.redraws++;

		Matrix4f view = new Matrix4f().lookAlong(new Vector3f(light).negate(), new Vector3f(0.0F, 0.0F, 1.0F));
		Vector3f center = view.transformPosition(new Vector3f(
			(key.x + 0.5F) * CENTER_GRID - geometry.anchor().getX(), (key.y + 0.5F) * CENTER_GRID, (key.z + 0.5F) * CENTER_GRID - geometry.anchor().getZ()));
		// Whole-texel steps, so edges do not crawl when the covered area moves.
		float texel = this.texelSize();
		center.x = Math.round(center.x / texel) * texel;
		center.y = Math.round(center.y / texel) * texel;
		// Near and far are swapped to match the game's reversed depth.
		this.matrix.setOrtho(center.x - this.radius, center.x + this.radius, center.y - this.radius, center.y + this.radius,
			HALF_DEPTH - center.z, -HALF_DEPTH - center.z, RenderSystem.getDevice().getDeviceInfo().isZZeroToOne()).mul(view);

		this.ubo.rotate();
		try (GpuBufferSlice.MappedView mapped = this.ubo.currentBuffer().map(false, true)) {
			Std140Builder.intoBuffer(mapped.data()).putMat4f(this.matrix);
		}

		int mostQuads = 0;
		for (ShadowGeometry.Column column : geometry.columns()) {
			for (int layer = 0; layer < 3; layer++) {
				mostQuads = Math.max(mostQuads, column.quads(layer));
			}
		}
		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		encoder.clearDepthTexture(this.texture, 0.0);
		if (mostQuads == 0) {
			return;
		}
		RenderSystem.AutoStorageIndexBuffer indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
		GpuBuffer indexBuffer = indices.getBuffer(mostQuads * 6);
		try (RenderPass pass = encoder.createRenderPass(() -> "Candela shadow map", RenderPassLayouts.DEPTH_ONLY, this.view)) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(PIPELINE, pass.activeSubpass()));
			pass.setUniform("Shadow", this.ubo.currentBuffer());
			pass.setIndexBuffer(indexBuffer, indices.type());
			for (ShadowGeometry.Column column : geometry.columns()) {
				draw(pass, column, ShadowGeometry.BOXES);
			}
			pass.setPipeline(RenderSystem.getCompiledPipeline(TEXTURED, pass.activeSubpass()));
			pass.setUniform("Shadow", this.ubo.currentBuffer());
			pass.setUniform("Sampler0", Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView(),
				RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
			for (ShadowGeometry.Column column : geometry.columns()) {
				double distance = Math.max(Math.abs((column.x << 4) + 8 - camera.x), Math.abs((column.z << 4) + 8 - camera.z));
				if (distance < key.plants) {
					draw(pass, column, ShadowGeometry.PLANTS);
				}
				if (distance < key.blocks) {
					draw(pass, column, ShadowGeometry.BLOCKS);
				}
			}
		}
	}
}
