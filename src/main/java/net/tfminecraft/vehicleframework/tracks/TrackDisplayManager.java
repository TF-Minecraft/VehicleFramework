package net.tfminecraft.vehicleframework.tracks;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Display.Billboard;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import net.tfminecraft.tlibs.TLibs;
import net.tfminecraft.vehicleframework.VFLogger;
import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.bones.ConvertedAngle;
import net.tfminecraft.vehicleframework.cache.Cache;
import net.tfminecraft.vehicleframework.util.Texts;

public final class TrackDisplayManager implements Listener {
	public static final String KEY_ID = "track_id";
	public static final String KEY_EDGE = "track_edge";
	public static final String KEY_SPAN = "track_span";
	public static final String KEY_SWITCH = "junction_switch";

	// Grouped by chunk, so a chunk event only checks the displays standing in it.
	private final TrackDisplayIndex<ItemDisplay> live = new TrackDisplayIndex<>();
	// The switch displays in live, with their junction, so the per-tick animation
	// does not read the tags of every rail display.
	private final List<SwitchDisplay> switches = new ArrayList<>();
	// The pieces of each track by chunk. A chunk load used to test every piece of
	// every track in the world. Rebuilt when the track's baked pieces change.
	private final Map<UUID, SplineChunks> splineChunks = new HashMap<>();
	// Reverse chunk index: world -> chunkKey -> splines/junctions intersecting that chunk.
	private final Map<String, Map<Long, List<TrackSpline>>> chunkSplines = new HashMap<>();
	private final Map<String, Map<Long, List<JunctionInChunk>>> chunkJunctions = new HashMap<>();
	private TrackRegistry indexedRegistry;
	private long indexedVersion = -1L;
	private final Set<TrackVisual.Type> missingLogged = new HashSet<>();
	private final Deque<ChunkRef> resyncQueue = new ArrayDeque<>();
	private CommandSender resyncNotify;
	private boolean missingSwitchLogged;
	private NamespacedKey idKey;
	private NamespacedKey edgeKey;
	private NamespacedKey switchKey;
	private NamespacedKey spanKey;
	// Items by config path. Looking one up goes through the item plugin, and a
	// long track spawns hundreds of displays at once.
	private final Map<String, ItemStack> items = new HashMap<>();

