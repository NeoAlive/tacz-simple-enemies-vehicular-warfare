package com.neoalive.tacz_sewv.entity.ai.navigation;

import java.util.List;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.compat.EnhancedFallingTreesCompat;
import com.neoalive.tacz_sewv.compat.lv.LvCompat;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.debug.PathingPerf;
import com.neoalive.tacz_sewv.debug.SewvDiag;
import com.neoalive.tacz_sewv.entity.ai.core.HullProfile;
import com.neoalive.tacz_sewv.entity.ai.formation.DrivableGround;
import com.neoalive.tacz_sewv.entity.ai.utility.TacticalPosture;

/**
 * Vanilla's walking pathfinder sized for the hull the crewman is driving, not for the
 * crewman. All the structural machinery — start/goal resolution, neighbor expansion, the
 * per-search caches, partial-collision handling — is inherited from
 * {@link WalkNodeEvaluator}; only what actually differs for a vehicle is overridden:
 *
 * <ul>
 * <li><b>Footprint.</b> {@link #prepare} swaps the mob's dimensions for the hull's, so the
 *     whole inherited machinery searches for tank-sized clearance.</li>
 * <li><b>Water.</b> A non-amphibious hull fords one block of water at a cost; anything deeper
 *     is BLOCKED. Dry nodes next to unfordable water take a soft margin cost, never a hard
 *     block, so the route still avoids hugging a shoreline it isn't crossing.</li>
 * <li><b>Slope.</b> Accepted nodes whose unfloored rise approaches the hull's
 *     {@code maxUpStep} take a smoothstep cost; over that limit they are rejected.</li>
 * <li><b>Flat preference.</b> Local heightmap grade (tilt SBW would apply) adds a soft
 *     {@link GroundMobility#gradeMalus} — preference only, never rejected.</li>
 * <li><b>Road preference.</b> Nodes whose footing is not in {@code #tacz_sewv:preferred_roads}
 *     take an {@link #OFF_ROAD_PENALTY} so a parallel dirt path / gravel / cobble wins
 *     without forbidding off-road cuts.</li>
 * <li><b>Peer spacing.</b> Nodes near wrecks or allied hulls take a soft
 *     {@link VehiclePeerSpacing#PATH_PENALTY} that falls off with distance — preference only,
 *     never {@code BLOCKED}, so a narrow gap stays reachable.</li>
 * <li><b>No 26-neighbour hazard scan.</b> An armored vehicle doesn't route around cactus,
 *     fire, or water borders, and that scan is the single most expensive part of
 *     evaluating each block of a 100+ block volume.</li>
 * </ul>
 *
 * <p>{@code PatrolSupport} also uses an unprepared instance purely as a block classifier
 * through the 4-arg {@link #getBlockPathType(BlockGetter, int, int, int)}, which reads no
 * instance state.
 */
public class GroundVehicleNodeEvaluator extends WalkNodeEvaluator {

    /** Extra path cost per off-road node; roads stay at zero so parallel roads win. */
    private static final float OFF_ROAD_PENALTY = 2.0F;

    public static final TagKey<Block> PREFERRED_ROADS = TagKey.create(
            Registries.BLOCK, new ResourceLocation(TaczSewv.MODID, "preferred_roads"));

    private boolean amphibious;
    private float maxUpStep = 1.0F;
    private int gradeHalfSpan = 1;
    private boolean loggedDeepWaterBlockThisSearch;
    /** Node to hull-centre offset of the current search ({@link #sizeFootprint}). */
    private int shift;
    /** Half side of the hull-length square the turn-room ring reaches out to. */
    private int turnHalf;
    /** Per-search: is a column blocked one block above a node's floor (a wall, not a slope). -1 = miss. */
    private final Long2ByteOpenHashMap turnColumnCache = newByteCache();
    private final BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();

