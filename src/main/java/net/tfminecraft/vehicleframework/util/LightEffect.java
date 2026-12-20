package net.tfminecraft.vehicleframework.util;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.scheduler.BukkitRunnable;

import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.cache.Cache;

public class LightEffect {

	public record BlockKey(UUID worldId, int x, int y, int z) {
		public int chunkX() {
			return x >> 4;
		}

		public int chunkZ() {
			return z >> 4;
		}
	}

	private static final class LightEntry {
		final World world;
		final BlockKey key;
		final Map<Object, Integer> ownerLevels = new IdentityHashMap<>();
		int appliedLevel = -1;

		LightEntry(World world, BlockKey key) {
			this.world = world;
			this.key = key;
		}

		int maxLevel() {
			int max = 0;
			for (int lvl : ownerLevels.values()) {
				if (lvl > max) {
					max = lvl;
				}
			}
			return max;
		}
	}

	private static final Map<BlockKey, LightEntry> ACTIVE_LIGHTS = new HashMap<>();
	private static final Map<Object, Set<BlockKey>> OWNER_KEYS = new IdentityHashMap<>();
	private static final BlockData[] PREPARED_LIGHT_DATA = new BlockData[16];

	/**
	 * Applies an incremental diff for one light owner (e.g. a {@code DirectionalLight} beam).
	 * Unchanged blocks stay illuminated continuously without re-writing block data; blocks that
	 * leave the beam are released (and removed only when no other owner still illuminates them).
	 */
	public static void syncOwner(Object owner, World world, Map<BlockKey, Integer> desired) {
		if (owner == null) {
			return;
		}
		Map<BlockKey, Integer> target = desired == null ? Collections.emptyMap() : desired;
		Set<BlockKey> previous = OWNER_KEYS.get(owner);

		if (previous != null && !previous.isEmpty()) {
			Iterator<BlockKey> it = previous.iterator();
			while (it.hasNext()) {
				BlockKey key = it.next();
				if (!target.containsKey(key)) {
					it.remove();
					releaseEntry(owner, key);
				}
			}
			if (previous.isEmpty() && target.isEmpty()) {
				OWNER_KEYS.remove(owner);
				return;
			}
		}

		if (target.isEmpty() || world == null) {
			return;
		}

		Set<BlockKey> activeSet = OWNER_KEYS.computeIfAbsent(owner, k -> new HashSet<>());
		for (Map.Entry<BlockKey, Integer> entry : target.entrySet()) {
			BlockKey key = entry.getKey();
			int level = clampLevel(entry.getValue());
			if (acquireEntry(owner, world, key, level)) {
				activeSet.add(key);
			}
		}
		if (activeSet.isEmpty()) {
			OWNER_KEYS.remove(owner);
		}
	}

	/** Releases every block illuminated by {@code owner}. */
	public static void releaseOwner(Object owner) {
		if (owner == null) {
			return;
		}
		Set<BlockKey> keys = OWNER_KEYS.remove(owner);
		if (keys == null || keys.isEmpty()) {
			return;
		}
		for (BlockKey key : keys) {
			releaseEntry(owner, key);
		}
	}