	public TrackDisplayManager() {
		VehicleFramework plugin = VehicleFramework.getInstance();
		if (plugin != null) {
			plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
				tickResync();
				tickSwitches();
				TrackBuildAnimator.tick();
			}, 1L, 1L);
		}
	}

	// Read for every live display each tick, so build them once.
	public NamespacedKey idKey() {
		if (idKey == null) {
			idKey = new NamespacedKey(VehicleFramework.getInstance(), KEY_ID);
		}
		return idKey;
	}

	public NamespacedKey edgeKey() {
		if (edgeKey == null) {
			edgeKey = new NamespacedKey(VehicleFramework.getInstance(), KEY_EDGE);
		}
		return edgeKey;
	}

	public NamespacedKey switchKey() {
		if (switchKey == null) {
			switchKey = new NamespacedKey(VehicleFramework.getInstance(), KEY_SWITCH);
		}
		return switchKey;
	}

	public NamespacedKey spanKey() {
		if (spanKey == null) {
			spanKey = new NamespacedKey(VehicleFramework.getInstance(), KEY_SPAN);
		}
		return spanKey;
	}

	public void spawnLoadedChunks() {
		for (World world : Bukkit.getWorlds()) {
			for (Chunk chunk : world.getLoadedChunks()) {
				spawnChunk(chunk);
			}
		}
	}

	public void reloadSwitches() {
		despawnAllSwitches();
		missingSwitchLogged = false;
		items.clear();
		invalidateChunkIndex();
		for (World world : Bukkit.getWorlds()) {
			for (Chunk chunk : world.getLoadedChunks()) {
				spawnSwitchesInChunk(chunk);
			}
		}
	}

	public void startRailResync(CommandSender sender) {
		Cache.applyTrackDisplayStyle();
		missingLogged.clear();
		items.clear();
		splineChunks.clear();
		invalidateChunkIndex();
		TrackRegistry registry = VehicleFramework.getTrackRegistry();
		if (registry != null) {
			registry.invalidateAllVisuals();
		}
		resyncQueue.clear();
		for (World world : Bukkit.getWorlds()) {
			for (Chunk chunk : world.getLoadedChunks()) {
				resyncQueue.add(new ChunkRef(world.getName(), chunk.getX(), chunk.getZ()));
			}
		}
		int pending = resyncQueue.size();
		if (pending == 0) {
			Texts.send(sender, "staff.track.resync-none");
			resyncNotify = null;
			return;
		}
		resyncNotify = sender;
		Texts.send(sender, "staff.track.resync", "count", pending);
	}

	public void spawnSpline(TrackSpline spline) {
		World world = Bukkit.getWorld(spline.getWorld());
		if (world == null) {
			return;
		}
		if (TrackBuildAnimator.isBuilding(spline.getId())) {
			Set<Long> seen = new HashSet<>();
			for (TrackVisual visual : spline.visuals()) {
				int cx = TrackChunks.chunkCoord(visual.x);
				int cz = TrackChunks.chunkCoord(visual.z);
				if (seen.add(TrackChunks.key(cx, cz)) && world.isChunkLoaded(cx, cz)) {
					TrackBuildAnimator.spawnIntoChunk(spline, world.getChunkAt(cx, cz));
				}
			}
		} else {
			spawnLoaded(world, spline, spline.visuals(), null);
		}
		spawnSwitchesForSpline(spline);
	}

	/**
	 * Updates the displays of a track after an edit, changing only chunks whose
	 * pieces differ from {@code before}. Rebuilding every display of a long
	 * track on each dig is slow.
	 */
	public void refreshSpline(TrackSpline before, UUID id) {
		TrackRegistry registry = VehicleFramework.getTrackRegistry();
		TrackSpline after = registry == null ? null : registry.get(id).orElse(null);
		if (after == null) {
			despawnSpline(id);
			return;
		}
		if (before == null || !id.equals(before.getId()) || TrackBuildAnimator.isBuilding(id)) {
			rebakeSpline(id);
			return;
		}
		World world = Bukkit.getWorld(after.getWorld());
		if (world == null) {
			return;
		}
		Set<Long> changed = TrackVisualDiff.changedChunks(before.visuals(), after.visuals());
		if (!changed.isEmpty()) {
			Iterator<ItemDisplay> it = live.iterator();
			while (it.hasNext()) {
				ItemDisplay display = it.next();
				if (!id.equals(readId(display))) {
					continue;
				}
				Location at = display.getLocation();
				if (changed.contains(TrackChunks.keyAt(at.getX(), at.getZ()))) {
					display.remove();
					it.remove();
				}
			}
			spawnLoaded(world, after, after.visuals(), changed);
		}
		spawnSwitchesForSpline(after);
	}

	/** Spawns the pieces that lie in loaded chunks, or only in {@code onlyChunks} when given. */
	private void spawnLoaded(World world, TrackSpline spline, List<TrackVisual> visuals, Set<Long> onlyChunks) {
		Map<Long, Boolean> loaded = new HashMap<>();
		for (TrackVisual visual : visuals) {
			int cx = TrackChunks.chunkCoord(visual.x);
			int cz = TrackChunks.chunkCoord(visual.z);
			long key = TrackChunks.key(cx, cz);
			if (onlyChunks != null && !onlyChunks.contains(key)) {
				continue;
			}
			if (loaded.computeIfAbsent(key, k -> world.isChunkLoaded(cx, cz))) {
				spawnDisplay(world, spline.getId(), visual);
			}
		}
	}

	public void despawnTrackDisplays(UUID id) {
		Iterator<ItemDisplay> it = live.iterator();
		while (it.hasNext()) {
			ItemDisplay display = it.next();
			if (id.equals(readId(display))) {
				display.remove();
				it.remove();
			}
		}
	}

	public void spawnGhost(UUID splineId, List<double[]> points, World world, Chunk chunk) {
		if (splineId == null || points == null || points.size() < 2 || world == null) {
			return;
		}
		TrackSpline ghost = TrackSpline.fromPoints(splineId, world.getName(), false, points);
		replaceFrom(splineId, List.of(), ghost.visuals(), world, chunk);
	}

	public void replaceFrom(
			UUID splineId,
			List<TrackVisual> previous,
			List<TrackVisual> next,
			World world,
			Chunk chunk) {
		if (splineId == null || world == null) {
			return;
		}
		List<TrackVisual> old = previous == null ? List.of() : previous;
		List<TrackVisual> neu = next == null ? List.of() : next;
		int d = TrackVisualDiff.firstChange(old, neu);
		for (int i = d; i < old.size(); i++) {
			despawnVisual(splineId, old.get(i));
		}
		for (int i = d; i < neu.size(); i++) {
			TrackVisual visual = neu.get(i);
			if (chunk != null && !TrackChunks.inChunk(visual.x, visual.z, chunk.getX(), chunk.getZ())) {
				continue;
			}
			spawnDisplay(world, splineId, visual);
		}
	}

	public void spawnVisuals(UUID splineId, List<TrackVisual> visuals, World world, Chunk chunk) {
		if (splineId == null || visuals == null || world == null) {
			return;
		}
		for (TrackVisual visual : visuals) {
			if (chunk != null && !TrackChunks.inChunk(visual.x, visual.z, chunk.getX(), chunk.getZ())) {
				continue;
			}
			spawnDisplay(world, splineId, visual);
		}
	}

	public void despawnSpline(UUID id) {
		Iterator<ItemDisplay> it = live.iterator();
		while (it.hasNext()) {
			ItemDisplay display = it.next();
			if (id.equals(readId(display))) {
				display.remove();
				it.remove();
			}
		}
		splineChunks.remove(id);
		TrackRegistry registry = VehicleFramework.getTrackRegistry();
		if (registry == null) {
			return;
		}
		for (TrackJunction junction : registry.junctionsOn(id)) {
			despawnSwitch(junction.id);
		}
	}

	public void despawnAll() {
		resyncQueue.clear();
		resyncNotify = null;
		for (ItemDisplay display : live) {
			if (display != null && !display.isDead()) {
				display.remove();
			}
		}
		live.clear();
		switches.clear();
		splineChunks.clear();
		invalidateChunkIndex();
	}

	public void spawnChunk(Chunk chunk) {
		removeTaggedInChunk(chunk);
		TrackRegistry registry = VehicleFramework.getTrackRegistry();
		if (registry == null) {
			return;
		}
		String worldName = chunk.getWorld().getName();
		ensureWorldIndex(registry, worldName);
		long key = TrackChunks.key(chunk.getX(), chunk.getZ());
		List<TrackSpline> splinesInChunk = chunkSplines
				.getOrDefault(worldName, Map.of())
				.getOrDefault(key, List.of());
		for (TrackSpline spline : splinesInChunk) {
			if (TrackBuildAnimator.isBuilding(spline.getId())) {
				TrackBuildAnimator.spawnIntoChunk(spline, chunk);
			} else {
				spawnSplineInChunk(spline, chunk);
			}
		}
		List<JunctionInChunk> junctionsInChunk = chunkJunctions
				.getOrDefault(worldName, Map.of())
				.getOrDefault(key, List.of());
		for (JunctionInChunk entry : junctionsInChunk) {
			spawnSwitchInChunk(entry.junction(), entry.stem(), chunk);
		}
	}

	public void breakInRadius(Location center, double radius) {
		if (center == null || center.getWorld() == null || radius <= 0) {
			return;
		}
		TrackRegistry registry = VehicleFramework.getTrackRegistry();
		if (registry == null) {
			return;
		}
		double r2 = radius * radius;
		String world = center.getWorld().getName();
		double x = center.getX();
		double y = center.getY();
		double z = center.getZ();
		for (TrackSpline spline : registry.inWorld(world)) {
			if (TrackBuildAnimator.isBuilding(spline.getId())) {
				continue;
			}
			TrackSpline current = spline;
			Set<Integer> edges = new HashSet<>();
			List<TrackSample> samples = spline.getSamples();
			for (int i = 0; i < samples.size(); i++) {
				TrackSample sample = samples.get(i);
				double dx = sample.x - x;
				double dy = sample.y - y;
				double dz = sample.z - z;
				if (dx * dx + dy * dy + dz * dz > r2) {
					continue;
				}
				int edge = TrackChunks.edgeIndexForSample(i, samples.size(), spline.isLoop());
				if (current.segment(edge).broken) {
					continue;
				}
				current = current.withSegment(edge, current.segment(edge).withBroken(true));
				if (edges.add(edge) && !current.segment(edge).unpaidClosure) {
					TrackPieces.dropAt(center.getWorld(), sample.x, sample.y, sample.z);
				}
			}
			if (edges.isEmpty()) {
				continue;
			}
			registry.replace(current);
			refreshSpline(spline, spline.getId());
		}
	}

	public void rebakeSpline(UUID id) {
		despawnSpline(id);
		TrackRegistry registry = VehicleFramework.getTrackRegistry();
		if (registry == null) {
			return;
		}
		registry.get(id).ifPresent(this::spawnSpline);
	}

	@EventHandler
	public void onChunkLoad(ChunkLoadEvent event) {
		spawnChunk(event.getChunk());
	}

	@EventHandler
	public void onChunkUnload(ChunkUnloadEvent event) {
		removeTaggedInChunk(event.getChunk());
	}

	@EventHandler(ignoreCancelled = true, priority = org.bukkit.event.EventPriority.HIGHEST)
	public void onPunch(EntityDamageByEntityEvent event) {
		if (!(event.getDamager() instanceof Player)) {
			return;
		}
		if (!(event.getEntity() instanceof ItemDisplay display)) {
			return;
		}
		if (isSwitchDisplay(display)) {
			event.setCancelled(true);
			return;
		}
		if (!isTrackDisplay(display)) {
			return;
		}
		event.setCancelled(true);
		Player player = (Player) event.getDamager();
		ItemStack hand = player.getInventory().getItemInMainHand();
		if (TrackTools.isLayer(hand)) {
			if (!TrackCommands.skipDuplicateToolUse(player)
					&& TrackCommands.markStart(player, aimedLocation(player, display))) {
				TrackFx.hitNear(display.getLocation());
			}
			return;
		}
		if (TrackTools.isJunction(hand)) {
			return;
		}
		if (TrackTools.isRemover(hand)) {
			if (!TrackCommands.skipDuplicateToolUse(player)) {
				TrackCommands.digAt(player, display.getLocation());
			}
			return;
		}
		breakFromDisplay(player, display);
	}

	@EventHandler(ignoreCancelled = true, priority = org.bukkit.event.EventPriority.HIGHEST)
	public void onInteract(PlayerInteractEntityEvent event) {
		if (event.getHand() != EquipmentSlot.HAND) {
			return;
		}
		if (!(event.getRightClicked() instanceof ItemDisplay display)) {
			return;
		}
		if (isSwitchDisplay(display)) {
			event.setCancelled(true);
			return;
		}
		if (!isTrackDisplay(display)) {
			return;
		}
		event.setCancelled(true);
		Player player = event.getPlayer();
		ItemStack hand = player.getInventory().getItemInMainHand();
		if (TrackTools.isLayer(hand)) {
			if (player.isSneaking()) {
				TrackCommands.repair(player, readId(display), readEdge(display));
			} else {
				TrackCommands.markEnd(player, aimedLocation(player, display));
			}
			return;
		}
		if (TrackTools.isJunction(hand)) {
			if (!TrackCommands.skipDuplicateToolUse(player)) {
				TrackCommands.startJunction(player, aimedLocation(player, display));
			}
		}
	}

	private static Location aimedLocation(Player player, ItemDisplay display) {
		Location at = display.getLocation();
		at.setYaw(player.getLocation().getYaw());
		at.setPitch(player.getLocation().getPitch());
		return at;
	}

	@EventHandler(ignoreCancelled = true, priority = org.bukkit.event.EventPriority.HIGHEST)
	public void onBlockPlace(BlockPlaceEvent event) {
		if (TrackPlaceKeepout.blocked(event.getBlock())) {
			event.setCancelled(true);
			TrackMessages.blocked(event.getPlayer());
		}
	}

	@EventHandler(ignoreCancelled = true, priority = org.bukkit.event.EventPriority.HIGHEST)
	public void onBucketEmpty(PlayerBucketEmptyEvent event) {
		Block dest = event.getBlockClicked().getRelative(event.getBlockFace());
		if (TrackPlaceKeepout.blocked(dest)) {
			event.setCancelled(true);
			TrackMessages.blocked(event.getPlayer());
		}
	}

	@EventHandler(ignoreCancelled = true, priority = org.bukkit.event.EventPriority.HIGHEST)
	public void onEntityExplode(EntityExplodeEvent event) {
		breakInRadius(event.getLocation(), Math.max(2.0, event.getYield()));
	}

	@EventHandler(ignoreCancelled = true, priority = org.bukkit.event.EventPriority.HIGHEST)
	public void onBlockExplode(BlockExplodeEvent event) {
		breakInRadius(event.getBlock().getLocation(), Math.max(2.0, event.getYield()));
	}

	private void spawnSplineInChunk(TrackSpline spline, Chunk chunk) {
		World world = chunk.getWorld();
		for (TrackVisual visual : visualsInChunk(spline, chunk.getX(), chunk.getZ())) {
			spawnDisplay(world, spline.getId(), visual);
		}
	}

	/** The pieces of {@code spline} in one chunk, in the order {@code visuals()} lists them. */
	private List<TrackVisual> visualsInChunk(TrackSpline spline, int cx, int cz) {
		return splineChunksFor(spline).byChunk().getOrDefault(TrackChunks.key(cx, cz), List.of());
	}

	private SplineChunks splineChunksFor(TrackSpline spline) {
		List<TrackVisual> visuals = spline.visuals();
		SplineChunks cached = splineChunks.get(spline.getId());
		// Any edit, replace or resync bakes a new list, so the same list means the same pieces.
		if (cached == null || cached.visuals() != visuals) {
			cached = new SplineChunks(visuals, TrackChunks.byChunk(visuals));
			splineChunks.put(spline.getId(), cached);
		}
		return cached;
	}

	private void invalidateChunkIndex() {
		chunkSplines.clear();
		chunkJunctions.clear();
		indexedVersion = -1L;
	}

	private void ensureWorldIndex(TrackRegistry registry, String worldName) {
		long ver = registry.version();
		// A real TrackRegistry starts at version 1; 0 indicates an unversioned mock in tests.
		if (ver == 0L || registry != indexedRegistry || ver != indexedVersion) {
			chunkSplines.clear();
			chunkJunctions.clear();
			indexedRegistry = registry;
			indexedVersion = ver;
		}
		if (chunkSplines.containsKey(worldName)) {
			return;
		}
		Map<Long, List<TrackSpline>> byChunk = new HashMap<>();
		Map<Long, List<JunctionInChunk>> jByChunk = new HashMap<>();
		List<TrackSpline> worldSplines = registry.inWorld(worldName);
		Map<UUID, List<TrackJunction>> byStem = null;
		List<TrackJunction> junctions = registry.junctions();
		if (junctions != null && !junctions.isEmpty()) {
			byStem = new HashMap<>();
			for (TrackJunction junction : junctions) {
				byStem.computeIfAbsent(junction.stemSplineId, k -> new ArrayList<>()).add(junction);
			}
		}
		for (TrackSpline spline : worldSplines) {
			SplineChunks cached = splineChunksFor(spline);
			for (Long chunkKey : cached.byChunk().keySet()) {
				byChunk.computeIfAbsent(chunkKey, k -> new ArrayList<>()).add(spline);
			}
			if (byStem != null) {
				List<TrackJunction> on = byStem.get(spline.getId());
				if (on != null) {
					for (TrackJunction junction : on) {
						if (junction == null || junction.branchSplineId == null) {
							continue;
						}
						TrackSwitchPose pose = switchPose(spline, junction);
						long jKey = TrackChunks.key(TrackChunks.chunkCoord(pose.x), TrackChunks.chunkCoord(pose.z));
						jByChunk.computeIfAbsent(jKey, k -> new ArrayList<>())
								.add(new JunctionInChunk(junction, spline));
					}
				}
			}
		}
		chunkSplines.put(worldName, byChunk);
		chunkJunctions.put(worldName, jByChunk);
	}

	private void spawnSwitchesInChunk(Chunk chunk) {
		TrackRegistry registry = VehicleFramework.getTrackRegistry();
		if (registry == null) {
			return;
		}
		String worldName = chunk.getWorld().getName();
		ensureWorldIndex(registry, worldName);
		long key = TrackChunks.key(chunk.getX(), chunk.getZ());
		List<JunctionInChunk> junctionsInChunk = chunkJunctions
				.getOrDefault(worldName, Map.of())
				.getOrDefault(key, List.of());
		for (JunctionInChunk entry : junctionsInChunk) {
			spawnSwitchInChunk(entry.junction(), entry.stem(), chunk);
		}
	}

	public void spawnSwitchesForSpline(TrackSpline spline) {
		if (spline == null) {
			return;
		}
		TrackRegistry registry = VehicleFramework.getTrackRegistry();
		if (registry == null) {
			return;
		}
		World world = Bukkit.getWorld(spline.getWorld());
		if (world == null) {
			return;
		}
		for (TrackJunction junction : registry.junctionsOn(spline.getId())) {
			if (junction == null || junction.branchSplineId == null) {
				continue;
			}
			TrackSwitchPose pose = switchPose(spline, junction);
			int cx = TrackChunks.chunkCoord(pose.x);
			int cz = TrackChunks.chunkCoord(pose.z);
			if (!world.isChunkLoaded(cx, cz)) {
				continue;
			}
			spawnSwitchInChunk(junction, spline, world.getChunkAt(cx, cz));
		}
	}

	public void refreshSwitch(TrackJunction junction) {
		if (junction == null || junction.branchSplineId == null) {
			if (junction != null) {
				despawnSwitch(junction.id);
			}
			return;
		}
		TrackRegistry registry = VehicleFramework.getTrackRegistry();
		if (registry == null) {
			return;
		}
		TrackSpline stem = registry.get(junction.stemSplineId).orElse(null);
		if (stem == null) {
			despawnSwitch(junction.id);
			return;
		}
		World world = Bukkit.getWorld(stem.getWorld());
		if (world == null) {
			return;
		}
		TrackSwitchPose pose = switchPose(stem, junction);
		int cx = TrackChunks.chunkCoord(pose.x);
		int cz = TrackChunks.chunkCoord(pose.z);
		if (!world.isChunkLoaded(cx, cz)) {
			despawnSwitch(junction.id);
			return;
		}
		spawnSwitchInChunk(junction, stem, world.getChunkAt(cx, cz));
	}

	public void despawnSwitch(UUID junctionId) {
		if (junctionId == null) {
			return;
		}
		Iterator<ItemDisplay> it = live.iterator();
		while (it.hasNext()) {
			ItemDisplay display = it.next();
			if (junctionId.equals(readSwitchId(display))) {
				display.remove();
				it.remove();
			}
		}
		switches.removeIf(entry -> junctionId.equals(entry.junctionId()));
	}

	private void spawnSwitchInChunk(TrackJunction junction, TrackSpline stem, Chunk chunk) {
		TrackSwitchPose pose = switchPose(stem, junction);
		despawnSwitch(junction.id);
		ItemStack item = itemFromPath(Cache.trackSwitchItem);
		if (item == null) {
			if (!missingSwitchLogged) {
				missingSwitchLogged = true;
				VFLogger.log("Track switch item is missing: " + Cache.trackSwitchItem);
			}
			return;
		}
		World world = chunk.getWorld();
		Location loc = new Location(
				world,
				pose.x,
				pose.y + Cache.trackDisplayYOffset,
				pose.z,
				pose.targetYaw,
				0);
		ItemDisplay display = world.spawn(loc, ItemDisplay.class, spawned -> {
			spawned.setPersistent(false);
			spawned.setGravity(false);
			spawned.setInvulnerable(false);
			spawned.setBillboard(Billboard.FIXED);
			spawned.setItemStack(item);
			spawned.getPersistentDataContainer().set(
					switchKey(), PersistentDataType.STRING, junction.id.toString());
		});
		live.add(display, TrackDisplayIndex.at(world.getName(), loc.getX(), loc.getZ()));
		switches.add(new SwitchDisplay(display, junction.id));
	}

	private static TrackSwitchPose switchPose(TrackSpline stem, TrackJunction junction) {
		if (stem == null || junction == null) {
			return null;
		}
		return TrackSwitchPose.of(
				stem.sampleAt(junction.s),
				junction,
				Cache.trackSwitchOffsetAlong,
				Cache.trackSwitchOffsetOut,
				Cache.trackSwitchOffsetY,
				Cache.trackSwitchYawInward,
				Cache.trackSwitchThrowDegrees);
	}

	private void tickSwitches() {
		TrackRegistry registry = VehicleFramework.getTrackRegistry();
		if (registry == null) {
			return;
		}
		float maxDelta = Cache.trackSwitchThrowDegreesPerSecond / 20f;
		Iterator<SwitchDisplay> it = switches.iterator();
		while (it.hasNext()) {
			SwitchDisplay entry = it.next();
			ItemDisplay display = entry.display();
			if (display.isDead() || !display.isValid()) {
				it.remove();
				live.remove(display);
				continue;
			}
			TrackJunction junction = registry.getJunction(entry.junctionId()).orElse(null);
			if (junction == null || junction.branchSplineId == null) {
				display.remove();
				it.remove();
				live.remove(display);
				continue;
			}
			TrackSpline stem = registry.get(junction.stemSplineId).orElse(null);
			TrackSwitchPose pose = switchPose(stem, junction);
			if (pose == null) {
				continue;
			}
			Location loc = display.getLocation();
			float next = TrackSwitchPose.stepYaw(loc.getYaw(), pose.targetYaw, maxDelta);
			// A switch already at its target would only resend the same position.
			if (Math.abs(ConvertedAngle.shortestDelta(loc.getYaw(), next)) < 1e-4f) {
				continue;
			}
			loc.setYaw(next);
			display.teleport(loc);
		}
	}

	private void spawnDisplay(World world, UUID splineId, TrackVisual visual) {
		ItemStack item = trackItem(visual.type);
		if (item == null) {
			return;
		}
		Location loc = new Location(world, visual.x, visual.y + Cache.appliedTrackDisplayYOffset, visual.z, visual.yaw, visual.pitch);
		ItemDisplay display = world.spawn(loc, ItemDisplay.class, spawned -> {
			spawned.setPersistent(false);
			spawned.setGravity(false);
			spawned.setInvulnerable(false);
			spawned.setBillboard(Billboard.FIXED);
			spawned.setItemStack(item);
			if (visual.type == TrackVisual.Type.DAMAGED) {
				spawned.setGlowColorOverride(org.bukkit.Color.RED);
				spawned.setGlowing(true);
			}
			spawned.getPersistentDataContainer().set(idKey(), PersistentDataType.STRING, splineId.toString());
			spawned.getPersistentDataContainer().set(edgeKey(), PersistentDataType.INTEGER, visual.fromEdge);
			spawned.getPersistentDataContainer().set(spanKey(), PersistentDataType.INTEGER, visual.span);
		});
		live.add(display, TrackDisplayIndex.at(world.getName(), loc.getX(), loc.getZ()));
	}

	private ItemStack trackItem(TrackVisual.Type type) {
		String path = pathFor(type);
		ItemStack item = itemFromPath(path);
		if (item != null) {
			return item;
		}
		logMissing(type, path);
		if (type != TrackVisual.Type.SMALL) {
			ItemStack small = itemFromPath(Cache.appliedTrackItemSmall);
			if (small != null) {
				return small;
			}
			logMissing(TrackVisual.Type.SMALL, Cache.appliedTrackItemSmall);
		}
		return null;
	}

	private static String pathFor(TrackVisual.Type type) {
		if (type == TrackVisual.Type.LARGE) {
			return Cache.appliedTrackItemLarge;
		}
		if (type == TrackVisual.Type.MEDIUM) {
			return Cache.appliedTrackItemMedium;
		}
		return Cache.appliedTrackItemSmall;
	}

	private ItemStack itemFromPath(String path) {
		if (path == null || path.isBlank()) {
			return null;
		}
		ItemStack cached = items.get(path);
		if (cached != null) {
			return cached;
		}
		try {
			ItemStack item = TLibs.getItemAPI().getCreator().getItemFromPath(path);
			if (item == null || item.getType().isAir()) {
				// Not cached: the item plugin may not have loaded its items yet.
				return null;
			}
			// Displays copy the stack they are given, so one can be shared.
			items.put(path, item);
			return item;
		} catch (Exception e) {
			return null;
		}
	}

	private void logMissing(TrackVisual.Type type, String path) {
		if (!missingLogged.add(type)) {
			return;
		}
		VFLogger.log("Track display item is missing: " + path);
	}

	private void breakFromDisplay(Player player, ItemDisplay display) {
		UUID id = readId(display);
		Integer edge = readEdge(display);
		if (id == null || edge == null) {
			return;
		}
		TrackRegistry registry = VehicleFramework.getTrackRegistry();
		if (registry == null) {
			return;
		}
		Optional<TrackSpline> found = registry.get(id);
		if (found.isEmpty()) {
			despawnSpline(id);
			return;
		}
		TrackSpline spline = found.get();
		if (TrackBuildAnimator.isBuilding(id)) {
			return;
		}
		int span = readSpan(display);
		int edgeCount = Math.max(1, spline.edgeCount());
		TrackSpline current = spline;
		boolean changed = false;
		boolean drop = TrackPieces.pays(player);
		World world = Bukkit.getWorld(spline.getWorld());
		List<TrackSample> samples = spline.getSamples();
		for (int k = 0; k < span; k++) {
			int covered = Math.floorMod(edge + k, edgeCount);
			if (current.segment(covered).broken) {
				continue;
			}
			current = current.withSegment(covered, current.segment(covered).withBroken(true));
			changed = true;
			if (drop && !current.segment(covered).unpaidClosure && world != null && !samples.isEmpty()) {
				int sampleIndex = Math.min(covered, samples.size() - 1);
				TrackSample sample = samples.get(sampleIndex);
				TrackPieces.dropAt(world, sample.x, sample.y, sample.z);
			}
		}
		if (changed) {
			registry.replace(current);
		}
		refreshSpline(spline, id);
	}

	private int readSpan(ItemDisplay display) {
		Integer span = display.getPersistentDataContainer().get(spanKey(), PersistentDataType.INTEGER);
		if (span == null || span < 1) {
			return 1;
		}
		return span;
	}

	private void despawnAllSwitches() {
		Iterator<ItemDisplay> it = live.iterator();
		while (it.hasNext()) {
			ItemDisplay display = it.next();
			if (isSwitchDisplay(display)) {
				display.remove();
				it.remove();
			}
		}
		switches.clear();
	}

	private void tickResync() {
		if (resyncQueue.isEmpty()) {
			return;
		}
		int budget = Math.max(1, Cache.trackResyncChunksPerTick);
		while (budget-- > 0 && !resyncQueue.isEmpty()) {
			ChunkRef ref = resyncQueue.poll();
			World world = Bukkit.getWorld(ref.world);
			if (world == null || !world.isChunkLoaded(ref.x, ref.z)) {
				continue;
			}
			resyncRailsInChunk(world.getChunkAt(ref.x, ref.z));
		}
		if (resyncQueue.isEmpty() && resyncNotify != null) {
			Texts.send(resyncNotify, "staff.track.resynced");
			resyncNotify = null;
		}
	}

	private void resyncRailsInChunk(Chunk chunk) {
		removeTrackDisplaysInChunk(chunk);
		TrackRegistry registry = VehicleFramework.getTrackRegistry();
		if (registry == null) {
			return;
		}
		String worldName = chunk.getWorld().getName();
		ensureWorldIndex(registry, worldName);
		long key = TrackChunks.key(chunk.getX(), chunk.getZ());
		List<TrackSpline> splinesInChunk = chunkSplines
				.getOrDefault(worldName, Map.of())
				.getOrDefault(key, List.of());
		for (TrackSpline spline : splinesInChunk) {
			if (TrackBuildAnimator.isBuilding(spline.getId())) {
				TrackBuildAnimator.spawnIntoChunk(spline, chunk);
			} else {
				spawnSplineInChunk(spline, chunk);
			}
		}
	}

	private void removeTrackDisplaysInChunk(Chunk chunk) {
		for (Entity entity : chunk.getEntities()) {
			if (!(entity instanceof ItemDisplay display)) {
				continue;
			}
			if (isTrackDisplay(display)) {
				display.remove();
			}
		}
		pruneDeadInChunk(chunk);
	}

	private void removeTaggedInChunk(Chunk chunk) {
		for (Entity entity : chunk.getEntities()) {
			if (!(entity instanceof ItemDisplay display)) {
				continue;
			}
			if (isTrackDisplay(display) || isSwitchDisplay(display)) {
				display.remove();
			}
		}
		List<ItemDisplay> pruned = pruneDeadInChunk(chunk);
		if (!pruned.isEmpty() && !switches.isEmpty()) {
			Set<ItemDisplay> gone = new HashSet<>(pruned);
			switches.removeIf(entry -> gone.contains(entry.display()));
		}
	}

	/**
	 * Forgets the dead displays standing in this chunk. Only this chunk can have
	 * changed: a switch removed elsewhere is caught by {@link #tickSwitches()}.
	 */
	private List<ItemDisplay> pruneDeadInChunk(Chunk chunk) {
		return live.pruneChunk(
				TrackDisplayIndex.chunk(chunk.getWorld().getName(), chunk.getX(), chunk.getZ()),
				display -> display.isDead() || !display.isValid());
	}

	private boolean isTrackDisplay(ItemDisplay display) {
		return display.getPersistentDataContainer().has(idKey(), PersistentDataType.STRING);
	}

	private boolean isSwitchDisplay(ItemDisplay display) {
		return display.getPersistentDataContainer().has(switchKey(), PersistentDataType.STRING);
	}

	private UUID readSwitchId(ItemDisplay display) {
		String raw = display.getPersistentDataContainer().get(switchKey(), PersistentDataType.STRING);
		if (raw == null) {
			return null;
		}
		try {
			return UUID.fromString(raw);
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	private void despawnVisual(UUID splineId, TrackVisual visual) {
		if (visual == null) {
			return;
		}
		Iterator<ItemDisplay> it = live.iterator();
		while (it.hasNext()) {
			ItemDisplay display = it.next();
			if (!splineId.equals(readId(display)) || isSwitchDisplay(display)) {
				continue;
			}
			Integer edge = readEdge(display);
			if (edge == null || edge != visual.fromEdge) {
				continue;
			}
			double dx = display.getLocation().getX() - visual.x;
			double dz = display.getLocation().getZ() - visual.z;
			if (dx * dx + dz * dz > 1.0) {
				continue;
			}
			display.remove();
			it.remove();
			return;
		}
	}

	private UUID readId(ItemDisplay display) {
		String raw = display.getPersistentDataContainer().get(idKey(), PersistentDataType.STRING);
		if (raw == null) {
			return null;
		}
		try {
			return UUID.fromString(raw);
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	private Integer readEdge(ItemDisplay display) {
		return display.getPersistentDataContainer().get(edgeKey(), PersistentDataType.INTEGER);
	}

	private record ChunkRef(String world, int x, int z) {
	}

	private record SwitchDisplay(ItemDisplay display, UUID junctionId) {
	}

	private record SplineChunks(List<TrackVisual> visuals, Map<Long, List<TrackVisual>> byChunk) {
	}

	private record JunctionInChunk(TrackJunction junction, TrackSpline stem) {
	}
}
