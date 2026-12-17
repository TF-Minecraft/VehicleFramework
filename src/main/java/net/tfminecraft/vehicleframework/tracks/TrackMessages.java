package net.tfminecraft.vehicleframework.tracks;

import java.util.Map;
import java.util.WeakHashMap;

import org.bukkit.entity.Player;

import net.tfminecraft.vehicleframework.util.Texts;

public final class TrackMessages {
	private static final Map<Player, Long> lastDenial = new WeakHashMap<>();

	private TrackMessages() {}

	static void blocked(Player player) {
		if (player == null) {
			return;
		}
		long now = System.currentTimeMillis();
		if (now - lastDenial.getOrDefault(player, 0L) < 1000) {
			return;
		}
		lastDenial.put(player, now);
		Texts.send(player, "rail-blocked");
	}
}
