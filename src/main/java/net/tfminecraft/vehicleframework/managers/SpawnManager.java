package net.tfminecraft.vehicleframework.managers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import net.tfminecraft.vehicleframework.VFLogger;
import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.database.IncompleteVehicle;
import net.tfminecraft.vehicleframework.database.PersistenceLog;
import net.tfminecraft.vehicleframework.database.VehiclePersistence;
import net.tfminecraft.vehicleframework.database.VehicleSnapshot;
import net.tfminecraft.vehicleframework.loaders.VehicleLoader;
import net.tfminecraft.vehicleframework.tracks.TrainGhosts;
import net.tfminecraft.vehicleframework.util.SpawnLocation;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.Vehicle;

public class SpawnManager implements Listener {
	private static List<SpawnLocation> spawns = new ArrayList<>();

	private VehicleManager vehicleManager;
	private BukkitTask spawnTickTask;

	public SpawnManager(VehicleManager m) {
		vehicleManager = m;
	}

	public static boolean exists(SpawnLocation s) {
		for (SpawnLocation e : spawns) {
			if (e.getFile().equalsIgnoreCase(s.getFile())) {
				return true;
			}
		}
		return false;
	}

	public static void add(SpawnLocation s) {
		if (exists(s)) {
			return;
		}
		spawns.add(s);
	}

	public static void remove(SpawnLocation s) {
		if (!exists(s)) {
			return;
		}
		spawns.remove(s);
	}

	public static Optional<Location> findSpawnLocation(String vehicleUuid) {
		if (vehicleUuid == null || vehicleUuid.isBlank()) {
			return Optional.empty();
		}
		String uuid = stripJson(vehicleUuid);
		for (SpawnLocation spawn : spawns) {
			if (stripJson(spawn.getFile()).equalsIgnoreCase(uuid)) {
				return Optional.ofNullable(spawn.getLoc());
			}
		}
		return Optional.empty();
	}

	public void start() {
		PersistenceLog.spawnManagerStart(spawns.size());
		enqueueLoadedChunks();
		startTickCycle();
	}

	public void reload() {
		spawns.clear();
		enqueueLoadedChunks();
		startTickCycle();
	}

	public void save() {
		// SQLite is authoritative; queued rows stay in vehicles.db.
	}

	private void enqueueLoadedChunks() {
		for (World world : Bukkit.getWorlds()) {
			for (Chunk chunk : world.getLoadedChunks()) {
				enqueueChunk(chunk);
			}
		}
	}

	private void enqueueChunk(Chunk chunk) {
		VehiclePersistence persistence = VehiclePersistence.current();
		if (persistence == null) {
			return;
		}
		String world = chunk.getWorld().getName();
		int x = chunk.getX();
		int z = chunk.getZ();
		if (!persistence.hasLiveInChunk(world, x, z)) {
			return;
		}
		for (VehicleSnapshot snapshot : persistence.findChunk(world, x, z)) {
			enqueueSnapshot(snapshot);
		}
	}

	void enqueueSnapshot(VehicleSnapshot snapshot) {
		if (snapshot == null || snapshot.getUuid() == null || snapshot.isDeleted()) {
			return;
		}
		String uuid = snapshot.getUuid();
		// A car running on paper is not where its row says; its run spawns it.
		if (vehicleManager.getByUUID(uuid) != null || TrainGhosts.isGhost(uuid)) {
			return;
		}
		World world = Bukkit.getWorld(snapshot.getWorld());
		if (world == null) {
			return;
		}
		Location loc = new Location(
				world,
				snapshot.getX(),
				snapshot.getY(),
				snapshot.getZ(),
				snapshot.getYaw(),
				0f);
		SpawnLocation queued = new SpawnLocation(world.getChunkAt(snapshot.getChunkX(), snapshot.getChunkZ()), loc, uuid);
		add(queued);
		PersistenceLog.spawnQueued(uuid, loc, snapshot.getWorld() + " " + snapshot.getChunkX() + "," + snapshot.getChunkZ());
	}

	private void startTickCycle() {
		if (spawnTickTask != null) {
			spawnTickTask.cancel();
			spawnTickTask = null;
		}
		spawnTickTask = new BukkitRunnable() {
			@Override
			public void run() {
				List<SpawnLocation> snapshot = new ArrayList<>(spawns);
				for (SpawnLocation loc : snapshot) {
					if (!loc.hasNearby()) {
						continue;
					}
					trySpawn(loc);
				}
			}
		}.runTaskTimer(VehicleFramework.plugin, 0L, 20L);
	}

