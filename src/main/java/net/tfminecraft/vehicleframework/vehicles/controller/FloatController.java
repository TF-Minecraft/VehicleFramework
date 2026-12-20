package net.tfminecraft.vehicleframework.vehicles.controller;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import com.ticxo.modelengine.api.ModelEngineAPI;

import net.tfminecraft.vehicleframework.enums.Component;
import net.tfminecraft.vehicleframework.util.LocationChecker;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.component.SinkableHull;

public class FloatController {

	static final double BOB_SPEED = 0.05 / 3.0;
	static final double MIN_DEPTH = 0.6;
	static final double MAX_DEPTH = 1.0;
	private static final double MAX_UPRIVER_LIFT = 0.3;

	private boolean goingDown;
	// Block the last lily pad scan ran from.
	private World padScanWorld;
	private int padScanX;
	private int padScanY;
	private int padScanZ;

	public Vector calculateFloat(ActiveVehicle v, Vector velocity) {
		if (!checkFloat(v)) {
			return velocity;
		}

		breakLilyPadsUnderVehicle(v);

		double y = velocity.getY();
		if (v.isDestroyed()) {
			y = -0.03;
		} else if (v.getComponent(Component.HULL) instanceof SinkableHull hull && hull.hasSinkProgress()) {
			if (hull.isSinking() && checkSink(v)) {
				y = 0.01 * (hull.getSinkProgress() / 100.0) * -1;
			} else {
				y = 0.01 * ((100 - hull.getSinkProgress()) / 100.0);
			}
		} else {
			Entity entity = v.getEntity();
			Location loc = entity.getLocation();
			Double surface = findWaterSurfaceY(loc);
			// Deeply submerged boats still need lift when the surface is outside the local scan.
			if (surface == null && isBlockLoaded(loc.getWorld(), loc.getBlockX(), loc.getBlockZ())
					&& LocationChecker.hasDeepWaterAtCentre(loc.getBlock())) {
				surface = loc.getY() + MAX_DEPTH;
			}
			if (surface != null) {
				double depth = surface - loc.getY();
				BobStep step = bobStep(depth, goingDown, MIN_DEPTH, MAX_DEPTH, BOB_SPEED);
				goingDown = step.goingDown;
				y = step.goingDown
						? descentVelocity(entity.hasGravity(), entity.getVelocity().getY(), BOB_SPEED)
						: step.vy;
				if (!goingDown) {
					y += calculateUpriverLift(v);
				}
			}
		}

		if (v.getEntity() instanceof ArmorStand stand && !stand.hasGravity()) {
			// No-gravity armor stands skip velocity-based travel. Move the buoyancy delta
			// through Minecraft's collision-aware move path instead of teleporting.
			ModelEngineAPI.getEntityHandler().move(stand, 0, y, 0);
			y = 0;
		}
		velocity.setY(y);
		return velocity;
	}

	/** Flip at min/max depth; descent is half the ascent speed. */
	public static BobStep bobStep(double depthBelowSurface, boolean goingDown, double minDepth, double maxDepth, double speed) {
		if (depthBelowSurface >= maxDepth) {
			return new BobStep(speed, false);
		}
		if (depthBelowSurface <= minDepth) {
			return new BobStep(-speed / 2.0, true);
		}
		return new BobStep(goingDown ? -speed / 2.0 : speed, goingDown);
	}

	static double descentVelocity(boolean gravity, double currentY, double speed) {
		// Gravity supplies the fall. Cap it so freefall cannot turn a slow bob into a plunge.
		return gravity ? Math.max(-speed / 2.0, Math.min(0, currentY)) : -speed / 2.0;
	}

	public static final class BobStep {
		public final double vy;
		public final boolean goingDown;

		public BobStep(double vy, boolean goingDown) {
			this.vy = vy;
			this.goingDown = goingDown;
		}
	}

	private double calculateUpriverLift(ActiveVehicle v) {
		if (v.getAccessPanel().getSpeed() <= 0) {
			return 0;
		}

		Entity entity = v.getEntity();
		Location loc = entity.getLocation();
		Vector forward = loc.getDirection().clone();
		forward.setY(0);
		if (forward.lengthSquared() < 1e-6) {
			return 0;
		}
		forward.normalize();

		Double currentSurface = findWaterSurfaceY(loc);
		Double aheadSurface = findWaterSurfaceY(loc.clone().add(forward.multiply(1.5)));
		if (currentSurface == null || aheadSurface == null) {
			return 0;
		}
		double rise = aheadSurface - currentSurface;
		if (rise <= 0) {
			return 0;
		}
		return Math.min(MAX_UPRIVER_LIFT, rise * 0.5);
	}

	Double findWaterSurfaceY(Location loc) {
		if (loc == null || !isBlockLoaded(loc.getWorld(), loc.getBlockX(), loc.getBlockZ())) {
			return null;
		}
		int x = loc.getBlockX();
		int z = loc.getBlockZ();
		int startY = loc.getBlockY();

		World world = loc.getWorld();
		// Walking down, each block is the one above the next, so it is read once.
		boolean aboveWater = isWaterBlock(world.getBlockAt(x, startY + 3, z));
		for (int y = startY + 2; y >= startY - 3; y--) {
			boolean water = isWaterBlock(world.getBlockAt(x, y, z));
			if (water && !aboveWater) {
				return y + 1.0;
			}
			aboveWater = water;
		}
		return null;
	}

