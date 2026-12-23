package net.tfminecraft.vehicleframework.managers;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;

import net.tfminecraft.tlibs.character.CharacterSessionEndEvent;
import net.tfminecraft.tlibs.character.CharacterSessionStartEvent;
import net.tfminecraft.vehicleframework.VFLogger;
import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.database.VehiclePersistence;
import net.tfminecraft.vehicleframework.ownership.CharacterLookup;
import net.tfminecraft.vehicleframework.ownership.OwnershipMode;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.handlers.SeatHandler.MountResult;
import net.tfminecraft.vehicleframework.vehicles.seat.Seat;

/**
 * Whoever leaves the server aboard an airborne vehicle gets the same seat back when they return.
 * While that seat is taken or the vehicle is still loading they take no fall damage until they
 * first land. A vehicle destroyed meanwhile gives neither, so leaving never saves anyone.
 *
 * <p>The seat is noted on the player itself, one per character, so it is saved with them, also when
 * the server stops.
 */
public class SeatReturn implements Listener {
	/** How far from where the player left the vehicle may be, however long they were away. */
	static final double NEAR = 100;
	/** Back within this time the seat is theirs wherever the vehicle flew, as if they had stayed. */
	static final long FOLLOW_MS = 5 * 60_000L;
	static final int STEP_TICKS = 5;
	/** How long a returning player waits for the vehicle to load. */
	static final int WAIT_TICKS = 600;
	/** The part of that wait which also holds once they landed: a low vehicle loads after they do. */
	static final int LANDED_WAIT_TICKS = 100;
	/** A model that is not ready within this many tries will not be: stop pulling the player to it. */
	static final int MOUNT_TRIES = 10;
	private static final int ROW_CHECK_TICKS = 20;

	/** The seat a player left. */
	record Left(String vehicle, String seat, UUID world, double x, double y, double z, long at) {
		String encode() {
			return String.join(";", vehicle, seat, world.toString(),
					Double.toString(x), Double.toString(y), Double.toString(z), Long.toString(at));
		}

		static Left decode(String text) {
			try {
				String[] part = text.split(";", -1);
				return new Left(part[0], part[1], UUID.fromString(part[2]), Double.parseDouble(part[3]),
						Double.parseDouble(part[4]), Double.parseDouble(part[5]), Long.parseLong(part[6]));
			} catch (RuntimeException unreadable) {
				return null;
			}
		}
	}

	private static final class Return {
		private final Left left;
		/** Null on a server without characters. */
		private final UUID character;
		private boolean seat = true;
		private boolean falling = true;
		private int tries;
		private int age;

		private Return(Left left, UUID character) {
			this.left = left;
			this.character = character;
		}
	}

	private final VehicleManager vehicles;
	private final Map<UUID, Return> returning = new HashMap<>();

	SeatReturn(VehicleManager vehicles) {
		this.vehicles = vehicles;
	}

	private static NamespacedKey key(UUID character) {
		return new NamespacedKey(VehicleFramework.plugin, character == null ? "left_seat" : "left_seat_" + character);
	}

	static UUID character(Player p) {
		return CharacterLookup.session(p).map(session -> session.ref().characterId()).orElse(null);
	}

	private static Left read(Player p, UUID character) {
		String text = p.getPersistentDataContainer().get(key(character), PersistentDataType.STRING);
		return text == null ? null : Left.decode(text);
	}

	/**
	 * Notes the seat of someone leaving {@code v}; only a vehicle in the air and in one piece counts.
	 * {@code leaving} is their character, or null to look it up.
	 */
	void remember(Player p, ActiveVehicle v, UUID leaving) {
		if (!v.isAirborne() || v.isDestroyed()) return;
		Seat seat = v.getSeat(p);
		if (seat == null) return;
		UUID character = leaving != null ? leaving : character(p);
		// The character plugin stops before this one, and by then has already told us who left.
		if (character == null && Bukkit.getPluginManager().getPlugin(OwnershipMode.CHARACTER_PLUGIN) != null) return;
		Location at = p.getLocation();
		p.getPersistentDataContainer().set(key(character), PersistentDataType.STRING, new Left(v.getUUID(), seat.getBone(),
				at.getWorld().getUID(), at.getX(), at.getY(), at.getZ(), System.currentTimeMillis()).encode());
	}

	/** Without a character plugin the player is back as soon as they join. */
	@EventHandler
	public void join(PlayerJoinEvent e) {
		begin(e.getPlayer(), null);
	}

	@EventHandler
	public void sessionStart(CharacterSessionStartEvent e) {
		begin(e.getPlayer(), e.getSession().ref().characterId());
	}

