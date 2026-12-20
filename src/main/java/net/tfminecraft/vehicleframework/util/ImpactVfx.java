package net.tfminecraft.vehicleframework.util;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

public final class ImpactVfx {

	public static final double VIEW_RANGE = 320.0;
	public static final double VIEW_RANGE_SQ = VIEW_RANGE * VIEW_RANGE;
	public static final double AMBIENT_VIEW_RANGE = 64.0;
	public static final double AMBIENT_VIEW_RANGE_SQ = AMBIENT_VIEW_RANGE * AMBIENT_VIEW_RANGE;
	private static final double SURFACE_NUDGE = 0.06;

	private ImpactVfx() {
	}

	public static Location onBlockSurface(Location inside, Vector incomingDir, Block block) {
		if (inside == null || inside.getWorld() == null || incomingDir == null) {
			return inside;
		}
		Vector dir = incomingDir.clone();
		double lenSq = dir.lengthSquared();
		if (!Double.isFinite(lenSq) || lenSq < 1e-12) {
			return inside.clone();
		}
		dir.normalize();
		World world = inside.getWorld();
		Location start = inside.clone().subtract(dir.clone().multiply(1.5));
		RayTraceResult result = world.rayTraceBlocks(start, dir, 3.0, FluidCollisionMode.NEVER, true);
		if (result != null && result.getHitPosition() != null) {
			Location hit = result.getHitPosition().toLocation(world);
			Vector outward = surfaceOffset(dir, result.getHitBlockFace() == null
					? null
					: result.getHitBlockFace().getDirection());
			return hit.add(outward);
		}
		if (block != null) {
			return inside.clone().subtract(dir.clone().multiply(SURFACE_NUDGE));
		}
		return inside.clone().subtract(dir.multiply(SURFACE_NUDGE));
	}

	static Vector surfaceOffset(Vector incomingNormalized, Vector faceNormal) {
		if (faceNormal != null && faceNormal.lengthSquared() > 1e-12) {
			return faceNormal.clone().normalize().multiply(SURFACE_NUDGE);
		}
		return incomingNormalized.clone().multiply(-SURFACE_NUDGE);
	}

	public static List<Player> collectRecipients(World world, double x, double y, double z, double maxRangeSq) {
		if (world == null || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
				|| !Double.isFinite(maxRangeSq) || maxRangeSq <= 0) {
			return List.of();
		}
		List<Player> players = world.getPlayers();
		if (players == null || players.isEmpty()) {
			return List.of();
		}
		List<Player> recipients = null;
		for (Player player : players) {
			if (player == null) {
				continue;
			}
			Location ploc = player.getLocation();
			if (ploc == null || ploc.getWorld() != world) {
				continue;
			}
			double dx = ploc.getX() - x;
			double dy = ploc.getY() - y;
			double dz = ploc.getZ() - z;
			double distSq = dx * dx + dy * dy + dz * dz;
			if (!Double.isFinite(distSq) || distSq > maxRangeSq) {
				continue;
			}
			if (recipients == null) {
				recipients = new ArrayList<>();
			}
			recipients.add(player);
		}
		return recipients == null ? List.of() : recipients;
	}

	public static void spawn(
			Location loc,
			Particle particle,
			int count,
			double offsetX,
			double offsetY,
			double offsetZ,
			double extra,
			Object data) {
		spawnWithin(loc, VIEW_RANGE_SQ, particle, count, offsetX, offsetY, offsetZ, extra, data);
	}

	public static void spawnAmbient(
			Location loc,
			Particle particle,
			int count,
			double offsetX,
			double offsetY,
			double offsetZ,
			double extra,
			Object data) {
		spawnWithin(loc, AMBIENT_VIEW_RANGE_SQ, particle, count, offsetX, offsetY, offsetZ, extra, data);
	}

	public static void spawnWithin(
			Location loc,
			double maxRangeSq,
			Particle particle,
			int count,
			double offsetX,
			double offsetY,
			double offsetZ,
			double extra,
			Object data) {
		if (!isValidSpawn(loc, particle, offsetX, offsetY, offsetZ, extra)) {
			return;
		}
		List<Player> recipients = collectRecipients(
				loc.getWorld(), loc.getX(), loc.getY(), loc.getZ(), maxRangeSq);
		if (recipients.isEmpty()) {
			return;
		}
		spawnTo(recipients, loc, particle, count, offsetX, offsetY, offsetZ, extra, data);
	}

	public static void spawnTo(
			List<Player> recipients,
			Location loc,
			Particle particle,
			int count,
			double offsetX,
			double offsetY,
			double offsetZ,
			double extra,
			Object data) {
		if (recipients == null || recipients.isEmpty() || !isValidSpawn(loc, particle, offsetX, offsetY, offsetZ, extra)) {
			return;
		}
		for (Player player : recipients) {
			if (player == null) {
				continue;
			}
			if (data != null) {
				player.spawnParticle(particle, loc, count, offsetX, offsetY, offsetZ, extra, data);
			} else {
				player.spawnParticle(particle, loc, count, offsetX, offsetY, offsetZ, extra);
			}
		}
	}

	/**
	 * Sends a forced particle packet directly to the pre-filtered recipients so clients render
	 * vehicle exhaust beyond the 32-block unforced cutoff without broadcasting to the whole world.
	 */
	public static void spawnForcedTo(
			List<Player> recipients,
			Location loc,
			Particle particle,
			int count,
			double offsetX,
			double offsetY,
			double offsetZ,
			double extra,
			Object data) {
		if (recipients == null || recipients.isEmpty() || !isValidSpawn(loc, particle, offsetX, offsetY, offsetZ, extra)) {
			return;
		}
		for (Player player : recipients) {
			if (player != null) {
				player.spawnParticle(particle, loc, count, offsetX, offsetY, offsetZ, extra, data, true);
			}
		}
	}

	private static boolean isValidSpawn(
			Location loc, Particle particle, double offsetX, double offsetY, double offsetZ, double extra) {
		if (loc == null || loc.getWorld() == null || particle == null) {
			return false;
		}
		return Double.isFinite(loc.getX())
				&& Double.isFinite(loc.getY())
				&& Double.isFinite(loc.getZ())
				&& Double.isFinite(offsetX)
				&& Double.isFinite(offsetY)
				&& Double.isFinite(offsetZ)
				&& Double.isFinite(extra);
	}
}
