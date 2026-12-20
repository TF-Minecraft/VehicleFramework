package net.tfminecraft.vehicleframework.protocol;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.ProtocolManager;

import net.tfminecraft.vehicleframework.projectiles.ProjectilesCoverageTest.Rig;

class VehiclePacketListenerInputTest {

    @Test
    void usesPaperCurrentInputAndIteratesOnlyActiveRidersWithoutTimeout() throws Exception {
        Rig rig = new Rig();
        try {
            Server server = mock(Server.class);
            when(server.getVersion()).thenReturn("Paper (MC: 1.21.10)");
            when(server.getBukkitVersion()).thenReturn("1.21.10-R0.1-SNAPSHOT");
            rig.bukkit.when(Bukkit::getServer).thenReturn(server);
            rig.bukkit.when(Bukkit::getVersion).thenReturn("Paper (MC: 1.21.10)");
            rig.bukkit.when(Bukkit::getBukkitVersion).thenReturn("1.21.10-R0.1-SNAPSHOT");
            rig.bukkit.when(Bukkit::getLogger).thenReturn(java.util.logging.Logger.getAnonymousLogger());

            try (MockedStatic<ProtocolLibrary> library = mockStatic(ProtocolLibrary.class)) {
                ProtocolManager protocol = mock(ProtocolManager.class);
                library.when(ProtocolLibrary::getProtocolManager).thenReturn(protocol);

                VehiclePacketListener listener = new VehiclePacketListener(rig.manager);
                listener.register();

                Player activeRider = rig.entity(Player.class, new Location(rig.world, 0, 64, 0));
                Player bystander = rig.entity(Player.class, new Location(rig.world, 10, 64, 0));
                Player offlineRider = rig.entity(Player.class, new Location(rig.world, 2, 64, 0));
                Player fallbackRider = rig.entity(Player.class, new Location(rig.world, 3, 64, 0));
                when(activeRider.isOnline()).thenReturn(true);
                when(bystander.isOnline()).thenReturn(true);
                when(offlineRider.isOnline()).thenReturn(false);
                when(fallbackRider.isOnline()).thenReturn(true);
                when(fallbackRider.getCurrentInput()).thenThrow(new UnsupportedOperationException("unsupported"));

                Input heldForward = mock(Input.class);
                when(heldForward.isForward()).thenReturn(true);
                when(activeRider.getCurrentInput()).thenReturn(heldForward);

                when(rig.manager.getActiveRiders()).thenReturn(List.of(activeRider, offlineRider, fallbackRider));
                rig.bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(activeRider, bystander));

                // Sustained hold across 100 ticks without repeat packets must never expire.
                rig.ticks(100);
                verify(rig.manager, times(100)).inputPacket(activeRider, 0f, 1f, false, false);
                verify(rig.manager, never()).inputPacket(eq(bystander), anyFloat(), anyFloat(), anyBoolean(), anyBoolean());
                verify(rig.manager, never()).inputPacket(eq(offlineRider), anyFloat(), anyFloat(), anyBoolean(), anyBoolean());

                // Dismount / clear removes active rider from polling.
                when(rig.manager.getActiveRiders()).thenReturn(List.of());
                listener.clearInput(activeRider);
                listener.clearInput(null);
                rig.tick();
                verify(rig.manager, times(100)).inputPacket(activeRider, 0f, 1f, false, false);
            }
        } finally {
            rig.close();
        }
    }
}
