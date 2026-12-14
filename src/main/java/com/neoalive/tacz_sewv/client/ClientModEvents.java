package com.neoalive.tacz_sewv.client;

import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.NoopRenderer;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.event.AddPackFindersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.nekoyuni.SimpleEnemyMod.compat.geckolib.GeckoCompat;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.client.gui.StockpileScreen;
import com.neoalive.tacz_sewv.client.particle.IdleSmokeParticle;
import com.neoalive.tacz_sewv.client.skin.CrewSkinRegistry;
import com.neoalive.tacz_sewv.client.skin.HelmetLogoTextures;
import com.neoalive.tacz_sewv.client.skin.LogoPoolRegistry;
import com.neoalive.tacz_sewv.client.skin.SkinResourcePack;
import com.neoalive.tacz_sewv.client.skin.VehicleSkinRegistry;
import com.neoalive.tacz_sewv.client.xaero.XaeroMapCompat;
import com.neoalive.tacz_sewv.compat.ColtanArmorBridge;
import com.neoalive.tacz_sewv.compat.ColtanCompat;
import com.neoalive.tacz_sewv.compat.ColtanSkinBridge;
import com.neoalive.tacz_sewv.compat.CorpseCompat;
import com.neoalive.tacz_sewv.compat.entityculling.EntityCullingCompat;
import com.neoalive.tacz_sewv.entity.client.pmc_commander.PmcCommanderModel;
import com.neoalive.tacz_sewv.entity.client.pmc_commander.PmcCommanderModelLayers;
import com.neoalive.tacz_sewv.entity.client.pmc_commander.PmcCommanderRenderer;
import com.neoalive.tacz_sewv.init.ModBlockEntities;
import com.neoalive.tacz_sewv.init.ModEntities;
import com.neoalive.tacz_sewv.init.ModMenus;
import com.neoalive.tacz_sewv.init.ModParticles;

/**
 * MOD bus, client dist. Registers renderers for this mod's support-unit entities (reusing SEM's own
 * faction renderers — a renderer for the supertype draws the subtype fine) and hangs the extra
 * render layers on all of them plus SEM's three unit renderers.
 *
 * <p>The layers exist because SEM's renderers only know how to draw SEM's own kit.
 * {@link BedrockArmorLayer} covers armor that supplies its own model (SBW's kit) — without it RU/US
 * armor is equipped and invisible; {@link GeckoArmorLayer} covers GeoItem kits (DragonRise etc.) on
 * every unit renderer except {@code pmcunit}, which already has SEM's gecko layer;
 * {@link SmallArmsLayer} covers SuperbWarfare guns, which is what draws an engineer's repair tool
 * (SEM's held-item layer returns immediately unless the item is a TACZ gun); {@link HolsterLayer}
 * draws a TACZ body-holstered gun via FIXED/{@code offhand_show}; {@link CuriosHeadLayer} draws
 * Curios head items (thermal goggles) that Curios' own player-only layer never reaches on SEM units.
 */