    /**
     * Peer hull centres + soft radii, latched once per {@link #prepare}. Empty when not driving.
     * Parallel arrays: {@code peerX[i]}, {@code peerZ[i]}, soft reach {@code peerSoft[i]}.
     */
    private double[] peerX = EMPTY;
    private double[] peerZ = EMPTY;
    private double[] peerSoft = EMPTY;
    private static final double[] EMPTY = new double[0];

    /** Per-search cache of "does this node's footprint contain a fellable tree cell", keyed by
     * {@link BlockPos#asLong}. Populated once, in {@link #getBlockPathType(BlockGetter, int, int,
     * int, Mob)}'s classification pass, which already visits every footprint cell; {@link
     * #footprintHasFellableTree} then just reads it instead of re-walking the same cells a
     * second time. Byte-valued (0/1) with -1 as "no entry" so a miss is a real sentinel, not a
     * boxed null — vanilla always classifies a node before accepting it, so a miss should only
     * happen on the rare early-return paths in that classification loop. */
    private final Long2ByteOpenHashMap footprintTreeCache = newFootprintTreeCache();

    /** Per-search {@link GroundMobility#localGrade} cache, keyed by column ({@code x, 0, z}).
     * Adjacent accepted nodes often share the same grade sample; without this each node pays
     * five heightmap reads. */
    private final Long2DoubleOpenHashMap gradeCache = newGradeCache();

    /** Per-search {@link #nearDeepWater} cache, keyed by node origin. Byte 0/1, -1 = miss. */
    private final Long2ByteOpenHashMap nearDeepWaterCache = newNearDeepWaterCache();

    /**
     * Per-search cache of one cell's raw classification, keyed by {@link BlockPos#asLong}. Bits 0-5 hold
     * the {@link BlockPathTypes} ordinal of the 4-arg {@link #getBlockPathType(BlockGetter, int, int, int)}
     * (a pure function of the region snapshot), bit 6 whether the cell is a {@code #minecraft:logs} block
     * (only filled while tree felling is active). Neighbouring nodes share almost all of a wide hull's
     * footprint, so without this every cell was re-classified once per node that covers it. Exact: the
     * search reads one frozen {@code PathNavigationRegion}. -1 = miss.
     */
    private final Long2ByteOpenHashMap cellCache = newByteCache();
    /** Per-search {@link GroundMobility#waterDepth} cache, keyed by the probed (x, y, z). -1 = miss. */
    private final Long2ByteOpenHashMap waterColumnCache = newByteCache();
    /** Per-search {@link #footprintWaterDepth} cache, keyed by node origin: classification and
     * {@link #findAcceptedNode} both ask it for the same node. -1 = miss. */
    private final Long2ByteOpenHashMap footprintWaterCache = newByteCache();
    private static final int LOG_BIT = 0x40;
    // ponytail: 6 ordinal bits. Vanilla 1.20.1 has 29 path types; Forge lets mods extend the enum, so a
    // pack adding 35+ would overflow into LOG_BIT. Widen the map to Long2Short if that ever happens.
    private static final BlockPathTypes[] PATH_TYPES = BlockPathTypes.values();
    /** Latched once per search in {@link #prepare}: config cannot change mid-search. */
    private boolean treeFellingActive;

    private static Long2ByteOpenHashMap newByteCache() {
        Long2ByteOpenHashMap cache = new Long2ByteOpenHashMap();
        cache.defaultReturnValue((byte) -1);
        return cache;
    }

    private static Long2ByteOpenHashMap newFootprintTreeCache() {
        Long2ByteOpenHashMap cache = new Long2ByteOpenHashMap();
        cache.defaultReturnValue((byte) -1);
        return cache;
    }

    private static Long2DoubleOpenHashMap newGradeCache() {
        Long2DoubleOpenHashMap cache = new Long2DoubleOpenHashMap();
        cache.defaultReturnValue(Double.NEGATIVE_INFINITY);
        return cache;
    }

