package net.tfminecraft.vehicleframework.tracks;

import static org.mockito.Mockito.*;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import io.lumine.mythic.lib.api.player.MMOPlayerData;
import io.lumine.mythic.lib.message.actionbar.ActionBarPriority;
import net.kyori.adventure.text.Component;

class TrackMessagesTest {
	@Test
	void refusalUsesQueueWhenAvailableAndThrottlesTheFallback() {
		try (var bukkit = mockStatic(Bukkit.class); var data = mockStatic(MMOPlayerData.class)) {
			PluginManager manager = mock(PluginManager.class);
			bukkit.when(Bukkit::getPluginManager).thenReturn(manager);
			Player guest = mock(Player.class);
			TrackMessages.blocked(guest);
			TrackMessages.blocked(guest);
			verify(guest, times(1)).sendActionBar(any(Component.class));
			Player player = mock(Player.class);
			UUID id = UUID.randomUUID();
			when(player.getUniqueId()).thenReturn(id);
			when(manager.isPluginEnabled("MythicLib")).thenReturn(true);
			MMOPlayerData tracked = mock(MMOPlayerData.class, RETURNS_DEEP_STUBS);
			data.when(() -> MMOPlayerData.getOrNull(id)).thenReturn(tracked);
			TrackMessages.blocked(player);
			verify(tracked.getActionBar()).show(eq(ActionBarPriority.HIGH), eq(40L), anyString());
		}
	}
}
