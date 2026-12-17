package net.tfminecraft.vehicleframework.managers;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import net.tfminecraft.vehicleframework.api.AccessGroup;
import net.tfminecraft.vehicleframework.api.OwnershipReason;
import net.tfminecraft.vehicleframework.api.VehicleOwners;
import net.tfminecraft.vehicleframework.api.WhitelistEntry;
import net.tfminecraft.vehicleframework.enums.VFGUI;
import net.tfminecraft.vehicleframework.managers.inventory.VFInventoryHolder;
import net.tfminecraft.vehicleframework.managers.inventory.WhitelistPickerHolder;
import net.tfminecraft.vehicleframework.ownership.CharacterLookup;
import net.tfminecraft.vehicleframework.ownership.GroupAccess;
import net.tfminecraft.vehicleframework.ownership.OwnerNames;
import net.tfminecraft.vehicleframework.ownership.OwnershipActions;
import net.tfminecraft.vehicleframework.ownership.OwnershipMode;
import net.tfminecraft.vehicleframework.permissions.Permissions;
import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.cache.Cache;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.util.Texts;
import net.kyori.adventure.text.Component;

public class OwnershipGUIManager {
    public static final int PICKER_TYPED_SLOT = 25;
    public static final int BACK_SLOT = 26;
    public static final int OWNER_SLOT = 22;
    /** Shows the vehicle when it has an icon; clicking it does nothing. */
    public static final int VEHICLE_SLOT = 18;
    /** The first group switch; the others follow every second slot in {@link AccessGroup} order. */
    public static final int FIRST_GROUP_SLOT = 10;

    /** The menu slot of a group switch. */
    public static int groupSlot(AccessGroup group) {
        return FIRST_GROUP_SLOT + 2 * group.ordinal();
    }

    /** The group switch in a menu slot. */
    public static Optional<AccessGroup> groupAt(int slot) {
        for (AccessGroup group : AccessGroup.values()) {
            if (groupSlot(group) == slot) return Optional.of(group);
        }
        return Optional.empty();
    }

    // ── Ownership Settings GUI ──────────────────────────────────────────────

    public void ownershipGui(Inventory i, Player p, ActiveVehicle v, boolean open) {
        if (open) {
            i = VehicleFramework.plugin.getServer().createInventory(
                new VFInventoryHolder(v.getUUID(), VFGUI.OWNERSHIP, v), 27, Texts.menuTitle("menu.ownership.title"));
        }

        // Buttons the player may not use are hidden; each click checks again.
        i.clear();
        // Slot 0 – Toggle whitelisting
        if (OwnershipActions.allowed(p, v, OwnershipReason.WHITELIST_TOGGLE)) {
            i.setItem(0, createToggleWhitelistButton(v.getOwnerData().isWhiteListed()));
        }
        // Slot 2 – Add player to whitelist
        if (Cache.allowWhitelist && OwnershipActions.allowed(p, v, OwnershipReason.WHITELIST_ADD)) {
            i.setItem(2, createAddToWhitelistButton());
        }
        // Slot 4 – View / manage whitelist
        if(Cache.allowWhitelist) i.setItem(4, createViewWhitelistButton(v.getOwnerData().getWhiteList().size()));
        // Slot 6 – Remove ownership
        if (OwnershipActions.allowed(p, v, OwnershipReason.CLEAR)) i.setItem(6, createRemoveOwnershipButton());
        // Slot 8 – Toggle tickets on the ticket source
        ActiveVehicle tickets = v.ticketSource();
        if (OwnershipActions.allowed(p, tickets, OwnershipReason.TICKETS_TOGGLE)) {
            i.setItem(8, createToggleTicketsButton(tickets.getOwnerData().isTicketsEnabled()));
        }
        // Slots 10-16 – Group switches, when a faction plugin answers for groups
        if (Cache.allowWhitelist && GroupAccess.service().isPresent()) {
            Set<AccessGroup> fixed = GroupAccess.alwaysOpen(v);
            for (AccessGroup group : AccessGroup.values()) {
                if (fixed.contains(group)) {
                    i.setItem(groupSlot(group), createGroupButton(group, true, true, GroupAccess.describe(v, group)));
                } else if (OwnershipActions.allowed(p, v, group.toggle())) {
                    i.setItem(groupSlot(group), createGroupButton(group, v.getOwnerData().hasAccessGroup(group), false,
                            GroupAccess.describe(v, group)));
                }
            }
        }
        if (v.getIcon() != null) {
            i.setItem(VEHICLE_SLOT, createVehicleInfo(v));
        }
        if (OwnershipMode.characters()) {
            i.setItem(OWNER_SLOT, createOwnerInfo(v.getOwnerData().getOwner(), Permissions.isAdmin(p)));
        }

        fillGlass(i);

        if (open) p.openInventory(i);
    }

