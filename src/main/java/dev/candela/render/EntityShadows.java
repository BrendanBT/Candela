package dev.candela.render;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Candela;
import dev.candela.Feature;
import dev.candela.Quality;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/**
 * Shadows of everything that moves. The game's own entity renderers draw into a second, small shadow map. That
 * includes what the camera cannot see: an animal behind the player still throws its shadow into view.
 */
final class EntityShadows {
	private static final float HALF_DEPTH = 128.0F;
	private static final BindGroupLayout INPUTS = BindGroupLayout.builder().withUniform("Shadow", UniformType.UNIFORM_BUFFER).build();
	private static final Map<RenderPipeline, RenderPipeline> VARIANTS = new IdentityHashMap<>();
	private static boolean capturing;

	private final GpuTexture texture;
	private final GpuTextureView view;
	private final MappableRingBuffer ubo = new MappableRingBuffer(
		() -> "Candela entity shadow", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, new Std140SizeCalculator().putMat4f().get());
	private final Matrix4f matrix = new Matrix4f();
	private @Nullable RenderBuffers buffers;
	private @Nullable FeatureRenderDispatcher dispatcher;
	private boolean clean;
	private WeakReference<ClientLevel> lastLevel = new WeakReference<>(null);
	private final Vector3f lastLight = new Vector3f();
	private Vec3 origin = Vec3.ZERO;
	private int lastKinds;
	private long lastDraw;
	final int size;
	float radius = 1.0F;
	/** How many entities were drawn into the current map. */
	int drawn;

	EntityShadows(int size) {
		this.size = size;
		this.texture = RenderSystem.getDevice().createTexture("Candela entity shadow map",
			GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_DST, GpuFormat.D32_FLOAT, size, size, 1, 1);
		this.view = RenderSystem.getDevice().createTextureView(this.texture);
	}

	GpuTextureView view() {
		return this.view;
	}

	float depthPerBlock() {
		return 1.0F / (2.0F * HALF_DEPTH);
	}

	float texelSize() {
		return 2.0F * this.radius / this.size;
	}

	private static float reach(Feature feature) {
		return switch (feature.get()) {
			case OFF -> 0.0F;
			case LOW -> 16.0F;
			case MEDIUM -> 32.0F;
			case HIGH, ULTRA -> 64.0F;
		};
	}

	static Feature kind(Entity entity) {
		return entity instanceof Player ? Feature.PLAYER_SHADOWS : entity instanceof LivingEntity ? Feature.MOB_SHADOWS : Feature.OBJECT_SHADOWS;
	}

	/** Camera-relative position to texture coordinate and depth. */
	Matrix4f sampleMatrix(Vec3 eye) {
		boolean zeroToOne = RenderSystem.getDevice().getDeviceInfo().isZZeroToOne();
		return new Matrix4f().translation(0.5F, 0.5F, zeroToOne ? 0.0F : 0.5F).scale(0.5F, 0.5F, zeroToOne ? 1.0F : 0.5F).mul(this.matrix)
			.translate((float) (eye.x - origin.x), (float) (eye.y - origin.y), (float) (eye.z - origin.z));
	}

	void draw(ClientLevel level, CameraRenderState camera, Vector3f light) {
		// Re-submitting an entire village several times per tick costs more than the
		// map itself. Keep it in world space between updates, including during bobbing.
		long now = System.nanoTime();
		int kinds = Feature.PLAYER_SHADOWS.level() | Feature.MOB_SHADOWS.level() << 4 | Feature.OBJECT_SHADOWS.level() << 8;
		if (drawn >= 8 && light != null && lastLevel.refersTo(level) && lastKinds == kinds
				&& lastLight.equals(light) && origin.distanceToSqr(camera.pos) < 0.25 && now - lastDraw < 16_666_667L) {
			return;
		}
		this.drawn = 0;
		List<EntityRenderState> casters = new ArrayList<>();
		if (light != null) {
			this.collect(level, camera.pos, casters);
		}
		if (casters.isEmpty()) {
			if (!this.clean) {
				RenderSystem.getDevice().createCommandEncoder().clearDepthTexture(this.texture, 0.0);
				this.clean = true;
			}
			return;
		}
		if (!lastLevel.refersTo(level)) lastLevel = new WeakReference<>(level);
		lastKinds = kinds;
		lastDraw = now;
		lastLight.set(light);
		origin = camera.pos;
		this.clean = false;
		this.drawn = casters.size();
		this.aim(camera.pos, light);

		Minecraft minecraft = Minecraft.getInstance();
		if (this.dispatcher == null) {
			this.buffers = new RenderBuffers(1);
			this.dispatcher = new FeatureRenderDispatcher(this.buffers, minecraft.getModelManager(), minecraft.getAtlasManager(), minecraft.font, minecraft.gameRenderer.gameRenderState());
		}
		EntityRenderDispatcher entities = minecraft.getEntityRenderDispatcher();
		SubmitNodeStorage submits = new SubmitNodeStorage();
		submits.setUseImprovedTransparency(false);
		PoseStack pose = new PoseStack();
		for (EntityRenderState state : casters) {
			entities.submit(state, camera, state.x - camera.pos.x, state.y - camera.pos.y, state.z - camera.pos.z, pose, submits);
		}
		Matrix4fStack modelView = RenderSystem.getModelViewStack();
		modelView.pushMatrix();
		modelView.identity();
		try (FeatureRenderDispatcher.PreparedFrame frame = this.dispatcher.prepareFrame(submits)) {
			CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
			encoder.clearDepthTexture(this.texture, 0.0);
			try (RenderPass pass = encoder.createRenderPass(() -> "Candela entity shadows", RenderPassLayouts.DEPTH_ONLY, this.view)) {
				pass.setUniform("Shadow", this.ubo.currentBuffer());
				capturing = true;
				try {
					frame.executeSolid(pass);
					frame.executeTranslucent(pass);
				} finally {
					capturing = false;
				}
			}
		} finally {
			modelView.popMatrix();
		}
		this.buffers.endFrame();
	}

