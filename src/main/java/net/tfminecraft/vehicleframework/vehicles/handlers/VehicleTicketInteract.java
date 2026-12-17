package net.tfminecraft.vehicleframework.vehicles.handlers;

import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import net.tfminecraft.tlibs.TLibs;
import net.tfminecraft.vehicleframework.cache.Cache;
import net.tfminecraft.vehicleframework.ownership.OwnershipAccess;
import net.tfminecraft.vehicleframework.permissions.Permissions;
import net.tfminecraft.vehicleframework.util.Texts;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;

public final class VehicleTicketInteract {
	private VehicleTicketInteract() {
	}

	public static boolean handle(Player player, ActiveVehicle vehicle) {
		if (player == null || vehicle == null) {
			return false;
		}
		ItemStack hand = player.getInventory().getItemInMainHand();
		if (hand == null || hand.getType().isAir() || Cache.ticketItem == null || Cache.ticketItem.isBlank()) {
			return false;
		}
		if (!TLibs.getItemAPI().getChecker().checkItemWithPath(hand, Cache.ticketItem)) {
			return false;
		}
		if (VehicleTicketItems.readId(hand) != null) {
			return false;
		}
		if (!canMint(player, vehicle)) {
			return false;
		}
		ActiveVehicle source = vehicle.ticketSource();
		if (!source.getOwnerData().isTicketsEnabled() || source.getOwnerData().getTicketId() == null) {
			Texts.send(player, "ticket.not-enabled");
			return true;
		}
		mintOne(player, hand, source);
		Texts.send(player, "ticket.created", "vehicle", Texts.name(source.getName()));
		player.playSound(player.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 1f, 1.2f);
		return true;
	}

	private static boolean canMint(Player player, ActiveVehicle vehicle) {
		if (Permissions.isAdmin(player)) {
			return true;
		}
		return OwnershipAccess.isOwner(player, vehicle.ticketSource().getOwnerData());
	}

	private static void mintOne(Player player, ItemStack hand, ActiveVehicle source) {
		String ticketId = source.getOwnerData().getTicketId();
		String name = source.getName();
		VehicleIcon icon = source.getIcon();
		if (hand.getAmount() <= 1) {
			VehicleTicketItems.write(hand, ticketId, name, icon);
			return;
		}
		hand.setAmount(hand.getAmount() - 1);
		ItemStack ticket = hand.clone();
		ticket.setAmount(1);
		VehicleTicketItems.write(ticket, ticketId, name, icon);
		PlayerInventory inv = player.getInventory();
		java.util.HashMap<Integer, ItemStack> leftover = inv.addItem(ticket);
		if (!leftover.isEmpty() && player.getWorld() != null) {
			for (ItemStack extra : leftover.values()) {
				player.getWorld().dropItemNaturally(player.getLocation(), extra);
			}
		}
	}
}
