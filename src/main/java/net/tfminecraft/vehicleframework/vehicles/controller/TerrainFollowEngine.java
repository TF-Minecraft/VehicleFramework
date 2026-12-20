package net.tfminecraft.vehicleframework.vehicles.controller;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import com.ticxo.modelengine.api.model.ActiveModel;
import com.ticxo.modelengine.api.model.bone.ModelBone;

import net.tfminecraft.vehicleframework.cache.Cache;
import net.tfminecraft.vehicleframework.VFLogger;
import net.tfminecraft.vehicleframework.bones.VectorBone;
import net.tfminecraft.vehicleframework.enums.Direction;
import net.tfminecraft.vehicleframework.enums.State;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.handlers.state.TerrainFollowConfig;

public final class TerrainFollowEngine {

	private static final double DOWN_RAY_LENGTH = 2.5;
	private static final double GRAVITY = 0.08;
	private static final int AIR_MISS_TICKS = 2;
	/** The collision box is this much narrower than the entity box on each side. */
	private static final double BOX_SHRINK = 0.05;
	private static final double INSIDE_HIT = 0.01;
	private static final double MAX_LANE_GAP = 0.25;
	/** Smooth readiness cap when the immediate destination is loaded but terrain ahead is still loading. */
	private static final double UNLOADED_AHEAD_PACE_FACTOR = 0.5;
	private static final String BODY_BONE = "body";
	private static final Set<String> loggedMissingProbes = ConcurrentHashMap.newKeySet();
	private static final ConcurrentHashMap<String, FollowRuntime> runtime = new ConcurrentHashMap<>();

	private static final class FollowRuntime {
		int missCount;
		boolean airborne;
		double vx;
		double vy;
		double vz;
	}

	/**
	 * Per-step block and collision-shape cache. Eliminates redundant {@code world.getBlockAt},
	 * {@code isPassable}, and {@code getCollisionShape} calls across the dozens of swept AABB
	 * samples inside one tick while enforcing {@code isChunkLoaded} before every world read.
	 */
	static final class StepBlockCache {
		private static final double[] EMPTY_BOXES = new double[0];
		private static final double[] UNLOADED_SENTINEL = new double[0];

		private final World world;
		private final Map<Long, Boolean> chunkLoaded = new HashMap<>();
		private final Map<Long, double[]> blockBoxes = new HashMap<>();
		private final Map<Long, Double> blockTopY = new HashMap<>();

		StepBlockCache(World world) {
			this.world = world;
		}

		boolean isChunkLoaded(int cx, int cz) {
			long key = (((long) cx) << 32) ^ (cz & 0xffffffffL);
			Boolean cached = chunkLoaded.get(key);
			if (cached != null) {
				return cached;
			}
			boolean loaded = world.isChunkLoaded(cx, cz);
			chunkLoaded.put(key, loaded);
			return loaded;
		}

		boolean isBlockLoaded(int bx, int bz) {
			return isChunkLoaded(bx >> 4, bz >> 4);
		}

		boolean isAreaLoaded(double minX, double maxX, double minZ, double maxZ) {
			int minCx = ((int) Math.floor(minX)) >> 4;
			int maxCx = ((int) Math.floor(maxX)) >> 4;
			int minCz = ((int) Math.floor(minZ)) >> 4;
			int maxCz = ((int) Math.floor(maxZ)) >> 4;
			for (int cx = minCx; cx <= maxCx; cx++) {
				for (int cz = minCz; cz <= maxCz; cz++) {
					if (!isChunkLoaded(cx, cz)) {
						return false;
					}
				}
			}
			return true;
		}

		boolean isSegmentLoaded(double x0, double z0, double x1, double z1) {
			return isAreaLoaded(Math.min(x0, x1), Math.max(x0, x1), Math.min(z0, z1), Math.max(z0, z1));
		}

