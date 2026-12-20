package net.tfminecraft.vehicleframework.tracks;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.UUID;

import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import net.tfminecraft.vehicleframework.VehicleFramework;

class TrackDisplayChunkIndexTest {

    @Test
    void emptyChunkLoadsUseReverseIndexWithoutRescanningRegistry() {
        TrackRegistry registry = mock(TrackRegistry.class);
        when(registry.version()).thenReturn(1L);
        TrackSpline spline = TrackSpline.fromPoints(
                UUID.randomUUID(),
                "world",
                false,
                List.of(new double[]{0, 64, 0}, new double[]{10, 64, 0}));
        TrackJunction incomplete = new TrackJunction(
                UUID.randomUUID(), spline.getId(), 5.0, 1, TrackJunction.Side.LEFT, null);
        when(registry.inWorld("world")).thenReturn(List.of(spline));
        when(registry.junctions()).thenReturn(List.of(incomplete));

        World world = mock(World.class);
        when(world.getName()).thenReturn("world");

        try (MockedStatic<VehicleFramework> vf = mockStatic(VehicleFramework.class);
             MockedStatic<org.bukkit.Bukkit> bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            vf.when(VehicleFramework::getInstance).thenReturn(null);
            vf.when(VehicleFramework::getTrackRegistry).thenReturn(registry);
            bukkit.when(() -> org.bukkit.Bukkit.getWorld("world")).thenReturn(world);

            TrackDisplayManager manager = new TrackDisplayManager();
            for (int cx = 10; cx < 30; cx++) {
                Chunk empty = mock(Chunk.class);
                when(empty.getWorld()).thenReturn(world);
                when(empty.getX()).thenReturn(cx);
                when(empty.getZ()).thenReturn(10);
                when(empty.getEntities()).thenReturn(new Entity[0]);
                manager.spawnChunk(empty);
            }
            // Reverse index is built once for registry version 1, not 20 times.
            verify(registry, times(1)).inWorld("world");

            // Registry version bump triggers exactly one rebuild.
            when(registry.version()).thenReturn(2L);
            Chunk another = mock(Chunk.class);
            when(another.getWorld()).thenReturn(world);
            when(another.getX()).thenReturn(50);
            when(another.getZ()).thenReturn(50);
            when(another.getEntities()).thenReturn(new Entity[0]);
            manager.spawnChunk(another);
            when(registry.junctionsOn(spline.getId())).thenReturn(List.of(incomplete));
            manager.spawnSwitchesForSpline(spline);
            verify(registry, times(2)).inWorld("world");
        }
    }
}
