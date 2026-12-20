package net.tfminecraft.vehicleframework.data;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import net.tfminecraft.vehicleframework.VFLogger;
import net.tfminecraft.vehicleframework.util.ImpactVfx;

public class ParticleData {
	/** Full-density directional exhaust range for nearby observers. */
	public static final double AMBIENT_NEAR_RANGE_SQ = 32.0 * 32.0;
	/** Reduced-frequency directional exhaust range for mid-distance observers. */
	public static final double AMBIENT_FAR_RANGE_SQ = 64.0 * 64.0;

	private Particle particle;
	private int amount;
	private double spread;
	private double speed;
	
	private double x;
	private double y;
	private double z;
	
	public ParticleData(ConfigurationSection config) {
		try {
			particle = Particle.valueOf(config.getString("particle", "FLAME").toUpperCase(java.util.Locale.ROOT));
		} catch (Exception e) {
			particle = Particle.FLAME;
			VFLogger.log("Invalid particle type: " + config.getString("particle", "FLAME") + ". Defaulting to FLAME.");
		}
		amount = config.getInt("amount", 20);
		spread = config.getDouble("spread", 0.2);
		speed = config.getDouble("speed", 0.4);
		
		x = config.getDouble("x", 0.0);
		y = config.getDouble("y", 0.0);
		z = config.getDouble("z", 0.0);
	}

	public Particle getParticle() {
		return particle;
	}

	public int getAmount() {
		return amount;
	}

	public double getSpread() {
		return spread;
	}

	public double getSpeed() {
		return speed;
	}
	
	public void spawnParticle(Location spawnLocation, Vector vector) {
		spawnParticle(spawnLocation, vector, false);
	}

	public void spawnParticleVisible(Location spawnLocation, Vector vector) {
		spawnParticle(spawnLocation, vector, true);
	}

	/**
	 * Recipient-aware ambient directional emission (e.g. engine exhaust).
	 * Preserves {@code count=0} directional velocity for nearby players, thins frequency at mid range,
	 * and skips distant players instead of broadcasting to the entire world.
	 */
	public void spawnAmbient(Location spawnLocation, Vector vector, List<Player> candidates, long tick) {
		if (!isValidInput(spawnLocation, vector) || candidates == null || candidates.isEmpty()) {
			return;
		}
		World world = spawnLocation.getWorld();
		boolean emitFar = (tick & 1L) == 0L;
		List<Player> recipients = null;
		for (Player player : candidates) {
			if (player == null || !player.isOnline()) {
				continue;
			}
			Location playerLoc = player.getLocation();
			if (playerLoc == null || playerLoc.getWorld() != world) {
				continue;
			}
			double distSq = playerLoc.distanceSquared(spawnLocation);
			if (!Double.isFinite(distSq) || distSq > AMBIENT_FAR_RANGE_SQ) {
				continue;
			}
			if (distSq > AMBIENT_NEAR_RANGE_SQ && !emitFar) {
				continue;
			}
			if (recipients == null) {
				recipients = new ArrayList<>();
			}
			recipients.add(player);
		}
		if (recipients == null || recipients.isEmpty()) {
			return;
		}
		spawnToRecipients(spawnLocation, vector, recipients, true);
	}

	private void spawnParticle(Location spawnLocation, Vector vector, boolean nearbyPlayers) {
		if (!isValidInput(spawnLocation, vector)) {
			return;
		}
		if (nearbyPlayers) {
			List<Player> recipients = ImpactVfx.collectRecipients(
					spawnLocation.getWorld(),
					spawnLocation.getX(),
					spawnLocation.getY(),
					spawnLocation.getZ(),
					ImpactVfx.VIEW_RANGE_SQ);
			if (recipients.isEmpty()) {
				return;
			}
			spawnToRecipients(spawnLocation, vector, recipients, false);
			return;
		}
		World world = spawnLocation.getWorld();
		for (int i = 0; i < amount; i++) {
			Vector dir = sampleDirection(vector);
			world.spawnParticle(
					particle,
					spawnLocation,
					0,
					dir.getX(), dir.getY(), dir.getZ(),
					speed,
					null,
					true);
		}
	}

	private void spawnToRecipients(Location spawnLocation, Vector vector, List<Player> recipients, boolean force) {
		for (int i = 0; i < amount; i++) {
			Vector dir = sampleDirection(vector);
			if (force) {
				ImpactVfx.spawnForcedTo(
						recipients,
						spawnLocation,
						particle,
						0,
						dir.getX(), dir.getY(), dir.getZ(),
						speed,
						null);
			} else {
				ImpactVfx.spawnTo(
						recipients,
						spawnLocation,
						particle,
						0,
						dir.getX(), dir.getY(), dir.getZ(),
						speed,
						null);
			}
		}
	}

	private Vector sampleDirection(Vector vector) {
		Vector particleDirection = vector.clone();

		double randomX = (Math.random() - 0.5) * spread + x;
		if (x > 0) randomX = Math.abs(randomX);
		if (x < 0 && randomX > 0) randomX = randomX * -1;
		double randomY = (Math.random() - 0.5) * spread + y;
		if (y > 0) randomY = Math.abs(randomY);
		if (y < 0 && randomY > 0) randomY = randomY * -1;
		double randomZ = (Math.random() - 0.5) * spread + z;
		if (z > 0) randomZ = Math.abs(randomZ);
		if (z < 0 && randomZ > 0) randomZ = randomZ * -1;
		particleDirection.add(new Vector(randomX, randomY, randomZ));

		double lenSq = particleDirection.lengthSquared();
		if (Double.isFinite(lenSq) && lenSq >= 1e-12) {
			particleDirection.normalize();
		}
		return particleDirection;
	}

	private boolean isValidInput(Location spawnLocation, Vector vector) {
		if (particle == null || amount <= 0 || spawnLocation == null || spawnLocation.getWorld() == null || vector == null) {
			return false;
		}
		if (!Double.isFinite(spawnLocation.getX())
				|| !Double.isFinite(spawnLocation.getY())
				|| !Double.isFinite(spawnLocation.getZ())) {
			return false;
		}
		if (!Double.isFinite(vector.getX())
				|| !Double.isFinite(vector.getY())
				|| !Double.isFinite(vector.getZ())) {
			return false;
		}
		return Double.isFinite(spread) && Double.isFinite(speed)
				&& Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z);
	}
}
