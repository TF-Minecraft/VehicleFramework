package net.tfminecraft.vehicleframework.managers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import net.tfminecraft.vehicleframework.util.Text;
import net.tfminecraft.vehicleframework.enums.SeatType;
import net.tfminecraft.vehicleframework.enums.VFGUI;
import net.tfminecraft.vehicleframework.managers.inventory.VFInventoryHolder;
import net.tfminecraft.vehicleframework.data.OwnerData;
import net.tfminecraft.vehicleframework.ownership.AccessKey;
import net.tfminecraft.vehicleframework.ownership.GroupAccess;
import net.tfminecraft.vehicleframework.ownership.OwnershipAccess;
import net.tfminecraft.vehicleframework.ownership.ServerVehicles;
import net.tfminecraft.vehicleframework.ownership.OwnershipActions;
import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.component.Engine;
import net.tfminecraft.vehicleframework.vehicles.component.GearedEngine;
import net.tfminecraft.vehicleframework.vehicles.component.Harness;
import net.tfminecraft.vehicleframework.vehicles.component.Hull;
import net.tfminecraft.vehicleframework.vehicles.component.Pump;
import net.tfminecraft.vehicleframework.vehicles.component.VehicleComponent;
import net.tfminecraft.vehicleframework.vehicles.component.Wings;
import net.tfminecraft.vehicleframework.vehicles.handlers.container.Container;
import net.tfminecraft.vehicleframework.vehicles.handlers.SkinHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.VehicleIcon;
import net.tfminecraft.vehicleframework.vehicles.handlers.VehicleTicketRules;
import net.tfminecraft.vehicleframework.vehicles.handlers.skins.VehicleSkin;
import net.tfminecraft.vehicleframework.vehicles.seat.Seat;
import net.tfminecraft.vehicleframework.weapons.ActiveWeapon;
import net.tfminecraft.vehicleframework.data.HealthData;
import net.tfminecraft.vehicleframework.util.Texts;
import net.kyori.adventure.text.Component;

public class InventoryManager {
	/** Seat menu slot of the button that opens a hold reached from outside (seat: outside). */
	public static final int HOLD_SLOT = 23;
	private OwnershipGUIManager ownershipGUI = new OwnershipGUIManager();

	/**
	 * The vehicle's outside hold, if it has one and the player may open it: the owner, a group
	 * the vehicle always admits (such as its faction), and while the owner has the whitelist
	 * switched on, those on it and its groups. A ticket is not enough. Staff get in as for
	 * seats: by takeover. Server vehicles instead use their permission/event gate.
	 */
	public static Container outsideHold(Player p, ActiveVehicle v) {
		Container hold = v.hasContainers() ? v.getContainerHandler().outside() : null;
		if(hold == null) return null;
		if (!ServerVehicles.mayAccess(p, v)) return null;
		if (ServerVehicles.isServer(v)) return hold;
		AccessKey key = OwnershipAccess.key(p);
		OwnerData data = v.getOwnerData();
		boolean owner = key != null && data != null && key.owns(data.getOwner());
		return owner || GroupAccess.admitsAlways(v, key)
				|| (VehicleTicketRules.gated(data) && OwnershipAccess.admits(v, key)) ? hold : null;
	}

	@SuppressWarnings("deprecation")
	private static ItemStack filler() {
		ItemStack fill = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
		ItemMeta fm = fill.getItemMeta();
		fm.setDisplayName("§8 ");
		fill.setItemMeta(fm);
		return fill;
	}

