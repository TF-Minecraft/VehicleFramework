package net.tfminecraft.vehicleframework.database;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.File;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;

class AsyncVehiclePersistenceTest {

    @TempDir
    Path tempDir;

    @AfterEach
    void tearDown() {
        VehiclePersistence.shutdownAsync();
    }

    @Test
    void asyncCheckpointWritesSnapshotsAndProtectsAgainstStaleWritesAndTombstones() throws Exception {
        // Idle flush/shutdown before any writer is created.
        VehiclePersistence.flushAsync();
        VehiclePersistence.shutdownAsync();

        // Null repository guards.
        VehiclePersistence noRepo = new VehiclePersistence(null);
        noRepo.checkpointAsync(List.of(), true, null).get(5, TimeUnit.SECONDS);
        noRepo.submitSnapshotsAsync(List.of(), null).get(5, TimeUnit.SECONDS);

        File dbFile = tempDir.resolve("vehicles.db").toFile();
        File backupDir = tempDir.resolve("backups").toFile();
        VehicleRepository repo = VehicleRepository.open(dbFile);
        try {
            VehiclePersistence persistence = new VehiclePersistence(repo);

            VehicleSnapshot v1 = snapshot("veh-1", "Cart Old", 10.0);
            VehicleSnapshot v2 = snapshot("veh-2", "Cart Doomed", 20.0);
            VehicleSnapshot blank = snapshot(" ", "Blank", 0.0);

            persistence.submitSnapshotsAsync(Arrays.asList(null, blank, v1, v2), backupDir).get(10, TimeUnit.SECONDS);
            Optional<VehicleSnapshot> loaded1 = persistence.findLive("veh-1");
            assertTrue(loaded1.isPresent());
            assertEquals("Cart Old", loaded1.get().getName());
            assertTrue(backupDir.exists() && backupDir.listFiles() != null && backupDir.listFiles().length > 0);

            VehicleSnapshot v1New = snapshot("veh-1", "Cart New", 99.0);
            assertTrue(persistence.saveLive(v1New));
            assertTrue(persistence.tombstone("veh-2"));
            VehiclePersistence.flushAsync();

            assertEquals("Cart New", persistence.findLive("veh-1").orElseThrow().getName());
            assertTrue(persistence.findLive("veh-2").isEmpty(), "Tombstoned vehicle must stay deleted");
        } finally {
            repo.close();
        }
    }

    @Test
    void checkpointAsyncCapturesOnMainThreadReportsFailuresAndHandlesRollbackFallback() throws Exception {
        File dbFile = tempDir.resolve("vehicles-cb.db").toFile();
        VehicleRepository repo = VehicleRepository.open(dbFile);
        VehicleFramework prevPlugin = VehicleFramework.plugin;
        try {
            VehicleFramework plugin = mock(VehicleFramework.class);
            when(plugin.getDataFolder()).thenReturn(tempDir.toFile());
            VehicleFramework.plugin = plugin;

            VehiclePersistence persistence = new VehiclePersistence(repo);
            ActiveVehicle live = mock(ActiveVehicle.class);
            when(live.getUUID()).thenReturn("veh-live");
            when(live.isDestroyed()).thenReturn(false);
            ActiveVehicle destroyed = mock(ActiveVehicle.class);
            when(destroyed.isDestroyed()).thenReturn(true);
            ActiveVehicle broken = mock(ActiveVehicle.class);
            when(broken.getUUID()).thenReturn("veh-broken");
            when(broken.isDestroyed()).thenReturn(false);

            List<String> failedUuids = new ArrayList<>();
            try (MockedStatic<ActiveVehicleSnapshotFactory> factory = mockStatic(ActiveVehicleSnapshotFactory.class)) {
                factory.when(() -> ActiveVehicleSnapshotFactory.tryFromLive(live))
                        .thenReturn(ActiveVehicleSnapshotFactory.SnapshotAttempt.ok(snapshot("veh-live", "Live", 1.0)));
                factory.when(() -> ActiveVehicleSnapshotFactory.tryFromLive(broken))
                        .thenReturn(ActiveVehicleSnapshotFactory.SnapshotAttempt.fail("bad state"));

                persistence.checkpointAsync(
                        Arrays.asList(null, destroyed, live, broken),
                        true,
                        (v, res) -> failedUuids.add(v.getUUID()))
                        .get(10, TimeUnit.SECONDS);
            }
            assertEquals(List.of("veh-broken"), failedUuids);
            assertEquals("Live", persistence.findLive("veh-live").orElseThrow().getName());
        } finally {
            VehicleFramework.plugin = prevPlugin;
            repo.close();
        }

        // Mocked repository to exercise transaction rollback fallback (stale skip + live save + error).
        VehicleRepository failingRepo = mock(VehicleRepository.class);
        doThrow(new RuntimeException("tx failed")).when(failingRepo).runInTransaction(any());
        when(failingRepo.saveLive(any())).thenReturn(true).thenThrow(new RuntimeException("save failed"));
        doThrow(new RuntimeException("wal failed")).when(failingRepo).checkpointWal(anyBoolean());
        doThrow(new RuntimeException("backup failed")).when(failingRepo).vacuumIntoBackup(any());

        VehiclePersistence failingPersistence = new VehiclePersistence(failingRepo);
        var f = failingPersistence.submitSnapshotsAsync(
                List.of(snapshot("veh-ok", "Ok", 0.0), snapshot("veh-err", "Err", 0.0), snapshot("veh-stale", "Stale", 0.0)),
                tempDir.toFile());
        failingPersistence.tombstone("veh-stale");
        f.get(10, TimeUnit.SECONDS);
        verify(failingRepo).runInTransaction(any());
        verify(failingRepo).checkpointWal(false);
        verify(failingRepo).vacuumIntoBackup(any());
    }

