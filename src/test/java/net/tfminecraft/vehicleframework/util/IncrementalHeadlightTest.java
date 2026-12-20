package net.tfminecraft.vehicleframework.util;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import com.ticxo.modelengine.api.model.ActiveModel;
import com.ticxo.modelengine.api.model.bone.ModelBone;

import net.tfminecraft.vehicleframework.vehicles.handlers.UtilityHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.utility.DirectionalLight;

class IncrementalHeadlightTest {

    private World world;
    private UUID worldId;
    private Map<String, FakeBlock> blocks;
    private boolean chunkLoaded;

    private static final class FakeBlock {
        final Block mock = mock(Block.class);
        final Levelled levelled = mock(Levelled.class);
        Material type = Material.AIR;
        int level = 0;
        int writes;

        FakeBlock(int x, int y, int z) {
            when(mock.getX()).thenReturn(x);
            when(mock.getY()).thenReturn(y);
            when(mock.getZ()).thenReturn(z);
            when(mock.getType()).thenAnswer(c -> type);
            when(mock.getBlockData()).thenReturn(levelled);
            when(levelled.getLevel()).thenAnswer(c -> level);
            doAnswer(c -> { level = c.getArgument(0); return null; }).when(levelled).setLevel(anyInt());
            doAnswer(c -> {
                type = c.getArgument(0);
                writes++;
                return null;
            }).when(mock).setType(any(Material.class));
            doAnswer(c -> {
                type = c.getArgument(0);
                writes++;
                return null;
            }).when(mock).setType(any(Material.class), anyBoolean());
            doAnswer(c -> {
                BlockData d = c.getArgument(0);
                if (d instanceof Levelled l) {
                    type = Material.LIGHT;
                    level = l.getLevel();
                }
                writes++;
                return null;
            }).when(mock).setBlockData(any(BlockData.class), anyBoolean());
        }
    }

    @BeforeEach
    void setup() {
        LightEffect.clearAll();
        world = mock(World.class);
        worldId = UUID.randomUUID();
        blocks = new HashMap<>();
        chunkLoaded = true;
        when(world.getUID()).thenReturn(worldId);
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenAnswer(c -> chunkLoaded);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(c -> {
            int x = c.getArgument(0);
            int y = c.getArgument(1);
            int z = c.getArgument(2);
            return fakeBlock(x, y, z).mock;
        });
    }

    @AfterEach
    void cleanup() {
        LightEffect.clearAll();
    }

    private FakeBlock fakeBlock(int x, int y, int z) {
        return blocks.computeIfAbsent(x + "," + y + "," + z, k -> new FakeBlock(x, y, z));
    }

    @Test
    void unchangedBlocksAreNotRewrittenAcrossTicksAndRefCountsOverlapAndAdjustLevels() {
        Object beamA = new Object();
        Object beamB = new Object();
        LightEffect.BlockKey shared = new LightEffect.BlockKey(worldId, 1, 64, 1);
        LightEffect.BlockKey onlyA = new LightEffect.BlockKey(worldId, 1, 64, 2);
        LightEffect.BlockKey movedA = new LightEffect.BlockKey(worldId, 1, 64, 3);

        LightEffect.syncOwner(beamA, world, Map.of(shared, 10, onlyA, 15));
        assertEquals(Material.LIGHT, fakeBlock(1, 64, 1).type);
        assertEquals(Material.LIGHT, fakeBlock(1, 64, 2).type);
        int writesAfterFirst = fakeBlock(1, 64, 1).writes;
        assertTrue(writesAfterFirst > 0);

        // Same desired set on next tick: zero additional world writes.
        LightEffect.syncOwner(beamA, world, Map.of(shared, 10, onlyA, 15));
        assertEquals(writesAfterFirst, fakeBlock(1, 64, 1).writes);

        // Second overlapping beam with higher level (15 > 10) upgrades block level.
        LightEffect.syncOwner(beamB, world, Map.of(shared, 15));
        assertEquals(2, LightEffect.refCount(shared));
        assertTrue(fakeBlock(1, 64, 1).writes > writesAfterFirst);

        // Incremental diff when beam A moves from onlyA -> movedA.
        LightEffect.syncOwner(beamA, world, Map.of(shared, 10, movedA, 15));
        assertEquals(Material.AIR, fakeBlock(1, 64, 2).type);
        assertEquals(Material.LIGHT, fakeBlock(1, 64, 3).type);

        // Releasing beam B downgrades shared back to beam A's level (10).
        LightEffect.releaseOwner(beamB);
        assertEquals(Material.LIGHT, fakeBlock(1, 64, 1).type);
        assertEquals(1, LightEffect.refCount(shared));

        // Releasing beam A removes remaining blocks with applyPhysics=false.
        LightEffect.releaseOwner(beamA);
        assertEquals(Material.AIR, fakeBlock(1, 64, 1).type);
        verify(fakeBlock(1, 64, 1).mock).setType(Material.AIR, false);
        assertEquals(0, LightEffect.activeBlockCount());
    }

