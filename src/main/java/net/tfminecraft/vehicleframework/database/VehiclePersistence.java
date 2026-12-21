package net.tfminecraft.vehicleframework.database;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.tfminecraft.vehicleframework.VFLogger;
import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.data.StoredVehicleMeta;
import net.tfminecraft.vehicleframework.loaders.VehicleLoader;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.Vehicle;
import net.tfminecraft.vehicleframework.vehicles.HealthDecayRule;
import net.tfminecraft.vehicleframework.vehicles.VehicleHealthDecay;

public final class VehiclePersistence {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Object WRITER_LOCK = new Object();
	private static final Map<VehicleRepository, WriteTracker> TRACKERS = new WeakHashMap<>();
	private static ExecutorService asyncWriter;

	private final VehicleRepository repository;

	private record QueuedSnapshot(VehicleSnapshot snapshot, long seq) {
	}

	/**
	 * Per-repository monotonic write-generation and tombstone tracker. Ensures queued async
	 * checkpoint snapshots can never overwrite a newer main-thread save/unload or resurrect a
	 * tombstoned vehicle.
	 */
	private static final class WriteTracker {
		private final AtomicLong seq = new AtomicLong();
		private final Map<String, Long> latestSeq = new ConcurrentHashMap<>();
		private final Set<String> tombstoned = ConcurrentHashMap.newKeySet();
		private int pendingBatches;

		synchronized long recordLive(String uuid) {
			long next = seq.incrementAndGet();
			tombstoned.remove(uuid);
			latestSeq.put(uuid, next);
			return next;
		}

		synchronized void recordTombstone(String uuid) {
			long next = seq.incrementAndGet();
			tombstoned.add(uuid);
			latestSeq.put(uuid, next);
		}

		synchronized boolean isCurrentAndLive(String uuid, long expectedSeq) {
			if (uuid == null || uuid.isBlank() || tombstoned.contains(uuid)) {
				return false;
			}
			Long latest = latestSeq.get(uuid);
			return latest == null || latest <= expectedSeq;
		}

		synchronized void beginBatch() {
			pendingBatches++;
		}

		synchronized void endBatch() {
			if (pendingBatches > 0 && --pendingBatches == 0) {
				latestSeq.clear();
				tombstoned.clear();
			}
		}
	}

	public VehiclePersistence(VehicleRepository repository) {
		this.repository = repository;
	}

	public static VehiclePersistence current() {
		VehicleRepository repository = VehicleFramework.getVehicleRepository();
		if (repository == null) {
			return null;
		}
		return new VehiclePersistence(repository);
	}

	public VehicleRepository repository() {
		return repository;
	}

	private static WriteTracker trackerFor(VehicleRepository repo) {
		synchronized (TRACKERS) {
			return TRACKERS.computeIfAbsent(repo, k -> new WriteTracker());
		}
	}

	private static ExecutorService writerExecutor() {
		synchronized (WRITER_LOCK) {
			if (asyncWriter == null || asyncWriter.isShutdown() || asyncWriter.isTerminated()) {
				asyncWriter = Executors.newSingleThreadExecutor(r -> {
					Thread t = new Thread(r, "VF-SQLite-Writer");
					t.setDaemon(true);
					return t;
				});
			}
			return asyncWriter;
		}
	}

	/** Waits for all queued async persistence tasks to finish cleanly. */
	public static void flushAsync() {
		ExecutorService exec;
		synchronized (WRITER_LOCK) {
			exec = asyncWriter;
		}
		if (exec == null || exec.isShutdown() || exec.isTerminated()) {
			return;
		}
		CompletableFuture.runAsync(() -> {}, exec).join();
	}

	/** Flushes pending async writes and shuts down the background writer thread (for disable). */
	public static void shutdownAsync() {
		ExecutorService exec;
		synchronized (WRITER_LOCK) {
			exec = asyncWriter;
			asyncWriter = null;
		}
		if (exec == null) {
			return;
		}
		CompletableFuture.runAsync(() -> {}, exec).join();
		exec.shutdown();
	}

	public boolean saveLive(ActiveVehicle vehicle) {
		return saveLiveResult(vehicle).isSaved();
	}