    @Test
    void queuedAsyncSnapshotDoesNotOverwriteNewerSyncSaveOrResurrectTombstone() throws Exception {
        File dbFile = tempDir.resolve("vehicles-race.db").toFile();
        VehicleRepository repo = VehicleRepository.open(dbFile);
        try {
            VehiclePersistence persistence = new VehiclePersistence(repo);

            assertTrue(persistence.saveLive(snapshot("veh-race", "Initial", 1.0)));
            assertTrue(persistence.saveLive(snapshot("veh-tomb", "Doomed", 2.0)));

            var future = persistence.submitSnapshotsAsync(
                    List.of(snapshot("veh-race", "Stale Checkpoint", 5.0), snapshot("veh-tomb", "Resurrect Attempt", 6.0)),
                    null);
            assertTrue(persistence.saveLive(snapshot("veh-race", "Newer Unload", 50.0)));
            assertTrue(persistence.tombstone("veh-tomb"));

            future.get(10, TimeUnit.SECONDS);
            VehiclePersistence.flushAsync();

            assertEquals("Newer Unload", persistence.findLive("veh-race").orElseThrow().getName());
            assertTrue(persistence.findLive("veh-tomb").isEmpty());
        } finally {
            repo.close();
        }
    }

    @Test
    void transactionFallbackAtomicallyPreventsInterleavedNewerSaveAndTombstoneResurrection() throws Exception {
        File dbFile = tempDir.resolve("vehicles-fallback-race.db").toFile();
        VehicleRepository realRepo = VehicleRepository.open(dbFile);
        try {
            VehicleRepository spyRepo = spy(realRepo);
            VehiclePersistence persistence = new VehiclePersistence(spyRepo);
            assertTrue(persistence.saveLive(snapshot("veh-fb-1", "Initial 1", 1.0)));
            assertTrue(persistence.saveLive(snapshot("veh-fb-2", "Initial 2", 2.0)));

            // Force transaction failure so writeBatchWithGuards enters the per-item fallback loop.
            doThrow(new RuntimeException("simulated tx failure")).when(spyRepo).runInTransaction(any());

            // Pause inside item 0's synchronized(tracker) saveLive, attempt concurrent sync writes
            // on veh-fb-1 and veh-fb-2 (verifying they serialize on tracker), then let them win
            // before items 1 & 2 run their guarded fallback writes.
            java.util.concurrent.CountDownLatch insideItem0 = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch releaseItem0 = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch syncCompleted = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.atomic.AtomicBoolean staleWritten = new java.util.concurrent.atomic.AtomicBoolean(false);

            doAnswer(inv -> {
                VehicleSnapshot snap = inv.getArgument(0);
                if ("veh-fb-0".equals(snap.getUuid())) {
                    insideItem0.countDown();
                    assertTrue(releaseItem0.await(5, TimeUnit.SECONDS));
                    return realRepo.saveLive(snap);
                }
                if (syncCompleted.getCount() == 0
                        && ("Stale Fallback".equals(snap.getName()) || "Resurrect Fallback".equals(snap.getName()))) {
                    staleWritten.set(true);
                }
                return realRepo.saveLive(snap);
            }).when(spyRepo).saveLive(any());

            var future = persistence.submitSnapshotsAsync(List.of(
                    snapshot("veh-fb-0", "Barrier", 0.0),
                    snapshot("veh-fb-1", "Stale Fallback", 5.0),
                    snapshot("veh-fb-2", "Resurrect Fallback", 6.0)), null);

            assertTrue(insideItem0.await(5, TimeUnit.SECONDS));

            // Start concurrent sync save + tombstone while item 0 holds the tracker monitor.
            Thread syncThread = new Thread(() -> {
                assertTrue(persistence.saveLive(snapshot("veh-fb-1", "Newer Sync", 50.0)));
                assertTrue(persistence.tombstone("veh-fb-2"));
                syncCompleted.countDown();
            }, "test-sync-writer");
            syncThread.start();

            // Sync thread must remain blocked while item 0 holds the tracker monitor.
            assertFalse(syncCompleted.await(100, TimeUnit.MILLISECONDS),
                    "Sync save/tombstone must serialize against the guarded fallback write");

            releaseItem0.countDown();
            assertTrue(syncCompleted.await(5, TimeUnit.SECONDS));
            syncThread.join(5000);

            future.get(10, TimeUnit.SECONDS);
            VehiclePersistence.flushAsync();

            assertEquals("Newer Sync", realRepo.findLive("veh-fb-1").orElseThrow().getName());
            assertTrue(realRepo.findLive("veh-fb-2").isEmpty(), "Fallback must never resurrect tombstoned vehicle");
            assertFalse(staleWritten.get(), "Stale or tombstoned fallback snapshots must never be written after sync updates");
        } finally {
            realRepo.close();
        }
    }

    private static VehicleSnapshot snapshot(String uuid, String name, double x) {
        return new VehicleSnapshot(
                uuid,
                "small_car",
                name,
                "player_test",
                "world",
                x, 64.0, 0.0, 0f,
                (int) Math.floor(x) >> 4, 0,
                "{\"id\":\"small_car\"}",
                VehicleRepository.SCHEMA_VERSION,
                1,
                false,
                System.currentTimeMillis());
    }
}
