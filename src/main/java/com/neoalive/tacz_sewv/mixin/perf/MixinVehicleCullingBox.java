package com.neoalive.tacz_sewv.mixin.perf;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.entity.vehicle.utils.VehicleMotionUtils;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import com.neoalive.tacz_sewv.config.PerfFlags;

/**
 * SBW draws a hull against its combined OBB box, but leaves the vanilla culling box at the small
 * entity size, so culling mods (EntityCulling, Embeddium) hide a turret or barrel showing over a
 * crest. Client side only, cached per tick. Added as an override: VehicleEntity has none to inject.
 */
@Mixin(value = VehicleEntity.class, remap = false)
public abstract class MixinVehicleCullingBox extends Entity {

    @Unique
    private AABB tacz_sewv$cullBox;

    @Unique
    private int tacz_sewv$cullBoxTick = -1;

    protected MixinVehicleCullingBox(EntityType<?> type, Level level) {
        super(type, level);
    }

    @Override
    public AABB getBoundingBoxForCulling() {
        if (!level().isClientSide() || !PerfFlags.vehicleCullingBox()) {
            return super.getBoundingBoxForCulling();
        }
        AABB box = tacz_sewv$cullBox;
        if (box == null || tacz_sewv$cullBoxTick != tickCount) {
            try {
                box = VehicleMotionUtils.calculateCombinedAABBOptimized((VehicleEntity) (Object) this).inflate(3.0);
            } catch (Throwable broken) {
                box = super.getBoundingBoxForCulling();
            }
            tacz_sewv$cullBox = box;
            tacz_sewv$cullBoxTick = tickCount;
        }
        return box;
    }
}