	public VehiclePersistResult saveLiveResult(ActiveVehicle vehicle) {
		if (repository == null) {
			return VehiclePersistResult.failed("SQLite is not open");
		}
		try {
			ActiveVehicleSnapshotFactory.SnapshotAttempt attempt = ActiveVehicleSnapshotFactory.tryFromLive(vehicle);
			if (attempt.snapshot().isEmpty()) {
				return resolveFailedLiveSave(uuidOf(vehicle), attempt.failureReason());
			}
			VehicleSnapshot snapshot = attempt.snapshot().get();
			WriteTracker tracker = trackerFor(repository);
			boolean written;
			synchronized (tracker) {
				tracker.recordLive(snapshot.getUuid());
				written = repository.saveLive(snapshot);
			}
			if (written) {
				return VehiclePersistResult.saved();
			}
			return resolveFailedLiveSave(uuidOf(vehicle), "SQL wrote 0 rows");
		} catch (Exception ex) {
			String message = ex.getMessage();
			return resolveFailedLiveSave(
					uuidOf(vehicle),
					message == null || message.isBlank() ? "SQLite save failed" : "SQLite save failed: " + message);
		}
	}

	/**
	 * Captures immutable snapshots on the calling (main) thread, then writes the batch,
	 * runs a PASSIVE WAL checkpoint, and optionally performs a {@code VACUUM INTO} backup
	 * on the single ordered background writer thread. Never touches Bukkit objects off-thread.
	 */
	public Future<?> checkpointAsync(
			Collection<ActiveVehicle> vehicles,
			boolean runBackup,
			BiConsumer<ActiveVehicle, VehiclePersistResult> onSnapshotFailure) {
		if (repository == null) {
			return CompletableFuture.completedFuture(null);
		}
		WriteTracker tracker = trackerFor(repository);
		List<QueuedSnapshot> queued = new ArrayList<>();
		if (vehicles != null) {
			for (ActiveVehicle vehicle : vehicles) {
				if (vehicle == null || vehicle.isDestroyed()) {
					continue;
				}
				ActiveVehicleSnapshotFactory.SnapshotAttempt attempt = ActiveVehicleSnapshotFactory.tryFromLive(vehicle);
				if (attempt.snapshot().isEmpty()) {
					VehiclePersistResult failed = resolveFailedLiveSave(uuidOf(vehicle), attempt.failureReason());
					if (failed.isFailed() && onSnapshotFailure != null) {
						onSnapshotFailure.accept(vehicle, failed);
					}
					continue;
				}
				VehicleSnapshot snapshot = attempt.snapshot().get();
				long seq = tracker.recordLive(snapshot.getUuid());
				queued.add(new QueuedSnapshot(snapshot, seq));
			}
		}
		File backupDir = null;
		if (runBackup) {
			File dataFolder = VehicleFramework.plugin == null ? null : VehicleFramework.plugin.getDataFolder();
			if (dataFolder != null) {
				backupDir = VehicleSqliteBackup.backupDir(dataFolder);
			}
		}
		return submitAsyncCheckpoint(queued, tracker, backupDir);
	}

	/** Package-private helper for direct snapshot-level async checkpointing and tests. */
	Future<?> submitSnapshotsAsync(List<VehicleSnapshot> snapshots, File backupDir) {
		if (repository == null) {
			return CompletableFuture.completedFuture(null);
		}
		WriteTracker tracker = trackerFor(repository);
		List<QueuedSnapshot> queued = new ArrayList<>();
		if (snapshots != null) {
			for (VehicleSnapshot snapshot : snapshots) {
				if (snapshot == null || snapshot.getUuid() == null || snapshot.getUuid().isBlank()) {
					continue;
				}
				long seq = tracker.recordLive(snapshot.getUuid());
				queued.add(new QueuedSnapshot(snapshot, seq));
			}
		}
		return submitAsyncCheckpoint(queued, tracker, backupDir);
	}

	private Future<?> submitAsyncCheckpoint(
			List<QueuedSnapshot> queued, WriteTracker tracker, File backupDir) {
		VehicleRepository repo = this.repository;
		tracker.beginBatch();
		return writerExecutor().submit(() -> {
			try {
				if (!queued.isEmpty()) {
					writeBatchWithGuards(repo, tracker, queued);
				}
				try {
					repo.checkpointWal(false);
				} catch (Exception ex) {
					log("SQLite async WAL checkpoint failed: " + ex.getMessage());
				}
				if (backupDir != null) {
					try {
						repo.vacuumIntoBackup(backupDir);
					} catch (Exception ex) {
						log("SQLite async VACUUM INTO backup failed: " + ex.getMessage());
					}
				}
			} finally {
				tracker.endBatch();
			}
		});
	}