    // ── Whitelist GUI ────────────────────────────────────────────────────────

    public void whitelistGui(Inventory i, Player p, ActiveVehicle v, boolean open) {
        if (open) {
            i = VehicleFramework.plugin.getServer().createInventory(
                new VFInventoryHolder(v.getUUID(), VFGUI.WHITELIST, v), 27, Texts.menuTitle("menu.whitelist.title"));
        }

        i.clear();

        int slot = 0;
        boolean staff = Permissions.isAdmin(p);
        for (String entry : v.getOwnerData().getWhiteList()) {
            if (slot >= 26) break; // slot 26 is the back button
            i.setItem(slot, OwnershipMode.characters() ? createCharacterEntry(entry, staff) : createWhitelistEntry(entry));
            slot++;
        }

        // Slot 26 – Back button
        i.setItem(26, createBackButton());

        fillGlass(i);

        if (open) p.openInventory(i);
    }

    // ── Nearby-player picker (characters mode) ──────────────────────────────

    public void pickerGui(Player p, ActiveVehicle v, List<WhitelistPickerHolder.Candidate> candidates) {
        WhitelistPickerHolder holder = new WhitelistPickerHolder(v, candidates.subList(0, Math.min(candidates.size(), PICKER_TYPED_SLOT)));
        Inventory i = VehicleFramework.plugin.getServer().createInventory(holder, 27, Texts.menuTitle("menu.add.title"));
        int slot = 0;
        for (WhitelistPickerHolder.Candidate candidate : holder.getCandidates()) {
            i.setItem(slot++, createCandidate(candidate.name()));
        }
        if (holder.getCandidates().isEmpty()) {
            i.setItem(13, button(Material.PAPER, "menu.add.nobody"));
        }
        if (CharacterLookup.typedNamesAvailable()) {
            i.setItem(PICKER_TYPED_SLOT, button(Material.WRITABLE_BOOK, "menu.add.typed"));
        }
        i.setItem(BACK_SLOT, createBackButton());
        fillGlass(i);
        p.openInventory(i);
    }

    // ── Seat-selection ownership button (shown to the owner) ─────────────────

    public ItemStack createOwnershipButton() {
        return button(Material.GOLDEN_HELMET, "menu.seats.ownership");
    }

    // ── Private helpers ──────────────────────────────────────────────────────

    private ItemStack createToggleWhitelistButton(boolean enabled) {
        return toggle(enabled, "menu.ownership.whitelist-");
    }

    private ItemStack createAddToWhitelistButton() {
        return button(Material.WRITABLE_BOOK,
                OwnershipMode.characters() ? "menu.ownership.add-nearby" : "menu.ownership.add-typed");
    }

    private ItemStack createViewWhitelistButton(int count) {
        return button(Material.CHEST, "menu.ownership.view", "count", count);
    }

    private ItemStack createToggleTicketsButton(boolean enabled) {
        return toggle(enabled, "menu.ownership.tickets-");
    }

    /** The menu name of a group switch. */
    public static String groupLabel(AccessGroup group) {
        return Texts.word("menu.ownership.group." + id(group));
    }

