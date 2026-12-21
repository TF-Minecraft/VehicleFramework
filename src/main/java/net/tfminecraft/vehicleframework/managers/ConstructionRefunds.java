package net.tfminecraft.vehicleframework.managers;

import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.StringJoiner;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import net.tfminecraft.vehicleframework.VFLogger;
import net.tfminecraft.vehicleframework.database.VehiclePersistence;
import net.tfminecraft.vehicleframework.database.VehicleRepository;
import net.tfminecraft.vehicleframework.util.Texts;

/** Only the plain vanilla build inputs used by civilian transport may be issued as items. */
final class ConstructionRefunds {
    private static final Set<String> MATERIALS = Set.of("v.oak_log", "v.white_wool", "v.iron_ingot",
            "v.stick", "v.lantern");

    private ConstructionRefunds() {}

    record Input(Material material, int count) {}

    static List<Input> parse(String json) {
        var items = new ArrayList<Input>();
        for (var entry : JsonParser.parseString(json).getAsJsonObject().entrySet()) {
            int amount = entry.getValue().getAsBigDecimal().intValueExact();
            if (!MATERIALS.contains(entry.getKey()) || amount < 1 || amount > 64)
                throw new IllegalArgumentException("Unrecognized construction input");
            items.add(new Input(Material.valueOf(entry.getKey().substring(2).toUpperCase(Locale.ROOT)), amount));
        }
        if (items.isEmpty()) throw new IllegalArgumentException("Empty construction receipt");
        return items;
    }

    static boolean supported(String receipt) {
        try {
            parse(receipt);
            return true;
        } catch (RuntimeException unsupported) {
            return false;
        }
    }

    static String describe(String receipt) {
        var description = new StringJoiner(", ");
        for (var item : parse(receipt)) {
            description.add(item.count() + " " + item.material().name().toLowerCase(Locale.ROOT).replace('_', ' '));
        }
        return description.toString();
    }

    static void collect(Player player, String owner) {
        try {
            var persistence = VehiclePersistence.current();
            if (persistence == null || !player.isOnline()) return;
            var repo = persistence.repository();
            for (var refund : repo.refunds(owner)) {
                deliver(player, owner, repo, refund);
            }
        } catch (RuntimeException ex) {
            VFLogger.severe("Cannot collect construction refund for " + owner + ": " + ex);
            Texts.send(player, "deletion.review");
        }
    }

    // SQLite and player storage have no shared transaction. An interrupted handoff stays visible
    // for staff reconciliation. Never automatically repeat a potentially completed inventory write.
    static void deliver(Player player, String owner, VehicleRepository repo, VehicleRepository.Refund refund) {
        if (!refund.state().equals("pending")) {
            Texts.send(player, "deletion.review");
            return;
        }
        var inputs = parse(refund.materials());
        var inventory = player.getInventory();
        var storage = inventory.getStorageContents();
        int slot = 0;
        for (var item : inputs) {
            while (slot < storage.length && storage[slot] != null && storage[slot].getType() != Material.AIR) slot++;
            if (slot == storage.length) {
                Texts.send(player, "deletion.space", "slots", inputs.size());
                return;
            }
            storage[slot++] = new ItemStack(item.material(), item.count());
        }
        if (!repo.beginDelivery(refund.uuid(), owner)) return;
        inventory.setStorageContents(storage);
        player.saveData();
        repo.finishDelivery(refund.uuid());
        Texts.send(player, "deletion.refunded", "materials", describe(refund.materials()));
    }
}