    private static Long2ByteOpenHashMap newNearDeepWaterCache() {
        Long2ByteOpenHashMap cache = new Long2ByteOpenHashMap();
        cache.defaultReturnValue((byte) -1);
        return cache;
    }

    // ponytail: vanilla neighbor expansion still reads step/jump/fall off this.mob (the
    // crewman). Hull maxUpStep is applied as extra cost / reject in findAcceptedNode.
    private int visited;

    @Override
    public void prepare(PathNavigationRegion region, Mob mob) {
        super.prepare(region, mob);
        this.visited = 0;
        this.amphibious = false;
        this.maxUpStep = 1.0F;
        this.gradeHalfSpan = 1;
        this.loggedDeepWaterBlockThisSearch = false;
        this.peerX = EMPTY;
        this.peerZ = EMPTY;
        this.peerSoft = EMPTY;
        this.footprintTreeCache.clear();
        this.gradeCache.clear();
        this.nearDeepWaterCache.clear();
        this.cellCache.clear();
        this.waterColumnCache.clear();
        this.footprintWaterCache.clear();
        this.treeFellingActive = EnhancedFallingTreesCompat.available() && SewvConfig.VEHICLE_TREE_FELLING_ENABLED.get();
        this.shift = 0;
        this.turnHalf = 0;
        this.turnColumnCache.clear();
        if (mob.getVehicle() instanceof VehicleEntity vehicle) {
            this.amphibious = GroundMobility.isAmphibious(vehicle);
            this.maxUpStep = GroundMobility.maxUpStepOf(vehicle);
            HullDims dims = HullDims.of(vehicle);
            sizeFootprint(dims);
            if (mob instanceof AbstractUnit unit) {
                latchPeers(vehicle, dims.width(), unit);
            }
            if (SewvDiag.groundPathingVerbose()) {
                SewvDiag.water("prepare vehicle={}#{} amphibious={} maxUpStep={} size={}x{}x{} pos={}",
                        vehicle.getName().getString(), vehicle.getId(), this.amphibious,
                        this.maxUpStep, this.entityWidth, this.entityHeight, this.entityDepth,
                        vehicle.blockPosition());
            }
        } else {
            // A hull from another vehicle mod (compat/lv): the same sizing, from its profile,
            // because its getBbWidth() need not be its real width.
            HullProfile p = LvCompat.profileOf(mob.getVehicle());
            if (p != null) {
                this.amphibious = p.amphibious();
                this.maxUpStep = Math.max(1.0F, p.maxUpStep());
                sizeFootprint(HullDims.of(mob.getVehicle()));
                if (mob instanceof AbstractUnit unit) {
                    latchPeers(mob.getVehicle(), p.width(), unit);
                }
            }
        }
    }

    /**
     * Odd square footprint of side {@code 2k+1}, so a node at {@code (x, z)} puts the hull centre on cell
     * {@code (x+k, z+k)} exactly; {@link #footprintShift} is what the driver adds back. Sized by the hull's real
     * width ({@link HullDims}), not the entity box. Length is the turn-room ring, a cost, never a block.
     */
    private void sizeFootprint(HullDims dims) {
        int k = GroundMobility.footprintHalf(dims.halfWidth());
        this.shift = k;
        this.entityWidth = 2 * k + 1;
        this.entityDepth = 2 * k + 1;
        this.entityHeight = Math.max(1, Mth.ceil(dims.top()));
        this.gradeHalfSpan = Math.max(1, Mth.floor(dims.halfWidth()));
        this.turnHalf = GroundMobility.footprintHalf(dims.halfLength());
    }

    /** Cells from a node to the hull centre on each horizontal axis. Matches the last {@link #prepare}. */
    public static int footprintShift(Entity hull) {
        return GroundMobility.footprintHalf(HullDims.of(hull).halfWidth());
    }

