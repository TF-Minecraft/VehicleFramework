package net.tfminecraft.vehicleframework.vehicles.handlers.train;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import net.tfminecraft.vehicleframework.cache.Cache;
import net.tfminecraft.vehicleframework.util.RelativeMove;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;

/**
 * Moves players standing on a train's deck along with it, once every car has been placed
 * for the tick. Minecraft does not carry players on moving entities, so each is shifted
 * by as much as the patch of deck under them moved, and turned as the car turns.
 */
public final class DeckRiders {
	// Shifts older than this are long confirmed, even on a very laggy connection.
	private static final int KEEP_TICKS = 40;
	// Players this far from a car's origin cannot be on its deck.
	private static final double REACH = 16;
	// Feet no further than a step below a box top are lifted onto it.
	private static final double STEP = 0.6;
	// Minimum jump distance beyond unconfirmed shifts that indicates a genuine teleport.
	private static final double TELEPORT_RESET_MARGIN = 16.0;
	private static final Map<UUID, PlayerTrack> SENT = new HashMap<>();
	private static long tick;

	private record Shift(long tick, double dx, double dy, double dz) {
	}

	private static final class PlayerTrack {
		org.bukkit.World world;
		double lastX;
		double lastY;
		double lastZ;
		final Deque<Shift> shifts = new ArrayDeque<>();

		PlayerTrack(org.bukkit.World world, double x, double y, double z) {
			this.world = world;
			this.lastX = x;
			this.lastY = y;
			this.lastZ = z;
		}
	}

	private DeckRiders() {
	}

	/** Clears predicted carry shifts for a player (world change, teleport, respawn, quit). */
	public static void forget(UUID playerId) {
		if (playerId != null) {
			SENT.remove(playerId);
		}
	}

	public static boolean occupied(ActiveVehicle vehicle) {
		DeckBody body = vehicle.getTrainHandler().getDeckBody();
		if (body == null) return false;
		Deck.Frame frame = body.frame();
		if (frame == null) return true;
		Location centre = vehicle.getEntity().getLocation();
		// Deletion is rare. Configurable decks and outstanding shifts have no fixed search radius.
		for (Player player : centre.getWorld().getPlayers()) {
			Location at = player.getLocation();
			double[] predicted = clientPosition(player, at);
			if (onDeck(body.getDeck(), frame, at, predicted)
					|| onDeck(body.getDeck(), body.carried(), at, predicted)) return true;
		}
		return false;
	}

	private static boolean onDeck(Deck deck, Deck.Frame frame, Location at, double[] predicted) {
		return frame != null && (deck.carries(frame, at.getX(), at.getY(), at.getZ())
				|| deck.carries(frame, predicted[0], predicted[1], predicted[2]));
	}