		/**
		 * Returns world-space AABBs as flat 6-tuples [minX, maxX, minY, maxY, minZ, maxZ, ...],
		 * {@link #EMPTY_BOXES} for passable/empty blocks, or {@link #UNLOADED_SENTINEL} if the
		 * chunk is not loaded.
		 */
		double[] collisionBoxes(int x, int y, int z) {
			if (!isBlockLoaded(x, z)) {
				return UNLOADED_SENTINEL;
			}
			long key = packBlock(x, y, z);
			double[] cached = blockBoxes.get(key);
			if (cached != null) {
				return cached;
			}
			Block block = world.getBlockAt(x, y, z);
			if (block.isPassable()) {
				blockBoxes.put(key, EMPTY_BOXES);
				return EMPTY_BOXES;
			}
			Collection<BoundingBox> locals = block.getCollisionShape().getBoundingBoxes();
			if (locals.isEmpty()) {
				blockBoxes.put(key, EMPTY_BOXES);
				return EMPTY_BOXES;
			}
			double[] flat = new double[locals.size() * 6];
			int idx = 0;
			double top = y;
			for (BoundingBox local : locals) {
				flat[idx++] = x + local.getMinX();
				flat[idx++] = x + local.getMaxX();
				flat[idx++] = y + local.getMinY();
				double bmaxY = y + local.getMaxY();
				flat[idx++] = bmaxY;
				flat[idx++] = z + local.getMinZ();
				flat[idx++] = z + local.getMaxZ();
				if (bmaxY > top) {
					top = bmaxY;
				}
			}
			blockBoxes.put(key, flat);
			blockTopY.put(key, top);
			return flat;
		}

		double collisionTopY(Block block) {
			Location at = block.getLocation();
			int x = at.getBlockX();
			int y = at.getBlockY();
			int z = at.getBlockZ();
			long key = packBlock(x, y, z);
			Double cached = blockTopY.get(key);
			if (cached != null) {
				return cached;
			}
			double top = y;
			Collection<BoundingBox> locals = block.getCollisionShape().getBoundingBoxes();
			if (locals.isEmpty()) {
				top = y + 1.0;
			} else {
				for (BoundingBox local : locals) {
					top = Math.max(top, y + local.getMaxY());
				}
			}
			blockTopY.put(key, top);
			return top;
		}

		double stackedTopY(Block block) {
			double top = collisionTopY(block);
			Location at = block.getLocation();
			int x = at.getBlockX();
			int y = at.getBlockY() + 1;
			int z = at.getBlockZ();
			if (at.getWorld() == null || !isBlockLoaded(x, z)) {
				return top;
			}
			double[] aboveBoxes = collisionBoxes(x, y, z);
			for (int i = 3; i < aboveBoxes.length; i += 6) {
				if (aboveBoxes[i] > top) {
					top = aboveBoxes[i];
				}
			}
			return top;
		}

		private static long packBlock(int x, int y, int z) {
			return (((long) (x & 0x3FFFFFF)) << 38)
					| (((long) (z & 0x3FFFFFF)) << 12)
					| (y & 0xFFFL);
		}
	}

	private TerrainFollowEngine() {
	}

	public static final class Result {
		public final Location location;
		public final Vector velocity;
		public final TerrainFollowMath.Tilt tilt;

		public Result(Location location, Vector velocity, TerrainFollowMath.Tilt tilt) {
			this.location = location;
			this.velocity = velocity;
			this.tilt = tilt;
		}
	}