    private static String id(AccessGroup group) {
        return group.name().toLowerCase(Locale.ROOT);
    }

    private static Component groupMembers(AccessGroup group, Optional<String> name) {
        if (name.isEmpty()) {
            return Texts.part(group == AccessGroup.GUILD ? "menu.ownership.no-guild" : "menu.ownership.no-faction");
        }
        return Texts.part("menu.ownership.members." + id(group), "name", name.get());
    }

    private ItemStack createGroupButton(AccessGroup group, boolean enabled, boolean fixed, Optional<String> name) {
        String label = groupLabel(group);
        return button(enabled ? Material.LIME_DYE : Material.GRAY_DYE,
                fixed ? "menu.ownership.group-always" : enabled ? "menu.ownership.group-on" : "menu.ownership.group-off",
                "group", label, "its", label.toLowerCase(Locale.ROOT), "members", groupMembers(group, name));
    }

    private ItemStack createRemoveOwnershipButton() {
        return button(Material.BARRIER, "menu.ownership.remove");
    }

    private ItemStack createWhitelistEntry(String storedName) {
        return entry(storedName, Texts.lines("menu.whitelist.entry", "name", OwnerNames.legacy(storedName)));
    }

    // Character entries show the name captured when added; anything else no longer grants access.
    private ItemStack createCharacterEntry(String storedName, boolean staff) {
        Optional<WhitelistEntry> entry = VehicleOwners.parseWhitelistEntry(storedName);
        if (entry.isEmpty()) {
            return entry(storedName, Texts.lines("menu.whitelist.entry-old", "name", OwnerNames.legacy(storedName)));
        }
        String name = entry.get().name();
        return entry(storedName, staff
                ? Texts.lines("menu.whitelist.entry-staff", "name", name,
                        "account", OwnerNames.account(entry.get().character().ownerId()))
                : Texts.lines("menu.whitelist.entry", "name", name));
    }

    // Picker heads never carry the account's skin.
    private ItemStack createCandidate(String name) {
        return button(Material.PLAYER_HEAD, "menu.add.candidate", "name", name);
    }

    @SuppressWarnings("deprecation") // The name is kept as it is stored.
    private ItemStack createVehicleInfo(ActiveVehicle v) {
        ItemStack i = v.getIcon().createItem();
        ItemMeta m = i.getItemMeta();
        m.setDisplayName(v.getName());
        i.setItemMeta(m);
        return i;
    }

    private ItemStack createOwnerInfo(String owner, boolean staff) {
        return button(Material.NAME_TAG, "menu.ownership.owner", "owner", OwnerNames.owner(owner, staff));
    }

    private static ItemStack button(Material material, String key, Object... values) {
        return Texts.icon(new ItemStack(material), Texts.lines(key, values));
    }

    private static ItemStack toggle(boolean enabled, String key) {
        return button(enabled ? Material.LIME_DYE : Material.GRAY_DYE, key + (enabled ? "on" : "off"));
    }

    /** A whitelist head that carries its stored entry. */
    private static ItemStack entry(String storedName, List<Component> lines) {
        ItemStack i = new ItemStack(Material.PLAYER_HEAD);
        ItemMeta m = i.getItemMeta();
        Texts.describe(m, lines);
        NamespacedKey key = new NamespacedKey(VehicleFramework.plugin, "vf_whitelist_entry");
        m.getPersistentDataContainer().set(key, PersistentDataType.STRING, storedName);
        i.setItemMeta(m);
        return i;
    }

    private ItemStack createBackButton() {
        return Texts.icon(new ItemStack(Material.BARRIER), List.of(Texts.button("back")));
    }

    @SuppressWarnings("deprecation")
    private void fillGlass(Inventory i) {
        for (int s = 0; s < i.getSize(); s++) {
            if (i.getItem(s) == null) {
                ItemStack fill = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
                ItemMeta fm = fill.getItemMeta();
                fm.setDisplayName("§8 ");
                fill.setItemMeta(fm);
                i.setItem(s, fill);
            }
        }
    }
}