	private static void writeBatchWithGuards(
			VehicleRepository repo, WriteTracker tracker, List<QueuedSnapshot> queued) {
		try {
			synchronized (tracker) {
				repo.runInTransaction(() -> {
					for (QueuedSnapshot item : queued) {
						String uuid = item.snapshot().getUuid();
						if (!tracker.isCurrentAndLive(uuid, item.seq())) {
							continue;
						}
						repo.saveLive(item.snapshot());
					}
				});
			}
			return;
		} catch (RuntimeException ex) {
			String message = ex.getMessage();
			log("SQLite async checkpoint transaction failed, saving vehicles one by one"
					+ (message == null || message.isBlank() ? "" : ": " + message));
		}
		for (QueuedSnapshot item : queued) {
			String uuid = item.snapshot().getUuid();
			try {
				synchronized (tracker) {
					if (!tracker.isCurrentAndLive(uuid, item.seq())) {
						continue;
					}
					repo.saveLive(item.snapshot());
				}
			} catch (Exception ex) {
				log("SQLite async save failed for " + uuid + ": " + ex.getMessage());
			}
		}
	}

	/**
	 * Saves the vehicles in one transaction, so a checkpoint waits for one commit instead of one per vehicle.
	 * If the transaction itself fails, each vehicle is saved on its own as before, so a rollback loses nothing.
	 */
	public Map<ActiveVehicle, VehiclePersistResult> saveLiveBatch(Collection<ActiveVehicle> vehicles) {
		Map<ActiveVehicle, VehiclePersistResult> results = new LinkedHashMap<>();
		if (vehicles == null || vehicles.isEmpty()) {
			return results;
		}
		if (repository != null) {
			try {
				WriteTracker tracker = trackerFor(repository);
				synchronized (tracker) {
					repository.runInTransaction(() -> {
						for (ActiveVehicle vehicle : vehicles) {
							results.put(vehicle, saveLiveResult(vehicle));
						}
					});
				}
				return results;
			} catch (RuntimeException ex) {
				String message = ex.getMessage();
				log("SQLite checkpoint transaction failed, saving vehicles one by one"
						+ (message == null || message.isBlank() ? "" : ": " + message));
				results.clear();
			}
		}
		for (ActiveVehicle vehicle : vehicles) {
			results.put(vehicle, saveLiveResult(vehicle));
		}
		return results;
	}

	public VehiclePersistResult resolveFailedLiveSave(String uuid, String reason) {
		String why = reason == null || reason.isBlank() ? "unknown" : reason;
		if (uuid != null && !uuid.isBlank() && repository != null) {
			try {
				if (repository.findLive(uuid).isPresent()) {
					return VehiclePersistResult.alreadyStored(why);
				}
			} catch (Exception ignored) {
				// fall through to failed
			}
		}
		return VehiclePersistResult.failed(why + ", no SQLite row");
	}

	private static String uuidOf(ActiveVehicle vehicle) {
		return vehicle == null ? null : vehicle.getUUID();
	}

	public boolean saveLive(VehicleSnapshot snapshot) {
		try {
			if (repository == null || snapshot == null) {
				return false;
			}
			WriteTracker tracker = trackerFor(repository);
			synchronized (tracker) {
				tracker.recordLive(snapshot.getUuid());
				return repository.saveLive(snapshot);
			}
		} catch (Exception ex) {
			log("SQLite save failed: " + ex.getMessage());
			return false;
		}
	}

	public Optional<IncompleteVehicle> loadIncomplete(String uuid) {
		try {
			Optional<VehicleSnapshot> snapshot = repository.findLive(uuid);
			if (snapshot.isEmpty()) {
				return Optional.empty();
			}
			return VehiclePayloadCodec.decode(snapshot.get().getPayloadJson(), snapshot.get().getUuid());
		} catch (Exception ex) {
			log("SQLite load failed for " + uuid + ": " + ex.getMessage());
			return Optional.empty();
		}
	}

	/** Serialize with checkpoints. A failed deletion must not invalidate a pending save. */
	public boolean deleteOwned(VehicleSnapshot row, boolean notifyOwnerService) {
		return deleteOwned(row, notifyOwnerService, null);
	}

	public boolean deleteOwned(VehicleSnapshot row, boolean notifyOwnerService, String refund) {
		try {
			WriteTracker tracker = trackerFor(repository);
			synchronized (tracker) {
				boolean deleted = refund == null ? repository.deleteOwned(row, notifyOwnerService)
						: repository.deleteOwned(row, notifyOwnerService, refund);
				if (!deleted) return false;
				tracker.recordTombstone(row.getUuid());
				return true;
			}
		} catch (Exception ex) {
			log("SQLite owner deletion failed for " + row.getUuid() + ": " + ex.getMessage());
			return false;
		}
	}

	public boolean tombstone(String uuid) {
		try {
			if (repository == null || uuid == null || uuid.isBlank()) {
				return false;
			}
			WriteTracker tracker = trackerFor(repository);
			synchronized (tracker) {
				tracker.recordTombstone(uuid);
				if (repository.tombstone(uuid) > 0) {
					return true;
				}
			}
			Optional<VehicleSnapshot> existing = repository.find(uuid);
			return existing.isEmpty() || existing.get().isDeleted();
		} catch (Exception ex) {
			log("SQLite tombstone failed for " + uuid + ": " + ex.getMessage());
			return false;
		}
	}