	public static Result step(
			ActiveVehicle v,
			VectorBone vector,
			Direction dir,
			BaseController base,
			TerrainFollowConfig config) {
		Entity entity = v.getEntity();
		if (entity == null || !entity.isValid()) {
			if (v.getUUID() != null) {
				runtime.remove(v.getUUID());
			}
			return null;
		}
		Location current = entity.getLocation().clone();
		World world = current.getWorld();
		if (world == null
				|| !Double.isFinite(current.getX())
				|| !Double.isFinite(current.getY())
				|| !Double.isFinite(current.getZ())) {
			return null;
		}
		BoundingBox box = entity.getBoundingBox();
		if (box == null
				|| !Double.isFinite(box.getMinX()) || !Double.isFinite(box.getMaxX())
				|| !Double.isFinite(box.getMinY()) || !Double.isFinite(box.getMaxY())
				|| !Double.isFinite(box.getMinZ()) || !Double.isFinite(box.getMaxZ())) {
			return null;
		}
		StepBlockCache cache = new StepBlockCache(world);
		if (!cache.isAreaLoaded(box.getMinX(), box.getMaxX(), box.getMinZ(), box.getMaxZ())) {
			// Hold safely without triggering synchronous chunk loads.
			return new Result(current, new Vector(0, 0, 0), null);
		}
		BoundingBox shrunkBase = box.clone().expand(-BOX_SHRINK, 0, -BOX_SHRINK);
		FollowRuntime rt = runtime.computeIfAbsent(v.getUUID(), key -> new FollowRuntime());
		double footY = box.getMinY();
		double locOffset = current.getY() - footY;
		double wallTop = footY + config.getStepHeight() + 0.05;

		List<Location> probeStarts = resolveProbeStarts(v, config);
		List<Location> debugHits = new ArrayList<>();
		List<Location> debugStarts = new ArrayList<>();
		double[] hitY;
		boolean[] hit;
		int hitCount = 0;
		double wheelSupportY = Double.NaN;
		TerrainFollowMath.Tilt tilt = null;
		if (probeStarts.isEmpty()) {
			Location downStart = bodyDownStart(v, current, config);
			debugStarts.add(downStart);
			RayTraceResult down = rayDown(downStart, wallTop, cache);
			if (down != null) {
				hitCount = 1;
				wheelSupportY = down.getHitPosition().getY() + locOffset;
				if (downStart.getWorld() != null) {
					debugHits.add(down.getHitPosition().toLocation(downStart.getWorld()));
				}
			}
		} else {
			debugStarts.addAll(probeStarts);
			int n = probeStarts.size();
			hitY = new double[n];
			hit = new boolean[n];
			for (int i = 0; i < n; i++) {
				RayTraceResult down = rayDown(probeStarts.get(i), wallTop, cache);
				if (down != null) {
					hit[i] = true;
					hitY[i] = down.getHitPosition().getY();
					hitCount++;
					World probeWorld = probeStarts.get(i).getWorld();
					if (probeWorld != null) {
						debugHits.add(down.getHitPosition().toLocation(probeWorld));
					}
				}
			}
			if (hitCount > 0) {
				wheelSupportY = TerrainFollowMath.supportY(hitY, hit) + locOffset;
			}
			if (n == 4 && hitCount == 4) {
				Location flLoc = probeStarts.get(0);
				Location frLoc = probeStarts.get(1);
				Location blLoc = probeStarts.get(2);
				Location brLoc = probeStarts.get(3);
				Vector fl = new Vector(flLoc.getX(), hitY[0], flLoc.getZ());
				Vector fr = new Vector(frLoc.getX(), hitY[1], frLoc.getZ());
				Vector bl = new Vector(blLoc.getX(), hitY[2], blLoc.getZ());
				Vector br = new Vector(brLoc.getX(), hitY[3], brLoc.getZ());
				tilt = TerrainFollowMath.tiltFromWorldHits(fl, fr, bl, br);
			}
		}

		boolean grounded = hitCount > 0;
		if (grounded) {
			rt.missCount = 0;
			rt.airborne = false;
			rt.vy = 0;
		} else {
			rt.missCount++;
			if (rt.missCount >= AIR_MISS_TICKS) {
				if (!rt.airborne) {
					rt.airborne = true;
					rt.vy = 0;
				}
			}
		}

		if (rt.airborne && !grounded) {
			spawnTerrainDebug(v, debugStarts, debugHits);
			return airborneStep(v, cache, shrunkBase, current, dir, config, rt, footY, hitCount);
		}

		Vector horizontal = TerrainFollowMath.flattenHorizontal(
				base.horizontalMoveVector(v, vector, dir));
		double speed = Double.isFinite(horizontal.length()) ? horizontal.length() : 0.0;
		Vector heading = speed < 1e-6 ? new Vector(0, 0, 0) : horizontal.clone().normalize();
		if (speed >= 1e-6) {
			speed = paceForTerrainReadiness(cache, box, heading, speed, config);
		}
		double effectiveSnap = TerrainFollowMath.effectiveSnap(
				config.getSnapSpeed(), speed, config.getClimbLeadFactor(), config.getStepHeight());

		double destX = current.getX();
		double destZ = current.getZ();
		double destY = current.getY();
		double proposedX = destX;
		double proposedZ = destZ;
		String fwdLog = "none";
		double stepTopY = Double.NaN;

		if (speed >= 1e-6) {
			proposedX = current.getX() + heading.getX() * speed;
			proposedZ = current.getZ() + heading.getZ() * speed;
			double look = speed + Math.max(box.getWidthX(), box.getWidthZ()) * 0.5 + 0.25;
			// Rays across the whole width of the box, at most MAX_LANE_GAP apart: a kerb met by one
			// corner or between the centre and a side is still climbed. A wall only stops the move here when its block reports no collision
			// shape; otherwise the box check below stops at it and lets the vehicle slide along it.
			// Side lanes run at the collision box's widest reach across the heading, just past the
			// shrunk edge the box check uses, so any kerb that check would meet is seen here first.
			double side = Math.max(0.0,
					(box.getWidthX() * 0.5 - BOX_SHRINK) * Math.abs(heading.getZ())
					+ (box.getWidthZ() * 0.5 - BOX_SHRINK) * Math.abs(heading.getX()) + 1e-4);
			int perSide = side > 1e-6 ? (int) Math.ceil(side / MAX_LANE_GAP) : 0;
			double[] lanes = new double[1 + 2 * perSide];
			for (int i = 1; i <= perSide; i++) {
				lanes[2 * i - 1] = side * i / perSide;
				lanes[2 * i] = -side * i / perSide;
			}
			boolean blocked = false;
			double highestStep = Double.NaN;
			for (double lane : lanes) {
				double footX = current.getX() - heading.getZ() * lane;
				double footZ = current.getZ() + heading.getX() * lane;
				double endX = footX + heading.getX() * look;
				double endZ = footZ + heading.getZ() * look;
				if (!cache.isSegmentLoaded(footX, footZ, endX, endZ)) {
					blocked = true;
					continue;
				}
				Location foot = new Location(world, footX, footY + 0.08, footZ);
				RayTraceResult forward = world.rayTraceBlocks(
						foot,
						heading,
						look,
						FluidCollisionMode.NEVER,
						true);
				Block hitBlock = forward == null ? null : forward.getHitBlock();
				if (hitBlock != null) {
					double top = cache.stackedTopY(hitBlock);
					TerrainFollowMath.ForwardObstacle kind = TerrainFollowMath.classifyForward(
							footY,
							top,
							config.getStepHeight());
					if (lane == 0) {
						fwdLog = kind.name() + " top=" + String.format("%.3f", top);
					}
					if (kind == TerrainFollowMath.ForwardObstacle.WALL) {
						blocked |= hitBlock.getCollisionShape().getBoundingBoxes().isEmpty();
					} else if (kind == TerrainFollowMath.ForwardObstacle.STEP) {
						highestStep = Double.isNaN(highestStep) ? top : Math.max(highestStep, top);
					}
				}
			}
			if (!Double.isNaN(highestStep)) {
				stepTopY = highestStep + locOffset;
				if (!fwdLog.startsWith("STEP")) {
					fwdLog += " sideSTEP top=" + String.format("%.3f", highestStep);
				}
			}
			if (!blocked) {
				destX = proposedX;
				destZ = proposedZ;
			}
		}

		double lookaheadY = Double.NaN;
		if (speed >= 1e-6) {
			Location lookOrigin = probeStarts.isEmpty()
					? bodyDownStart(v, current, config)
					: new Location(world, current.getX(), footY + 0.2, current.getZ());
			lookaheadY = sampleLookaheadY(
					lookOrigin, heading, speed * config.getClimbLeadTicks(), locOffset, wallTop, debugHits, cache);
		}

		double destYRaw = destY;
		double contactY = Double.NaN;
		if (grounded) {
			contactY = TerrainFollowMath.mergeClimbSupport(wheelSupportY, lookaheadY);
			destYRaw = contactY;
			destY = destYFromContact(current.getY(), contactY, effectiveSnap);
		} else {
			destY = destY - GRAVITY;
			destYRaw = destY;
		}

		spawnTerrainDebug(v, debugStarts, debugHits);
		DestResolve resolved = resolveDest(
				cache, shrunkBase, current, destX, destY, destZ, contactY, stepTopY, effectiveSnap, config.getStepHeight(), dir);
		storeGroundedMomentum(rt, current, resolved.dest, heading, speed);
		Result interpolated = interpolResult(current, resolved.dest, speed, tilt, false);
		Result result = new Result(
				interpolated.location,
				clearCarry(cache, shrunkBase, current, resolved.dest, interpolated.velocity),
				interpolated.tilt);
		logStep(
				v, dir, speed, footY, current, proposedX, proposedZ, fwdLog, destYRaw, destY, hitCount,
				resolved, result, lookaheadY, effectiveSnap, false, rt);
		return result;
	}