	private void collect(ClientLevel level, Vec3 camera, List<EntityRenderState> casters) {
		Minecraft minecraft = Minecraft.getInstance();
		float furthest = Math.max(reach(Feature.PLAYER_SHADOWS), Math.max(reach(Feature.MOB_SHADOWS), reach(Feature.OBJECT_SHADOWS)));
		if (furthest == 0.0F) {
			return;
		}
		this.radius = furthest;
		EntityRenderDispatcher entities = minecraft.getEntityRenderDispatcher();
		for (Entity entity : level.entitiesForRendering()) {
			float reach = reach(kind(entity));
			if (reach == 0.0F || entity.distanceToSqr(camera) > reach * reach || entity.isInvisible() || entity.isSpectator() || entity.tickCount == 0) {
				continue;
			}
			EntityRenderState state = entities.extractEntity(entity, minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(!level.tickRateManager().isEntityFrozen(entity)));
			// Only the body casts a shadow.
			state.shadowPieces.clear();
			state.nameTag = null;
			state.scoreText = null;
			state.leashStates = null;
			state.displayFireAnimation = false;
			state.outlineColor = EntityRenderState.NO_OUTLINE;
			casters.add(state);
		}
	}

	private void aim(Vec3 camera, Vector3f light) {
		Matrix4f view = new Matrix4f().lookAlong(new Vector3f(light).negate(), new Vector3f(0.0F, 0.0F, 1.0F));
		// Moves in whole texels over the world, so edges do not crawl while the camera moves.
		Vector3f world = view.transformPosition(new Vector3f((float) (camera.x % 4096.0), (float) camera.y, (float) (camera.z % 4096.0)));
		float texel = this.texelSize();
		float x = Math.round(world.x / texel) * texel - world.x;
		float y = Math.round(world.y / texel) * texel - world.y;
		this.matrix.setOrtho(x - this.radius, x + this.radius, y - this.radius, y + this.radius,
			HALF_DEPTH, -HALF_DEPTH, RenderSystem.getDevice().getDeviceInfo().isZZeroToOne()).mul(view);
		this.ubo.rotate();
		try (GpuBufferSlice.MappedView mapped = this.ubo.currentBuffer().map(false, true)) {
			Std140Builder.intoBuffer(mapped.data()).putMat4f(this.matrix);
		}
	}

	void close() {
		this.view.close();
		this.texture.close();
		this.ubo.close();
		if (this.dispatcher != null) {
			this.dispatcher.close();
			this.buffers.close();
		}
	}

	/** Called for every pipeline lookup. Swaps the game's entity pipelines for ones that only write depth, seen from the sun. */
	static RenderPipeline redirect(RenderPipeline pipeline) {
		return capturing ? VARIANTS.computeIfAbsent(pipeline, EntityShadows::variant) : pipeline;
	}

	private static RenderPipeline variant(RenderPipeline original) {
		ShaderDefines.Builder defines = ShaderDefines.builder();
		VertexFormat[] formats = original.getVertexFormatBindings().toArray(VertexFormat[]::new);
		if (formats.length > 0 && formats[0] != null && formats[0].getElement("UV0") != null
				&& original.getBindGroupLayouts().stream().anyMatch(layout -> layout.toString().contains("Sampler0"))) {
			defines.define("TEXTURED");
			defines.define("UV_LOCATION", formats[0].getElements().indexOf(formats[0].getElement("UV0")));
		}
		List<BindGroupLayout> bindings = new ArrayList<>(original.getBindGroupLayouts());
		bindings.add(INPUTS);
		return RenderPipeline.builder(new RenderPipeline.Snippet(
				Map.of(ShaderType.VERTEX, Candela.id("core/entity_shadow"), ShaderType.FRAGMENT, Candela.id("core/entity_shadow")),
				Optional.of(defines.build()), Optional.of(bindings), new ColorTargetState[0], 0,
				Optional.of(DepthStencilState.DEFAULT), Optional.of(original.getPolygonMode()), Optional.of(false),
				formats, Optional.of(original.getPrimitiveTopology()), original.pushConstantSize()))
			.withLocation(Candela.id("pipeline/entity_shadow/" + original.getLocation().getNamespace() + "/" + original.getLocation().getPath()))
			.build();
	}
}
