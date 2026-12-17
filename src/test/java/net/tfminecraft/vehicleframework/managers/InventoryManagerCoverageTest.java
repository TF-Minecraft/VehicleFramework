package net.tfminecraft.vehicleframework.managers;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.*;
import org.bukkit.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.*;
import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.data.*;
import net.tfminecraft.vehicleframework.enums.Component;
import net.tfminecraft.vehicleframework.enums.SeatType;
import net.tfminecraft.vehicleframework.enums.VFGUI;
import net.tfminecraft.vehicleframework.managers.inventory.VFInventoryHolder;
import net.tfminecraft.vehicleframework.util.Said;
import net.tfminecraft.vehicleframework.util.Texts;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.component.*;
import net.tfminecraft.vehicleframework.vehicles.handlers.*;
import net.tfminecraft.vehicleframework.vehicles.handlers.container.Container;
import net.tfminecraft.vehicleframework.vehicles.handlers.container.ContainerHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.skins.VehicleSkin;
import net.tfminecraft.vehicleframework.vehicles.seat.Seat;
import net.tfminecraft.vehicleframework.vehicles.util.Fire;
import net.tfminecraft.vehicleframework.weapons.ActiveWeapon;

class InventoryManagerCoverageTest {
    private final List<AutoCloseable> scopes = new ArrayList<>();
    private VehicleFramework previousPlugin;
    private final Server server = mock(Server.class);
    private final Player player = mock(Player.class);
    private final ActiveVehicle vehicle = mock(ActiveVehicle.class);
    private final SeatHandler seats = mock(SeatHandler.class);
    private final WeaponHandler weapons = mock(WeaponHandler.class);
    private final OwnerData owner = mock(OwnerData.class);
    private final Map<ItemStack, ItemState> itemState = new IdentityHashMap<>();
    private final List<Inventory> created = new ArrayList<>();
    private MockedConstruction<OwnershipGUIManager> ownership;
    private InventoryManager manager;

    @BeforeAll static void bootstrapRegistries() {
        net.tfminecraft.vehicleframework.test.RegistryFixture.initialize();
        try (MockedStatic<io.papermc.paper.registry.RegistryAccess> access = mockStatic(io.papermc.paper.registry.RegistryAccess.class)) {
            Registry<?> registry = mock(Registry.class, call -> call.getMethod().getName().equals("getOrThrow")
                    ? mock(Enchantment.class) : RETURNS_DEFAULTS.answer(call));
            var provider = mock(io.papermc.paper.registry.RegistryAccess.class, call ->
                    registry);
            access.when(io.papermc.paper.registry.RegistryAccess::registryAccess).thenReturn(provider);
            assertNotNull(Enchantment.UNBREAKING);
        }
    }
    @BeforeEach void setup() {
        previousPlugin = VehicleFramework.plugin;
        VehicleFramework.plugin = mock(VehicleFramework.class);
        when(VehicleFramework.plugin.getName()).thenReturn("VehicleFramework");
        when(VehicleFramework.plugin.namespace()).thenReturn("vehicleframework");
        when(VehicleFramework.plugin.getServer()).thenReturn(server);
        keep(mockConstruction(ItemStack.class, (item, context) -> configure(item, (Material) context.arguments().get(0))));
        ownership = keep(mockConstruction(OwnershipGUIManager.class));
        // The ownership button asks listeners whether the menu may open.
        keep(mockStatic(org.bukkit.Bukkit.class)).when(org.bukkit.Bukkit::getPluginManager)
                .thenReturn(mock(org.bukkit.plugin.PluginManager.class));
        when(server.createInventory(any(InventoryHolder.class), anyInt(), any(net.kyori.adventure.text.Component.class))).thenAnswer(call -> {
            Inventory inventory = inventory(call.getArgument(1), call.getArgument(0));
            created.add(inventory); return inventory;
        });
        when(player.getName()).thenReturn("Alex");
        when(vehicle.getUUID()).thenReturn("vehicle-id"); when(vehicle.getOwnerData()).thenReturn(owner);
        when(owner.getOwner()).thenReturn("player_Alex");
        when(vehicle.getSeatHandler()).thenReturn(seats); when(seats.getSeats()).thenReturn(List.of());
        when(vehicle.getComponents()).thenReturn(List.of()); when(vehicle.getWeaponHandler()).thenReturn(weapons);
        when(weapons.getWeapons()).thenReturn(List.of());
        manager = new InventoryManager();
        ItemStack button = new ItemStack(Material.TRIPWIRE_HOOK);
        when(ownership.constructed().get(0).createOwnershipButton()).thenReturn(button);
    }
    @AfterEach void cleanup() throws Exception {
        Collections.reverse(scopes); for (AutoCloseable scope : scopes) scope.close();
        VehicleFramework.plugin = previousPlugin;
    }

