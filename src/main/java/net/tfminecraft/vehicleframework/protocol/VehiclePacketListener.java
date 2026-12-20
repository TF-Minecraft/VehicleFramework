package net.tfminecraft.vehicleframework.protocol;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.InternalStructure;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.reflect.StructureModifier;

import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.managers.VehicleManager;

import org.bukkit.Bukkit;
import org.bukkit.Input;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class VehiclePacketListener {

    private final VehicleManager vehicleManager;
    private final ProtocolManager protocolManager;
    private final JavaPlugin plugin;

    private final Map<UUID, PlayerInputState> inputStates = new ConcurrentHashMap<>();

    public VehiclePacketListener(VehicleManager vehicleManager) {
        this.vehicleManager = vehicleManager;
        this.protocolManager = ProtocolLibrary.getProtocolManager();
        this.plugin = VehicleFramework.plugin;
    }

    public void register() {
        // Listen to STEER_VEHICLE packets (edge-triggered on 1.21+: never expire by packet age).
        protocolManager.addPacketListener(new PacketAdapter(plugin, PacketType.Play.Client.STEER_VEHICLE) {
            @Override
            public void onPacketReceiving(PacketEvent event) {
                Player player = event.getPlayer();
                if (player == null) return;
                var packet = event.getPacket();

                StructureModifier<InternalStructure> structures = packet.getStructures();
                if (structures.size() == 0) return;

                InternalStructure input = structures.read(0);

                boolean forward = input.getBooleans().read(0);
                boolean backward = input.getBooleans().read(1);
                boolean left = input.getBooleans().read(2);
                boolean right = input.getBooleans().read(3);
                boolean jump = input.getBooleans().read(4);
                boolean sneak = input.getBooleans().read(5);

                inputStates.put(player.getUniqueId(), toState(forward, backward, left, right, jump, sneak));
            }
        });

        protocolManager.addPacketListener(new PacketAdapter(plugin, ListenerPriority.MONITOR, PacketType.Play.Server.RESPAWN) {
            @Override
            public void onPacketSending(PacketEvent event) {
                if (event.isCancelled()) return;
                Player player = event.getPlayer();
                if (player == null) return;
                clearInput(player);
                // Paper's skin refresh resets client mounts without clearing the server seat.
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (Bukkit.getPlayer(player.getUniqueId()) == player) {
                        clearInput(player);
                        vehicleManager.refreshPlayerMount(player);
                    }
                }, 1L);
            }
        });

        // Tick only active riders rather than every online player.
        Bukkit.getScheduler().runTaskTimer(plugin, this::tickActiveRiders, 1L, 1L);
    }

    void tickActiveRiders() {
        Collection<Player> riders = vehicleManager.getActiveRiders();
        if (riders == null || riders.isEmpty()) {
            return;
        }
        for (Player player : riders) {
            if (player == null || !player.isOnline() || player.isDead()) {
                if (player != null) {
                    inputStates.remove(player.getUniqueId());
                }
                continue;
            }
            PlayerInputState state = resolveInput(player);
            if (state == null) {
                continue;
            }
            vehicleManager.inputPacket(player, state.sideways, state.forward, state.jump, state.sneak);
        }
    }

    private PlayerInputState resolveInput(Player player) {
        Input current = null;
        try {
            current = player.getCurrentInput();
        } catch (UnsupportedOperationException | NoSuchMethodError ignored) {
            // Fallback to packet-tracked state if unavailable.
        }
        if (current != null) {
            PlayerInputState state = toState(
                    current.isForward(),
                    current.isBackward(),
                    current.isLeft(),
                    current.isRight(),
                    current.isJump(),
                    current.isSneak());
            inputStates.put(player.getUniqueId(), state);
            return state;
        }
        return inputStates.get(player.getUniqueId());
    }

    private static PlayerInputState toState(
            boolean forward, boolean backward, boolean left, boolean right, boolean jump, boolean sneak) {
        float sideways = 0f;
        if (left) sideways += 1f;
        if (right) sideways -= 1f;

        float forwardMotion = 0f;
        if (forward) forwardMotion += 1f;
        if (backward) forwardMotion -= 1f;

        return new PlayerInputState(sideways, forwardMotion, jump, sneak);
    }

    /** Clears cached input on dismount, seat change, respawn, quit, or reconnect. */
    public void clearInput(Player player) {
        if (player != null) {
            inputStates.remove(player.getUniqueId());
        }
    }

    // Clear player input when they quit
    public void unregisterPlayer(Player player) {
        clearInput(player);
    }

    private static class PlayerInputState {
        public final float sideways;
        public final float forward;
        public final boolean jump;
        public final boolean sneak;

        public PlayerInputState(float sideways, float forward, boolean jump, boolean sneak) {
            this.sideways = sideways;
            this.forward = forward;
            this.jump = jump;
            this.sneak = sneak;
        }
    }
}
