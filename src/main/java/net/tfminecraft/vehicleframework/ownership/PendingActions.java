package net.tfminecraft.vehicleframework.ownership;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import net.tfminecraft.tlibs.character.CharacterRef;
import net.tfminecraft.tlibs.character.CharacterSession;
import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.util.Texts;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;

/**
 * Chat and click actions waiting for the player's next input. Each records the session it started
 * under (characters mode), expires after 60 seconds and ends with the session.
 */
public final class PendingActions {
	public static final long TIMEOUT_TICKS = 1200L;

	public enum Kind {
		WHITELIST_ADD("ownership.whitelist-expired"),
		RENAME("ownership.rename-expired"),
		SEAT_CREATURE("seat.pick-expired"),
		TAKEOVER("staff.takeover.expired"),
		SERVER("staff.server.expired");

		private final String timeoutKey;

		Kind(String timeoutKey) {
			this.timeoutKey = timeoutKey;
		}
	}

	/**
	 * @param session the session it started under, or {@code null} outside characters mode
	 * @param target  the takeover's owner value and display name, or {@code null}
	 * @param seat    the seat waiting for a creature, or {@code null}
	 */
	public record Pending(Kind kind, ActiveVehicle vehicle, CharacterSession session, Target target, String seat, int taskId) {
	}

	/** The owner a takeover writes, with the character and the name to report. */
	public record Target(String ownerValue, CharacterRef character, String name) {
	}

	private record Key(UUID player, Kind kind) {
	}

	/** These listen to the player's chat, at least for "cancel", so only the newest stays open. */
	private static final Set<Kind> PROMPTS = Set.of(Kind.WHITELIST_ADD, Kind.RENAME, Kind.SEAT_CREATURE);

	private final Map<Key, Pending> pending = new ConcurrentHashMap<>();

	public void start(Player player, Kind kind, ActiveVehicle vehicle, CharacterSession session, Target target) {
		start(player, kind, vehicle, session, target, null);
	}

	/** Waits for the creature the player wants in this seat. */
	public void startSeat(Player player, ActiveVehicle vehicle, String seat) {
		start(player, Kind.SEAT_CREATURE, vehicle, null, null, seat);
	}

	private void start(Player player, Kind kind, ActiveVehicle vehicle, CharacterSession session, Target target, String seat) {
		if (PROMPTS.contains(kind)) PROMPTS.forEach(open -> cancel(player, open));
		else cancel(player, kind);
		Key key = new Key(player.getUniqueId(), kind);
		Pending[] started = new Pending[1];
		int taskId = Bukkit.getScheduler().runTaskLater(VehicleFramework.plugin, () -> {
			if (pending.remove(key, started[0])) {
				Texts.send(player, kind.timeoutKey);
			}
		}, TIMEOUT_TICKS).getTaskId();
		started[0] = new Pending(kind, vehicle, session, target, seat, taskId);
		pending.put(key, started[0]);
	}

	public boolean has(Player player, Kind kind) {
		return pending.containsKey(new Key(player.getUniqueId(), kind));
	}

	/** Removes and returns the action, cancelling its timeout. */
	public Optional<Pending> take(Player player, Kind kind) {
		Pending removed = pending.remove(new Key(player.getUniqueId(), kind));
		if (removed != null) {
			Bukkit.getScheduler().cancelTask(removed.taskId());
		}
		return Optional.ofNullable(removed);
	}

	public void cancel(Player player, Kind kind) {
		take(player, kind);
	}

	/** Drops every action of the player; returns whether there were any. */
	public boolean clear(Player player) {
		boolean any = false;
		for (Kind kind : Kind.values()) {
			any |= take(player, kind).isPresent();
		}
		return any;
	}

	/** Whether the session the action started under is still being played. */
	public static boolean stillCurrent(Pending action) {
		return action.session() == null || CharacterLookup.isCurrent(action.session());
	}
}
