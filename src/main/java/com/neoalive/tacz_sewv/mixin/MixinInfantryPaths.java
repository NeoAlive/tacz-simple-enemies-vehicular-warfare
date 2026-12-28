package com.neoalive.tacz_sewv.mixin;

import java.util.List;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.debug.BattlePerf;
import com.neoalive.tacz_sewv.entity.ai.navigation.InfantryPathRules;
import com.neoalive.tacz_sewv.entity.ai.navigation.InfantryPaths;
import com.neoalive.tacz_sewv.entity.ai.navigation.NavBudget;

/**
 * Every path a SEM unit on foot asks for, whoever asks. In order: the route it is on while the target barely
 * moved, the last answer when that one ended short and nothing changed, a straight walk ({@link InfantryPaths}),
 * and only then vanilla's search, sized to the trip and to a target somebody can stand on.
 */
@Mixin(PathNavigation.class)
public abstract class MixinInfantryPaths {

    @Unique private static final String TACZ_SEWV$CREATE =
            "createPath(Ljava/util/Set;IZIF)Lnet/minecraft/world/level/pathfinder/Path;";
    @Unique private static final String TACZ_SEWV$FIND =
            "Lnet/minecraft/world/level/pathfinder/PathFinder;findPath(Lnet/minecraft/world/level/PathNavigationRegion;Lnet/minecraft/world/entity/Mob;Ljava/util/Set;FIF)Lnet/minecraft/world/level/pathfinder/Path;";

    @Shadow @Final protected Mob mob;
    @Shadow @Final protected Level level;
    @Shadow protected Path path;
    @Shadow protected double speedModifier;
    @Shadow protected boolean hasDelayedRecomputation;
    @Shadow protected long timeLastRecompute;
    @Shadow private BlockPos targetPos;
    @Shadow private int reachRange;

    @Unique private long tacz_sewv$searchStart;
    /** Inside the search for a moved target, so that one is not answered again. */
    @Unique private boolean tacz_sewv$inner;
    @Unique private float tacz_sewv$groundMalus = Float.NaN;
    @Unique private long tacz_sewv$pathAt;

    /** The last target no route reached, where that route ended, how often in a row, and until when to believe it. */
    @Unique @Nullable private BlockPos tacz_sewv$shortTarget;
    @Unique @Nullable private BlockPos tacz_sewv$shortEnd;
    @Unique private int tacz_sewv$shortCount;
    @Unique private long tacz_sewv$shortUntil;

    @Shadow protected abstract boolean canUpdatePath();

    @Shadow protected abstract Path createPath(Set<BlockPos> targets, int offset, boolean up, int accuracy, float range);

    @Shadow private void resetStuckTimeout() {
        throw new AssertionError();
    }

    @Shadow public abstract boolean isDone();

    @Unique
    private boolean tacz_sewv$ours() {
        return this.mob instanceof AbstractUnit && (Object) this instanceof GroundPathNavigation
                && !this.mob.isPassenger() && !this.level.isClientSide() && InfantryPaths.enabled();
    }

