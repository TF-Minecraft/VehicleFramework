package net.tfminecraft.vehicleframework.managers;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.tfminecraft.vehicleframework.VFLogger;
import net.tfminecraft.vehicleframework.api.VehicleOwners;
import net.tfminecraft.vehicleframework.api.VehicleOwnershipAuthority;
import net.tfminecraft.vehicleframework.data.OwnedVehicleSummary;
import net.tfminecraft.vehicleframework.database.ActiveVehicleSnapshotFactory;
import net.tfminecraft.vehicleframework.database.VehiclePersistence;
import net.tfminecraft.vehicleframework.database.VehicleRepository;
import net.tfminecraft.vehicleframework.database.VehicleSnapshot;
import net.tfminecraft.vehicleframework.enums.VehicleRemoveReason;
import net.tfminecraft.vehicleframework.ownership.OwnershipActions;
import net.tfminecraft.vehicleframework.util.Texts;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.handlers.train.DeckRiders;

/** Synchronous player commands. A list click only opens a prompt, never authorizes removal. */
final class VehicleDeletion {
    private static final String COMMAND = "/vf findvehicles ";
    private record Request(String owner, String uuid, String token, long started, String receipt) {}
    private final Map<Player, Request> pending = new WeakHashMap<>();
    private final LongSupplier clock;

    VehicleDeletion() {
        this(System::nanoTime);
    }

    VehicleDeletion(LongSupplier clock) {
        this.clock = clock;
    }

    void show(Player player, OwnedVehicleSummary vehicle) {
        var loc = vehicle.getLocation().orElse(null);
        Component name = Texts.name(vehicle.getName());
        Component row = loc == null || loc.getWorld() == null
                ? Texts.part("command.vehicle-stored", "vehicle", name)
                : location(name, loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ());
        Component button = Texts.part("deletion.delete")
                .clickEvent(ClickEvent.runCommand(COMMAND + "delete " + vehicle.getUuid()));
        Texts.send(player, "deletion.row", "vehicle", row, "delete", button);
    }

    private static Component location(Component name, String world, double x, double y, double z) {
        return Texts.part("command.vehicle", "vehicle", name, "world", world,
                "x", String.format("%.0f", x), "y", String.format("%.0f", y), "z", String.format("%.0f", z));
    }

    void handle(Player player, String owner, String[] args, VehicleManager manager) {
        Request request = pending.remove(player);
        if (args.length != 3) {
            Texts.send(player, "deletion.expired");
            return;
        }
        boolean confirm = args[1].equals("confirm");
        String uuid = args[2];
        if (!args[1].equals("delete")) {
            if (request == null || !request.owner.equals(owner) || !request.token.equals(args[2])
                    || clock.getAsLong() - request.started >= TimeUnit.SECONDS.toNanos(30)) {
                Texts.send(player, "deletion.expired");
                return;
            }
            if (!confirm) {
                Texts.send(player, "deletion.cancelled");
                return;
            }
            uuid = request.uuid;
        }
        String result;
        try {
            result = process(player, owner, uuid, manager, confirm ? request : null);
        } catch (RuntimeException ex) {
            VFLogger.log("Owner deletion check failed for " + uuid + ": " + ex);
            result = "deletion.unavailable";
        }
        if (result != null) Texts.send(player, result);
    }