	/** Removes and forgets managed lights in a chunk that is unloading. */
	public static void onChunkUnload(World world, int chunkX, int chunkZ) {
		if (world == null || ACTIVE_LIGHTS.isEmpty()) {
			return;
		}
		UUID worldId = world.getUID();
		Iterator<Map.Entry<BlockKey, LightEntry>> it = ACTIVE_LIGHTS.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<BlockKey, LightEntry> mapEntry = it.next();
			BlockKey key = mapEntry.getKey();
			if (worldId.equals(key.worldId()) && key.chunkX() == chunkX && key.chunkZ() == chunkZ) {
				LightEntry light = mapEntry.getValue();
				it.remove();
				detachOwners(light);
				clearBlockIfManagedLight(world, key, light.appliedLevel);
			}
		}
	}

	/** Removes and forgets managed lights in a world that is unloading. */
	public static void onWorldUnload(World world) {
		if (world == null || ACTIVE_LIGHTS.isEmpty()) {
			return;
		}
		UUID worldId = world.getUID();
		Iterator<Map.Entry<BlockKey, LightEntry>> it = ACTIVE_LIGHTS.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<BlockKey, LightEntry> mapEntry = it.next();
			BlockKey key = mapEntry.getKey();
			if (!worldId.equals(key.worldId())) {
				continue;
			}
			LightEntry light = mapEntry.getValue();
			it.remove();
			detachOwners(light);
			clearBlockIfManagedLight(world, key, light.appliedLevel);
		}
	}

	/** Clears every managed light in loaded chunks (used on plugin disable/reload). */
	public static void clearAll() {
		if (ACTIVE_LIGHTS.isEmpty() && OWNER_KEYS.isEmpty()) {
			return;
		}
		for (LightEntry entry : ACTIVE_LIGHTS.values()) {
			clearBlockIfManagedLight(entry.world, entry.key, entry.appliedLevel);
		}
		ACTIVE_LIGHTS.clear();
		OWNER_KEYS.clear();
	}

	public static int activeBlockCount() {
		return ACTIVE_LIGHTS.size();
	}

	public static int refCount(BlockKey key) {
		LightEntry entry = ACTIVE_LIGHTS.get(key);
		return entry == null ? 0 : entry.ownerLevels.size();
	}

	private static boolean acquireEntry(Object owner, World world, BlockKey key, int level) {
		if (key == null || world == null || !world.getUID().equals(key.worldId())) {
			return false;
		}
		if (key.y() < world.getMinHeight() || key.y() >= world.getMaxHeight()) {
			return false;
		}
		if (!world.isChunkLoaded(key.chunkX(), key.chunkZ())) {
			return false;
		}
		LightEntry existing = ACTIVE_LIGHTS.get(key);
		if (existing != null) {
			Integer prev = existing.ownerLevels.put(owner, level);
			int nextMax = existing.maxLevel();
			if (prev != null && nextMax == existing.appliedLevel) {
				// Unchanged block and level: keep illuminated without touching the world.
				return true;
			}
			if (nextMax != existing.appliedLevel) {
				Block b = world.getBlockAt(key.x(), key.y(), key.z());
				if (isManagedLight(b, existing.appliedLevel)) {
					applyLightBlockData(b, nextMax);
					existing.appliedLevel = nextMax;
				}
			}
			return true;
		}

		Block b = world.getBlockAt(key.x(), key.y(), key.z());
		if (b.getType() != Material.AIR) {
			return false;
		}
		applyLightBlockData(b, level);
		LightEntry entry = new LightEntry(world, key);
		entry.ownerLevels.put(owner, level);
		entry.appliedLevel = level;
		ACTIVE_LIGHTS.put(key, entry);
		return true;
	}

	private static void releaseEntry(Object owner, BlockKey key) {
		LightEntry entry = ACTIVE_LIGHTS.get(key);
		entry.ownerLevels.remove(owner);
		if (entry.ownerLevels.isEmpty()) {
			ACTIVE_LIGHTS.remove(key);
			clearBlockIfManagedLight(entry.world, key, entry.appliedLevel);
			return;
		}
		int nextMax = entry.maxLevel();
		if (nextMax != entry.appliedLevel) {
			World world = entry.world;
			if (world != null && world.isChunkLoaded(key.chunkX(), key.chunkZ())) {
				Block b = world.getBlockAt(key.x(), key.y(), key.z());
				if (isManagedLight(b, entry.appliedLevel)) {
					applyLightBlockData(b, nextMax);
					entry.appliedLevel = nextMax;
				}
			}
		}
	}

	private static void detachOwners(LightEntry light) {
		for (Object owner : light.ownerLevels.keySet()) {
			Set<BlockKey> owned = OWNER_KEYS.get(owner);
			if (owned != null) {
				owned.remove(light.key);
				if (owned.isEmpty()) {
					OWNER_KEYS.remove(owner);
				}
			}
		}
		light.ownerLevels.clear();
	}

	private static void clearBlockIfManagedLight(World world, BlockKey key, int expectedLevel) {
		if (world == null || !world.isChunkLoaded(key.chunkX(), key.chunkZ())) {
			return;
		}
		Block b = world.getBlockAt(key.x(), key.y(), key.z());
		// Guard against external block replacement (including waterlogged or different-level LIGHT).
		if (isManagedLight(b, expectedLevel)) {
			b.setType(Material.AIR, false);
		}
	}

	private static boolean isManagedLight(Block b, int expectedLevel) {
		if (b.getType() != Material.LIGHT) {
			return false;
		}
		BlockData data = b.getBlockData();
		if (data instanceof org.bukkit.block.data.Waterlogged waterlogged && waterlogged.isWaterlogged()) {
			return false;
		}
		if (data instanceof Levelled levelled && levelled.getLevel() != expectedLevel) {
			return false;
		}
		return true;
	}

	private static void applyLightBlockData(Block b, int level) {
		BlockData data = preparedLightData(level);
		if (data != null) {
			b.setBlockData(data, false);
			return;
		}
		// Fallback for unit-test mocks where Material.LIGHT.createBlockData() is unavailable.
		b.setType(Material.LIGHT, false);
		if (b.getBlockData() instanceof Levelled levelled) {
			levelled.setLevel(level);
			b.setBlockData(levelled, false);
		}
	}

	private static BlockData preparedLightData(int level) {
		int clamped = clampLevel(level);
		BlockData cached = PREPARED_LIGHT_DATA[clamped];
		if (cached != null) {
			return cached;
		}
		try {
			Levelled levelled = (Levelled) Material.LIGHT.createBlockData();
			levelled.setLevel(clamped);
			PREPARED_LIGHT_DATA[clamped] = levelled;
			return levelled;
		} catch (Exception ignored) {
			return null;
		}
	}

	private static int clampLevel(int level) {
		return Math.max(0, Math.min(15, level));
	}

	public void createTemporaryLight(Location loc, int lightLevel) {
		// Legacy one-shot helper preserved for compatibility; headlights use syncOwner().
		if (loc == null || loc.getWorld() == null
				|| !Double.isFinite(loc.getX()) || !Double.isFinite(loc.getY()) || !Double.isFinite(loc.getZ())) {
			return;
		}
		World world = loc.getWorld();
		if (!neighboursLoaded(world, loc.getBlockX(), loc.getBlockZ())) {
			return;
		}
		if (!loc.getBlock().getType().equals(Material.AIR)) {
			return;
		}
		if (Cache.lightLocations.contains(loc)) {
			return;
		}
		Cache.lightLocations.add(loc);
		Block b = loc.getBlock();
		b.setType(Material.LIGHT);
		final Levelled level = (Levelled) b.getBlockData();
		level.setLevel(clampLevel(lightLevel));
		b.setBlockData(level, false);
		new BukkitRunnable() {
			public void run() {
				if (world.isChunkLoaded(b.getX() >> 4, b.getZ() >> 4) && b.getType() == Material.LIGHT) {
					b.setType(Material.AIR, false);
				}
				Cache.lightLocations.remove(loc);
			}
		}.runTaskLater(VehicleFramework.plugin, 2L);
	}

	/** Whether the chunks of the block and all its horizontal neighbours are loaded (checking never loads one). */
	static boolean neighboursLoaded(World world, int x, int z) {
		for (int cx = (x - 1) >> 4; cx <= (x + 1) >> 4; cx++) {
			for (int cz = (z - 1) >> 4; cz <= (z + 1) >> 4; cz++) {
				if (!world.isChunkLoaded(cx, cz)) {
					return false;
				}
			}
		}
		return true;
	}
}