    /**
     * Start from the hull, not the crewman. Vanilla starts at the mob's own block, and a crewman sits in a seat
     * that swings round the hull with its yaw, so the same parked hull searched from a different corner each time.
     */
    @Override
    public int getNeighbors(Node[] out, Node node) {
        this.visited++;
        return super.getNeighbors(out, node);
    }

    /** Nodes the last search expanded. */
    public int visited() {
        return this.visited;
    }

    @Override
    public Node getStart() {
        Entity hull = this.mob.getVehicle();
        if (hull == null) return super.getStart();
        int y;
        if (hull.onGround()) {
            y = Mth.floor(hull.getY() + 0.5);
        } else {
            BlockPos p = hull.blockPosition();
            while (this.level.getBlockState(p).isAir() && p.getY() > hull.level().getMinBuildHeight()) {
                p = p.below();
            }
            y = p.above().getY();
        }
        return getStartNode(new BlockPos(Mth.floor(hull.getX()) - this.shift, y, Mth.floor(hull.getZ()) - this.shift));
    }

    /** One entity scan per path search — never per node. */
    private void latchPeers(Entity self, double selfWidth, AbstractUnit unit) {
        double half = selfWidth * 0.5;
        double reach = VehiclePeerSpacing.SOFT_DISTANCE + half + 4.0;
        AABB search = self.getBoundingBox().inflate(reach, 2.0, reach);
        List<VehicleEntity> found = unit.level().getEntitiesOfClass(VehicleEntity.class, search,
                v -> VehiclePeerSpacing.isPeer(self, unit, v));
        if (found.isEmpty()) return;
        int n = found.size();
        this.peerX = new double[n];
        this.peerZ = new double[n];
        this.peerSoft = new double[n];
        for (int i = 0; i < n; i++) {
            VehicleEntity other = found.get(i);
            this.peerX[i] = other.getX();
            this.peerZ[i] = other.getZ();
            this.peerSoft[i] = HullDims.of(other).halfWidth() + VehiclePeerSpacing.SOFT_DISTANCE;
        }
    }