	//Seat Selector
	public void seatSelection(Inventory i, Player p, ActiveVehicle v, boolean open) {
		VehicleIcon icon = v.getIcon();
		Container hold = outsideHold(p, v);
		// Slots 25 and 26 hold the ownership and dismount controls; slot 24 shows the vehicle when it
		// has an icon, and slot 23 opens its outside hold.
		int firstControl = hold != null ? HOLD_SLOT : icon == null ? 25 : 24;
		int size = Math.max(27, ((v.getSeatHandler().getSeats().size() + 27 - firstControl + 8) / 9) * 9);
		if(open || i.getSize() < size) {
			i = VehicleFramework.plugin.getServer().createInventory(new VFInventoryHolder(v.getUUID(), VFGUI.SEAT_SELECTION), size, Texts.menuTitle("menu.seats.title"));
			open = true;
		}
		i.clear();
		int x = 0;
		for(Seat seat : v.getSeatHandler().getSeats()) {
			if(x == firstControl) x = 27;
			i.setItem(x, getSeatItem(v, seat));
			x++;
		}
		if(icon != null) i.setItem(24, createVehicleInfo(v, icon));
		if(hold != null) i.setItem(HOLD_SLOT, createHoldButton(hold));
		// Slot 25 – ownership settings button (owner, or staff on an owned vehicle)
		if(OwnershipActions.mayOpenMenu(p, v)) {
			i.setItem(25, ownershipGUI.createOwnershipButton());
		}
		if(v.isPassenger(p, false)) i.setItem(26, createDismountButton());
		int slotn = 0;
		while(slotn < i.getSize()) {
			if(i.getItem(slotn) == null) {
				i.setItem(slotn, filler());
			}
			slotn++;
		}
		if(open) {
			p.openInventory(i);
		}
	}
	
	private ItemStack getSeatItem(ActiveVehicle v, Seat s) {
		ItemStack i = new ItemStack(Material.GREEN_CONCRETE, 1);
		if(s.getType().equals(SeatType.ENTITY)) {
			i = new ItemStack(Material.CYAN_CONCRETE, 1);
		}
		if(s.isOccupied()) {
			i = new ItemStack(Material.YELLOW_CONCRETE, 1);
			if(s.getType().equals(SeatType.ENTITY)) {
				i = new ItemStack(Material.GRAY_CONCRETE, 1);
			}
		}
		ItemMeta m = i.getItemMeta();
		List<Component> lines = Texts.lines(s.isOccupied() ? "menu.seats.taken" : "menu.seats.free",
				"seat", Text.capitalize(new String(s.getBone())).replace("_", " "));
		NamespacedKey key = new NamespacedKey(VehicleFramework.plugin, "vf_seat_id");
		m.getPersistentDataContainer().set(key, PersistentDataType.STRING, s.getBone());
		lines.addAll(Texts.lines("menu.seats.seat", "type", Text.capitalize(s.getType().toString().toLowerCase())));
		if(s.getType().equals(SeatType.ENTITY)) {
			if(s.isOccupied()) {
				lines.addAll(Texts.lines("menu.seats.passenger",
						"creature", Text.capitalize(s.getEntity().getType().name().toLowerCase().replace("_", " "))));
			} else {
				lines.addAll(Texts.lines("menu.seats.no-passenger"));
			}
		}
		if(v.hasContainers()) {
			Container c = v.getContainerHandler().getBySeat(s.getBone());
			if(c != null) {
				lines.addAll(Texts.lines("menu.seats.storage", "storage", Texts.name(c.getName())));
			}
		}
		Texts.describe(m, lines);
		i.setItemMeta(m);
		return i;
	}
	@SuppressWarnings("deprecation") // The name is kept as it is stored.
	private ItemStack createVehicleInfo(ActiveVehicle v, VehicleIcon icon) {
		ItemStack i = icon.createItem();
		ItemMeta m = i.getItemMeta();
		m.setDisplayName(v.getName());
		m.lore(Texts.lines("menu.seats.vehicle", "type", Text.capitalize(v.getId().replace("_", " "))));
		i.setItemMeta(m);
		return i;
	}
	private ItemStack createHoldButton(Container hold) {
		return Texts.icon(new ItemStack(Material.CHEST, 1),
				Texts.lines("menu.seats.hold", "storage", hold.getName().replaceAll("§.", "")));
	}

	private ItemStack createDismountButton() {
		return Texts.icon(new ItemStack(Material.BARRIER, 1), Texts.lines("menu.seats.dismount"));
	}
	
