package net.tfminecraft.vehicleframework.tracks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.vehicleframework.util.Said;

class TrackMessagesTest {
	@Test
	void blockedIsSaidAtMostOnceASecondToEachPlayer() {
		Player player = mock(Player.class);
		Player other = mock(Player.class);
		TrackMessages.blocked(player);
		TrackMessages.blocked(player);
		TrackMessages.blocked(other);
		TrackMessages.blocked(null);
		Said.total(1, player);
		Said.total(1, other);
		assertEquals(MessageType.DENIED, Said.messages(player).getFirst().type());
	}
}