    private String process(Player player, String owner, String uuid, VehicleManager manager, Request confirmation) {
        if (!VehicleOwners.isPersonalOwner(owner)) return "deletion.protected";
        VehiclePersistence persistence = VehiclePersistence.current();
        if (persistence == null) return "deletion.unavailable";
        ActiveVehicle live = manager.getByUUID(uuid);
        if (live != null) {
            if (!owner.equalsIgnoreCase(live.getOwnerData().getOwner())) return "deletion.protected";
            String blocked = liveBlock(live);
            if (blocked != null) return blocked;
            uuid = live.getUUID();
        }
        VehicleSnapshot row = persistence.findLive(uuid).orElse(null);
        if (row == null) return "deletion.unavailable";
        if (!uuid.equals(row.getUuid()) || !owner.equalsIgnoreCase(row.getOwner())) return "deletion.protected";
        VehicleOwnershipAuthority authority = null;
        if (Bukkit.getPluginManager().getPlugin(OwnershipActions.AUTHORITY_PLUGIN) != null) {
            authority = Bukkit.getServicesManager().load(VehicleOwnershipAuthority.class);
            if (authority == null || !authority.ready()) return "deletion.unavailable";
            if (!authority.mayDelete(uuid, owner, player.getUniqueId())) return "deletion.restricted";
        }
        VehicleSnapshot state = live == null ? row : ActiveVehicleSnapshotFactory.fromLive(live).orElse(null);
        if (row.getSchemaVersion() > VehicleRepository.SCHEMA_VERSION
                || state == null || !row.getTypeId().equals(state.getTypeId())) return "deletion.unavailable";
        if (live != null && hiddenCargo(row, state)) return "deletion.cargo";
        String blocked = payloadBlock(state);
        if (blocked != null) return blocked;
        Component name = Texts.name(state.getName());
        String receipt = persistence.repository().receipt(uuid, row.getTypeId());
        if (receipt != null) {
            var definition = net.tfminecraft.vehicleframework.loaders.VehicleLoader.getByString(row.getTypeId());
            if ((authority != null && authority.dismantlingBlocked(owner))
                    || (live == null ? storedDanger(state) : live.recentlyDamaged() || live.isOnFire()))
                return "deletion.danger";
            if (authority == null || !authority.mayDismantle(uuid, owner, player.getUniqueId(), row.getTypeId())
                    || definition == null || !definition.isCivilian() || !definition.getWeapons().isEmpty()
                    || !ConstructionRefunds.supported(receipt)) receipt = null;
        }
        if (confirmation == null) {
            String token = UUID.randomUUID().toString();
            pending.put(player, new Request(owner, uuid, token, clock.getAsLong(), receipt));
            Texts.send(player, receipt == null ? "deletion.ask" : "deletion.dismantle",
                    "materials", receipt == null ? "" : ConstructionRefunds.describe(receipt),
                    "vehicle", location(name, state.getWorld(), state.getX(), state.getY(), state.getZ()),
                    "confirm", Texts.chatButton("confirm", COMMAND + "confirm " + token),
                    "cancel", Texts.chatButton("cancel", COMMAND + "cancel " + token));
            return null;
        }
        if (!java.util.Objects.equals(confirmation.receipt(), receipt)) return "deletion.expired";
        boolean removed = receipt == null ? persistence.deleteOwned(row, authority != null)
                : persistence.deleteOwned(row, true, receipt);
        if (!removed) return "deletion.unavailable";
        VFLogger.info("Owner deletion player=" + player.getUniqueId() + " owner=" + owner + " vehicle=" + uuid
                + " type=" + state.getTypeId() + " at " + state.getWorld() + " "
                + state.getX() + "," + state.getY() + "," + state.getZ());
        try {
            try {
                if (live != null) live.remove(VehicleRemoveReason.PLAYER_DESTROY);
            } finally {
                if (authority != null) notifyDeletion(persistence.repository(), authority, uuid);
            }
        } catch (RuntimeException ex) {
            VFLogger.severe("Deletion committed but cleanup failed for " + uuid + ": " + ex);
            return "deletion.cleanup";
        } finally {
            manager.getSpawnManager().dequeue(uuid);
        }
        Texts.send(player, "deletion.done", "vehicle", name);
        if (receipt != null) ConstructionRefunds.collect(player, owner);
        return null;
    }

    private static void notifyDeletion(VehicleRepository repository, VehicleOwnershipAuthority authority, String uuid) {
        authority.ownerDeleted(uuid);
        repository.ownerCleanupDone(uuid);
    }