	/**
	 * Smoothly paces speed only when terrain chunks in the vehicle's immediate path or lookahead
	 * are not yet loaded. Full speed is restored immediately once chunks are loaded (never ping-based).
	 */
	private static double paceForTerrainReadiness(
			StepBlockCache cache, BoundingBox box, Vector heading, double speed, TerrainFollowConfig config) {
		double dx = heading.getX() * speed;
		double dz = heading.getZ() * speed;
		double sweptMinX = Math.min(box.getMinX(), box.getMinX() + dx);
		double sweptMaxX = Math.max(box.getMaxX(), box.getMaxX() + dx);
		double sweptMinZ = Math.min(box.getMinZ(), box.getMinZ() + dz);
		double sweptMaxZ = Math.max(box.getMaxZ(), box.getMaxZ() + dz);
		if (!cache.isAreaLoaded(sweptMinX, sweptMaxX, sweptMinZ, sweptMaxZ)) {
			return 0.0;
		}
		double probeReach = speed * Math.max(1, config.getClimbLeadTicks())
				+ Math.max(box.getWidthX(), box.getWidthZ()) * 0.5 + 0.25;
		double aheadX = heading.getX() * probeReach;
		double aheadZ = heading.getZ() * probeReach;
		double aheadMinX = Math.min(box.getMinX(), box.getMinX() + aheadX);
		double aheadMaxX = Math.max(box.getMaxX(), box.getMaxX() + aheadX);
		double aheadMinZ = Math.min(box.getMinZ(), box.getMinZ() + aheadZ);
		double aheadMaxZ = Math.max(box.getMaxZ(), box.getMaxZ() + aheadZ);
		if (!cache.isAreaLoaded(aheadMinX, aheadMaxX, aheadMinZ, aheadMaxZ)) {
			return speed * UNLOADED_AHEAD_PACE_FACTOR;
		}
		return speed;
	}

