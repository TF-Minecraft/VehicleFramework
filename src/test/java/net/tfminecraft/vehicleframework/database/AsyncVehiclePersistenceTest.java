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
    void failedOwnerDeletionDoesNotReportSuccess() {
        VehicleRepository repo = mock(VehicleRepository.class);
        var row = snapshot("veh-error", "Cart", 2);
        when(repo.deleteOwned(row, true)).thenThrow(new IllegalStateException("write failed"));
        assertFalse(new VehiclePersistence(repo).deleteOwned(row, true));
    }

    @Test
    void deletionRequiresTheInspectedRowAndSurvivesReopening() throws Exception {
        File file = tempDir.resolve("delete.db").toFile();
        VehicleRepository repo = VehicleRepository.open(file);
        try {
            VehiclePersistence persistence = new VehiclePersistence(repo);
            assertTrue(persistence.saveLive(snapshot("cart", "Before", 0)));
            VehicleSnapshot before = persistence.findLive("cart").orElseThrow();
            assertTrue(persistence.saveLive(snapshot("cart", "Changed", 1)));
            assertFalse(persistence.deleteOwned(before, true));
            var current = persistence.findLive("cart").orElseThrow();
            assertTrue(persistence.deleteOwned(current, true));
            assertFalse(persistence.deleteOwned(current, true));
        } finally {
            repo.close();
        }
        VehicleRepository reopened = VehicleRepository.open(file);
        try {
            assertTrue(reopened.findLive("cart").isEmpty());
            assertTrue(reopened.find("cart").orElseThrow().isDeleted());
            assertEquals(List.of("cart"), reopened.pendingOwnerCleanup());
            reopened.ownerCleanupDone("cart");
            assertTrue(reopened.pendingOwnerCleanup().isEmpty());
            assertTrue(reopened.saveLive(snapshot("restored", "Cart", 2)));
            assertTrue(reopened.deleteOwned(reopened.findLive("restored").orElseThrow(), true));
            assertTrue(reopened.saveLive(snapshot("restored", "Restored", 3)));
            assertTrue(reopened.pendingOwnerCleanup().isEmpty());
        } finally {
            reopened.close();
        }
    }

    @Test
    void queuedAsyncSnapshotDoesNotOverwriteNewerSyncSaveOrResurrectTombstone() throws Exception {
        File dbFile = tempDir.resolve("vehicles-race.db").toFile();
        VehicleRepository repo = VehicleRepository.open(dbFile);
        try {
            VehiclePersistence persistence = new VehiclePersistence(repo);

            assertTrue(persistence.saveLive(snapshot("veh-race", "Initial", 1.0)));
            assertTrue(persistence.saveLive(snapshot("veh-tomb", "Doomed", 2.0)));

            // The one writer thread stays busy until both newer writes are in, so the batch is always stale.
            var newerWritesDone = new java.util.concurrent.CountDownLatch(1);
            VehicleRepository busy = org.mockito.Mockito.mock(VehicleRepository.class);
            org.mockito.Mockito.doAnswer(ignored -> { newerWritesDone.await(10, TimeUnit.SECONDS); return null; }).when(busy).checkpointWal(false);
            new VehiclePersistence(busy).submitSnapshotsAsync(List.of(), null);
            var future = persistence.submitSnapshotsAsync(
                    List.of(snapshot("veh-race", "Stale Checkpoint", 5.0), snapshot("veh-tomb", "Resurrect Attempt", 6.0)),
                    null);
            assertTrue(persistence.saveLive(snapshot("veh-race", "Newer Unload", 50.0)));
            assertTrue(persistence.tombstone("veh-tomb"));
            newerWritesDone.countDown();

            future.get(10, TimeUnit.SECONDS);
            VehiclePersistence.flushAsync();

            assertEquals("Newer Unload", persistence.findLive("veh-race").orElseThrow().getName());
            assertTrue(persistence.findLive("veh-tomb").isEmpty());
        } finally {
            repo.close();
        }
    }

    @Test
    void transactionFallbackDeterministicallySkipsStaleAndTombstonedSnapshots() throws Exception {
        File dbFile = tempDir.resolve("vehicles-fallback-stale.db").toFile();
        VehicleRepository realRepo = VehicleRepository.open(dbFile);
        try {
            VehicleRepository spyRepo = spy(realRepo);
            VehiclePersistence persistence = new VehiclePersistence(spyRepo);
            assertTrue(persistence.saveLive(snapshot("veh-fb-1", "Initial 1", 1.0)));
            assertTrue(persistence.saveLive(snapshot("veh-fb-2", "Initial 2", 2.0)));

            // Pause the single async writer in checkpoint #1's checkpointWal (no tracker lock held),
            // queue checkpoint #2 behind it, then complete sync save + tombstone BEFORE #2 runs.
            java.util.concurrent.CountDownLatch inBarrierWal = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch releaseBarrierWal = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.atomic.AtomicBoolean firstWal = new java.util.concurrent.atomic.AtomicBoolean(true);
            doAnswer(inv -> {
                if (firstWal.compareAndSet(true, false)) {
                    inBarrierWal.countDown();
                    assertTrue(releaseBarrierWal.await(5, TimeUnit.SECONDS));
                }
                realRepo.checkpointWal(inv.getArgument(0));
                return null;
            }).when(spyRepo).checkpointWal(anyBoolean());

            var barrierFuture = persistence.submitSnapshotsAsync(List.of(), null);
            assertTrue(inBarrierWal.await(5, TimeUnit.SECONDS));

            // Force transaction failure on checkpoint #2 so it must use the per-item fallback loop.
            doThrow(new RuntimeException("simulated tx failure")).when(spyRepo).runInTransaction(any());
            java.util.concurrent.atomic.AtomicBoolean staleReachedSaveLive = new java.util.concurrent.atomic.AtomicBoolean(false);
            doAnswer(inv -> {
                VehicleSnapshot snap = inv.getArgument(0);
                if ("Stale Fallback".equals(snap.getName()) || "Resurrect Fallback".equals(snap.getName())) {
                    staleReachedSaveLive.set(true);
                }
                return realRepo.saveLive(snap);
            }).when(spyRepo).saveLive(any());

            var fallbackFuture = persistence.submitSnapshotsAsync(List.of(
                    snapshot("veh-fb-1", "Stale Fallback", 5.0),
                    snapshot("veh-fb-2", "Resurrect Fallback", 6.0)), null);

            // Deterministically complete newer save + tombstone BEFORE checkpoint #2 begins.
            assertTrue(persistence.saveLive(snapshot("veh-fb-1", "Newer Sync", 50.0)));
            assertTrue(persistence.tombstone("veh-fb-2"));

            releaseBarrierWal.countDown();
            barrierFuture.get(10, TimeUnit.SECONDS);
            fallbackFuture.get(10, TimeUnit.SECONDS);
            VehiclePersistence.flushAsync();

            assertFalse(staleReachedSaveLive.get(), "Stale or tombstoned fallback snapshots must never reach saveLive");
            assertEquals("Newer Sync", realRepo.findLive("veh-fb-1").orElseThrow().getName());
            assertTrue(realRepo.findLive("veh-fb-2").isEmpty(), "Fallback must never resurrect tombstoned vehicle");
        } finally {
            realRepo.close();
        }
    }

    @Test
    void transactionFallbackSerializesAgainstConcurrentSyncWritesOnTrackerMonitor() throws Exception {
        File dbFile = tempDir.resolve("vehicles-fallback-lock.db").toFile();
        VehicleRepository realRepo = VehicleRepository.open(dbFile);
        try {
            VehicleRepository spyRepo = spy(realRepo);
            VehiclePersistence persistence = new VehiclePersistence(spyRepo);

            doThrow(new RuntimeException("simulated tx failure")).when(spyRepo).runInTransaction(any());
            java.util.concurrent.CountDownLatch insideFallbackSave = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch releaseFallbackSave = new java.util.concurrent.CountDownLatch(1);
            doAnswer(inv -> {
                VehicleSnapshot snap = inv.getArgument(0);
                if ("veh-lock-0".equals(snap.getUuid())) {
                    insideFallbackSave.countDown();
                    assertTrue(releaseFallbackSave.await(5, TimeUnit.SECONDS));
                }
                return realRepo.saveLive(snap);
            }).when(spyRepo).saveLive(any());

            var future = persistence.submitSnapshotsAsync(List.of(snapshot("veh-lock-0", "Fallback", 1.0)), null);
            assertTrue(insideFallbackSave.await(5, TimeUnit.SECONDS));

            Thread syncThread = new Thread(
                    () -> assertTrue(persistence.saveLive(snapshot("veh-lock-0", "Sync", 2.0))),
                    "test-sync-contention");
            syncThread.start();

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (syncThread.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
                Thread.yield();
            }
            assertEquals(Thread.State.BLOCKED, syncThread.getState(),
                    "Concurrent sync save must block on tracker monitor during fallback write");

            releaseFallbackSave.countDown();
            syncThread.join(5000);
            future.get(10, TimeUnit.SECONDS);
            VehiclePersistence.flushAsync();

            assertEquals("Sync", realRepo.findLive("veh-lock-0").orElseThrow().getName());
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

    @Test void receiptAndTombstoneCommitTogetherAndCannotPayTwice() throws Exception {
        File file = tempDir.resolve("refund.db").toFile();
        VehicleRepository repo = VehicleRepository.open(file);
        try {
            var persistence = new VehiclePersistence(repo);
            var paid = java.util.Map.of("v.oak_log", 16);
            repo.recordBuild("car", "horse_cart", paid);
            assertNull(repo.receipt("car", "horse_cart"));
            repo.recordBuild("car", "small_car", paid);
            repo.recordBuild("car", "small_car", paid);
            var db = repo;
            assertThrows(IllegalStateException.class, () -> db.recordBuild("car", "small_car", java.util.Map.of("v.stick", 2)));
            assertTrue(persistence.saveLive(snapshot("car", "Car", 0)));
            var row = persistence.findLive("car").orElseThrow();
            assertFalse(persistence.deleteOwned(row, true, "wrong"));
            assertTrue(repo.findLive("car").isPresent());
            assertTrue(repo.refunds(row.getOwner()).isEmpty());
            assertTrue(persistence.deleteOwned(row, true, repo.receipt("car", "small_car")));
        } finally {
            repo.close();
        }
        repo = VehicleRepository.open(file);
        try {
            assertTrue(repo.refunds("player_other").isEmpty());
            assertEquals("pending", repo.refunds("player_TEST").getFirst().state());
            assertFalse(repo.beginDelivery("car", "player_other"));
            assertTrue(repo.beginDelivery("car", "Player_Test"));
            assertFalse(repo.beginDelivery("car", "player_test"));
            assertEquals("delivering", repo.refunds("player_TEST").getFirst().state());
            repo.finishDelivery("car");
            assertTrue(repo.refunds("player_test").isEmpty());
        } finally {
            repo.close();
        }
    }
}