    @Test
    void edgeGuardsCoverNullOwnersWrongWorldsOutOfHeightPreparedBlockDataAndUnloadCleanup() {
        LightEffect.syncOwner(null, world, Map.of());
        LightEffect.releaseOwner(null);
        LightEffect.onChunkUnload(null, 0, 0);
        LightEffect.onWorldUnload(null);
        LightEffect.onChunkUnload(world, 0, 0);
        LightEffect.onWorldUnload(world);

        Object beam = new Object();
        // Out of height bounds and mismatched world IDs are rejected cleanly.
        LightEffect.BlockKey tooHigh = new LightEffect.BlockKey(worldId, 0, 400, 0);
        LightEffect.BlockKey otherWorld = new LightEffect.BlockKey(UUID.randomUUID(), 0, 64, 0);
        LightEffect.syncOwner(beam, world, Map.of(tooHigh, 15, otherWorld, 15));
        assertEquals(0, LightEffect.activeBlockCount());

        // Solid block cannot be overwritten with light.
        fakeBlock(5, 64, 5).type = Material.STONE;
        LightEffect.BlockKey solidKey = new LightEffect.BlockKey(worldId, 5, 64, 5);
        LightEffect.syncOwner(beam, world, Map.of(solidKey, 15));
        assertEquals(0, LightEffect.activeBlockCount());

        // Prepared BlockData path via Bukkit.createBlockData + onWorldUnload + clearAll.
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.createBlockData(Material.LIGHT)).thenAnswer(c -> {
                Levelled prepared = mock(Levelled.class);
                int[] lvl = {0};
                when(prepared.getLevel()).thenAnswer(x -> lvl[0]);
                doAnswer(x -> { lvl[0] = x.getArgument(0); return null; }).when(prepared).setLevel(anyInt());
                return prepared;
            });
            LightEffect.BlockKey k1 = new LightEffect.BlockKey(worldId, 2, 64, 2);
            LightEffect.BlockKey k2 = new LightEffect.BlockKey(worldId, 20, 64, 20);
            LightEffect.syncOwner(beam, world, Map.of(k1, 15, k2, 15));
            assertEquals(2, LightEffect.activeBlockCount());

            // Unload chunk (0,0) removes k1, leaves k2 in chunk (1,1).
            LightEffect.onChunkUnload(world, 0, 0);
            assertEquals(1, LightEffect.activeBlockCount());
            assertEquals(Material.AIR, fakeBlock(2, 64, 2).type);
            assertEquals(Material.LIGHT, fakeBlock(20, 64, 20).type);

            // World unload removes remaining k2.
            LightEffect.onWorldUnload(world);
            assertEquals(0, LightEffect.activeBlockCount());
            assertEquals(Material.AIR, fakeBlock(20, 64, 20).type);

