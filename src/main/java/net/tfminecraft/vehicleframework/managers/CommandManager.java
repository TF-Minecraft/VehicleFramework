package net.tfminecraft.vehicleframework.managers;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;

import net.tfminecraft.tlibs.objects.api.subapi.ItemCreator;
import net.tfminecraft.tlibs.TLibs;
import net.tfminecraft.vehicleframework.util.Text;
import net.tfminecraft.vehicleframework.enums.Input;
import net.tfminecraft.vehicleframework.enums.Keybind;
import net.tfminecraft.vehicleframework.loaders.AmmunitionLoader;
import net.tfminecraft.vehicleframework.permissions.Permissions;
import net.tfminecraft.vehicleframework.tracks.TrackCommands;
import net.tfminecraft.vehicleframework.util.EnumDisplayConverter;
import net.tfminecraft.vehicleframework.data.OwnedVehicleSummary;
import net.tfminecraft.vehicleframework.api.OwnershipIdentity;
import net.tfminecraft.vehicleframework.ownership.OwnershipAccess;
import net.tfminecraft.vehicleframework.ownership.OwnershipActions;
import net.tfminecraft.vehicleframework.ownership.OwnershipMode;
import net.tfminecraft.vehicleframework.loaders.PlayerSkinLoader;
import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.weapons.ammunition.Ammunition;
import net.tfminecraft.vehicleframework.util.Texts;

public class CommandManager implements Listener, CommandExecutor{
	private final VehicleDeletion deletion = new VehicleDeletion();
	public String cmd1 = "vf";

