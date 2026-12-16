package net.tfminecraft.vehicleframework.tracks;

import java.io.File;
import java.util.Map;
import java.util.WeakHashMap;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import io.lumine.mythic.lib.api.player.MMOPlayerData;
import io.lumine.mythic.lib.message.actionbar.ActionBarPriority;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

public final class TrackMessages {
	private static YamlConfiguration messages = new YamlConfiguration();
	private static final Map<Player, Long> lastDenial = new WeakHashMap<>();

	private TrackMessages() {}

	public static void load(File folder) {
		messages = YamlConfiguration.loadConfiguration(new File(folder, "messages.yml"));
	}

	static Component text(String key) {
		return MiniMessage.miniMessage().deserialize(messages.getString(key, ""));
	}

	static String plain(String key) {
		return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(text(key));
	}

	static void blocked(Player player) {
		if (player == null) {
			return;
		}
		long now = System.currentTimeMillis();
		if (now - lastDenial.getOrDefault(player, 0L) < 1000) {
			return;
		}
		lastDenial.put(player, now);
		Component message = text("rail-blocked");
		if (Bukkit.getPluginManager().isPluginEnabled("MythicLib")) {
			MMOPlayerData data = MMOPlayerData.getOrNull(player.getUniqueId());
			if (data != null) {
				String line = LegacyComponentSerializer.builder().hexColors().useUnusualXRepeatedCharacterHexFormat().build()
						.serialize(message);
				data.getActionBar().show(ActionBarPriority.HIGH, 40L, line);
				return;
			}
		}
		player.sendActionBar(message);
	}
}