	/** Climb uses snap-speed; downhill snaps to probe support in one tick. */
	private static double destYFromContact(double currentY, double contactY, double snapSpeed) {
		if (contactY < currentY) {
			return contactY;
		}
		return TerrainFollowMath.approachY(currentY, contactY, snapSpeed);
	}

	private static Result interpolResult(
			Location current, Location dest, double speed, TerrainFollowMath.Tilt tilt, boolean airborne) {
		Vector interpol = dest.toVector().subtract(current.toVector());
		if (!airborne) {
			interpol.setY(0);
			if (interpol.lengthSquared() > 1.0) {
				interpol.normalize().multiply(speed);
			}
		}
		return new Result(dest, interpol, tilt);
	}

	private static final class DestResolve {
		final Location dest;
		final String path;
		final boolean aabbBlocked;

		DestResolve(Location dest, String path, boolean aabbBlocked) {
			this.dest = dest;
			this.path = path;
			this.aabbBlocked = aabbBlocked;
		}
	}

	private static DestResolve resolveDest(
			StepBlockCache cache,
			BoundingBox shrunkBase,
			Location current,
			double destX,
			double destY,
			double destZ,
			double contactY,
			double stepTopY,
			double snapSpeed,
			double stepHeight,
			Direction dir) {
		Location unstuck = null;
		boolean reverse = dir == Direction.BACKWARD;
		boolean climbUnstick = !reverse && !Double.isNaN(contactY) && contactY > current.getY();
		if (climbUnstick && destinationBlocked(cache, shrunkBase, 0, 0, 0)) {
			double maxY = current.getY() + stepHeight;
			for (double y = current.getY() + 0.05; y <= maxY + 1e-6; y += 0.05) {
				if (!destinationBlocked(cache, shrunkBase, 0, y - current.getY(), 0)) {
					unstuck = locAt(current, current.getX(), y, current.getZ());
					break;
				}
			}
		}
		DestResolve moved = raiseThenSlide(
				cache, shrunkBase, current, destX, destY, destZ, contactY, stepTopY, snapSpeed, reverse);
		if (!"stay".equals(moved.path)) {
			if (unstuck != null) {
				return new DestResolve(moved.dest, "unstick+" + moved.path, moved.aabbBlocked);
			}
			return moved;
		}
		if (unstuck != null) {
			return new DestResolve(unstuck, "unstick", true);
		}
		return moved;
	}

	private static DestResolve raiseThenSlide(
			StepBlockCache cache,
			BoundingBox shrunkBase,
			Location current,
			double destX,
			double destY,
			double destZ,
			double contactY,
			double stepTopY,
			double snapSpeed,
			boolean reverse) {
		double dx = destX - current.getX();
		double dz = destZ - current.getZ();
		double curY = current.getY();
		TerrainFollowMath.KinematicMove move = TerrainFollowMath.raiseThenSlide(
				dx,
				dz,
				curY,
				destY,
				contactY,
				stepTopY,
				snapSpeed,
				(ox, oz, y) -> destinationBlocked(cache, shrunkBase, ox, y - curY, oz),
				reverse);
		Location dest = locAt(
				current,
				current.getX() + move.offsetX,
				move.y,
				current.getZ() + move.offsetZ);
		return new DestResolve(dest, move.path, move.aabbBlocked);
	}

