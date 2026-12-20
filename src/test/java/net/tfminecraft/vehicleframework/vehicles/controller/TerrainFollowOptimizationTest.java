package net.tfminecraft.vehicleframework.vehicles.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.bukkit.util.VoxelShape;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import net.tfminecraft.vehicleframework.bones.VectorBone;
import net.tfminecraft.vehicleframework.enums.Component;
import net.tfminecraft.vehicleframework.enums.Direction;
import net.tfminecraft.vehicleframework.enums.State;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.component.Harness;
import net.tfminecraft.vehicleframework.vehicles.handlers.StateHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.state.TerrainFollowConfig;

class TerrainFollowOptimizationTest {

    @Test
    void perStepBlockCacheQueriesEachBlockAtMostOnceAndPacesSmoothlyAtUnloadedEdges() {
        World world = mock(World.class);
        Map<String, Integer> blockReads = new HashMap<>();
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(c -> {
            int x = c.getArgument(0);
            int y = c.getArgument(1);
            int z = c.getArgument(2);
            blockReads.merge(x + "," + y + "," + z, 1, Integer::sum);
            Block b = mock(Block.class);
            VoxelShape shape = mock(VoxelShape.class);
            boolean wall = (x == 2 && y >= 64 && y <= 65);
            when(b.isPassable()).thenReturn(!wall);
            when(shape.getBoundingBoxes()).thenReturn(wall ? List.of(new BoundingBox(0, 0, 0, 1, 1, 1)) : List.of());
            when(b.getCollisionShape()).thenReturn(shape);
            when(b.getLocation()).thenReturn(new Location(world, x, y, z));
            when(b.getY()).thenReturn(y);
            return b;
        });
        when(world.rayTraceBlocks(any(Location.class), any(Vector.class), anyDouble(), any(FluidCollisionMode.class), anyBoolean()))
                .thenAnswer(c -> {
                    Location start = c.getArgument(0);
                    Vector dir = c.getArgument(1);
                    if (dir.getY() < -0.5) {
                        Block ground = mock(Block.class);
                        when(ground.isLiquid()).thenReturn(false);
                        when(ground.getLocation()).thenReturn(new Location(world, start.getBlockX(), 63, start.getBlockZ()));
                        when(ground.getY()).thenReturn(63);
                        VoxelShape shape = mock(VoxelShape.class);
                        when(shape.getBoundingBoxes()).thenReturn(List.of(new BoundingBox(0, 0, 0, 1, 1, 1)));
                        when(ground.getCollisionShape()).thenReturn(shape);
                        return new RayTraceResult(new Vector(start.getX(), 64.0, start.getZ()), ground, null);
                    }
                    return null;
                });

        LivingEntity entity = mock(LivingEntity.class);
        Location startLoc = new Location(world, 0.5, 64.0, 0.5);
        when(entity.isValid()).thenReturn(true);
        when(entity.getWorld()).thenReturn(world);
        when(entity.getLocation()).thenAnswer(c -> startLoc.clone());
        when(entity.getVelocity()).thenReturn(new Vector(0, 0, 0));
        when(entity.getBoundingBox()).thenReturn(new BoundingBox(-0.5, 64.0, -0.5, 1.5, 66.0, 1.5));

        ActiveVehicle v = mock(ActiveVehicle.class, RETURNS_DEEP_STUBS);
        when(v.getEntity()).thenReturn(entity);
        when(v.getUUID()).thenReturn(UUID.randomUUID().toString());
        when(v.getId()).thenReturn("small_car");
        when(v.getCurrentState().getType()).thenReturn(State.GROUND);

        VectorBone vector = mock(VectorBone.class);
        when(vector.getVector()).thenReturn(new Vector(1, 0, 0));
        BaseController base = mock(BaseController.class);
        when(base.horizontalMoveVector(any(), any(), any())).thenReturn(new Vector(0.65, 0, 0));

        TerrainFollowConfig cfg = new TerrainFollowConfig(true, 1, 0.25, 3, 1, 0.08, 0.98, List.of());

        try (MockedStatic<GroundEngineLog> log = mockStatic(GroundEngineLog.class)) {
            log.when(GroundEngineLog::isEnabled).thenReturn(false);
            TerrainFollowEngine.Result res = TerrainFollowEngine.step(v, vector, Direction.FORWARD, base, cfg);
            assertNotNull(res);
            assertFalse(blockReads.isEmpty());
            for (Map.Entry<String, Integer> entry : blockReads.entrySet()) {
                assertEquals(1, entry.getValue(), "Block " + entry.getKey() + " should be read at most once per step");
            }

            // Lookahead chunk (1,0) unloaded while current chunk (0,0) is loaded -> smooth pacing & unloaded forward ray.
            Location edgeLoc = new Location(world, 14.9, 64.0, 0.5);
            when(entity.getLocation()).thenAnswer(c -> edgeLoc.clone());
            when(entity.getBoundingBox()).thenReturn(new BoundingBox(14.0, 64.0, -0.5, 15.2, 66.0, 1.5));
            when(world.isChunkLoaded(anyInt(), anyInt())).thenAnswer(c -> ((int) c.getArgument(0)) <= 0);
            TerrainFollowEngine.Result paced = TerrainFollowEngine.step(v, vector, Direction.FORWARD, base, cfg);
            assertNotNull(paced);
            assertTrue(paced.location.getX() <= 14.9 + 0.65);

            // Immediate destination crosses into unloaded chunk -> smooth hold at boundary.
            when(entity.getBoundingBox()).thenReturn(new BoundingBox(14.5, 64.0, -0.5, 15.9, 66.0, 1.5));
            TerrainFollowEngine.Result boundaryHold = TerrainFollowEngine.step(v, vector, Direction.FORWARD, base, cfg);
            assertNotNull(boundaryHold);
            assertEquals(14.9, boundaryHold.location.getX(), 1e-6);

            // Current chunk unloaded -> zero-velocity hold with zero block reads.
            blockReads.clear();
            when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false);
            TerrainFollowEngine.Result held = TerrainFollowEngine.step(v, vector, Direction.FORWARD, base, cfg);
            assertNotNull(held);
            assertEquals(0.0, held.velocity.lengthSquared(), 1e-9);
            assertTrue(blockReads.isEmpty(), "Unloaded chunk must never trigger world.getBlockAt");

            // Non-finite location or box returns null cleanly.
            when(entity.getLocation()).thenReturn(new Location(world, Double.NaN, 64, 0));
            assertNull(TerrainFollowEngine.step(v, vector, Direction.FORWARD, base, cfg));
            when(entity.getLocation()).thenReturn(startLoc.clone());
            when(entity.getBoundingBox()).thenReturn(null);
            assertNull(TerrainFollowEngine.step(v, vector, Direction.FORWARD, base, cfg));
        }
    }

    @Test
    void stateHandlerFloatControllerAndBaseControllerGuardUnloadedChunksAndZeroVectors() {
        World world = mock(World.class);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false);

        ActiveVehicle v = mock(ActiveVehicle.class, RETURNS_DEEP_STUBS);
        LivingEntity entity = mock(LivingEntity.class);
        when(entity.isValid()).thenReturn(true);
        when(entity.getWorld()).thenReturn(world);
        when(entity.getLocation()).thenReturn(new Location(world, 0.5, 64.0, 0.5));
        when(entity.getVelocity()).thenReturn(new Vector(0, 0, 0));
        when(entity.getBoundingBox()).thenReturn(new BoundingBox(0, 64, 0, 1, 65, 1));
        when(v.getEntity()).thenReturn(entity);
        when(v.shouldFloat()).thenReturn(true);

        // StateHandler: unloaded chunk skips block reads; null entity skips safely.
        StateHandler sh = new StateHandler(v, new StateHandler(new YamlConfiguration()));
        sh.tick();
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
        when(v.getEntity()).thenReturn(null);
        sh.tick();
        when(v.getEntity()).thenReturn(entity);
        when(entity.getBoundingBox()).thenReturn(null);
        sh.tick();

        // FloatController: unloaded chunk never reads blocks.
        when(entity.getBoundingBox()).thenReturn(new BoundingBox(0, 64, 0, 1, 65, 1));
        FloatController fc = new FloatController();
        assertFalse(fc.touchesWater(v));
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());

        // BaseController: zero/NaN vector or NaN speed produces safe zero vector.
        BaseController bc = new BaseController();
        VectorBone zeroBone = mock(VectorBone.class);
        when(zeroBone.getVector()).thenReturn(new Vector(0, 0, 0));
        when(v.hasComponent(Component.ENGINE)).thenReturn(true);
        when(v.getCurrentState().getType()).thenReturn(State.GROUND);
        when(v.getAccessPanel().getSpeed()).thenReturn(0.5);
        assertEquals(0.0, bc.horizontalMoveVector(v, zeroBone, Direction.FORWARD).lengthSquared(), 1e-9);

        when(zeroBone.getVector()).thenReturn(new Vector(1, 0, 0));
        when(v.getAccessPanel().getSpeed()).thenReturn(Double.NaN);
        assertEquals(0.0, bc.horizontalMoveVector(v, zeroBone, Direction.FORWARD).lengthSquared(), 1e-9);

        Harness harness = mock(Harness.class);
        when(harness.hasMounts()).thenReturn(true);
        when(harness.getSpeed()).thenReturn(Double.NaN);
        when(v.hasComponent(Component.ENGINE)).thenReturn(false);
        when(v.hasComponent(Component.HARNESS)).thenReturn(true);
        when(v.getComponent(Component.HARNESS)).thenReturn(harness);
        assertEquals(0.0, bc.horizontalMoveVector(v, zeroBone, Direction.FORWARD).lengthSquared(), 1e-9);
    }

    @Test
    void coversFloatControllerUnloadedSubpathsStepBlockCacheEdgeCasesAndDeckReset() {
        // FloatController: unloaded chunk on lily-pad column, findWaterSurfaceY, isAreaLoaded, checkSink.
        World world = mock(World.class);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(world.isChunkLoaded(1, 0)).thenReturn(false);
        Block water = mock(Block.class);
        when(water.getType()).thenReturn(Material.WATER);
        when(water.isLiquid()).thenReturn(true);
        when(water.getRelative(any())).thenReturn(water);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(water);
        when(world.getBlockAt(any(Location.class))).thenReturn(water);

        ActiveVehicle boat = mock(ActiveVehicle.class, RETURNS_DEEP_STUBS);
        LivingEntity entity = mock(LivingEntity.class);
        when(entity.isValid()).thenReturn(true);
        when(entity.getWorld()).thenReturn(world);
        when(entity.getLocation()).thenReturn(new Location(world, 15.5, 64.0, 0.5));
        when(entity.getVelocity()).thenReturn(new Vector(0, 0, 0));
        // Box spans chunk 0 and unloaded chunk 1.
        when(entity.getBoundingBox()).thenReturn(new BoundingBox(15.0, 64.0, 0.0, 16.5, 65.0, 1.0));
        when(boat.getEntity()).thenReturn(entity);
        when(boat.shouldFloat()).thenReturn(true);
        when(boat.isDestroyed()).thenReturn(false);
        when(boat.getAccessPanel().getSpeed()).thenReturn(0.5);

        FloatController fc = new FloatController();
        // checkFloat checks deep water at centre (chunk 0 loaded) -> returns true -> breakLilyPads skips chunk 1.
        fc.calculateFloat(boat, new Vector(0, 0, 0));

        // Non-deep-water at centre, box spans unloaded chunk 1 -> isAreaLoaded returns false.
        Block air = mock(Block.class);
        when(air.getType()).thenReturn(Material.AIR);
        when(air.isLiquid()).thenReturn(false);
        when(air.getRelative(any())).thenReturn(air);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(air);
        when(world.getBlockAt(any(Location.class))).thenReturn(air);
        assertFalse(fc.touchesWater(boat));

        // FloatController: direct unloaded checks for findWaterSurfaceY and checkSink.
        assertNull(fc.findWaterSurfaceY(new Location(world, 20.5, 64.0, 0.5)));
        when(entity.getLocation()).thenReturn(new Location(world, 20.5, 64.0, 0.5));
        assertFalse(fc.checkSink(boat));

        // StepBlockCache: unloaded chunk returns UNLOADED_SENTINEL; non-passable empty shape caches EMPTY_BOXES.
        TerrainFollowEngine.StepBlockCache cache = new TerrainFollowEngine.StepBlockCache(world);
        Block emptySolid = mock(Block.class);
        VoxelShape emptyShape = mock(VoxelShape.class);
        when(emptyShape.getBoundingBoxes()).thenReturn(List.of());
        when(emptySolid.isPassable()).thenReturn(false);
        when(emptySolid.getCollisionShape()).thenReturn(emptyShape);
        when(emptySolid.getLocation()).thenReturn(new Location(world, 0, 64, 0));
        when(world.getBlockAt(0, 64, 0)).thenReturn(emptySolid);
        assertEquals(0, cache.collisionBoxes(0, 64, 0).length);
        assertSame(cache.collisionBoxes(20, 64, 0), cache.collisionBoxes(21, 64, 0));

        // stackedTopY when block above is in unloaded chunk.
        Block edgeBlock = mock(Block.class);
        when(edgeBlock.getCollisionShape()).thenReturn(emptyShape);
        when(edgeBlock.getLocation()).thenReturn(new Location(world, 20, 64, 0));
        assertEquals(65.0, cache.stackedTopY(edgeBlock));

        // resolveProbeStarts skips NaN bone location, blank bone IDs, rayDown/destinationBlocked guard unloaded chunks.
        var model = mock(com.ticxo.modelengine.api.model.ActiveModel.class);
        var nanBone = mock(com.ticxo.modelengine.api.model.bone.ModelBone.class);
        when(nanBone.getLocation()).thenReturn(new Location(world, Double.NaN, 64, 0));
        doReturn(java.util.Optional.of(nanBone)).when(model).getBone("fl");
        when(boat.getModel()).thenReturn(model);
        TerrainFollowConfig probeCfg = new TerrainFollowConfig(true, 1, 0.25, 3, 1, 0.08, 0.98, List.of("fl", " "));
        assertTrue(TerrainFollowEngine.resolveProbeStarts(boat, probeCfg).isEmpty());
        assertNull(TerrainFollowEngine.rayDown(new Location(world, 20, 64, 0), 65.0, cache));
        assertTrue(TerrainFollowEngine.destinationBlocked(cache, new BoundingBox(19, 64, 0, 21, 65, 1), 0, 0, 0));
    }
}
