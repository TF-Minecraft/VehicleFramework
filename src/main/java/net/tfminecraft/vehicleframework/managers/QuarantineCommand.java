package net.tfminecraft.vehicleframework.managers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.RegisteredServiceProvider;

import net.tfminecraft.vehicleframework.VFLogger;
import net.tfminecraft.vehicleframework.api.OwnershipMeta;
import net.tfminecraft.vehicleframework.api.QuarantinedVehicle;
import net.tfminecraft.vehicleframework.api.VehicleQuarantineSource;
import net.tfminecraft.vehicleframework.ownership.OwnershipStore;
import net.tfminecraft.vehicleframework.util.Texts;

/** {@code /vf admin quarantine}: vehicles the owner migration held back, from every registered source. */
public final class QuarantineCommand {

	private QuarantineCommand() {
	}

	public static void list(CommandSender sender) {
		List<RegisteredServiceProvider<VehicleQuarantineSource>> sources =
				new ArrayList<>(Bukkit.getServicesManager().getRegistrations(VehicleQuarantineSource.class));
		if (sources.isEmpty()) {
			Texts.send(sender, "staff.quarantine.none");
			return;
		}
		List<QuarantinedVehicle> vehicles = new ArrayList<>();
		for (RegisteredServiceProvider<VehicleQuarantineSource> source : sources) {
			try {
				vehicles.addAll(source.getProvider().quarantinedVehicles());
			} catch (RuntimeException ex) {
				VFLogger.log("Quarantine list from " + source.getPlugin().getName() + " failed: " + ex);
				Texts.send(sender, "staff.quarantine.failed", "source", source.getPlugin().getName());
			}
		}
		Texts.send(sender, "staff.quarantine.list", "count", vehicles.size());
		Optional<Map<UUID, OwnershipMeta>> known = known();
		for (QuarantinedVehicle vehicle : vehicles) {
			if (known.isEmpty()) {
				Texts.send(sender, "staff.quarantine.line-no-data", "id", vehicle.vehicleId(),
						"owner", vehicle.owner(), "reason", vehicle.reason());
				continue;
			}
			OwnershipMeta meta = known.get().get(vehicle.vehicleId());
			if (meta == null) {
				Texts.send(sender, "staff.quarantine.line-not-stored", "id", vehicle.vehicleId(),
						"owner", vehicle.owner(), "reason", vehicle.reason());
				continue;
			}
			Texts.send(sender, "staff.quarantine.line", "id", vehicle.vehicleId(), "kind", meta.typeId(),
					"vehicle", Texts.name(meta.name()), "owner", vehicle.owner(), "reason", vehicle.reason());
		}
	}

	/** Stored vehicles by ID, or empty when they could not be read. */
	private static Optional<Map<UUID, OwnershipMeta>> known() {
		try {
			return Optional.of(OwnershipStore.listOwnershipMeta().stream()
					.collect(Collectors.toMap(OwnershipMeta::vehicleId, Function.identity())));
		} catch (RuntimeException ex) {
			VFLogger.log("Could not read vehicles for the quarantine list: " + ex);
			return Optional.empty();
		}
	}
}