	private static Result airborneStep(
			ActiveVehicle v,
			StepBlockCache cache,
			BoundingBox shrunkBase,
			Location current,
			Direction dir,
			TerrainFollowConfig config,
			FollowRuntime rt,
			double footY,
			int hitCount) {
		TerrainFollowMath.AirborneTick tick = TerrainFollowMath.airborneTick(
				rt.vx, rt.vy, rt.vz, config.getAirDrag(), config.getAirGravity());
		rt.vx = tick.vx;
		rt.vy = tick.vy;
		rt.vz = tick.vz;
		double dx = rt.vx;
		double dz = rt.vz;
		double verticalDistance = Math.abs(rt.vy);
		double verticalDirection = Math.signum(rt.vy);
		double clearVertical = TerrainFollowMath.farthestUnblocked(
				verticalDistance,
				TerrainFollowMath.SLIDE_STEP,
				d -> destinationBlocked(cache, shrunkBase, 0, verticalDirection * d, 0));
		double destY = current.getY() + verticalDirection * clearVertical;
		boolean yBlocked = clearVertical + 1e-6 < verticalDistance;
		if (yBlocked) {
			rt.vy = 0;
		}
		final double slideDy = destY - current.getY();
		double dist = Math.hypot(dx, dz);
		double ox = 0;
		double oz = 0;
		boolean aabbBlocked = yBlocked;
		if (dist > 1e-9) {
			double far = TerrainFollowMath.farthestUnblocked(
					dist,
					TerrainFollowMath.SLIDE_STEP,
					d -> destinationBlocked(cache, shrunkBase, dx * d / dist, slideDy, dz * d / dist));
			ox = dx * far / dist;
			oz = dz * far / dist;
			aabbBlocked |= far + 1e-6 < dist;
			rt.vx = ox;
			rt.vz = oz;
		}
		Location dest = locAt(current, current.getX() + ox, destY, current.getZ() + oz);
		if (destinationBlocked(cache, shrunkBase, ox, slideDy, oz)) {
			dest = current.clone();
			rt.vx = 0;
			rt.vz = 0;
			aabbBlocked = true;
		}
		DestResolve resolved = new DestResolve(dest, "air", aabbBlocked);
		Vector vel = clearCarry(cache, shrunkBase, current, dest, new Vector(rt.vx, rt.vy, rt.vz));
		Result result = new Result(dest, vel, null);
		logStep(
				v, dir, Math.hypot(rt.vx, rt.vz), footY, current, current.getX() + dx, current.getZ() + dz,
				"none", destY, destY, hitCount, resolved, result, Double.NaN, 0, true, rt);
		return result;
	}

	/**
	 * After the teleport the game moves the entity by its velocity once more, with its own small
	 * collision box, so a carry the vehicle's box can't make pushes it into a wall and wedges it.
	 * Each level axis of the carry is kept only as far as the box fits beyond {@code dest}.
	 */
	private static Vector clearCarry(
			StepBlockCache cache, BoundingBox shrunkBase, Location current, Location dest, Vector vel) {
		double vx = vel.getX();
		double vz = vel.getZ();
		double baseDx = dest.getX() - current.getX();
		double baseDy = dest.getY() - current.getY();
		double baseDz = dest.getZ() - current.getZ();
		if (Math.hypot(vx, vz) < 1e-9
				|| !destinationBlocked(cache, shrunkBase, baseDx + vx, baseDy, baseDz + vz)) {
			return vel;
		}
		double cx = carryAlong(cache, shrunkBase, baseDx, baseDy, baseDz, vx, 0);
		double cz = carryAlong(cache, shrunkBase, baseDx + cx, baseDy, baseDz, 0, vz);
		return new Vector(cx, vel.getY(), cz);
	}

	/** The part of a one-axis carry ({@code ax} or {@code az}, the other 0) the box can make from {@code from}. */
	private static double carryAlong(
			StepBlockCache cache, BoundingBox shrunkBase,
			double fromDx, double fromDy, double fromDz, double ax, double az) {
		double signed = ax + az;
		double len = Math.abs(signed);
		if (len < 1e-9) {
			return 0;
		}
		double far = TerrainFollowMath.farthestUnblocked(
				len,
				TerrainFollowMath.SLIDE_STEP,
				d -> destinationBlocked(
						cache,
						shrunkBase,
						fromDx + ax * d / len,
						fromDy,
						fromDz + az * d / len));
		return signed * far / len;
	}

	private static void storeGroundedMomentum(
			FollowRuntime rt, Location current, Location dest, Vector heading, double speed) {
		double gx = dest.getX() - current.getX();
		double gz = dest.getZ() - current.getZ();
		if (Math.hypot(gx, gz) < 1e-6 && speed >= 1e-6) {
			gx = heading.getX() * speed;
			gz = heading.getZ() * speed;
		}
		rt.vx = gx;
		rt.vz = gz;
	}