	public static void tick(Collection<ActiveVehicle> vehicles) {
		tick++;
		Set<UUID> carried = new HashSet<>();
		for (ActiveVehicle v : vehicles) {
			if (!v.isTrain() || v.getEntity() == null || v.getEntity().getWorld() == null) {
				continue;
			}
			DeckBody body = v.getTrainHandler().getDeckBody();
			if (body == null) {
				continue;
			}
			Deck.Frame from = body.carried();
			Deck.Frame to = body.frame();
			body.settle();
			if (from == null || to == null || from.same(to)) {
				continue;
			}
			double max = Cache.trainDeckCarryMaxSpeed;
			double dist = from.distance(to);
			if (max <= 0 || !Double.isFinite(dist) || dist > max) {
				// Too fast to hold on: the deck slides out from under them.
				continue;
			}
			Location centre = v.getEntity().getLocation();
			for (Player p : centre.getWorld().getNearbyPlayers(centre, REACH)) {
				if (carried.contains(p.getUniqueId()) || !canRide(p)) {
					continue;
				}
				Location seen = p.getLocation();
				double[] at = clientPosition(p, seen);
				// The estimate can count a shift the server has already seen, so a rider near
				// an edge counts as on the deck if either their estimate or last report is on it.
				if (!body.getDeck().carries(from, at[0], at[1], at[2])
						&& !body.getDeck().carries(from, seen.getX(), seen.getY(), seen.getZ())) {
					continue;
				}
				double[] next = Deck.carry(from, to, at[0], at[1], at[2]);
				double floor = body.getDeck().support(from, to, next[0], next[2]);
				if (Double.isFinite(floor) && next[1] < floor && next[1] > floor - STEP) {
					// Lift feet out of a box they would sink into, or they fall through it.
					next[1] = floor;
				}
				double dx = next[0] - at[0];
				double dy = next[1] - at[1];
				double dz = next[2] - at[2];
				float turn = Deck.turn(from, to);
				if (RelativeMove.send(p, dx, dy, dz, turn)) {
					carried.add(p.getUniqueId());
					org.bukkit.World world = seen.getWorld();
					PlayerTrack track = SENT.computeIfAbsent(p.getUniqueId(),
							id -> new PlayerTrack(world, seen.getX(), seen.getY(), seen.getZ()));
					track.world = world;
					track.lastX = seen.getX();
					track.lastY = seen.getY();
					track.lastZ = seen.getZ();
					track.shifts.addLast(new Shift(tick, dx, dy, dz));
				}
			}
		}
		forgetOld();
	}

	private static boolean canRide(Player p) {
		return p.isOnline() && !p.isDead() && !p.isInsideVehicle() && !p.isFlying() && !p.isGliding()
				&& !p.isSleeping() && p.getGameMode() != GameMode.SPECTATOR;
	}

	/**
	 * Where the player is on their own client. The server only knows where the client last
	 * said it was, which lags behind the shifts sent to it since, so add those back.
	 */
	private static double[] clientPosition(Player p, Location loc) {
		double[] at = { loc.getX(), loc.getY(), loc.getZ() };
		PlayerTrack track = SENT.get(p.getUniqueId());
		if (track == null) {
			return at;
		}
		org.bukkit.World world = loc.getWorld();
		// A shift reaches the client and comes back in its movement a round trip later.
		long unconfirmed = Math.round(Math.max(0, p.getPing()) / 50.0) + 1;
		double shiftDx = 0;
		double shiftDy = 0;
		double shiftDz = 0;
		for (Shift shift : track.shifts) {
			if (tick - shift.tick() <= unconfirmed) {
				shiftDx += shift.dx();
				shiftDy += shift.dy();
				shiftDz += shift.dz();
			}
		}
		double jumpDx = loc.getX() - track.lastX;
		double jumpDy = loc.getY() - track.lastY;
		double jumpDz = loc.getZ() - track.lastZ;
		double jumpSq = jumpDx * jumpDx + jumpDy * jumpDy + jumpDz * jumpDz;
		double allowedJump = TELEPORT_RESET_MARGIN + Math.sqrt(shiftDx * shiftDx + shiftDy * shiftDy + shiftDz * shiftDz);
		if (world == null || world != track.world || !Double.isFinite(jumpSq) || jumpSq > allowedJump * allowedJump) {
			// World change or genuine teleport invalidates prior relative-shift predictions.
			SENT.remove(p.getUniqueId());
			return at;
		}
		track.lastX = loc.getX();
		track.lastY = loc.getY();
		track.lastZ = loc.getZ();
		at[0] += shiftDx;
		at[1] += shiftDy;
		at[2] += shiftDz;
		return at;
	}

	private static void forgetOld() {
		Iterator<PlayerTrack> players = SENT.values().iterator();
		while (players.hasNext()) {
			Deque<Shift> sent = players.next().shifts;
			while (!sent.isEmpty() && tick - sent.peekFirst().tick() > KEEP_TICKS) {
				sent.pollFirst();
			}
			if (sent.isEmpty()) {
				players.remove();
			}
		}
	}
}