	@Override
	public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
		if(cmd.getName().equalsIgnoreCase(cmd1)) {
			if (args.length == 0) {
				if (sender instanceof Player) Texts.send(sender, "deletion.hint");
				return false;
			}
			if(args.length >= 1 && args[0].equalsIgnoreCase("track")) {
				return TrackCommands.handle(sender, args);
			}
			if(args[0].equalsIgnoreCase("keybinds") && args.length == 1) {
				if(!(sender instanceof Player)) return true;
				Player p = (Player) sender;
				ActiveVehicle v = VehicleFramework.getVehicleManager().getByPassenger(p);
				if(v == null) {
					Texts.send(p, "command.not-in-vehicle");
					return false;
				}
				Texts.send(p, "command.keybinds",
						"state", Text.capitalize(v.getCurrentState().getType().toString().toLowerCase()));
				for (Map.Entry<Keybind, Input> entry : v.getCurrentState().getInputHandler().getMappings().entrySet()) {
					if (entry.getValue().equals(Input.NONE)) continue;
					
					String keybindName = EnumDisplayConverter.getKeybindDisplayName(entry.getKey());
					String inputName = EnumDisplayConverter.getInputDisplayName(entry.getValue());

					Texts.send(p, "command.keybind", "key", keybindName, "action", inputName);
				}
				return true;
			}
			if(args.length >= 1 && args[0].equalsIgnoreCase("findvehicles")) {
				if(!(sender instanceof Player)) {
					Texts.send(sender, "staff.players-only");
					return true;
				}
				Player p = (Player) sender;
				Optional<String> owner = OwnershipAccess.ownerValue(p);
				if(owner.isEmpty()) {
					Texts.send(p, OwnershipMode.identity() == OwnershipIdentity.DISABLED
							? OwnershipActions.DISABLED
							: OwnershipActions.NEED_CHARACTER);
					return true;
				}
				if (args.length > 1) {
					deletion.handle(p, owner.get(), args, VehicleFramework.getVehicleManager());
					return true;
				}
				ConstructionRefunds.collect(p, owner.get());
				List<OwnedVehicleSummary> owned =
						VehicleFramework.getVehicleManager().listOwnedVehicles(owner.get());
				if(owned.isEmpty()) {
					Texts.send(p, "command.no-vehicles");
					return true;
				}
				Texts.send(p, "command.vehicles");
				for(OwnedVehicleSummary vehicle : owned) {
					deletion.show(p, vehicle);
				}
				return true;
			}
			if(!Permissions.canSpawn(sender)) {
				Texts.send(sender, "staff.no-permission");
				return true;
			}
			if(args[0].equalsIgnoreCase("ammo") && args.length == 1) {
				if(!(sender instanceof Player)) return true;
				Player p = (Player) sender;
				ItemCreator creator = TLibs.getItemAPI().getCreator();
				for(Ammunition ammo : AmmunitionLoader.get().values()) {
					ItemStack item = creator.getItemFromPath(ammo.getData().getInput());
					item.setAmount(64);
					p.getInventory().addItem(item);
				}
				Texts.send(p, "staff.ammo");
				return true;
			}
			if (args[0].equalsIgnoreCase("kill") && args.length == 2) {
				if (!(sender instanceof Player)) {
					Texts.send(sender, "staff.players-only");
					return true;
				}

				Player p = (Player) sender;

				int radius;
				try {
					radius = Integer.parseInt(args[1]);
				} catch (NumberFormatException e) {
					Texts.send(p, "staff.radius");
					return true;
				}

				Location loc = p.getLocation();

				int count = VehicleFramework.getVehicleManager().kill(p, loc, radius);

				Texts.send(p, "staff.killed-total", "count", count, "radius", radius);
				return true;
			}
			if(args[0].equalsIgnoreCase("spawn") && args.length == 2) {
				if(!(sender instanceof Player)) return true;
				Player p = (Player) sender;
				String vehicle = args[1];
				VehicleFramework.getVehicleManager().spawn(p.getLocation(), vehicle);
				return true;
			}
			if(!Permissions.isAdmin(sender)) {
				Texts.send(sender, "staff.no-permission");
				return true;
			}
			if(args[0].equalsIgnoreCase("server")) {
				if (args.length == 2 && args[1].equalsIgnoreCase("list")) {
					Texts.send(sender, "staff.server.list");
					for (OwnedVehicleSummary vehicle : VehicleFramework.getVehicleManager().listOwnedVehicles(
							net.tfminecraft.vehicleframework.api.VehicleOwners.SERVER)) {
						sendVehicle(sender, vehicle);
					}
				} else if (args.length != 1) {
					Texts.send(sender, "staff.server.usage");
				} else if (sender instanceof Player p) {
					VehicleFramework.getVehicleManager().getOwnershipManager().startServer(p);
				} else {
					Texts.send(sender, "staff.players-only");
				}
				return true;
			}
			if(args[0].equalsIgnoreCase("takeover")) {
				if(!(sender instanceof Player)) {
					Texts.send(sender, "staff.players-only");
					return true;
				}
				Player p = (Player) sender;
				if (args.length == 1) {
					VehicleFramework.getVehicleManager().startTakeover(p);
				} else {
					// A character name may contain spaces, so it is every remaining argument.
					VehicleFramework.getVehicleManager().startTakeover(p,
							String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)));
				}
				return true;
			}
			if(args[0].equalsIgnoreCase("admin") && args.length == 2 && args[1].equalsIgnoreCase("quarantine")) {
				QuarantineCommand.list(sender);
				return true;
			}
			if(args[0].equalsIgnoreCase("skins") && args.length == 2 && args[1].equalsIgnoreCase("reload")) {
				// Player skins only: unlike /vf reload this never unloads spawned vehicles.
				PlayerSkinLoader.Result result = VehicleFramework.getInstance().loadPlayerSkins();
				if(result.fileError) {
					Texts.send(sender, "staff.skins-failed", "file", PlayerSkinLoader.FILE_NAME);
				} else if(result.skipped > 0) {
					Texts.send(sender, "staff.skins-skipped", "count", result.loaded, "skipped", result.skipped);
				} else {
					Texts.send(sender, "staff.skins", "count", result.loaded);
				}
				return true;
			}
			if(args[0].equalsIgnoreCase("reload") && args.length == 1) {
				if(sender instanceof Player) Texts.send(sender, "staff.reloading");
				VehicleFramework.getInstance().reload();
				if(sender instanceof Player) Texts.send(sender, "staff.reloaded");
				if(Texts.hasProblems()) Texts.send(sender, "staff.reload-problems");
				return true;
			}
		}
		return false;
	}

	private static void sendVehicle(CommandSender to, OwnedVehicleSummary vehicle) {
		Optional<Location> location = vehicle.getLocation();
		Location loc = location == null ? null : location.orElse(null);
		if(loc == null || loc.getWorld() == null) {
			Texts.send(to, "command.vehicle-stored", "vehicle", Texts.name(vehicle.getName()));
			return;
		}
		Texts.send(to, "command.vehicle", "vehicle", Texts.name(vehicle.getName()), "world", loc.getWorld().getName(),
				"x", whole(loc.getX()), "y", whole(loc.getY()), "z", whole(loc.getZ()));
	}

	private static String whole(double coordinate) {
		return String.format("%.0f", coordinate);
	}
}