    @Override
    public BlockPathTypes getBlockPathType(BlockGetter level, int x, int y, int z, Mob mob) {
        int depth = footprintWaterDepth(level, x, y, z);
        if (GroundMobility.waterBlocked(depth, this.amphibious)) {
            if (SewvDiag.groundPathingVerbose() && !this.loggedDeepWaterBlockThisSearch) {
                this.loggedDeepWaterBlockThisSearch = true;
                SewvDiag.water("water BLOCKED mob={}#{} node={},{},{} depth={} amphibious={}",
                        mob.getClass().getSimpleName(), mob.getId(),
                        x, y, z, depth, this.amphibious);
            }
            return BlockPathTypes.BLOCKED;
        }

        boolean treeFellingActive = this.treeFellingActive;
        boolean footprintHasTree = false;

        BlockPathTypes center = BlockPathTypes.BLOCKED;
        BlockPathTypes worst = BlockPathTypes.BLOCKED;
        float worstMalus = mob.getPathfindingMalus(BlockPathTypes.BLOCKED);
        BlockPos mobPos = mob.blockPosition();
        for (int i = 0; i < this.entityWidth; ++i) {
            for (int j = 0; j < this.entityHeight; ++j) {
                for (int k = 0; k < this.entityDepth; ++k) {
                    int cell = cell(level, i + x, j + y, k + z);
                    BlockPathTypes blockpathtypes = PATH_TYPES[cell & 0x3F];
                    // Fordable water is walkable; cost is applied in findAcceptedNode.
                    if (blockpathtypes == BlockPathTypes.WATER) {
                        blockpathtypes = BlockPathTypes.WALKABLE;
                    }
                    // A fellable tree log is walkable too — the vehicle drives through and fells
                    // it; the path-preference cost lives in findAcceptedNode, same split as
                    // fording above. Gated on available() first so an absent Enhanced Falling
                    // Trees never pays for the extra state read and a solid log stays BLOCKED
                    // exactly as before this compat existed. Also gated on the config toggle so
                    // disabling tree felling actually removes the pathfinding cost, not just the
                    // felling action — see the same gate in findAcceptedNode below.
                    //
                    // Uses the vanilla #minecraft:logs TAG here, not EnhancedFallingTreesFeller.
                    // isFellable() — that call is a linear scan over EFT's tree registry with no
                    // caching, and this runs per footprint cell per candidate node, i.e. thousands
                    // of times per pathfind in a forest. It was over half of total server tick
                    // time. The tag is an O(1) heuristic ("probably a log"); the exact,
                    // registry-accurate check still gates the real felling in TreeFellingSupport,
                    // so a false positive here just costs a path through a trunk that turns out
                    // not to be felled — recoverable like any other blocked-contact case — and a
                    // false negative just routes around it like before this compat existed.
                    //
                    // Leaves are deliberately NOT remapped: soft-walking the canopy is what let
                    // hulls climb trees through leaf collision. Only the trunk is drive-through.
                    //
                    // Checked unconditionally (not gated on BLOCKED) so this single pass also
                    // answers footprintHasFellableTree's question for the whole footprint — that
                    // used to be a second, separate walk over these same cells in
                    // findAcceptedNode; the result is cached below instead.
                    if (treeFellingActive) {
                        if ((cell & LOG_BIT) != 0) {
                            footprintHasTree = true;
                            if (blockpathtypes == BlockPathTypes.BLOCKED) {
                                blockpathtypes = BlockPathTypes.WALKABLE;
                            }
                        }
                    }
                    blockpathtypes = this.evaluateBlockPathType(level, mobPos, blockpathtypes);
                    if (i == 0 && j == 0 && k == 0) {
                        center = blockpathtypes;
                    }
                    if (blockpathtypes == BlockPathTypes.FENCE || blockpathtypes == BlockPathTypes.UNPASSABLE_RAIL) {
                        return blockpathtypes;
                    }
                    float malus = mob.getPathfindingMalus(blockpathtypes);
                    if (malus < 0.0F) {
                        return blockpathtypes;
                    }
                    if (malus >= worstMalus) {
                        worst = blockpathtypes;
                        worstMalus = malus;
                    }
                }
            }
        }
        if (treeFellingActive) {
            this.footprintTreeCache.put(BlockPos.asLong(x, y, z), (byte) (footprintHasTree ? 1 : 0));
        }
        return center == BlockPathTypes.OPEN && worstMalus == 0.0F && this.entityWidth <= 1 ? BlockPathTypes.OPEN : worst;
    }

    /** Cached {@link #getBlockPathType(BlockGetter, int, int, int)} + log bit; see {@link #cellCache}. */
    private int cell(BlockGetter level, int x, int y, int z) {
        long key = BlockPos.asLong(x, y, z);
        byte cached = this.cellCache.get(key);
        if (cached != -1) {
            PathingPerf.cellCacheHits++;
            return cached;
        }
        PathingPerf.cellCacheMisses++;
        int value = this.getBlockPathType(level, x, y, z).ordinal();
        if (this.treeFellingActive && level.getBlockState(this.probe.set(x, y, z)).is(BlockTags.LOGS)) {
            value |= LOG_BIT;
        }
        this.cellCache.put(key, (byte) value);
        return value;
    }

    private int footprintWaterDepth(BlockGetter level, int x, int y, int z) {
        long nodeKey = BlockPos.asLong(x, y, z);
        byte known = this.footprintWaterCache.get(nodeKey);
        if (known != -1) return known;
        int max = 0;
        int w = Math.max(1, this.entityWidth);
        int d = Math.max(1, this.entityDepth);
        for (int i = 0; i < w; i++) {
            for (int k = 0; k < d; k++) {
                max = Math.max(max, waterDepth(level, x + i, y, z + k));
            }
        }
        this.footprintWaterCache.put(nodeKey, (byte) max);
        return max;
    }

