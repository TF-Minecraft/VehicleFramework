package net.tfminecraft.vehicleframework.tracks;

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
import net.tfminecraft.vehicleframework.vehicles.handlers.TrainHandler;

public final class TrainTapeInteract {
	private TrainTapeInteract() {
	}

	public static boolean handle(Player player, ActiveVehicle vehicle) {
		if (player == null || vehicle == null || !vehicle.isTrain() || vehicle.hasParent()) {
			return false;
		}
		ItemStack hand = player.getInventory().getItemInMainHand();
		boolean recorder = TrackTools.isRecorder(hand);
		boolean emptyHand = hand == null || hand.getType().isAir() || hand.getAmount() <= 0;
		TrainHandler train = vehicle.getTrainHandler();
		boolean sneakEject = player.isSneaking() && emptyHand && train.hasInstalledTape();
		if (!recorder && !sneakEject) {
			return false;
		}
		if (!canEdit(player, vehicle)) {
			Texts.send(player, "tape.not-owner");
			RecorderLog.interact("deny-owner", player.getName());
			return true;
		}
		if (sneakEject) {
			return eject(player, train);
		}
		if (!train.isBound()) {
			Texts.send(player, "tape.not-on-track");
			RecorderLog.interact("not-bound", player.getName());
			return true;
		}
		if (player.isSneaking()) {
			return install(player, train, hand);
		}
		return toggleRecord(player, train, hand);
	}

	private static boolean canEdit(Player player, ActiveVehicle vehicle) {
		if (Permissions.isAdmin(player)) {
			return true;
		}
		return OwnershipAccess.isOwner(player, vehicle.getOwnerData());
	}

	private static boolean toggleRecord(Player player, TrainHandler train, ItemStack hand) {
		if (train.isRecording()) {
			train.stopRecording(hand);
			Texts.send(player, "tape.cancelled");
			RecorderLog.interact("cancel", player.getName());
			player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 0.8f);
			return true;
		}
		if (!train.canRecordRoute()) {
			Texts.send(player, "tape.not-on-track");
			RecorderLog.interact("no-track", player.getName());
			return true;
		}
		ThrottleTapeItems.write(hand, null);
		train.startRecording(player);
		Texts.send(player, "tape.started");
		player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 1.4f);
		return true;
	}

	private static boolean install(Player player, TrainHandler train, ItemStack hand) {
		ThrottleTape tape = ThrottleTapeItems.read(hand);
		if (tape == null || tape.isEmpty()) {
			Texts.send(player, "tape.no-tape");
			RecorderLog.interact("empty-item", player.getName());
			return true;
		}
		if (!tape.matchesSpline(train.getSplineId())) {
			Texts.send(player, "tape.mismatch");
			RecorderLog.interact("mismatch", player.getName() + " tape=" + tape.getSplineId() + " spline=" + train.getSplineId());
			return true;
		}
		if (train.hasInstalledTape()) {
			Texts.send(player, "tape.already-loaded");
			RecorderLog.interact("already-loaded", player.getName());
			return true;
		}
		train.setInstalledTape(tape);
		consumeOne(player.getInventory(), hand);
		Texts.send(player, "tape.loaded");
		player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 1f, 1.2f);
		return true;
	}

	private static boolean eject(Player player, TrainHandler train) {
		ThrottleTape tape = train.getInstalledTape();
		ItemStack item = TLibs.getItemAPI().getCreator().getItemFromPath(Cache.trackRecorderItem);
		if (item == null || item.getType().isAir()) {
			Texts.send(player, "tape.no-item");
			return true;
		}
		item.setAmount(1);
		ThrottleTapeItems.write(item, tape);
		train.setInstalledTape(null);
		RecorderLog.interact("eject", player.getName());
		java.util.HashMap<Integer, ItemStack> leftover = player.getInventory().addItem(item);
		if (!leftover.isEmpty() && player.getWorld() != null) {
			for (ItemStack extra : leftover.values()) {
				player.getWorld().dropItemNaturally(player.getLocation(), extra);
			}
		}
		Texts.send(player, "tape.removed");
		player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 1f, 0.8f);
		return true;
	}

	private static void consumeOne(PlayerInventory inventory, ItemStack hand) {
		if (hand.getAmount() <= 1) {
			inventory.setItemInMainHand(null);
		} else {
			hand.setAmount(hand.getAmount() - 1);
		}
	}
}