    @Inject(method = "moveTo(DDDD)Z", at = @At("HEAD"), cancellable = true)
    private void tacz_sewv$keepRoute(double x, double y, double z, double speed, CallbackInfoReturnable<Boolean> cir) {
        if (this.tacz_sewv$keeps(x, y, z)) {
            this.speedModifier = speed;
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "moveTo(Lnet/minecraft/world/entity/Entity;D)Z", at = @At("HEAD"), cancellable = true)
    private void tacz_sewv$keepRoute(Entity to, double speed, CallbackInfoReturnable<Boolean> cir) {
        if (this.tacz_sewv$keeps(to.getX(), to.getY(), to.getZ())) {
            this.speedModifier = speed;
            cir.setReturnValue(true);
        }
    }

    @Unique
    private boolean tacz_sewv$keeps(double x, double y, double z) {
        if (this.targetPos == null || this.isDone() || !this.tacz_sewv$ours()) return false;
        double drift = Math.sqrt(this.targetPos.distToCenterSqr(x, y + 0.5, z));
        return InfantryPathRules.keep(drift, Math.sqrt(this.mob.distanceToSqr(x, y, z)),
                this.level.getGameTime() - this.tacz_sewv$pathAt);
    }

    @ModifyVariable(method = TACZ_SEWV$CREATE, at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private float tacz_sewv$range(float range, Set<BlockPos> targets) {
        if (targets.size() != 1 || !this.tacz_sewv$ours()) return range;
        return InfantryPathRules.range(this.tacz_sewv$distance(targets.iterator().next()), range);
    }

    @Inject(method = TACZ_SEWV$CREATE, at = @At("HEAD"), cancellable = true)
    private void tacz_sewv$answer(Set<BlockPos> targets, int offset, boolean up, int accuracy, float range,
                                  CallbackInfoReturnable<Path> cir) {
        if (this.tacz_sewv$inner || targets.size() != 1 || !this.tacz_sewv$ours() || !this.canUpdatePath()) return;
        BlockPos target = targets.iterator().next();
        if (this.path != null && !this.path.isDone() && target.equals(this.targetPos)) return;
        long now = this.level.getGameTime();
        if (target.equals(this.tacz_sewv$shortTarget) && now < this.tacz_sewv$shortUntil
                && this.mob.blockPosition().distManhattan(this.tacz_sewv$shortEnd) <= 1) {
            BattlePerf.answered(this.mob, "remembered");
            this.tacz_sewv$answered(target, accuracy);
            BlockPos end = this.tacz_sewv$shortEnd;
            cir.setReturnValue(new Path(List.of(new Node(end.getX(), end.getY(), end.getZ())), target, false));
            return;
        }
        long t0 = BattlePerf.recording() ? System.nanoTime() : 0L;
        InfantryPaths.Answer answer = InfantryPaths.answer(this.mob, target, accuracy);
        if (t0 != 0L) BattlePerf.probed(System.nanoTime() - t0);
        if (answer == null) return;
        Path route = answer.straight();
        if (route == null) {
            if (answer.goal().equals(target)) return;
            BattlePerf.answered(this.mob, "moved");
            this.tacz_sewv$inner = true;
            try {
                route = this.createPath(Set.of(answer.goal()), offset, up, accuracy, range);
            } finally {
                this.tacz_sewv$inner = false;
            }
            if (route == null) return;
            route = tacz_sewv$retarget(route, target, answer.reaches() && route.canReach());
        } else {
            BattlePerf.answered(this.mob, "straight");
        }
        this.tacz_sewv$remember(target, route);
        this.tacz_sewv$answered(target, accuracy);
        cir.setReturnValue(route);
    }

    @Inject(method = TACZ_SEWV$CREATE, at = @At(value = "INVOKE", target = TACZ_SEWV$FIND))
    private void tacz_sewv$searchBegins(Set<BlockPos> targets, int offset, boolean up, int accuracy, float range,
                                        CallbackInfoReturnable<Path> cir) {
        if (targets.size() == 1 && this.tacz_sewv$ours()
                && InfantryPaths.noTrenchNear(this.mob, targets.iterator().next())) {
            this.tacz_sewv$groundMalus = this.mob.getPathfindingMalus(BlockPathTypes.WALKABLE);
            this.mob.setPathfindingMalus(BlockPathTypes.WALKABLE, 0.0F);
        }
        if (BattlePerf.recording()) this.tacz_sewv$searchStart = System.nanoTime();
    }

    @ModifyArg(method = TACZ_SEWV$CREATE, at = @At(value = "INVOKE", target = TACZ_SEWV$FIND), index = 5)
    private float tacz_sewv$budget(PathNavigationRegion region, Mob walker, Set<BlockPos> targets, float range,
                                   int accuracy, float multiplier) {
        if (targets.size() != 1 || !this.tacz_sewv$ours()) return multiplier;
        return Math.min(multiplier, NavBudget.multiplier(this.tacz_sewv$distance(targets.iterator().next()),
                NavBudget.followRange(this.mob)));
    }

    @Inject(method = TACZ_SEWV$CREATE, at = @At("RETURN"))
    private void tacz_sewv$searchEnds(Set<BlockPos> targets, int offset, boolean up, int accuracy, float range,
                                      CallbackInfoReturnable<Path> cir) {
        if (!Float.isNaN(this.tacz_sewv$groundMalus)) {
            this.mob.setPathfindingMalus(BlockPathTypes.WALKABLE, this.tacz_sewv$groundMalus);
            this.tacz_sewv$groundMalus = Float.NaN;
        }
        Path found = cir.getReturnValue();
        if (this.tacz_sewv$searchStart != 0L) {
            BattlePerf.search(this.mob, found, System.nanoTime() - this.tacz_sewv$searchStart);
            this.tacz_sewv$searchStart = 0L;
        } else if (found != null && found == this.path) {
            BattlePerf.answered(this.mob, "reused");
            return;
        }
        if (found == null || this.tacz_sewv$inner || !this.tacz_sewv$ours()) return;
        this.tacz_sewv$pathAt = this.level.getGameTime();
        this.tacz_sewv$remember(found.getTarget(), found);
    }

    /** A block change near the route is no reason to search again while the next cells can still be walked. */
    @Inject(method = "recomputePath", at = @At("HEAD"), cancellable = true)
    private void tacz_sewv$keepUnlessBlocked(CallbackInfo ci) {
        if (this.path == null || this.path.isDone() || !this.tacz_sewv$ours()) return;
        long now = this.level.getGameTime();
        if (now - this.timeLastRecompute <= 20L || !InfantryPaths.stillWalkable(this.mob, this.path)) return;
        BattlePerf.answered(this.mob, "clear");
        this.timeLastRecompute = now;
        this.hasDelayedRecomputation = false;
        ci.cancel();
    }

    @Unique
    private void tacz_sewv$answered(BlockPos target, int accuracy) {
        this.targetPos = target;
        this.reachRange = accuracy;
        this.tacz_sewv$pathAt = this.level.getGameTime();
        this.resetStuckTimeout();
    }

    @Unique
    private void tacz_sewv$remember(BlockPos target, Path route) {
        Node end = route.getEndNode();
        if (route.canReach() || end == null) {
            if (target.equals(this.tacz_sewv$shortTarget)) this.tacz_sewv$shortTarget = null;
            return;
        }
        this.tacz_sewv$shortCount = target.equals(this.tacz_sewv$shortTarget) ? this.tacz_sewv$shortCount + 1 : 1;
        this.tacz_sewv$shortTarget = target.immutable();
        this.tacz_sewv$shortEnd = end.asBlockPos();
        this.tacz_sewv$shortUntil = this.level.getGameTime() + InfantryPathRules.backoff(this.tacz_sewv$shortCount);
    }

    @Unique
    private static Path tacz_sewv$retarget(Path route, BlockPos target, boolean reaches) {
        List<Node> nodes = new java.util.ArrayList<>(route.getNodeCount());
        for (int i = 0; i < route.getNodeCount(); i++) nodes.add(route.getNode(i));
        return new Path(nodes, target, reaches);
    }

    @Unique
    private double tacz_sewv$distance(BlockPos target) {
        return Math.sqrt(this.mob.blockPosition().distSqr(target));
    }
}