	private static double sampleLookaheadY(
			Location origin, Vector heading, double lookahead, double locOffset, double wallTop,
			List<Location> debugHits, StepBlockCache cache) {
		if (origin == null || origin.getWorld() == null || heading == null || lookahead < 1e-6) {
			return Double.NaN;
		}
		double[] hitY = new double[2];
		boolean[] hit = new boolean[2];
		double[] fractions = {0.5, 1.0};
		for (int i = 0; i < fractions.length; i++) {
			double dist = lookahead * fractions[i];
			Location start = origin.clone().add(heading.getX() * dist, 0, heading.getZ() * dist);
			RayTraceResult down = rayDown(start, wallTop, cache);
			if (down != null) {
				hit[i] = true;
				hitY[i] = down.getHitPosition().getY();
				if (debugHits != null && start.getWorld() != null) {
					debugHits.add(down.getHitPosition().toLocation(start.getWorld()));
				}
			}
		}
		double support = TerrainFollowMath.supportY(hitY, hit);
		return Double.isNaN(support) ? Double.NaN : support + locOffset;
	}

	private static Location locAt(Location current, double x, double y, double z) {
		return new Location(current.getWorld(), x, y, z, current.getYaw(), current.getPitch());
	}

	private static void logStep(
			ActiveVehicle v,
			Direction dir,
			double speed,
			double footY,
			Location current,
			double proposedX,
			double proposedZ,
			String fwdLog,
			double destYRaw,
			double destYSnap,
			int hitCount,
			DestResolve resolved,
			Result result,
			double lookaheadY,
			double effectiveSnap,
			boolean airborne,
			FollowRuntime rt) {
		if (!GroundEngineLog.isEnabled()) {
			return;
		}
		Vector vel = result.velocity;
		State state = v.getCurrentState() == null ? null : v.getCurrentState().getType();
		String line = String.format(
				"id=%s state=%s dir=%s speed=%.3f footY=%.3f cur=%.3f,%.3f,%.3f proposedXZ=%.3f,%.3f fwd=%s destYraw=%.3f destYsnap=%.3f hitCount=%d aabbBlocked=%s resolve=%s dest=%.3f,%.3f,%.3f vel=%.3f,%.3f,%.3f lookaheadY=%s effSnap=%.3f air=%s vx=%.3f,%.3f,%.3f",
				v.getId(),
				state == null ? "null" : state.name(),
				dir == null ? "null" : dir.name(),
				speed,
				footY,
				current.getX(), current.getY(), current.getZ(),
				proposedX, proposedZ,
				fwdLog,
				destYRaw,
				destYSnap,
				hitCount,
				resolved.aabbBlocked,
				resolved.path,
				resolved.dest.getX(), resolved.dest.getY(), resolved.dest.getZ(),
				vel.getX(), vel.getY(), vel.getZ(),
				Double.isNaN(lookaheadY) ? "nan" : String.format("%.3f", lookaheadY),
				effectiveSnap,
				airborne,
				rt.vx, rt.vy, rt.vz);
		String engineFrag = GroundEngineLog.formatEngineFragment(v);
		if (!engineFrag.isEmpty()) {
			line += " " + engineFrag;
		}
		GroundEngineLog.append(line);
	}

	private static void spawnTerrainDebug(ActiveVehicle v, List<Location> starts, List<Location> hits) {
		if (!Cache.terrainFollowDebug || v == null) {
			return;
		}
		List<Player> nearby = v.getNearbyPlayers();
		if (nearby == null || nearby.isEmpty()) {
			return;
		}
		if (starts != null) {
			for (Location loc : starts) {
				spawnEndRod(nearby, loc);
			}
		}
		if (hits != null) {
			for (Location loc : hits) {
				spawnEndRod(nearby, loc);
			}
		}
	}

	private static void spawnEndRod(List<Player> nearby, Location loc) {
		for (Player p : nearby) {
			if (p == null || !p.isOnline() || p.getWorld() == null) {
				continue;
			}
			if (!p.getWorld().equals(loc.getWorld())) {
				continue;
			}
			p.spawnParticle(Particle.END_ROD, loc, 1, 0, 0, 0, 0);
		}
	}