	//Repair Window
	public void repairWindow(Inventory i, Player p, ActiveVehicle v, boolean open, String tool) {
		if(open) {
			i = VehicleFramework.plugin.getServer().createInventory(new VFInventoryHolder(v.getUUID(), VFGUI.REPAIR), 27, Texts.menuTitle("menu.repair.title"));
		}
		if(v != null) {
			List<Integer> locked = Arrays.asList(8, 17);
			int x = 0;
			for(VehicleComponent c : v.getComponents()) {
				while(locked.contains(x)) x++;
				i.setItem(x, getComponentItem(v, c));
				x++;
			}
			for(ActiveWeapon weapon : v.getWeaponHandler().getWeapons()) {
				while(locked.contains(x)) x++;
				i.setItem(x, getWeaponItem(weapon));
				x++;
			}
		}
		i.setItem(8, getRepairItem(tool));
		i.setItem(17, getWaterItem(tool));
		int slotn = 0;
		while(slotn < i.getSize()) {
			if(i.getItem(slotn) == null) {
				i.setItem(slotn, filler());
			}
			slotn++;
		}
		if(open) {
			p.openInventory(i);
		}
	}
	private ItemStack getRepairItem(String tool) {
		ItemStack i = new ItemStack(Material.IRON_SHOVEL, 1);
		ItemMeta m = i.getItemMeta();
		NamespacedKey key = new NamespacedKey(VehicleFramework.plugin, "vf_tool_type");
		m.getPersistentDataContainer().set(key, PersistentDataType.STRING, "repair");
		boolean selected = tool.equalsIgnoreCase("repair");
		if(selected) {
			m.addEnchant(Enchantment.UNBREAKING, 1, true);
			m.addItemFlags(ItemFlag.HIDE_ENCHANTS);
		}
		Texts.describe(m, Texts.lines("menu.repair.tool",
				"chosen", Texts.part(selected ? "menu.repair.selected" : "menu.repair.select")));
		i.setItemMeta(m);
		return i;
	}
	private ItemStack getWaterItem(String tool) {
		ItemStack i = new ItemStack(Material.WATER_BUCKET, 1);
		ItemMeta m = i.getItemMeta();
		NamespacedKey key = new NamespacedKey(VehicleFramework.plugin, "vf_tool_type");
		m.getPersistentDataContainer().set(key, PersistentDataType.STRING, "water");
		boolean selected = tool.equalsIgnoreCase("water");
		if(selected) {
			m.addEnchant(Enchantment.UNBREAKING, 1, true);
			m.addItemFlags(ItemFlag.HIDE_ENCHANTS);
		}
		Texts.describe(m, Texts.lines("menu.repair.water",
				"chosen", Texts.part(selected ? "menu.repair.selected" : "menu.repair.select")));
		i.setItemMeta(m);
		return i;
	}
	private ItemStack getComponentItem(ActiveVehicle v, VehicleComponent c) {
		ItemStack i = new ItemStack(Material.GREEN_CONCRETE, 1);
		String type = "none";
		if(c instanceof Hull) {
			if(v.getIcon() != null) {
				i = v.getIcon().createItem();
			} else {
				i.setType(Material.NETHERITE_BLOCK);
			}
			type = "hull";
		} else if(c instanceof Engine) {
			i.setType(Material.BLAST_FURNACE);
			type = "engine";
		} else if(c instanceof GearedEngine) {
			i.setType(Material.FURNACE);
			type = "engine";
		} else if(c instanceof Pump) {
			i.setType(Material.BREWING_STAND);
			type = "pump";
		} else if(c instanceof Wings) {
			i.setType(Material.WHITE_WOOL);
			type = "wings";
		} else if(c instanceof Harness) {
			i.setType(Material.LEAD);
			type = "harness";
		} else {
			type = c.getType().toString().toLowerCase();
		}
		ItemMeta m = i.getItemMeta();
		List<Component> lines = Texts.lines("menu.repair.part", "part", Text.capitalize(new String(type)));
		NamespacedKey key = new NamespacedKey(VehicleFramework.plugin, "vf_component_type");
		m.getPersistentDataContainer().set(key, PersistentDataType.STRING, type);
		addHealth(lines, c.getHealthData());
		if(c.isOnFire()) {
			lines.add(Component.empty());
			lines.addAll(Texts.lines(c.getFire().getFireKey(), "percent", c.getFire().getProgress()));
		}
		addRepair(lines, c.getHealthData());
		Texts.describe(m, lines);
		i.setItemMeta(m);
		return i;
	}
	@SuppressWarnings("deprecation") // The name is kept as it is configured.
	private ItemStack getWeaponItem(ActiveWeapon w) {
		ItemStack i = new ItemStack(Material.IRON_BLOCK, 1);
		ItemMeta m = i.getItemMeta();
		NamespacedKey key = new NamespacedKey(VehicleFramework.plugin, "vf_weapon_repair_type");
		m.getPersistentDataContainer().set(key, PersistentDataType.STRING, w.getId());
		m.setDisplayName(w.getName());
		List<Component> lore = new ArrayList<>();
		addHealth(lore, w.getHealthData());
		addRepair(lore, w.getHealthData());
		m.lore(lore);
		i.setItemMeta(m);
		return i;
	}
	private static void addHealth(List<Component> lines, HealthData health) {
		lines.addAll(Texts.lines(health.getHealthKey(), "percent", health.getHealthPercentage()));
	}
	private static void addRepair(List<Component> lines, HealthData health) {
		if(health.isUnderRepair()) lines.addAll(Texts.lines("menu.repair.repairing", "time", health.getRepairString()));
	}
	