	/** Quits reach {@link VehicleManager#playerLeave} first; a switch or a stopping server only comes here. */
	@EventHandler
	public void sessionEnd(CharacterSessionEndEvent e) {
		UUID character = e.getSession().ref().characterId();
		switch (e.getReason()) {
			case SWITCH -> vehicles.leaveSeat(e.getPlayer(), character);
			case SHUTDOWN -> {
				ActiveVehicle v = vehicles.getByPassenger(e.getPlayer());
				if (v != null) remember(e.getPlayer(), v, character);
			}
			default -> { }
		}
	}

	@EventHandler
	public void quit(PlayerQuitEvent e) {
		returning.remove(e.getPlayer().getUniqueId());
	}

	@EventHandler
	public void death(PlayerDeathEvent e) {
		Return back = returning.get(e.getEntity().getUniqueId());
		if (back != null) finish(e.getEntity(), back.character);
	}

	/** Cancelled first, so nothing else reacts to a fall that does not hurt. */
	@EventHandler(priority = EventPriority.LOWEST)
	public void fall(EntityDamageEvent e) {
		if (e.getCause() != DamageCause.FALL || !(e.getEntity() instanceof Player p)) return;
		Return back = returning.get(p.getUniqueId());
		if (back == null || !back.falling) return;
		// It may have been shot down since the last look.
		if (isGone(back.left.vehicle())) {
			finish(p, back.character);
			return;
		}
		e.setCancelled(true);
		land(p, back);
	}

	private void begin(Player p, UUID character) {
		Left left = read(p, character);
		if (left == null) return;
		if (p.isDead() || isGone(left.vehicle())) {
			finish(p, character);
			return;
		}
		Return back = new Return(left, character);
		returning.put(p.getUniqueId(), back);
		new BukkitRunnable() {
			@Override
			public void run() {
				if (step(p, back)) cancel();
			}
		}.runTaskTimer(VehicleFramework.plugin, 1L, STEP_TICKS);
	}

	/** One look at a returning player; true once there is nothing left to do for them. */
	private boolean step(Player p, Return back) {
		if (returning.get(p.getUniqueId()) != back) return true;
		if (back.character != null && !back.character.equals(character(p))) {
			returning.remove(p.getUniqueId());
			return true;
		}
		ActiveVehicle v = vehicles.getByUUID(back.left.vehicle());
		boolean gone = v != null ? v.isDestroyed() : back.age % ROW_CHECK_TICKS == 0 && isGone(back.left.vehicle());
		if (gone || vehicles.getByPassenger(p) != null) return finish(p, back.character);
		if (back.seat && v != null) {
			MountResult result = reachable(p, v, back.left)
					? vehicles.seatAgain(p, v, back.left.seat()) : MountResult.UNAVAILABLE;
			if (result == MountResult.MOUNTED) return finish(p, back.character);
			// Rejected: the model is not ready to carry anyone yet.
			back.seat = result == MountResult.REJECTED && ++back.tries < MOUNT_TRIES;
		}
		if (back.falling && landed(p)) land(p, back);
		back.age += STEP_TICKS;
		if (back.age >= (back.falling ? WAIT_TICKS : LANDED_WAIT_TICKS)) back.seat = false;
		return !back.falling && !back.seat && finish(p, back.character);
	}

	/** The first landing uses the note up, so leaving again does not bring the protection back. */
	private static void land(Player p, Return back) {
		back.falling = false;
		p.getPersistentDataContainer().remove(key(back.character));
	}

	private boolean finish(Player p, UUID character) {
		returning.remove(p.getUniqueId());
		p.getPersistentDataContainer().remove(key(character));
		return true;
	}

	/** Shot down, removed or deleted. A vehicle that is only unloaded still has its row. */
	private boolean isGone(String uuid) {
		ActiveVehicle live = vehicles.getByUUID(uuid);
		if (live != null) return live.isDestroyed();
		VehiclePersistence persistence = VehiclePersistence.current();
		if (persistence == null) return false;
		try {
			return persistence.repository().findLive(uuid).isEmpty();
		} catch (Exception ex) {
			VFLogger.log("Cannot tell whether vehicle " + uuid + " still exists: " + ex);
			return false;
		}
	}

	private static boolean reachable(Player p, ActiveVehicle v, Left left) {
		Location now = p.getLocation();
		Location there = v.getEntity().getLocation();
		if (!left.world().equals(now.getWorld().getUID()) || now.getWorld() != there.getWorld()) return false;
		// Something else moved the player since, such as a rescue teleport or the server spawn.
		if (Math.hypot(now.getX() - left.x(), now.getZ() - left.z()) > NEAR) return false;
		if (System.currentTimeMillis() - left.at() <= FOLLOW_MS) return true;
		return there.distanceSquared(new Location(there.getWorld(), left.x(), left.y(), left.z())) <= NEAR * NEAR;
	}

	/** The ground flag alone is stale until the client of someone just moved here answers. */
	private static boolean landed(Player p) {
		return p.isInWater() || p.isOnGround() && p.wouldCollideUsing(p.getBoundingBox().shift(0, -0.2, 0));
	}
}