            // Re-acquire then clearAll removes all.
            LightEffect.syncOwner(beam, world, Map.of(k1, 15));
            assertEquals(1, LightEffect.activeBlockCount());
            LightEffect.clearAll();
            assertEquals(0, LightEffect.activeBlockCount());
            assertEquals(Material.AIR, fakeBlock(2, 64, 2).type);
        }

        // Syncing an existing owner to empty desired map releases its blocks.
        LightEffect.BlockKey k3 = new LightEffect.BlockKey(worldId, 3, 64, 3);
        LightEffect.syncOwner(beam, world, Map.of(k3, 15));
        LightEffect.syncOwner(beam, world, null);
        assertEquals(0, LightEffect.activeBlockCount());

        // External block replacement (stone, different-level LIGHT, or waterlogged LIGHT) is never overwritten.
        LightEffect.syncOwner(beam, world, Map.of(k3, 15));
        fakeBlock(3, 64, 3).type = Material.STONE;
        LightEffect.releaseOwner(beam);
        assertEquals(Material.STONE, fakeBlock(3, 64, 3).type);

        LightEffect.BlockKey k4 = new LightEffect.BlockKey(worldId, 7, 64, 7);
        LightEffect.syncOwner(beam, world, Map.of(k4, 15));
        fakeBlock(7, 64, 7).level = 7; // externally replaced with a different light level
        LightEffect.releaseOwner(beam);
        assertEquals(Material.LIGHT, fakeBlock(7, 64, 7).type);

        LightEffect.BlockKey k5 = new LightEffect.BlockKey(worldId, 8, 64, 8);
        LightEffect.syncOwner(beam, world, Map.of(k5, 15));
        org.bukkit.block.data.type.Light waterloggedLight = mock(org.bukkit.block.data.type.Light.class);
        when(waterloggedLight.isWaterlogged()).thenReturn(true);
        when(fakeBlock(8, 64, 8).mock.getBlockData()).thenReturn(waterloggedLight);
        LightEffect.releaseOwner(beam);
        assertEquals(Material.LIGHT, fakeBlock(8, 64, 8).type);

        // Unloaded chunk never calls getBlockAt; releasing a light in an unloaded chunk skips world write.
        LightEffect.BlockKey unloadRel = new LightEffect.BlockKey(worldId, 6, 64, 6);
        LightEffect.syncOwner(beam, world, Map.of(unloadRel, 15));
        chunkLoaded = false;
        LightEffect.releaseOwner(beam);
        LightEffect.syncOwner(beam, null, Map.of(unloadRel, 15));
        LightEffect.syncOwner(beam, world, Map.of(new LightEffect.BlockKey(worldId, 100, 64, 100), 15));
        assertEquals(0, LightEffect.activeBlockCount());
        verify(world, never()).getBlockAt(100, 64, 100);
    }

    @Test
    void directionalLightAndUtilityHandlerCoverToggleClearNullAndZeroVectors() {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("lights.front.vector", "base.align");
        cfg.set("lights.front.power", 2);
        cfg.set("lights.front.falloff", 1);

        // Template DirectionalLight has null VectorBone -> tick releases cleanly.
        UtilityHandler template = new UtilityHandler(cfg);
        DirectionalLight templateLight = template.getLights().get(0);
        assertFalse(templateLight.isActive());
        templateLight.toggle();
        assertTrue(templateLight.isActive());
        assertDoesNotThrow(() -> templateLight.tick(List.of()));
        templateLight.toggle();
        assertFalse(templateLight.isActive());

        // Live DirectionalLight with coincident bones (zero vector) and NaN coordinates.
        ActiveModel model = mock(ActiveModel.class);
        ModelBone base = mock(ModelBone.class);
        ModelBone align = mock(ModelBone.class);
        when(base.getBoneId()).thenReturn("base");
        when(align.getBoneId()).thenReturn("align");
        when(base.getLocation()).thenReturn(new Location(world, 0, 64, 0));
        when(align.getLocation()).thenReturn(new Location(world, 0, 64, 0));
        when(model.getBone("base")).thenReturn(java.util.Optional.of(base));
        when(model.getBone("align")).thenReturn(java.util.Optional.of(align));

        UtilityHandler live = new UtilityHandler(model, template);
        live.getLights().get(0).toggle();
        assertDoesNotThrow(() -> live.tick(List.of()));
        assertEquals(0, LightEffect.activeBlockCount());

        when(base.getLocation()).thenReturn(new Location(world, Double.NaN, 64, 0));
        assertDoesNotThrow(() -> live.tick(List.of()));
        live.clearLights();
        assertEquals(0, LightEffect.activeBlockCount());

        // onWorldUnload with a different world leaves other worlds' lights intact.
        World otherWorld = mock(World.class);
        when(otherWorld.getUID()).thenReturn(UUID.randomUUID());
        LightEffect.BlockKey k = new LightEffect.BlockKey(worldId, 4, 64, 4);
        LightEffect.syncOwner(live, world, Map.of(k, 15));
        LightEffect.onWorldUnload(otherWorld);
        assertEquals(1, LightEffect.activeBlockCount());
        LightEffect.onChunkUnload(otherWorld, 0, 0);
        assertEquals(1, LightEffect.activeBlockCount());
        LightEffect.clearAll();
    }
}