	private void breakLilyPadsUnderVehicle(ActiveVehicle v) {
		Entity entity = v.getEntity();
		if (entity == null || !entity.isValid()) return;

		World world = entity.getWorld();
		if (world == null) return;
		Location loc = entity.getLocation();
		// Nothing but a player placing one puts a pad beside a parked boat, so scan on
		// the first tick and then only after the boat enters another block.
		if (world == padScanWorld && loc.getBlockX() == padScanX
				&& loc.getBlockY() == padScanY && loc.getBlockZ() == padScanZ) {
			return;
		}
		padScanWorld = world;
		padScanX = loc.getBlockX();
		padScanY = loc.getBlockY();
		padScanZ = loc.getBlockZ();

		BoundingBox box = entity.getBoundingBox().clone().expand(1, 0, 1);
		int minY = (int) Math.floor(box.getMinY());
		int maxY = (int) Math.floor(box.getMaxY());

		for (int x = (int) Math.floor(box.getMinX()); x <= (int) Math.floor(box.getMaxX()); x++) {
			for (int z = (int) Math.floor(box.getMinZ()); z <= (int) Math.floor(box.getMaxZ()); z++) {
				if (!isBlockLoaded(world, x, z)) {
					continue;
				}
				// Climb each column from the bottom of the box and stop at the first air.
				// A pad needs water or ice right under it, and water falls through air,
				// so above the first air over the surface there is only sky.
				for (int y = minY; y <= maxY; y++) {
					Block block = world.getBlockAt(x, y, z);
					Material type = block.getType();
					if (type == Material.LILY_PAD) {
						block.breakNaturally();
						world.playSound(block.getLocation(), Sound.BLOCK_GRASS_BREAK, 1.0f, 1.0f);
					} else if (isAir(type)) {
						break;
					}
				}
			}
		}
	}

	static boolean isAir(Material type) {
		return type == Material.AIR || type == Material.CAVE_AIR || type == Material.VOID_AIR;
	}

	/** Whether the float step would act on this vehicle: it floats and enough water touches it. */
	boolean touchesWater(ActiveVehicle v) {
		return checkFloat(v);
	}

	private boolean checkFloat(ActiveVehicle v) {
		if (!v.shouldFloat()) {
			return false;
		}

		Entity entity = v.getEntity();
		if (entity == null || !entity.isValid() || !(entity instanceof LivingEntity)) {
			return false;
		}

		World world = entity.getWorld();
		Location loc = entity.getLocation();
		if (world == null || loc == null || !isBlockLoaded(world, loc.getBlockX(), loc.getBlockZ())) {
			return false;
		}
		if (LocationChecker.hasDeepWaterAtCentre(loc.getBlock())) return true;

		BoundingBox box = entity.getBoundingBox();
		int waterCount = 0;
		int sampleCount = 0;

		int minX = (int) Math.floor(box.getMinX());
		int maxX = (int) Math.floor(box.getMaxX());
		int minZ = (int) Math.floor(box.getMinZ());
		int maxZ = (int) Math.floor(box.getMaxZ());
		int minY = (int) Math.floor(box.getMinY());
		int midY = (int) Math.floor((box.getMinY() + box.getMaxY()) / 2.0);
		if (!isAreaLoaded(world, minX, maxX, minZ, maxZ)) {
			return false;
		}
		// A box under two blocks tall samples one layer twice; count it twice without reading it again.
		int layers = midY == minY ? 1 : 2;
		int weight = 3 - layers;
		// Every column is sampled twice in all, so the total is known before reading a block.
		int total = 2 * Math.max(0, maxX - minX + 1) * Math.max(0, maxZ - minZ + 1);
		// The last sample always settles the share; a box without samples has none.
		Boolean settled = null;
		scan:
		for (int layer = 0; layer < layers; layer++) {
			int y = layer == 0 ? minY : midY;
			for (int x = minX; x <= maxX; x++) {
				for (int z = minZ; z <= maxZ; z++) {
					sampleCount += weight;
					if (isWaterBlock(world.getBlockAt(x, y, z))) {
						waterCount += weight;
					}
					// The share only grows as water is found, so stop once the rest cannot change the answer.
					settled = settledWaterShare(waterCount, total - sampleCount, total);
					if (settled != null) break scan;
				}
			}
		}
		return Boolean.TRUE.equals(settled);
	}

	/**
	 * Whether the water share of the box is decided with {@code unread} samples still to come: true
	 * when it already reaches 35%, false when it cannot even if all the rest were water, else null.
	 */
	static Boolean settledWaterShare(int water, int unread, int total) {
		if ((double) water / total >= 0.35) return Boolean.TRUE;
		if ((double) (water + unread) / total < 0.35) return Boolean.FALSE;
		return null;
	}

	private boolean isWaterBlock(Block block) {
		return LocationChecker.isLiquidOrWater(block);
	}

	boolean checkSink(ActiveVehicle v) {
		Entity entity = v.getEntity();
		if (entity != null && entity.isValid() && entity instanceof LivingEntity) {
			Location location = entity.getLocation().clone();
			location.add(0, 2, 0);
			if (!isBlockLoaded(location.getWorld(), location.getBlockX(), location.getBlockZ())) {
				return false;
			}
			Block block = location.getBlock();

			if (block.isLiquid()) {
				return false;
			}
		}
		return true;
	}

	private static boolean isBlockLoaded(World world, int x, int z) {
		return world != null && world.isChunkLoaded(x >> 4, z >> 4);
	}

	private static boolean isAreaLoaded(World world, int minX, int maxX, int minZ, int maxZ) {
		for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
			for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
				if (!world.isChunkLoaded(cx, cz)) {
					return false;
				}
			}
		}
		return true;
	}
}