	public boolean checkpointWal(boolean truncate) {
		try {
			if (repository == null) {
				return false;
			}
			repository.checkpointWal(truncate);
			return true;
		} catch (Exception ex) {
			log("SQLite WAL checkpoint failed: " + ex.getMessage());
			return false;
		}
	}

	public boolean vacuumIntoBackup() {
		try {
			if (repository == null) {
				return false;
			}
			File dataFolder = VehicleFramework.plugin == null ? null : VehicleFramework.plugin.getDataFolder();
			if (dataFolder == null) {
				return false;
			}
			return repository.vacuumIntoBackup(VehicleSqliteBackup.backupDir(dataFolder));
		} catch (Exception ex) {
			log("SQLite VACUUM INTO backup failed: " + ex.getMessage());
			return false;
		}
	}

	public List<VehicleSnapshot> findChunk(String world, int chunkX, int chunkZ) {
		try {
			return repository.findChunk(world, chunkX, chunkZ);
		} catch (Exception ex) {
			log("SQLite chunk query failed: " + ex.getMessage());
			return List.of();
		}
	}

	public boolean hasLiveInChunk(String world, int chunkX, int chunkZ) {
		try {
			return repository.hasLiveInChunk(world, chunkX, chunkZ);
		} catch (Exception ex) {
			log("SQLite chunk occupancy check failed: " + ex.getMessage());
			return false;
		}
	}

	public Optional<VehicleSnapshot> findLive(String uuid) {
		try {
			return repository.findLive(uuid);
		} catch (Exception ex) {
			log("SQLite find failed for " + uuid + ": " + ex.getMessage());
			return Optional.empty();
		}
	}

	public Map<String, Integer> countByOwner(String owner, java.util.Collection<String> skipUuids) {
		try {
			return repository.countLiveByOwner(owner, skipUuids);
		} catch (Exception ex) {
			log("SQLite owner count failed: " + ex.getMessage());
			return Map.of();
		}
	}

	public List<StoredVehicleMeta> listByOwner(String owner) {
		try {
			return repository.listMetaByOwner(owner);
		} catch (Exception ex) {
			log("SQLite owner list failed: " + ex.getMessage());
			return List.of();
		}
	}

	public List<StoredVehicleMeta> listPlayerOwned() {
		try {
			return repository.listPlayerOwnedMeta();
		} catch (Exception ex) {
			log("SQLite player-owned list failed: " + ex.getMessage());
			return List.of();
		}
	}

	public Optional<StoredVehicleMeta> readMeta(String uuid) {
		try {
			return repository.readMeta(uuid);
		} catch (Exception ex) {
			log("SQLite meta read failed: " + ex.getMessage());
			return Optional.empty();
		}
	}

	public boolean applyStoredDecay(String uuid, double fractionOfMax, double minHealthFraction) {
		return applyStoredDecay(uuid, HealthDecayRule.of(fractionOfMax, minHealthFraction));
	}

	public boolean applyStoredDecay(String uuid, HealthDecayRule rule) {
		if (rule == null) {
			return false;
		}
		try {
			boolean[] saved = { false };
			WriteTracker tracker = trackerFor(repository);
			synchronized (tracker) {
				repository.runInTransaction(() -> {
					Optional<VehicleSnapshot> existing = repository.findLive(uuid);
					if (existing.isEmpty()) {
						return;
					}
					VehicleSnapshot row = existing.get();
					JsonObject root = JsonParser.parseString(row.getPayloadJson()).getAsJsonObject();
					String typeId = row.getTypeId();
					Vehicle template = VehicleLoader.getByString(typeId);
					if (template == null) {
						return;
					}
					boolean changed = VehicleHealthDecay.applyToJson(root, template, rule);
					if (!changed) {
						saved[0] = true;
						return;
					}
					VehicleSnapshot next = row.withPayload(
							GSON.toJson(root),
							row.getName(),
							row.getOwner(),
							System.currentTimeMillis());
					tracker.recordLive(next.getUuid());
					saved[0] = repository.saveLive(next);
				});
			}
			return saved[0];
		} catch (Exception ex) {
			log("SQLite decay failed for " + uuid + ": " + ex.getMessage());
			return false;
		}
	}

	private static void log(String message) {
		try {
			VFLogger.log(message);
		} catch (Exception ignored) {
			System.out.println("[VehicleFramework] Error! " + message);
		}
	}
}