	/**
	 * Returns false when the queue entry must stay for a later retry.
	 */
	boolean trySpawn(SpawnLocation loc) {
		String uuid = stripJson(loc.getFile());
		if (vehicleManager.getByUUID(uuid) != null || TrainGhosts.isGhost(uuid)) {
			remove(loc);
			return true;
		}
		VehiclePersistence persistence = VehiclePersistence.current();
		if (persistence == null) {
			VFLogger.log("Failed to load queued vehicle " + uuid + ": SQLite is not open");
			return false;
		}
		Optional<IncompleteVehicle> loaded = persistence.loadIncomplete(uuid);
		IncompleteVehicle incomplete = loaded.orElse(null);
		PersistenceLog.spawnLoad(uuid, loc.getLoc());
		if (!isComplete(incomplete)) {
			VFLogger.log("Failed to load queued vehicle " + uuid);
			return false;
		}
		Vehicle v = VehicleLoader.getByString(incomplete.getId());
		if (v == null) {
			VFLogger.log("Unknown vehicle type " + incomplete.getId() + " for " + uuid);
			return false;
		}
		if (loc.getLoc() == null || loc.getLoc().getWorld() == null) {
			VFLogger.log("Missing world for queued vehicle " + uuid);
			return false;
		}
		ActiveVehicle spawned = vehicleManager.spawn(loc.getLoc(), v, incomplete);
		if (spawned == null) {
			return false;
		}
		remove(loc);
		return true;
	}

	/** Forgets any queued spawn of this vehicle. */
	public void dequeue(String uuid) {
		spawns.removeIf(queued -> stripJson(queued.getFile()).equalsIgnoreCase(uuid));
	}

	/** Queues a saved vehicle again from its row, if its chunk is loaded (else its chunk load will). */
	public void requeue(String uuid) {
		VehiclePersistence persistence = VehiclePersistence.current();
		Optional<VehicleSnapshot> row = persistence == null ? Optional.empty() : persistence.findLive(uuid);
		World world = row.map(found -> Bukkit.getWorld(found.getWorld())).orElse(null);
		if (world != null && world.isChunkLoaded(row.get().getChunkX(), row.get().getChunkZ())) {
			dequeue(uuid);
			enqueueSnapshot(row.get());
		}
	}

	/** Spawns a saved vehicle from its row now, replacing any queued spawn of it. */
	public boolean spawnNow(String uuid) {
		dequeue(uuid);
		VehiclePersistence persistence = VehiclePersistence.current();
		Optional<VehicleSnapshot> row = persistence == null ? Optional.empty() : persistence.findLive(uuid);
		if (row.isEmpty()) {
			return false;
		}
		enqueueSnapshot(row.get());
		return spawns.stream().filter(queued -> stripJson(queued.getFile()).equalsIgnoreCase(uuid)).findFirst()
				.map(this::trySpawn).orElse(false);
	}

	static boolean isComplete(IncompleteVehicle incomplete) {
		return incomplete != null && incomplete.getId() != null && !incomplete.getId().isBlank();
	}

	static String stripJson(String name) {
		if (name == null) {
			return "";
		}
		if (name.toLowerCase().endsWith(".json")) {
			return name.substring(0, name.length() - 5);
		}
		return name;
	}

	@EventHandler
	public void chunkLoad(ChunkLoadEvent e) {
		enqueueChunk(e.getChunk());
	}

	@EventHandler(priority = EventPriority.LOWEST)
	public void entitiesUnload(EntitiesUnloadEvent e) {
		// Entity sections can unload before the chunk itself (and before ME destroys its model).
		for (Entity entity : e.getEntities()) {
			unloadOrRunOnPaper(entity, "on entity unload");
		}
	}

	@SuppressWarnings("unchecked")
	@EventHandler(ignoreCancelled = true)
	public void chunkUnload(ChunkUnloadEvent e) {
		Chunk c = e.getChunk();
		HashMap<Entity, ActiveVehicle> vc = (HashMap<Entity, ActiveVehicle>) vehicleManager.get().clone();
		World world = c.getWorld();
		net.tfminecraft.vehicleframework.util.LightEffect.onChunkUnload(world, c.getX(), c.getZ());
		for (ActiveVehicle v : vc.values()) {
			v.chunkUnloading(world, c.getX(), c.getZ());
		}
		for (Map.Entry<Entity, ActiveVehicle> entry : vc.entrySet()) {
			ActiveVehicle v = entry.getValue();
			Entity entity = entry.getKey();
			if (!entityInChunk(entity, c)) {
				continue;
			}
			unloadOrRunOnPaper(entity, "on chunk unload");
		}
	}

	// A tape-driven train goes on paper as a whole; anything else, or a train that cannot, unloads.
	private void unloadOrRunOnPaper(Entity entity, String context) {
		ActiveVehicle vehicle = vehicleManager.get().get(entity);
		if (vehicle == null) {
			return;
		}
		TrainGhosts.tryConvert(vehicle, "unload");
		if (vehicleManager.get().get(entity) == vehicle) {
			vehicleManager.unload(vehicle, context);
		}
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void worldUnload(WorldUnloadEvent e) {
		net.tfminecraft.vehicleframework.util.LightEffect.onWorldUnload(e.getWorld());
		for (ActiveVehicle v : vehicleManager.get().values()) {
			v.worldUnloading(e.getWorld());
		}
	}

	static boolean entityInChunk(Entity entity, Chunk c) {
		if (entity == null || c == null) {
			return false;
		}
		try {
			// Bukkit may already mark an unloading entity invalid; it still needs VF/ME cleanup.
			Location loc = entity.getLocation();
			// getChunk() can load an unrelated chunk while another chunk is unloading.
			return c.getWorld().equals(loc.getWorld())
					&& (loc.getBlockX() >> 4) == c.getX()
					&& (loc.getBlockZ() >> 4) == c.getZ();
		} catch (Exception ex) {
			return false;
		}
	}
}