    static void retryCleanup(VehicleRepository repository) {
        if (repository == null) return;
        try {
            var pending = repository.pendingOwnerCleanup();
            if (pending.isEmpty()) return;
            var authority = Bukkit.getServicesManager().load(VehicleOwnershipAuthority.class);
            if (authority == null || !authority.ready()) return;
            for (String uuid : pending) {
                try {
                    notifyDeletion(repository, authority, uuid);
                } catch (RuntimeException ex) {
                    VFLogger.log("Owner cleanup still pending for " + uuid + ": " + ex);
                }
            }
        } catch (RuntimeException ex) {
            VFLogger.log("Cannot check pending owner cleanup: " + ex);
        }
    }

    // A changed template can omit stored containers. For containers still loaded, live contents win.
    static boolean hiddenCargo(VehicleSnapshot row, VehicleSnapshot live) {
        var saved = JsonParser.parseString(row.getPayloadJson()).getAsJsonObject().getAsJsonObject("containers");
        if (saved == null) return false;
        var current = JsonParser.parseString(live.getPayloadJson()).getAsJsonObject().getAsJsonObject("containers");
        for (var entry : saved.entrySet()) {
            var box = entry.getValue().getAsJsonObject();
            if (hasCargo(box) && (current == null || !current.has(box.get("id").getAsString()))) return true;
        }
        return false;
    }

    private static boolean hasCargo(JsonObject box) {
        // Container.loadFromJson treats a missing items field as an empty legacy container.
        if (!box.has("items")) return !box.has("id") || box.get("id").getAsString().isBlank();
        return !box.getAsJsonArray("items").isEmpty();
    }

    static String liveBlock(ActiveVehicle live) {
        if (live.isDestroyed()) return "deletion.unavailable";
        if (live.getSeatHandler().hasPassengers() || live.getSeatHandler().getSeats().stream().anyMatch(s -> s.isOccupied())
                || (live.isTrain() && DeckRiders.occupied(live))) return "deletion.occupied";
        if (live.hasParent() || (live.hasTowHandler() && live.getTowHandler().isOccupied())) return "deletion.linked";
        if (live.hasContainers() && live.getContainerHandler().getContainers().values().stream()
                .anyMatch(c -> c.hasViewers())) return "deletion.cargo";
        return null;
    }

    // Inspect raw entries. The normal spawn decoder may skip malformed passengers and unreadable items.
    static boolean storedDanger(VehicleSnapshot state) {
        var data = JsonParser.parseString(state.getPayloadJson()).getAsJsonObject();
        if (data.has("lastDamage") && ActiveVehicle.recentlyDamaged(data.get("lastDamage").getAsLong())) return true;
        if (data.has("components")) {
            for (var entry : data.getAsJsonObject("components").entrySet()) {
                var component = entry.getValue().getAsJsonObject();
                if (component.has("fire") && component.get("fire").getAsInt() > 0) return true;
            }
        }
        return false;
    }

    static String payloadBlock(VehicleSnapshot state) {
        if (state.getSchemaVersion() > VehicleRepository.SCHEMA_VERSION) return "deletion.unavailable";
        JsonObject data = JsonParser.parseString(state.getPayloadJson()).getAsJsonObject();
        if (!state.getOwner().equalsIgnoreCase(data.get("owner").getAsString())
                || !state.getTypeId().equals(data.get("id").getAsString())) return "deletion.unavailable";
        if (!data.getAsJsonObject("passengers").isEmpty()) return "deletion.occupied";
        if (data.has("parent") || data.has("child")) return "deletion.linked";
        if (data.has("throttleTape")) return "deletion.tape";
        if (data.has("containers")) {
            for (var entry : data.getAsJsonObject("containers").entrySet()) {
                if (hasCargo(entry.getValue().getAsJsonObject())) return "deletion.cargo";
            }
        }
        return null;
    }
}