    /** {@link GroundMobility#waterDepth} memoised per search; see {@link #waterColumnCache}. */
    private int waterDepth(BlockGetter level, int x, int y, int z) {
        long key = BlockPos.asLong(x, y, z);
        byte cached = this.waterColumnCache.get(key);
        if (cached != -1) return cached;
        int depth = GroundMobility.waterDepth(level, this.probe, x, y, z);
        this.waterColumnCache.put(key, (byte) depth);
        return depth;
    }

    private boolean nearDeepWater(int x, int y, int z) {
        long key = BlockPos.asLong(x, y, z);
        byte cached = this.nearDeepWaterCache.get(key);
        if (cached != this.nearDeepWaterCache.defaultReturnValue()) return cached != 0;

        int margin = GroundMobility.DEEP_WATER_MARGIN;
        int minX = x - margin;
        int maxX = x + Math.max(1, this.entityWidth) - 1 + margin;
        int minZ = z - margin;
        int maxZ = z + Math.max(1, this.entityDepth) - 1 + margin;
        boolean near = false;
        scan:
        for (int cx = minX; cx <= maxX; cx++) {
            for (int cz = minZ; cz <= maxZ; cz++) {
                if (GroundMobility.waterBlocked(waterDepth(this.level, cx, y, cz), false)) {
                    near = true;
                    break scan;
                }
            }
        }
        this.nearDeepWaterCache.put(key, (byte) (near ? 1 : 0));
        return near;
    }

    private double cachedLocalGrade(int x, int z) {
        long key = BlockPos.asLong(x, 0, z);
        double cached = this.gradeCache.get(key);
        if (cached != this.gradeCache.defaultReturnValue()) return cached;
        double grade = GroundMobility.localGrade(
                this.mob != null ? this.mob.level() : this.level, x, z, this.gradeHalfSpan);
        this.gradeCache.put(key, grade);
        return grade;
    }

    @Override
    protected Node findAcceptedNode(int x, int y, int z, int verticalDeltaLimit, double nodeFloorLevel,
                                    Direction direction, BlockPathTypes pathTypes) {
        Node node = super.findAcceptedNode(x, y, z, verticalDeltaLimit, nodeFloorLevel, direction, pathTypes);
        if (node == null) return null;

        BlockState footing = this.level.getBlockState(this.probe.set(node.x, node.y - 1, node.z));
        if (!footing.is(PREFERRED_ROADS)) {
            node.costMalus += OFF_ROAD_PENALTY;
        }
        node.costMalus += peerSpacingMalus(node);
        long tr0 = System.nanoTime();
        node.costMalus += turnRoomMalus(node);
        PathingPerf.turnRoomNanos += System.nanoTime() - tr0;
        if (this.mob != null && this.mob.level() instanceof net.minecraft.server.level.ServerLevel server) {
            double cx = node.x + this.entityWidth * 0.5;
            double cz = node.z + this.entityDepth * 0.5;
            node.costMalus += TacticalPosture.coverPathMalus(this.mob.getId(), cx, cz, server);
        }

        VoxelShape shape = footing.getCollisionShape(this.level, this.probe);
        double top = shape.isEmpty() ? node.y : (node.y - 1) + shape.max(Direction.Axis.Y);
        float slope = GroundMobility.slopeMalus(top - nodeFloorLevel, this.maxUpStep);
        if (Float.isInfinite(slope)) return null;
        node.costMalus += slope;

        node.costMalus += GroundMobility.gradeMalus(cachedLocalGrade(node.x, node.z));

        int depth = footprintWaterDepth(this.level, node.x, node.y, node.z);
        float ford = GroundMobility.fordMalus(depth, this.amphibious);
        if (Float.isInfinite(ford)) return null;
        node.costMalus += ford;
        // Amphibious / already-wet nodes never pay the shoreline soft margin, so skip the
        // (W+6)×(D+6) water scan entirely in those cases.
        if (depth <= 0 && !this.amphibious && nearDeepWater(node.x, node.y, node.z)) {
            node.costMalus += GroundMobility.DEEP_MARGIN_PENALTY;
        }

        // Unconditional rescan — by this point the classification pass above has already
        // remapped every fellable tree cell to WALKABLE, so gating this on "still BLOCKED" the
        // way the classification pass does would silently never fire. Still gated on the config
        // toggle: with felling disabled, the classification pass above never remapped anything to
        // WALKABLE in the first place, so this rescan would find nothing anyway — checking the
        // flag here too skips the (otherwise pointless) footprint walk instead of paying for it.
        if (EnhancedFallingTreesCompat.available() && SewvConfig.VEHICLE_TREE_FELLING_ENABLED.get()
                && footprintHasFellableTree(this.level, node.x, node.y, node.z)) {
            node.costMalus += SewvConfig.VEHICLE_TREE_PATH_MALUS.get();
        }
        return node;
    }