	//Skin Selector
	public void skinSelection(Inventory i, Player p, ActiveVehicle v, boolean open) {
		if(open) {
			i = VehicleFramework.plugin.getServer().createInventory(new VFInventoryHolder(v.getUUID(), VFGUI.SKIN_SELECTION), 27, Texts.menuTitle("menu.skins.title"));
		} else {
			// The list depends on the viewer and the current skin, so a refresh can be shorter.
			i.clear();
		}
		String currentId = v.getSkinHandler().getCurrentSkin().getId();
		List<VehicleSkin> shown = new ArrayList<>();
		VehicleSkin currentSkin = null;
		for(VehicleSkin skin : v.getSkinHandler().getSkins().values()) {
			boolean current = skin.getId().equalsIgnoreCase(currentId);
			if (!current && (!SkinHandler.isModelAvailable(skin) || !skin.mayUse(p))) {
				continue;
			}
			if (current) currentSkin = skin;
			shown.add(skin);
		}
		if (shown.size() > i.getSize()) {
			// Too many to show: keep the current skin in the last slot if it would be cut off.
			boolean cut = currentSkin != null && shown.indexOf(currentSkin) >= i.getSize();
			shown = new ArrayList<>(shown.subList(0, cut ? i.getSize() - 1 : i.getSize()));
			if (cut) shown.add(currentSkin);
		}
		for(int x = 0; x < shown.size(); x++) {
			i.setItem(x, getSkinItem(shown.get(x), currentId, v.getIcon()));
		}
		//i.setItem(26, createDismountButton());
		int slotn = 0;
		while(slotn < i.getSize()) {
			if(i.getItem(slotn) == null) {
				i.setItem(slotn, filler());
			}
			slotn++;
		}
		if(open) {
			p.openInventory(i);
		}
	}
		
	private ItemStack getSkinItem(VehicleSkin s, String active, VehicleIcon icon) {
		boolean current = s.getId().equalsIgnoreCase(active);
		ItemStack i;
		if(icon != null) {
			i = icon.createItem();
		} else {
			i = new ItemStack(current ? Material.YELLOW_CONCRETE : Material.GREEN_CONCRETE, 1);
		}
		ItemMeta m = i.getItemMeta();
		List<Component> lines = Texts.lines(current ? "menu.skins.current" : "menu.skins.available", "skin", Texts.name(s.getName()));
		if(current && icon != null) {
			m.addEnchant(Enchantment.UNBREAKING, 1, true);
			m.addItemFlags(ItemFlag.HIDE_ENCHANTS);
			lines.addAll(Texts.lines("menu.skins.current-note"));
		}
		Texts.describe(m, lines);
		NamespacedKey key = new NamespacedKey(VehicleFramework.plugin, "vf_skin_id");
		m.getPersistentDataContainer().set(key, PersistentDataType.STRING, s.getId());
		i.setItemMeta(m);
		return i;
	}
}