@Mod.EventBusSubscriber(modid = TaczSewv.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public class ClientModEvents {

    /**
     * Soft compat: only touch Xaero's classes when the map mod is actually present, so its element
     * framework is never classloaded on an install without it.
     */
    @SubscribeEvent
    public static void onRegisterParticles(net.minecraftforge.client.event.RegisterParticleProvidersEvent event) {
        event.registerSpriteSet(ModParticles.CIG_SMOKE.get(),
                sprites -> new IdleSmokeParticle.Provider(sprites, IdleSmokeParticle.Kind.WISP));
        event.registerSpriteSet(ModParticles.EXHALE.get(),
                sprites -> new IdleSmokeParticle.Provider(sprites, IdleSmokeParticle.Kind.EXHALE));
        event.registerSpriteSet(ModParticles.SPARK.get(),
                sprites -> new IdleSmokeParticle.Provider(sprites, IdleSmokeParticle.Kind.SPARK));
    }

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        ConfigUIMenuHook.register();
        EntityCullingCompat.register();
        if (ModList.get().isLoaded(XaeroMapCompat.MODID)) {
            XaeroMapCompat.register();
        }
        if (ColtanCompat.bridgeActive()) {
            ColtanSkinBridge.register();
            ColtanArmorBridge.register();
            if (CorpseCompat.isLoaded()) {
                ColtanSkinBridge.registerCorpses();
            }
        }
        event.enqueueWork(() -> {
            MenuScreens.register(ModMenus.STOCKPILE.get(), StockpileScreen::new);
            MenuScreens.register(ModMenus.ZONE_BEACON.get(),
                    com.neoalive.tacz_sewv.client.gui.ZoneBeaconScreen::new);
        });
    }

    /**
     * Skins load as a reload listener rather than at client setup because seeding the config
     * folders enumerates the jar defaults through the {@link net.minecraft.server.packs.resources.ResourceManager},
     * which is not reliably populated that early. F3+T picking up edited PNGs comes free with it.
     */
    @SubscribeEvent
    public static void onRegisterReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new SandbagSeatPose.Loader());
        event.registerReloadListener(new DownedUnitPose.Loader());
        event.registerReloadListener(new PushPose.Loader());
        event.registerReloadListener(new UnitStancePose.Loader());
        event.registerReloadListener(new GrenadeTossPose.Loader());
        // SBM bakes of this mod's bedrock models (FOB, FPAS, runway).
        event.registerReloadListener((ResourceManagerReloadListener) resources -> FobBlockClient.rebake(resources));
        event.registerReloadListener((ResourceManagerReloadListener) resources -> {
            VehicleSkinRegistry.reload(resources);
            CrewSkinRegistry.reload(resources);
            LogoPoolRegistry.reload(resources);
            HelmetLogoTextures.clear();
        });
    }

    /** Config crew skins as resources, for Coltan's GemRender armor variants ({@link SkinResourcePack}). */
    @SubscribeEvent
    public static void onAddPackFinders(AddPackFindersEvent event) {
        if (event.getPackType() != PackType.CLIENT_RESOURCES) {
            return;
        }
        event.addRepositorySource(consumer -> {
            Pack pack = SkinResourcePack.create();
            if (pack != null) {
                consumer.accept(pack);
            }
        });
    }

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlockEntities.RUNWAY.get(), RunwayBlockRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.FOB_DECOR.get(), FobBlockRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.STOCKPILE.get(), FobBlockRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.ZONE_BEACON.get(), ZoneBeaconRenderer::new);
        event.registerEntityRenderer(ModEntities.SANDBAG_SEAT.get(), NoopRenderer::new);
        event.registerEntityRenderer(ModEntities.RU_MEDIC.get(), RuSupportRenderer::new);
        event.registerEntityRenderer(ModEntities.US_MEDIC.get(), UsSupportRenderer::new);
        event.registerEntityRenderer(ModEntities.RU_ENGINEER.get(), RuSupportRenderer::new);
        event.registerEntityRenderer(ModEntities.US_ENGINEER.get(), UsSupportRenderer::new);
        event.registerEntityRenderer(ModEntities.RU_COMBAT_ENGINEER.get(), RuSupportRenderer::new);
        event.registerEntityRenderer(ModEntities.US_COMBAT_ENGINEER.get(), UsSupportRenderer::new);
        event.registerEntityRenderer(ModEntities.PMC_COMMANDER.get(), PmcCommanderRenderer::new);
    }

    /** {@code PmcCommanderModel} is a genuinely new model, unlike the support units above (which
     * reuse SEM's own baked RU/US layers) — nothing else in this mod has needed its own layer
     * definition registration point before. */
    @SubscribeEvent
    public static void onRegisterLayers(EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.registerLayerDefinition(PmcCommanderModelLayers.PMC_COMMANDER_LAYER, PmcCommanderModel::createBodyLayer);
    }

    @SubscribeEvent
    public static void onAddLayers(EntityRenderersEvent.AddLayers event) {
        addUnitLayers(event, net.nekoyuni.SimpleEnemyMod.registry.ModEntities.PMCUNIT.get());
        addUnitLayers(event, net.nekoyuni.SimpleEnemyMod.registry.ModEntities.RUUNIT.get());
        addUnitLayers(event, net.nekoyuni.SimpleEnemyMod.registry.ModEntities.USUNIT.get());
        addUnitLayers(event, ModEntities.RU_MEDIC.get());
        addUnitLayers(event, ModEntities.US_MEDIC.get());
        addUnitLayers(event, ModEntities.RU_ENGINEER.get());
        addUnitLayers(event, ModEntities.US_ENGINEER.get());
        addUnitLayers(event, ModEntities.RU_COMBAT_ENGINEER.get());
        addUnitLayers(event, ModEntities.US_COMBAT_ENGINEER.get());
        addUnitLayers(event, ModEntities.PMC_COMMANDER.get());
    }

    private static <T extends LivingEntity> void addUnitLayers(EntityRenderersEvent.AddLayers event, EntityType<T> type) {
        LivingEntityRenderer<T, EntityModel<T>> renderer = event.getRenderer(type);
        if (renderer != null) {
            renderer.addLayer(new BedrockArmorLayer<>(renderer));
            // SEM's GeckoArmorLayerImpl is PMC-only; GeoItem kits (DragonRise) need this everywhere else.
            if (GeckoCompat.LOADED && type != net.nekoyuni.SimpleEnemyMod.registry.ModEntities.PMCUNIT.get()) {
                renderer.addLayer(new GeckoArmorLayer<>(renderer));
            }
            renderer.addLayer(new SmallArmsLayer<>(renderer));
            renderer.addLayer(new GrenadeHandLayer<>(renderer));
            renderer.addLayer(new HolsterLayer<>(renderer));
            renderer.addLayer(new CuriosHeadLayer<>(renderer));
        }
    }
}