    @Test void seatSelectorShowsTypeOccupancyPassengerAndLinkedStorage() {
        Seat empty = new Seat(SeatType.PASSENGER, "front_seat"), occupied = new Seat(SeatType.CAPTAIN, "driver");
        occupied.mount(mock(Player.class));
        Seat creature = new Seat(SeatType.ENTITY, "pet_seat"), freeCreature = new Seat(SeatType.ENTITY, "free_pet");
        Entity pig = mock(Entity.class); when(pig.getType()).thenReturn(EntityType.PIG); creature.mount(pig);
        when(seats.getSeats()).thenReturn(List.of(empty, occupied, creature, freeCreature));
        when(vehicle.hasContainers()).thenReturn(true); ContainerHandler containers = mock(ContainerHandler.class);
        when(vehicle.getContainerHandler()).thenReturn(containers); Container storage = mock(Container.class);
        when(storage.getName()).thenReturn("Luggage"); when(containers.getBySeat("front_seat")).thenReturn(storage);
        when(vehicle.isPassenger(player, false)).thenReturn(true);
        manager.seatSelection(null, player, vehicle, true); Inventory inventory = created.get(0);
        assertEquals(Material.GREEN_CONCRETE, inventory.getItem(0).getType());
        assertEquals(Material.YELLOW_CONCRETE, inventory.getItem(1).getType());
        assertEquals(Material.GRAY_CONCRETE, inventory.getItem(2).getType());
        assertEquals(Material.CYAN_CONCRETE, inventory.getItem(3).getType());
        assertEquals("Front seat", inventory.getItem(0).getItemMeta().getDisplayName());
        assertEquals("front_seat", tag(inventory.getItem(0), "vf_seat_id"));
        assertTrue(inventory.getItem(0).getItemMeta().getLore().contains("Storage: Luggage"));
        assertTrue(inventory.getItem(2).getItemMeta().getLore().contains("Passenger: Pig"));
        assertTrue(inventory.getItem(3).getItemMeta().getLore().contains("Click to choose a passenger to seat here"));
        assertEquals(Material.TRIPWIRE_HOOK, inventory.getItem(25).getType());
        assertEquals("Dismount", inventory.getItem(26).getItemMeta().getDisplayName());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, inventory.getItem(24).getType());
        verify(player).openInventory(inventory);
        assertEquals(VFGUI.SEAT_SELECTION, ((VFInventoryHolder) inventory.getHolder()).getType());
    }

    @Test void anOutsideHoldGetsAButtonForThoseAllowedAboardOnly() {
        when(seats.getSeats()).thenReturn(List.of());
        when(vehicle.hasContainers()).thenReturn(true); ContainerHandler containers = mock(ContainerHandler.class);
        when(vehicle.getContainerHandler()).thenReturn(containers); Container hold = mock(Container.class);
        when(hold.getName()).thenReturn("§eFlat Car Hold"); when(containers.outside()).thenReturn(hold);
        manager.seatSelection(null, player, vehicle, true); Inventory inventory = created.get(0);
        assertEquals(Material.CHEST, inventory.getItem(InventoryManager.HOLD_SLOT).getType());
        assertEquals("Flat Car Hold", inventory.getItem(InventoryManager.HOLD_SLOT).getItemMeta().getDisplayName());
        assertSame(hold, InventoryManager.outsideHold(player, vehicle));
        when(owner.getOwner()).thenReturn("player_SomeoneElse");
        assertNull(InventoryManager.outsideHold(player, vehicle));
        // On the whitelist: only while the owner has it switched on.
        when(owner.getWhiteList()).thenReturn(new ArrayList<>(List.of("player_Alex")));
        assertNull(InventoryManager.outsideHold(player, vehicle));
        when(owner.isWhiteListed()).thenReturn(true);
        assertSame(hold, InventoryManager.outsideHold(player, vehicle));
        when(owner.isWhiteListed()).thenReturn(false);
        // The vehicle's faction gets in whatever the switch; a switched group only while it is on.
        when(owner.getWhiteList()).thenReturn(new ArrayList<>());
        try (MockedStatic<net.tfminecraft.vehicleframework.ownership.GroupAccess> groups =
                mockStatic(net.tfminecraft.vehicleframework.ownership.GroupAccess.class)) {
            groups.when(() -> net.tfminecraft.vehicleframework.ownership.GroupAccess.admits(any(), any())).thenReturn(true);
            assertNull(InventoryManager.outsideHold(player, vehicle));
            groups.when(() -> net.tfminecraft.vehicleframework.ownership.GroupAccess.admitsAlways(any(), any())).thenReturn(true);
            assertSame(hold, InventoryManager.outsideHold(player, vehicle));
        }
        manager.seatSelection(inventory, player, vehicle, false);
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, inventory.getItem(InventoryManager.HOLD_SLOT).getType());
        // Staff are not let in by their permission alone (as for seats).
        when(player.hasPermission(anyString())).thenReturn(true);
        assertNull(InventoryManager.outsideHold(player, vehicle));
        when(vehicle.hasContainers()).thenReturn(false);
        assertNull(InventoryManager.outsideHold(player, vehicle));
    }

    @Test void nonOwnerGetsNoOwnershipButtonAndRefreshDoesNotReopen() {
        when(owner.getOwner()).thenReturn("player_SomeoneElse"); Inventory inventory = inventory(27, null);
        manager.seatSelection(inventory, player, vehicle, false);
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, inventory.getItem(25).getType());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, inventory.getItem(26).getType());
        verify(player, never()).openInventory(any(Inventory.class));
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void manySeatsDoNotOverwriteOwnershipOrDismountControls(boolean open) {
        List<Seat> many = new ArrayList<>(); for (int i = 0; i < 26; i++) many.add(new Seat(SeatType.PASSENGER, "seat_" + i));
        when(seats.getSeats()).thenReturn(many); when(vehicle.isPassenger(player, false)).thenReturn(true);
        manager.seatSelection(open ? null : inventory(27, null), player, vehicle, open); Inventory inventory = created.get(0);
        long represented = Arrays.stream(inventory.getContents()).filter(Objects::nonNull)
                .filter(item -> tag(item, "vf_seat_id") != null).count();
        assertEquals(26, represented, "Every configured seat must remain selectable");
        assertEquals(Material.TRIPWIRE_HOOK, inventory.getItem(25).getType());
        assertEquals(Material.BARRIER, inventory.getItem(26).getType());
        assertEquals(36, inventory.getSize()); verify(player).openInventory(inventory);
    }

    @Test void seatRefreshRemovesButtonsThatAreNoLongerAvailable() {
        Inventory inventory = inventory(27, null); when(vehicle.isPassenger(player, false)).thenReturn(true);
        manager.seatSelection(inventory, player, vehicle, false);
        when(vehicle.isPassenger(player, false)).thenReturn(false); when(owner.getOwner()).thenReturn("player_Other");
        manager.seatSelection(inventory, player, vehicle, false);
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, inventory.getItem(25).getType());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, inventory.getItem(26).getType());
    }

    @ParameterizedTest @ValueSource(strings = {"repair", "water"})
    void repairMenuDistinguishesComponentsWeaponsAndSelectedTool(String tool) {
        List<VehicleComponent> components = new ArrayList<>();
        components.add(component(Hull.class, Component.HULL)); components.add(component(Engine.class, Component.ENGINE));
        components.add(component(GearedEngine.class, Component.GEARED_ENGINE)); components.add(component(Pump.class, Component.PUMP));
        components.add(component(Wings.class, Component.WINGS)); components.add(component(Harness.class, Component.HARNESS));
        components.add(component(Balloon.class, Component.BALLOON));
        VehicleComponent burning = components.get(0); Fire fire = new Fire(); fire.setProgress(50);
        when(burning.isOnFire()).thenReturn(true); when(burning.getFire()).thenReturn(fire);
        burning.getHealthData().startRepair();
        when(vehicle.getComponents()).thenReturn(components);
        List<ActiveWeapon> guns = new ArrayList<>(); for (int i = 0; i < 10; i++) guns.add(weapon("gun" + i));
        guns.get(0).getHealthData().startRepair(); when(weapons.getWeapons()).thenReturn(guns);
        manager.repairWindow(null, player, vehicle, true, tool); Inventory inventory = created.get(0);
        Material[] types = {Material.NETHERITE_BLOCK, Material.BLAST_FURNACE, Material.FURNACE, Material.BREWING_STAND,
                Material.WHITE_WOOL, Material.LEAD, Material.GREEN_CONCRETE};
        String[] ids = {"hull", "engine", "engine", "pump", "wings", "harness", "balloon"};
        for (int i = 0; i < types.length; i++) { assertEquals(types[i], inventory.getItem(i).getType()); assertEquals(ids[i], tag(inventory.getItem(i), "vf_component_type")); }
        assertTrue(inventory.getItem(0).getItemMeta().getLore().contains(Texts.word(fire.getFireKey(), "percent", fire.getProgress())));
        assertTrue(inventory.getItem(0).getItemMeta().getLore().stream().anyMatch(line -> line.contains("Repairing")));
        assertEquals("gun0", tag(inventory.getItem(7), "vf_weapon_repair_type"));
        assertEquals("gun9", tag(inventory.getItem(18), "vf_weapon_repair_type"));
        assertEquals("repair", tag(inventory.getItem(8), "vf_tool_type")); assertEquals("water", tag(inventory.getItem(17), "vf_tool_type"));
        ItemStack selected = inventory.getItem(tool.equals("repair") ? 8 : 17);
        assertTrue(selected.getItemMeta().getLore().contains("Selected"));
        verify(selected.getItemMeta()).addEnchant(Enchantment.UNBREAKING, 1, true);
        verify(selected.getItemMeta()).addItemFlags(ItemFlag.HIDE_ENCHANTS);
        verify(player).openInventory(inventory);
    }

    @Test void repairMenuWithNoVehicleStillOffersBothToolsWhenRefreshing() {
        Inventory inventory = inventory(27, null); manager.repairWindow(inventory, player, null, false, "none");
        assertEquals(Material.IRON_SHOVEL, inventory.getItem(8).getType());
        assertEquals(Material.WATER_BUCKET, inventory.getItem(17).getType());
        assertTrue(inventory.getItem(8).getItemMeta().getLore().contains("Click to select"));
        verify(player, never()).openInventory(any(Inventory.class));
    }

    @Test void repairComponentsSkipReservedToolSlots() {
        List<VehicleComponent> components = new ArrayList<>();
        for (int i = 0; i < 17; i++) components.add(component(Hull.class, Component.HULL));
        when(vehicle.getComponents()).thenReturn(components); Inventory inventory = inventory(27, null);
        manager.repairWindow(inventory, player, vehicle, false, "repair");
        assertEquals("hull", tag(inventory.getItem(18), "vf_component_type"));
        assertEquals("repair", tag(inventory.getItem(8), "vf_tool_type"));
    }

    @Test void skinMenuKeepsActiveMissingModelAndFiltersOtherMissingModels() {
        SkinHandler skins = mock(SkinHandler.class); when(vehicle.getSkinHandler()).thenReturn(skins);
        VehicleSkin active = skin("current", "Current"), available = skin("new", "Available"), unavailable = skin("missing", "Missing");
        when(skins.getCurrentSkin()).thenReturn(active);
        HashMap<String, VehicleSkin> choices = new LinkedHashMap<>(); choices.put("current", active); choices.put("new", available); choices.put("missing", unavailable);
        when(skins.getSkins()).thenReturn(choices);
        MockedStatic<SkinHandler> access = keep(mockStatic(SkinHandler.class));
        access.when(() -> SkinHandler.isModelAvailable(available)).thenReturn(true);
        manager.skinSelection(null, player, vehicle, true); Inventory inventory = created.get(0);
        assertEquals(Material.YELLOW_CONCRETE, inventory.getItem(0).getType());
        assertEquals("Current", inventory.getItem(0).getItemMeta().getDisplayName());
        assertEquals("Available", inventory.getItem(1).getItemMeta().getDisplayName());
        assertEquals("new", tag(inventory.getItem(1), "vf_skin_id"));
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, inventory.getItem(2).getType());
        assertEquals(List.of(), inventory.getItem(0).getItemMeta().getLore());
        verify(inventory.getItem(0).getItemMeta(), never()).addEnchant(any(), anyInt(), anyBoolean());
        manager.skinSelection(inventory, player, vehicle, false); verify(player, times(1)).openInventory(any(Inventory.class));
    }

    @Test void iconSkinMenuShowsTheVehicleAndMarksTheCurrentSkinWithAGlint() {
        when(vehicle.getIcon()).thenReturn(new VehicleIcon(Material.COAL, null));
        SkinHandler skins = mock(SkinHandler.class); when(vehicle.getSkinHandler()).thenReturn(skins);
        VehicleSkin active = skin("current", "Current"), available = skin("new", "Available");
        when(skins.getCurrentSkin()).thenReturn(active);
        HashMap<String, VehicleSkin> choices = new LinkedHashMap<>(); choices.put("current", active); choices.put("new", available);
        when(skins.getSkins()).thenReturn(choices);
        keep(mockStatic(SkinHandler.class)).when(() -> SkinHandler.isModelAvailable(any(VehicleSkin.class))).thenReturn(true);
        manager.skinSelection(null, player, vehicle, true); Inventory inventory = created.get(0);
        ItemStack current = inventory.getItem(0), other = inventory.getItem(1);
        assertEquals(Material.COAL, current.getType()); assertEquals(Material.COAL, other.getType());
        assertEquals("Current", current.getItemMeta().getDisplayName()); assertEquals("Available", other.getItemMeta().getDisplayName());
        assertEquals(List.of("Current skin"), current.getItemMeta().getLore()); assertEquals(List.of(), other.getItemMeta().getLore());
        verify(current.getItemMeta()).addEnchant(Enchantment.UNBREAKING, 1, true);
        verify(current.getItemMeta()).addItemFlags(ItemFlag.HIDE_ENCHANTS);
        verify(other.getItemMeta(), never()).addEnchant(any(), anyInt(), anyBoolean());
        assertEquals("current", tag(current, "vf_skin_id")); assertEquals("new", tag(other, "vf_skin_id"));
    }

    @Test void iconSeatMenuShowsTheVehicleInSlot24AndSeatsSkipIt() {
        when(vehicle.getIcon()).thenReturn(new VehicleIcon(Material.COAL, null));
        when(vehicle.getName()).thenReturn("§l§eLocomotive"); when(vehicle.getId()).thenReturn("simple_locomotive");
        when(seats.getSeats()).thenReturn(List.of(new Seat(SeatType.CAPTAIN, "driver"))); when(vehicle.isPassenger(player, false)).thenReturn(true);
        manager.seatSelection(null, player, vehicle, true); Inventory inventory = created.get(0);
        assertEquals(27, inventory.getSize());
        ItemStack info = inventory.getItem(24);
        assertEquals(Material.COAL, info.getType()); assertEquals("§l§eLocomotive", info.getItemMeta().getDisplayName());
        assertEquals(List.of("Type: Simple Locomotive"), info.getItemMeta().getLore()); assertNull(tag(info, "vf_seat_id"));
        assertEquals("driver", tag(inventory.getItem(0), "vf_seat_id"));
        assertEquals(Material.TRIPWIRE_HOOK, inventory.getItem(25).getType()); assertEquals(Material.BARRIER, inventory.getItem(26).getType());
    }

    @ParameterizedTest @CsvSource({"24,27", "25,36", "33,36", "34,45"})
    void iconSeatMenuGrowsSoEverySeatStaysSelectable(int count, int size) {
        when(vehicle.getIcon()).thenReturn(new VehicleIcon(Material.COAL, null)); when(vehicle.getId()).thenReturn("cart");
        List<Seat> many = new ArrayList<>(); for (int i = 0; i < count; i++) many.add(new Seat(SeatType.PASSENGER, "seat_" + i));
        when(seats.getSeats()).thenReturn(many); when(vehicle.isPassenger(player, false)).thenReturn(true);
        manager.seatSelection(null, player, vehicle, true); Inventory inventory = created.get(0);
        assertEquals(size, inventory.getSize());
        long represented = Arrays.stream(inventory.getContents()).filter(Objects::nonNull)
                .filter(item -> tag(item, "vf_seat_id") != null).count();
        assertEquals(count, represented, "Every configured seat must remain selectable");
        assertEquals(Material.COAL, inventory.getItem(24).getType());
        assertEquals(Material.TRIPWIRE_HOOK, inventory.getItem(25).getType()); assertEquals(Material.BARRIER, inventory.getItem(26).getType());
    }

    @Test void iconRepairMenuShowsTheHullAsTheVehicle() {
        when(vehicle.getIcon()).thenReturn(new VehicleIcon(Material.COAL, null));
        List<VehicleComponent> components = new ArrayList<>();
        components.add(component(Hull.class, Component.HULL)); components.add(component(Engine.class, Component.ENGINE));
        when(vehicle.getComponents()).thenReturn(components); Inventory inventory = inventory(27, null);
        manager.repairWindow(inventory, player, vehicle, false, "repair");
        ItemStack hull = inventory.getItem(0);
        assertEquals(Material.COAL, hull.getType()); assertEquals("hull", tag(hull, "vf_component_type"));
        assertEquals("Hull", hull.getItemMeta().getDisplayName()); assertFalse(hull.getItemMeta().getLore().isEmpty());
        assertEquals(Material.BLAST_FURNACE, inventory.getItem(1).getType());
    }

    private VehicleComponent component(Class<? extends VehicleComponent> type, Component kind) {
        VehicleComponent component = mock(type); HealthData health = new HealthData(100, 20, 60);
        when(component.getType()).thenReturn(kind); when(component.getHealthData()).thenReturn(health); return component;
    }
    private ActiveWeapon weapon(String id) {
        ActiveWeapon weapon = mock(ActiveWeapon.class); when(weapon.getId()).thenReturn(id); when(weapon.getName()).thenReturn(id);
        HealthData health = new HealthData(100, 10, 40); when(weapon.getHealthData()).thenReturn(health); return weapon;
    }
    @Test void skinMenuHidesOtherPlayersSkinsButKeepsTheCurrentOne() {
        SkinHandler skins = mock(SkinHandler.class); when(vehicle.getSkinHandler()).thenReturn(skins);
        VehicleSkin active = skin("current", "Current"), mine = skin("mine", "Mine"), theirs = skin("theirs", "Theirs");
        when(active.mayUse(player)).thenReturn(false); when(theirs.mayUse(player)).thenReturn(false);
        when(skins.getCurrentSkin()).thenReturn(active);
        HashMap<String, VehicleSkin> choices = new LinkedHashMap<>(); choices.put("current", active); choices.put("theirs", theirs); choices.put("mine", mine);
        when(skins.getSkins()).thenReturn(choices);
        keep(mockStatic(SkinHandler.class)).when(() -> SkinHandler.isModelAvailable(any(VehicleSkin.class))).thenReturn(true);
        manager.skinSelection(null, player, vehicle, true); Inventory inventory = created.get(0);
        assertEquals("current", tag(inventory.getItem(0), "vf_skin_id"));
        assertEquals("mine", tag(inventory.getItem(1), "vf_skin_id"));
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, inventory.getItem(2).getType());
    }

    @Test void skinMenuStopsAtTheLastSlot() {
        SkinHandler skins = mock(SkinHandler.class); when(vehicle.getSkinHandler()).thenReturn(skins);
        HashMap<String, VehicleSkin> choices = new LinkedHashMap<>();
        for (int n = 0; n < 30; n++) choices.put("s" + n, skin("s" + n, "S" + n));
        when(skins.getCurrentSkin()).thenReturn(choices.get("s0")); when(skins.getSkins()).thenReturn(choices);
        keep(mockStatic(SkinHandler.class)).when(() -> SkinHandler.isModelAvailable(any(VehicleSkin.class))).thenReturn(true);
        manager.skinSelection(null, player, vehicle, true); Inventory inventory = created.get(0);
        assertEquals("s26", tag(inventory.getItem(26), "vf_skin_id"));
        // A current skin past the last slot takes that slot instead.
        when(skins.getCurrentSkin()).thenReturn(choices.get("s29"));
        manager.skinSelection(inventory, player, vehicle, false);
        assertEquals("s25", tag(inventory.getItem(25), "vf_skin_id"));
        assertEquals("s29", tag(inventory.getItem(26), "vf_skin_id"));
    }

    private VehicleSkin skin(String id, String name) {
        VehicleSkin skin = mock(VehicleSkin.class); when(skin.getId()).thenReturn(id); when(skin.getName()).thenReturn(name);
        when(skin.mayUse(any())).thenReturn(true); return skin;
    }
    private Inventory inventory(int size, InventoryHolder holder) {
        Inventory inventory = mock(Inventory.class); ItemStack[] contents = new ItemStack[size];
        when(inventory.getSize()).thenReturn(size); when(inventory.getHolder()).thenReturn(holder);
        when(inventory.getContents()).thenAnswer(call -> contents.clone());
        when(inventory.getItem(anyInt())).thenAnswer(call -> contents[call.<Integer>getArgument(0)]);
        doAnswer(call -> { contents[call.<Integer>getArgument(0)] = call.getArgument(1); return null; }).when(inventory).setItem(anyInt(), nullable(ItemStack.class));
        doAnswer(call -> { Arrays.fill(contents, null); return null; }).when(inventory).clear(); return inventory;
    }
    private void configure(ItemStack item, Material type) {
        ItemState state = new ItemState(); state.type = type; itemState.put(item, state);
        ItemMeta meta = mock(ItemMeta.class); PersistentDataContainer data = mock(PersistentDataContainer.class);
        Map<NamespacedKey, String> values = new HashMap<>();
        when(item.getType()).thenAnswer(call -> state.type);
        doAnswer(call -> { state.type = call.getArgument(0); return null; }).when(item).setType(any());
        when(item.getItemMeta()).thenReturn(meta); when(item.setItemMeta(meta)).thenReturn(true);
        when(meta.getPersistentDataContainer()).thenReturn(data);
        doAnswer(call -> { values.put(call.getArgument(0), call.getArgument(2)); return null; }).when(data).set(any(), eq(PersistentDataType.STRING), anyString());
        when(data.get(any(), eq(PersistentDataType.STRING))).thenAnswer(call -> values.get(call.getArgument(0)));
        doAnswer(call -> { state.name = Said.plain(call.getArgument(0)); return null; }).when(meta).displayName(any());
        doAnswer(call -> { List<net.kyori.adventure.text.Component> lines = call.getArgument(0);
            state.lore = lines == null ? List.of() : lines.stream().map(Said::plain).toList(); return null; }).when(meta).lore(any());
        doAnswer(call -> { state.name = call.getArgument(0); return null; }).when(meta).setDisplayName(anyString());
        when(meta.getDisplayName()).thenAnswer(call -> state.name);
        doAnswer(call -> { state.lore = List.copyOf(call.getArgument(0)); return null; }).when(meta).setLore(anyList());
        when(meta.getLore()).thenAnswer(call -> state.lore);
    }
    private String tag(ItemStack item, String name) {
        return item.getItemMeta().getPersistentDataContainer().get(new NamespacedKey("vehicleframework", name), PersistentDataType.STRING);
    }
    private static final class ItemState { Material type; String name; List<String> lore = List.of(); }
    private <T extends AutoCloseable> T keep(T scope) { scopes.add(scope); return scope; }

    @Test void serverHoldRequiresPermissionEvenWithStaleWhitelist() {
        when(vehicle.hasContainers()).thenReturn(true);
        ContainerHandler containers = mock(ContainerHandler.class); when(vehicle.getContainerHandler()).thenReturn(containers);
        Container hold = mock(Container.class); when(containers.outside()).thenReturn(hold);
        when(owner.getOwner()).thenReturn("server");
        assertNull(InventoryManager.outsideHold(player, vehicle));
        when(player.hasPermission("vf.server.use")).thenReturn(true);
        assertSame(hold, InventoryManager.outsideHold(player, vehicle));
    }

}