    /** Reads {@link #footprintTreeCache}, filled in by {@link #getBlockPathType(BlockGetter,
     * int, int, int, Mob)}'s classification pass for this exact node — same footprint, same
     * Vanilla always classifies a node before {@code findAcceptedNode} can accept it, so a cache
     * miss should only happen on that classification loop's rare early-return paths; falling
     * back to a direct scan there means correctness never depends on that ordering holding. */
    private boolean footprintHasFellableTree(BlockGetter level, int x, int y, int z) {
        byte cached = this.footprintTreeCache.get(BlockPos.asLong(x, y, z));
        if (cached != this.footprintTreeCache.defaultReturnValue()) return cached != 0;
        return scanFootprintForFellableTree(level, x, y, z);
    }

    /** Same footprint shape as {@link #footprintWaterDepth}, but 3D (a tree log can sit at any
     * height within the hull's box, not just at foot level) and boolean (a preference cost, not
     * a depth to scale it by). Only reached as a fallback — see {@link #footprintHasFellableTree}. */
    private boolean scanFootprintForFellableTree(BlockGetter level, int x, int y, int z) {
        int w = Math.max(1, this.entityWidth);
        int h = Math.max(1, this.entityHeight);
        int d = Math.max(1, this.entityDepth);
        for (int i = 0; i < w; i++) {
            for (int j = 0; j < h; j++) {
                for (int k = 0; k < d; k++) {
                    BlockState state = level.getBlockState(this.probe.set(x + i, y + j, z + k));
                    if (state.is(BlockTags.LOGS)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Blocked share of the ring between the width footprint and the hull-length square around the node's hull centre,
     * sampled rather than counted: the outer square's 8 corner and mid-side points first (open ground stops there),
     * then 16 points evenly round that square. A column counts when the cell one above the node's floor is
     * impassable, so a wall or a house counts and a gentle slope does not. Every accepted node pays this, so it
     * reads at most 16 columns instead of the whole ring (56 for a Leopard).
     */
    private float turnRoomMalus(Node node) {
        int k = this.shift;
        int kt = this.turnHalf;
        if (kt <= k || this.level == null) return 0.0F;
        int cx = node.x + k;
        int cz = node.z + k;
        int y = node.y + 1;
        boolean any = false;
        for (int[] o : OUTER_8) {
            if (turnColumnBlocked(cx + o[0] * kt, y, cz + o[1] * kt)) {
                any = true;
                break;
            }
        }
        if (!any) return 0.0F;
        int side = 2 * kt;
        int blocked = 0;
        for (int i = 0; i < RING_SAMPLES; i++) {
            // walk the outer square's perimeter (length 4 * side) in RING_SAMPLES even steps
            int t = (int) ((long) i * 4 * side / RING_SAMPLES);
            int leg = t / side;
            int along = t % side;
            int dx;
            int dz;
            switch (leg) {
                case 0 -> { dx = -kt + along; dz = -kt; }
                case 1 -> { dx = kt; dz = -kt + along; }
                case 2 -> { dx = kt - along; dz = kt; }
                default -> { dx = -kt; dz = kt - along; }
            }
            if (turnColumnBlocked(cx + dx, y, cz + dz)) blocked++;
        }
        return GroundMobility.turnRoomMalus(blocked, RING_SAMPLES);
    }

    private static final int RING_SAMPLES = 16;
    private static final int[][] OUTER_8 = {{-1, -1}, {0, -1}, {1, -1}, {1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}};

    private boolean turnColumnBlocked(int x, int y, int z) {
        long key = BlockPos.asLong(x, y, z);
        byte known = this.turnColumnCache.get(key);
        if (known != -1) return known != 0;
        BlockPathTypes type = PATH_TYPES[cell(this.level, x, y, z) & 0x3F];
        boolean blocked = type == BlockPathTypes.FENCE || this.mob.getPathfindingMalus(type) < 0.0F;
        this.turnColumnCache.put(key, (byte) (blocked ? 1 : 0));
        return blocked;
    }

    private float peerSpacingMalus(Node node) {
        if (this.peerX.length == 0) return 0.0F;
        double cx = node.x + this.entityWidth * 0.5;
        double cz = node.z + this.entityDepth * 0.5;
        float malus = 0.0F;
        for (int i = 0; i < this.peerX.length; i++) {
            double dx = cx - this.peerX[i];
            double dz = cz - this.peerZ[i];
            double dist = Math.sqrt(dx * dx + dz * dz);
            double soft = this.peerSoft[i];
            if (dist >= soft) continue;
            malus += VehiclePeerSpacing.PATH_PENALTY * (float) (1.0 - dist / soft);
        }
        return malus;
    }

    @Override
    public BlockPathTypes getBlockPathType(BlockGetter level, int x, int y, int z) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, y, z);
        BlockPathTypes blockpathtypes = rawType(level, pos);
        if (blockpathtypes == BlockPathTypes.OPEN && y >= level.getMinBuildHeight() + 1) {
            BlockPathTypes below = rawType(level, pos.set(x, y - 1, z));
            blockpathtypes = below != BlockPathTypes.WALKABLE && below != BlockPathTypes.OPEN && below != BlockPathTypes.WATER && below != BlockPathTypes.LAVA ? BlockPathTypes.WALKABLE : BlockPathTypes.OPEN;
            if (below == BlockPathTypes.DAMAGE_FIRE) {
                blockpathtypes = BlockPathTypes.DAMAGE_FIRE;
            }
            if (below == BlockPathTypes.DAMAGE_OTHER) {
                blockpathtypes = BlockPathTypes.DAMAGE_OTHER;
            }
            if (below == BlockPathTypes.STICKY_HONEY) {
                blockpathtypes = BlockPathTypes.STICKY_HONEY;
            }
            if (below == BlockPathTypes.POWDER_SNOW) {
                blockpathtypes = BlockPathTypes.DANGER_POWDER_SNOW;
            }
            if (below == BlockPathTypes.DAMAGE_CAUTIOUS) {
                blockpathtypes = BlockPathTypes.DAMAGE_CAUTIOUS;
            }
            // A canopy or trunk top is not ground for a hull: a route across it is how hulls ended up perched.
            if (blockpathtypes == BlockPathTypes.WALKABLE
                    && DrivableGround.treeBlock(level.getBlockState(pos), this.treeFellingActive)) {
                blockpathtypes = BlockPathTypes.BLOCKED;
            }
        }
        return blockpathtypes;
    }

    private static BlockPathTypes rawType(BlockGetter level, BlockPos pos) {
        return level.getBlockState(pos).is(AiBlockRules.Tags.SOLID) ? BlockPathTypes.BLOCKED : getBlockPathTypeRaw(level, pos);
    }
}