	static RayTraceResult rayDown(Location start, double wallTop, StepBlockCache cache) {
		if (start == null || start.getWorld() == null
				|| !Double.isFinite(start.getX()) || !Double.isFinite(start.getY()) || !Double.isFinite(start.getZ())
				|| !cache.isBlockLoaded(start.getBlockX(), start.getBlockZ())) {
			return null;
		}
		RayTraceResult down = start.getWorld().rayTraceBlocks(
				start,
				new Vector(0, -1, 0),
				DOWN_RAY_LENGTH,
				FluidCollisionMode.ALWAYS,
				true);
		if (!isValidGroundHit(down)) {
			return null;
		}
		// A ray that starts inside a block reports a hit where it starts. That is ground only when
		// the block is a step the vehicle may climb: inside a taller wall it would lift the vehicle
		// up the wall face a little every tick.
		if (start.getY() - down.getHitPosition().getY() < INSIDE_HIT && cache.stackedTopY(down.getHitBlock()) > wallTop) {
			return null;
		}
		return down;
	}

	static boolean isValidGroundHit(RayTraceResult down) {
		if (down == null || down.getHitBlock() == null || down.getHitPosition() == null) {
			return false;
		}
		Block block = down.getHitBlock();
		if (block.isLiquid()) {
			return false;
		}
		if (block.getBlockData() instanceof Waterlogged waterlogged && waterlogged.isWaterlogged()) {
			return false;
		}
		return true;
	}

	static List<Location> resolveProbeStarts(ActiveVehicle v, TerrainFollowConfig config) {
		List<Location> starts = new ArrayList<>();
		if (config == null || !config.hasGroundProbes()) {
			return starts;
		}
		ActiveModel model = v.getModel();
		if (model == null) {
			return starts;
		}
		for (String id : config.getGroundProbes()) {
			if (id == null || id.isBlank()) {
				continue;
			}
			if (model.getBone(id).isEmpty()) {
				String key = v.getUUID() + ":" + id;
				if (loggedMissingProbes.add(key)) {
					VFLogger.log("Vehicle " + v.getId() + " ground-probe bone '" + id + "' is missing, skipping");
				}
				continue;
			}
			ModelBone bone = model.getBone(id).get();
			Location loc = bone.getLocation();
			if (loc != null && loc.getWorld() != null
					&& Double.isFinite(loc.getX()) && Double.isFinite(loc.getY()) && Double.isFinite(loc.getZ())) {
				starts.add(loc.clone().add(0, 0.2, 0));
			}
		}
		return starts;
	}

	static Location bodyDownStart(ActiveVehicle v, Location entityLoc, TerrainFollowConfig config) {
		Location body = entityLoc.clone().add(0, 0.5, 0);
		ActiveModel model = v.getModel();
		if (model != null && model.getBone(BODY_BONE).isPresent()) {
			ModelBone bone = model.getBone(BODY_BONE).get();
			Location boneLoc = bone.getLocation();
			if (boneLoc != null && boneLoc.getWorld() != null
					&& Double.isFinite(boneLoc.getX()) && Double.isFinite(boneLoc.getY()) && Double.isFinite(boneLoc.getZ())) {
				body = boneLoc.clone().add(0, 0.2, 0);
			}
		}
		return TerrainFollowMath.bodySampleOrigin(config.getGroundProbes(), body);
	}

	static boolean destinationBlocked(
			StepBlockCache cache, BoundingBox shrunkBase, double dx, double dy, double dz) {
		double minX = shrunkBase.getMinX() + dx;
		double maxX = shrunkBase.getMaxX() + dx;
		double minY = shrunkBase.getMinY() + dy + 0.08;
		double maxY = shrunkBase.getMaxY() + dy;
		double minZ = shrunkBase.getMinZ() + dz;
		double maxZ = shrunkBase.getMaxZ() + dz;
		int minBx = (int) Math.floor(minX);
		int maxBx = (int) Math.floor(maxX);
		int minBy = (int) Math.floor(minY);
		int maxBy = (int) Math.floor(maxY);
		int minBz = (int) Math.floor(minZ);
		int maxBz = (int) Math.floor(maxZ);
		for (int x = minBx; x <= maxBx; x++) {
			for (int y = minBy; y <= maxBy; y++) {
				for (int z = minBz; z <= maxBz; z++) {
					double[] aabbs = cache.collisionBoxes(x, y, z);
					if (aabbs == StepBlockCache.UNLOADED_SENTINEL) {
						return true;
					}
					for (int i = 0; i < aabbs.length; i += 6) {
						if (TerrainFollowMath.destinationOverlaps(
								minX, maxX,
								minY, maxY,
								minZ, maxZ,
								aabbs[i], aabbs[i + 1],
								aabbs[i + 2], aabbs[i + 3],
								aabbs[i + 4], aabbs[i + 5])) {
							return true;
						}
					}
				}
			}
		}
		return false;
	}
}
