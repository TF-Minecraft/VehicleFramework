package net.tfminecraft.vehicleframework.managers;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.lang.reflect.Field;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.*;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.*;
import com.ticxo.modelengine.api.ModelEngineAPI;
import com.ticxo.modelengine.api.model.ModeledEntity;
import net.tfminecraft.tlibs.TLibs;
import net.tfminecraft.tlibs.objects.api.ItemAPI;
import net.tfminecraft.vehicleframework.*;
import net.tfminecraft.vehicleframework.cache.Cache;
import net.tfminecraft.vehicleframework.data.*;
import net.tfminecraft.vehicleframework.database.*;
import net.tfminecraft.vehicleframework.enums.*;
import net.tfminecraft.vehicleframework.events.*;
import net.tfminecraft.vehicleframework.loaders.*;
import net.tfminecraft.vehicleframework.managers.inventory.VFInventoryHolder;
import net.tfminecraft.vehicleframework.managers.spawner.VehicleSpawner;
import net.tfminecraft.vehicleframework.tracks.*;
import net.tfminecraft.vehicleframework.util.Damager;
import net.tfminecraft.vehicleframework.util.Said;
import net.tfminecraft.vehicleframework.util.Texts;
import net.tfminecraft.vehicleframework.vehicles.*;
import net.tfminecraft.vehicleframework.vehicles.Vehicle;
import net.tfminecraft.vehicleframework.vehicles.component.Harness;
import net.tfminecraft.vehicleframework.vehicles.handlers.*;
import net.tfminecraft.vehicleframework.vehicles.handlers.SeatHandler.MountResult;
import net.tfminecraft.vehicleframework.vehicles.handlers.container.Container;
import net.tfminecraft.vehicleframework.vehicles.handlers.train.*;
import net.tfminecraft.vehicleframework.vehicles.seat.Seat;

class VehicleManagerCoverageTest {
    @BeforeAll
    static void initializeSounds() {
        net.tfminecraft.vehicleframework.test.RegistryFixture.initialize();
    }

    private final List<AutoCloseable> scopes = new ArrayList<>();
    private final List<Runnable> scheduled = new ArrayList<>();
    private final List<Runnable> timers = new ArrayList<>();
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<VFLogger> logger;
    private MockedStatic<VehiclePersistence> storage;
    private MockedStatic<VehicleLoader> loader;
    private MockedStatic<SpawnManager> spawning;
    private MockedStatic<DeckBody> decks;
    private MockedStatic<VehicleTicketItems> tickets;
    private MockedStatic<TrainTapeInteract> tapeInteractions;
    private MockedStatic<VehicleTicketInteract> ticketInteractions;
    private MockedConstruction<InventoryManager> inventories;
    private MockedConstruction<OwnershipGUIManager> ownership;
    private MockedConstruction<VehicleSpawner> spawners;
    private VehicleManager manager;
    private final ItemAPI items = mock(ItemAPI.class, RETURNS_DEEP_STUBS);
    private final PluginManager plugins = mock(PluginManager.class);
    private final BukkitScheduler scheduler = mock(BukkitScheduler.class);
    private final World world = mock(World.class);
    private VehicleFramework oldPlugin;
    private VehicleFramework plugin;
    private String oldDestroyItem, oldRepairItem, oldSkinItem;

    @BeforeEach
    void setup() {
        oldPlugin = VehicleFramework.plugin;
        oldDestroyItem = Cache.destroyItem; oldRepairItem = Cache.repairItem; oldSkinItem = Cache.skinItem;
        Cache.destroyItem = "test:destroy"; Cache.repairItem = "test:repair"; Cache.skinItem = "test:skin";
        plugin = mock(VehicleFramework.class, RETURNS_DEEP_STUBS);
        VehicleFramework.plugin = plugin;
        when(plugin.getName()).thenReturn("VehicleFramework");
        when(plugin.namespace()).thenReturn("vehicleframework");
        when(plugin.getServer().getScheduler()).thenReturn(scheduler);
        MockedStatic<TLibs> libs = keep(mockStatic(TLibs.class));
        libs.when(TLibs::getItemAPI).thenReturn(items);
        bukkit = keep(mockStatic(Bukkit.class));
        bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of());
        logger = keep(mockStatic(VFLogger.class));
        keep(mockStatic(PersistenceLog.class));
        keep(mockStatic(ConsistRelinker.class));
        keep(mockStatic(TrainCollision.class));
        keep(mockStatic(DeckRiders.class));
        tapeInteractions = keep(mockStatic(TrainTapeInteract.class));
        ticketInteractions = keep(mockStatic(VehicleTicketInteract.class));
        decks = keep(mockStatic(DeckBody.class));
        tickets = keep(mockStatic(VehicleTicketItems.class));
        storage = keep(mockStatic(VehiclePersistence.class));
        loader = keep(mockStatic(VehicleLoader.class));
        spawning = keep(mockStatic(SpawnManager.class));
        spawning.when(() -> SpawnManager.findSpawnLocation(anyString())).thenReturn(Optional.empty());
        inventories = keep(mockConstruction(InventoryManager.class));
        ownership = keep(mockConstruction(OwnershipGUIManager.class));
        spawners = keep(mockConstruction(VehicleSpawner.class));
        keep(mockConstruction(SpawnManager.class));
        keep(mockConstruction(RepairManager.class));
        when(scheduler.runTask(any(), any(Runnable.class))).thenAnswer(call -> task(call.getArgument(1), scheduled));
        when(scheduler.runTaskLater(any(), any(Runnable.class), anyLong())).thenAnswer(call -> task(call.getArgument(1), scheduled));
        when(scheduler.runTaskTimer(any(), any(Runnable.class), anyLong(), anyLong())).thenAnswer(call -> task(call.getArgument(1), timers));
        when(world.getName()).thenReturn("world");
        manager = new VehicleManager();
    }

    @AfterEach
    void teardown() throws Exception {
        Collections.reverse(scopes);
        for (AutoCloseable scope : scopes) scope.close();
        VehicleFramework.plugin = oldPlugin;
        Cache.destroyItem = oldDestroyItem; Cache.repairItem = oldRepairItem; Cache.skinItem = oldSkinItem;
    }

    private BukkitTask task(Runnable runnable, List<Runnable> target) {
        target.add(runnable); BukkitTask task = mock(BukkitTask.class);
        when(task.getTaskId()).thenReturn(target.size()); return task;
    }
    private <T extends AutoCloseable> T keep(T scope) { scopes.add(scope); return scope; }
    private Player player(String name) {
        Player player = mock(Player.class, RETURNS_DEEP_STUBS);
        when(player.getName()).thenReturn(name);
        when(player.getUniqueId()).thenReturn(UUID.nameUUIDFromBytes(name.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new Location(world, 0, 64, 0));
        when(player.isOnline()).thenReturn(true);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        ItemStack air = item(Material.AIR, null);
        when(player.getInventory().getItemInMainHand()).thenReturn(air);
        return player;
    }
    private ActiveVehicle vehicle(String id) {
        ActiveVehicle v = mock(ActiveVehicle.class, RETURNS_DEEP_STUBS);
        when(v.getUUID()).thenReturn(id);
        when(v.getId()).thenReturn("cart");
        when(v.getName()).thenReturn("Cart " + id);
        when(v.getEntity().isValid()).thenReturn(true);
        when(v.getEntity().getWorld()).thenReturn(world);
        when(v.getEntity().getLocation()).thenReturn(new Location(world, 0, 64, 0));
        when(v.getLocation()).thenAnswer(ignored -> v.getEntity().getLocation());
        when(v.getOwnerData()).thenReturn(new OwnerData());
        when(v.ticketSource()).thenReturn(v);
        TrainHandler train = v.getBehaviourHandler().getTrainHandler();
        when(v.getTrainHandler()).thenReturn(train);
        return v;
    }
    private void register(ActiveVehicle v) { manager.get().put(v.getEntity(), v); }
    private Seat mount(Player player, ActiveVehicle vehicle) {
        Seat seat = mock(Seat.class); when(seat.getBone()).thenReturn("captain"); when(seat.getType()).thenReturn(SeatType.CAPTAIN);
        when(vehicle.getSeatHandler().getSeat("captain")).thenReturn(seat);
        when(vehicle.addPassenger(player, seat)).thenReturn(MountResult.MOUNTED);
        when(vehicle.changeSeat(player, seat)).thenReturn(MountResult.MOUNTED);
        manager.mount(player, "captain", vehicle);
        when(vehicle.isPassenger(player, false)).thenReturn(true);
        when(vehicle.getSeatHandler().isMounted(player)).thenReturn(true);
        return seat;
    }
    private ItemStack item(Material material, String value) {
        ItemStack item = mock(ItemStack.class, RETURNS_DEEP_STUBS);
        when(item.getType()).thenReturn(material);
        when(item.getItemMeta().getPersistentDataContainer().get(any(NamespacedKey.class), eq(PersistentDataType.STRING))).thenReturn(value);
        return item;
    }
    private InventoryClickEvent click(Player player, ActiveVehicle v, VFGUI type, int slot, ItemStack item) {
        InventoryClickEvent event = mock(InventoryClickEvent.class, RETURNS_DEEP_STUBS);
        Inventory top = mock(Inventory.class);
        VFInventoryHolder holder = new VFInventoryHolder(v.getUUID(), type, v);
        when(top.getHolder()).thenReturn(holder);
        when(top.getSize()).thenReturn(27);
        when(event.getView().getTopInventory()).thenReturn(top);
        when(event.getClickedInventory()).thenReturn(top);
        when(event.getWhoClicked()).thenReturn(player);
        when(event.getCurrentItem()).thenReturn(item);
        when(event.getSlot()).thenReturn(slot);
        when(event.getRawSlot()).thenReturn(slot);
        return event;
    }
    private PlayerInteractEntityEvent interact(Player player, Entity target) {
        return new PlayerInteractEntityEvent(player, target);
    }
    private VehiclePersistence persistence() {
        VehiclePersistence persistence = mock(VehiclePersistence.class);
        storage.when(VehiclePersistence::current).thenReturn(persistence);
        return persistence;
    }
    @SuppressWarnings("unchecked")
    private boolean picking(Player player) {
        return manager.getOwnershipManager().getPending().has(player, net.tfminecraft.vehicleframework.ownership.PendingActions.Kind.SEAT_CREATURE);
    }

    private <K, V> Map<K, V> map(String name) throws Exception {
        Field field = VehicleManager.class.getDeclaredField(name); field.setAccessible(true);
        return (Map<K, V>) field.get(manager);
    }

    @Test
    void registryQueriesAndUnregisterClearOnlyTheRemovedVehicle() throws Exception {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("ID"), other = vehicle("other");
        register(v); register(other);
        assertSame(v, manager.getByUUID("id")); assertSame(v, manager.get("id")); assertSame(v, manager.get(v.getEntity()));
        assertNull(manager.getByUUID("missing")); assertNull(manager.get("missing")); assertNull(manager.get(player));
        assertNull(manager.getByPassenger(player)); assertFalse(manager.isPassenger(player));
        when(v.isPassenger(player, true)).thenReturn(true);
        assertSame(v, manager.getByPassenger(player)); assertTrue(manager.isPassenger(player));
        map("activeVehicle").put(player, v); map("tempVehicle").put(player, v); map("tow").put(player, v);
        manager.unregister(v.getEntity()); manager.unregister(v.getEntity());
        assertNull(manager.get(v.getEntity())); assertSame(other, manager.get(other.getEntity()));
        assertTrue(map("activeVehicle").isEmpty()); assertTrue(map("tempVehicle").isEmpty()); assertTrue(map("tow").isEmpty());
        assertNotNull(manager.getRepairManager()); assertNotNull(manager.getSpawnManager());
    }

    @Test
    void spawnPublishesOnlyInitializedVehiclesAndCleansFailedSpawns() {
        Vehicle type = mock(Vehicle.class); when(type.getId()).thenReturn("cart");
        Location location = new Location(world, 0, 64, 0);
        assertNull(manager.spawn(location, "missing"));
        loader.when(() -> VehicleLoader.getByString("cart")).thenReturn(type);
        assertNull(manager.spawn(location, "cart"));
        ActiveVehicle invalid = mock(ActiveVehicle.class);
        when(spawners.constructed().getFirst().spawn(location, type, manager, null)).thenReturn(invalid);
        assertNull(manager.spawn(location, type));
        ActiveVehicle valid = vehicle("v");
        when(spawners.constructed().getFirst().spawn(location, type, manager, null)).thenReturn(valid);
        assertSame(valid, manager.spawn(location, type));
        assertSame(valid, manager.get(valid.getEntity()));
        verify(valid).restorePassengers(null);
        verify(plugins).callEvent(isA(VehicleSpawnEvent.class));
        doThrow(new IllegalStateException("event failure")).when(plugins).callEvent(isA(VehicleSpawnEvent.class));
        doThrow(new IllegalStateException("cleanup failure")).when(valid).remove(VehicleRemoveReason.UNLOAD);
        assertNull(manager.spawn(location, type));
        verify(valid).remove(VehicleRemoveReason.UNLOAD);
    }

    @Test
    void killIgnoresNonVehiclesAndTombstonesRemovedVehicles() {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("v"); register(v);
        Location location = v.getLocation();
        assertEquals(0, manager.kill(player, new Location(null, 0, 0, 0), 10));
        List<Entity> nearby = List.of(player, v.getEntity());
        when(world.getNearbyEntities(location, 10, 10, 10)).thenReturn(nearby);
        assertEquals(1, manager.kill(player, location, 10));
        verify(v).remove(VehicleRemoveReason.ADMIN_KILL);
        VehiclePersistence persistence = persistence(); when(persistence.tombstone("v")).thenReturn(true);
        assertEquals(1, manager.kill(null, location, 10)); verify(persistence).tombstone("v");
    }

    @Test
    void swapAndMouseBindingsRequireAMountedPassenger() throws Exception {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("v"); register(v);
        PlayerSwapHandItemsEvent swap = mock(PlayerSwapHandItemsEvent.class); when(swap.getPlayer()).thenReturn(player);
        manager.swap(swap); verify(v, never()).key(any(), any());
        mount(player, v); manager.swap(swap); verify(v).key(player, Keybind.SWAP);
        PlayerInteractEvent click = mock(PlayerInteractEvent.class); when(click.getPlayer()).thenReturn(player);
        when(click.getAction()).thenReturn(Action.RIGHT_CLICK_AIR);
        manager.clickWhileMounted(click); verify(v).key(player, Keybind.RIGHT_CLICK);
        manager.inputPacket(player, 0, 0, false, true);
        manager.clickWhileMounted(click); verify(v).key(player, Keybind.SHIFT_RIGHT_CLICK);
        when(click.getAction()).thenReturn(Action.LEFT_CLICK_BLOCK);
        manager.clickWhileMounted(click); verify(v).key(player, Keybind.SHIFT_LEFT_CLICK);
        map("mountedLeftClickAt").put(player.getUniqueId(), Long.MAX_VALUE);
        PlayerAnimationEvent animation = mock(PlayerAnimationEvent.class);
        when(animation.getPlayer()).thenReturn(player); when(animation.getAnimationType()).thenReturn(PlayerAnimationType.ARM_SWING);
        manager.swingWhileMounted(animation); verify(v, times(1)).key(player, Keybind.SHIFT_LEFT_CLICK);
        manager.dismount(player); manager.dismount(null);
        manager.swap(swap); verify(v, times(1)).key(player, Keybind.SWAP);
    }

    @Test
    void inputPacketsRouteMovementAndCaptainJunctionRequests() {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("v"); register(v);
        manager.inputPacket(player, 1, 1, false, false); verify(v, never()).key(any(), any());
        mount(player, v);
        when(v.getSeatHandler().isMounted(player)).thenReturn(false);
        manager.inputPacket(player, 1, 1, false, false); verify(v, never()).key(any(), any());
        when(v.getSeatHandler().isMounted(player)).thenReturn(true);
        when(v.isTrain()).thenReturn(true); when(v.getSeatHandler().isCaptain(player)).thenReturn(true);
        manager.inputPacket(player, 1, 1, false, false);
        manager.inputPacket(player, -1, -1, false, false);
        verify(v.getTrainHandler()).holdJunction(TrackJunction.Side.LEFT);
        verify(v.getTrainHandler()).holdJunction(TrackJunction.Side.RIGHT);
        for (Keybind key : List.of(Keybind.W, Keybind.S, Keybind.A, Keybind.D)) verify(v).key(player, key);
    }

    @Test
    void clientRefreshReattachesTheSameSeatDespiteHealthyServerMountTracking() {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("v"); register(v);
        Seat seat = mount(player, v);
        when(v.getSeat(player)).thenReturn(seat); when(seat.getEntity()).thenReturn(player);
        assertTrue(v.getSeatHandler().isMounted(player));
        clearInvocations(v);
        manager.refreshPlayerMount(player);
        var order = inOrder(v);
        order.verify(v).dismountPassenger(player, false);
        order.verify(v).addPassenger(player, seat);
        verify(v, never()).dismountAll(); verify(v, never()).remove(any(VehicleRemoveReason.class));
        manager.inputPacket(player, 0, 1, false, false);
        verify(v).key(player, Keybind.W);
    }

    @ParameterizedTest
    @ValueSource(strings = {"offline", "dead", "unmounted", "departed", "destroyed", "missing-entity", "invalid-entity", "another-world", "missing-seat", "another-occupant"})
    void clientRefreshDoesNotRestoreASeatThePlayerCanNoLongerUse(String state) {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("v"); register(v);
        Seat seat = mount(player, v);
        when(v.getSeat(player)).thenReturn(seat); when(seat.getEntity()).thenReturn(player);
        switch (state) {
            case "offline" -> when(player.isOnline()).thenReturn(false);
            case "dead" -> when(player.isDead()).thenReturn(true);
            case "unmounted" -> manager.dismount(player);
            case "departed" -> when(v.isPassenger(player, false)).thenReturn(false);
            case "destroyed" -> when(v.isDestroyed()).thenReturn(true);
            case "missing-entity" -> when(v.getEntity()).thenReturn(null);
            case "invalid-entity" -> when(v.getEntity().isValid()).thenReturn(false);
            case "another-world" -> when(player.getWorld()).thenReturn(mock(World.class));
            case "missing-seat" -> when(v.getSeat(player)).thenReturn(null);
            case "another-occupant" -> {
                Player other = player("Other");
                when(seat.getEntity()).thenReturn(other);
            }
        }
        clearInvocations(v);
        manager.refreshPlayerMount(null);
        manager.refreshPlayerMount(player);
        verify(v, never()).dismountPassenger(any(), anyBoolean());
        verify(v, never()).addPassenger(any(), any());
    }

    @Test
    void leadInteractionOnlyUsesHarnessForSupportedAnimals() {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("v");
        when(v.getComponent(Component.HARNESS)).thenReturn(null);
        assertFalse(manager.leadInteract(player, v));
        LivingEntity cow = mock(LivingEntity.class); manager.leashedInteract(player, v, cow); verify(cow).setLeashHolder(null);
        Harness harness = mock(Harness.class); when(v.getComponent(Component.HARNESS)).thenReturn(harness);
        when(harness.dismount(player)).thenReturn(true); assertTrue(manager.leadInteract(player, v));
        for (Class<? extends LivingEntity> type : List.of(Horse.class, Donkey.class, Mule.class)) {
            LivingEntity animal = mock(type); manager.leashedInteract(player, v, animal); verify(harness).mount(player, animal);
        }
    }

    @Test
    void towSelectionCanBeReplacedAndAttachmentChecksOccupancyAndDistance() {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("v"), trailer = vehicle("trailer");
        Location towLocation = v.getLocation();
        when(v.getTowHandler().getTowLocation()).thenReturn(towLocation);
        manager.towSelect(player, trailer); manager.towSelect(player, trailer);
        when(v.getTowHandler().isOccupied()).thenReturn(true);
        manager.towAttach(player, v); verify(v.getTowHandler(), never()).attach(any());
        when(v.getTowHandler().isOccupied()).thenReturn(false);
        when(trailer.getEntity().getLocation()).thenReturn(new Location(world, 10, 64, 0));
        manager.towAttach(player, v); verify(v.getTowHandler(), never()).attach(any());
        when(trailer.getEntity().getLocation()).thenReturn(new Location(world, 1, 64, 0));
        manager.towAttach(player, v); verify(v.getTowHandler()).attach(trailer);
    }

    @Test
    void towingNeedsCaptainAccessToTheTowedAndTheTowingVehicle() throws Exception {
        Player player = player("Ryan"); ActiveVehicle cart = vehicle("cart"), gun = vehicle("gun");
        Location towLocation = cart.getLocation(); when(cart.getTowHandler().getTowLocation()).thenReturn(towLocation);
        gun.getOwnerData().setWhiteListed(true); gun.getOwnerData().setOwner("player_Other");
        // A ticket only covers passenger seats, so it does not let a player tow.
        gun.getOwnerData().setTicketsEnabled(true);
        tickets.when(() -> VehicleTicketItems.inventoryHas(any(), any())).thenReturn(true);
        manager.towSelect(player, gun);
        Said.times(1, player, Texts.word(VehicleManager.NOT_ALLOWED_TOW)); assertTrue(map("tow").isEmpty());
        gun.getOwnerData().addToWhiteList("player_Ryan"); manager.towSelect(player, gun);
        assertSame(gun, map("tow").get(player));
        cart.getOwnerData().setWhiteListed(true); cart.getOwnerData().setOwner("player_Other");
        manager.towAttach(player, cart); Said.times(1, player, Texts.word(VehicleManager.NOT_ALLOWED_TOWING));
        // Access to the selected vehicle gone since it was selected: the selection is dropped.
        cart.getOwnerData().setOwner("player_Ryan"); gun.getOwnerData().removeFromWhiteList("player_Ryan");
        manager.towAttach(player, cart);
        Said.times(2, player, Texts.word(VehicleManager.NOT_ALLOWED_TOW)); assertTrue(map("tow").isEmpty());
        verify(cart.getTowHandler(), never()).attach(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"train-attach", "detach"})
    void hitchingToOrUnhitchingFromAVehicleWithoutAccessIsRefused(String outcome) {
        ActiveVehicle v = vehicle("v"), selected = vehicle("selected"); Player player = player("Ryan"); register(v);
        when(player.isSneaking()).thenReturn(true);
        v.getOwnerData().setWhiteListed(true); v.getOwnerData().setOwner("player_Other");
        when(v.hasTowHandler()).thenReturn(outcome.equals("detach"));
        when(v.getTowHandler().isOccupied()).thenReturn(true);
        when(v.isTrain()).thenReturn(outcome.equals("train-attach"));
        when(v.getTowHandler().getTowPoint().getMountedVehicle()).thenReturn(null);
        if (outcome.equals("train-attach")) manager.towSelect(player, selected);
        manager.vehicleInteract(interact(player, v.getEntity()));
        Said.times(1, player, Texts.word(outcome.equals("detach") ? VehicleManager.NOT_ALLOWED_UNHITCH : VehicleManager.NOT_ALLOWED_TOWING));
        verify(selected.getTrainHandler(), never()).attach(any(), any());
        verify(v.getTowHandler(), never()).unattach();
    }

    @Test
    void theTowedVehiclesSideMayUnhitchItFromACartTheyCannotUse() {
        ActiveVehicle cart = vehicle("cart"), gun = vehicle("gun"); Player player = player("Ryan"); register(cart);
        when(player.isSneaking()).thenReturn(true);
        cart.getOwnerData().setWhiteListed(true); cart.getOwnerData().setOwner("player_Other");
        gun.getOwnerData().setWhiteListed(true); gun.getOwnerData().setOwner("player_Ryan");
        when(cart.hasTowHandler()).thenReturn(true); when(cart.isTowable()).thenReturn(false);
        when(cart.getTowHandler().isOccupied()).thenReturn(true);
        when(cart.getTowHandler().getTowPoint().getMountedVehicle()).thenReturn(gun);
        manager.vehicleInteract(interact(player, cart.getEntity()));
        verify(cart.getTowHandler()).unattach();
        Said.times(0, player, Texts.word(VehicleManager.NOT_ALLOWED_UNHITCH));
    }

    @Test
    void trainCouplingDropsASelectedCarThePlayerNoLongerMayUse() throws Exception {
        ActiveVehicle car = vehicle("car"), selected = vehicle("selected"); Player player = player("Ryan"); register(car);
        when(player.isSneaking()).thenReturn(true);
        when(car.hasTowHandler()).thenReturn(false); when(car.isTowable()).thenReturn(false); when(car.isTrain()).thenReturn(true);
        selected.getOwnerData().setWhiteListed(true); selected.getOwnerData().setOwner("player_Ryan");
        manager.towSelect(player, selected);
        selected.getOwnerData().setOwner("player_Other");
        manager.vehicleInteract(interact(player, car.getEntity()));
        Said.times(1, player, Texts.word(VehicleManager.NOT_ALLOWED_TOW)); assertTrue(map("tow").isEmpty());
        verify(selected.getBehaviourHandler().getTrainHandler(), never()).attach(any(), any());
    }

    @Test
    void persistenceFailuresPreserveLiveVehiclesAndSuccessfulUnloadRemovesThem() {
        ActiveVehicle v = vehicle("v"); register(v);
        assertFalse(manager.unload(null)); assertFalse(manager.persistDestroy(null));
        assertFalse(manager.persistDestroy(mock(ActiveVehicle.class)));
        assertFalse(manager.unload(v)); verify(v, never()).remove(any(VehicleRemoveReason.class));
        VehiclePersistence persistence = persistence();
        when(persistence.saveLiveResult(v)).thenReturn(VehiclePersistResult.failed("disk full"));
        assertFalse(manager.unload(v, " ")); verify(v, never()).remove(any(VehicleRemoveReason.class));
        when(persistence.saveLiveResult(v)).thenReturn(VehiclePersistResult.alreadyStored("chunk unloaded"));
        assertTrue(manager.unload(v, null)); verify(v).remove(VehicleRemoveReason.UNLOAD);
        when(persistence.saveLiveResult(v)).thenReturn(VehiclePersistResult.saved());
        manager.unloadAll(); verify(v, times(2)).remove(VehicleRemoveReason.UNLOAD);
        when(v.isDestroyed()).thenReturn(true);
        assertTrue(manager.unload(v)); verify(persistence).tombstone("v");
    }

    @Test
    void storedAndLiveDamageAndMetadataUseTheCurrentRepository() {
        assertFalse(manager.unloadedDamage(null, .2, .03)); assertFalse(manager.unloadedDamage(" ", .2, .03));
        assertFalse(manager.unloadedDamage("offline", .2, .03));
        assertTrue(manager.readStoredVehicle("offline").isEmpty());
        ActiveVehicle v = vehicle("v"); register(v); v.getOwnerData().setOwner("player_Ryan");
        try (MockedStatic<VehicleHealthDecay> decay = mockStatic(VehicleHealthDecay.class)) {
            manager.unloadedDamage(" v ", .2, .03);
            decay.verify(() -> VehicleHealthDecay.applyToLive(v, HealthDecayRule.of(.2, .03)));
        }
        assertFalse(manager.unloadedDamage("v", null));
        VehiclePersistence persistence = persistence();
        HealthDecayRule afloat = new HealthDecayRule(.2, .03, Map.of(), true, false);
        when(persistence.applyStoredDecay("offline", HealthDecayRule.of(.2, .03))).thenReturn(true);
        when(persistence.applyStoredDecay("offline", afloat)).thenReturn(true);
        assertTrue(manager.unloadedDamage(" offline ", .2, .03));
        assertTrue(manager.unloadedDamage(" offline ", afloat));
        try (MockedStatic<VehicleHealthDecay> decay = mockStatic(VehicleHealthDecay.class)) {
            when(persistence.saveLive(v)).thenReturn(true);
            assertTrue(manager.unloadedDamage("v", .2, .03)); verify(persistence).saveLive(v);
        }
        StoredVehicleMeta meta = new StoredVehicleMeta("offline", "Old cart", "cart", "player_Ryan");
        when(persistence.readMeta("offline")).thenReturn(Optional.of(meta)); assertSame(meta, manager.readStoredVehicle("offline").orElseThrow());
    }

    @Test
    void ownerListingsPreferLiveStateAndDeduplicateStoredRows() {
        ActiveVehicle v = vehicle("LIVE"), other = vehicle("other"); register(v); register(other);
        v.getOwnerData().setOwner("player_Ryan"); other.getOwnerData().setOwner("npc_trader");
        assertTrue(manager.listOwnedVehicles(null).isEmpty()); assertTrue(manager.listOwnedVehicles(" ").isEmpty());
        assertEquals(1, manager.listOwnedVehicles("PLAYER_RYAN").size());
        assertEquals(1, manager.listAllPlayerOwnedVehicles().size());
        VehiclePersistence persistence = persistence();
        List<StoredVehicleMeta> stored = List.of(new StoredVehicleMeta("live", "Stale", "cart", "player_Ryan"),
                new StoredVehicleMeta("other", "Transferred", "cart", "player_Ryan"),
                new StoredVehicleMeta("offline", "Other cart", "cart", "player_Ryan"),
                new StoredVehicleMeta("OFFLINE", "Duplicate", "cart", "player_Ryan"));
        when(persistence.listByOwner("player_Ryan")).thenReturn(stored);
        when(persistence.listPlayerOwned()).thenReturn(stored);
        List<OwnedVehicleSummary> result = manager.listOwnedVehicles("player_Ryan");
        assertEquals(2, result.size()); assertEquals("Cart LIVE", result.getFirst().getName()); assertTrue(result.getFirst().isSpawned());
        assertFalse(result.get(1).isSpawned()); assertEquals(2, manager.listAllPlayerOwnedVehicles().size());
        Vehicle type = mock(Vehicle.class); loader.when(() -> VehicleLoader.getByString("cart")).thenReturn(type);
        when(persistence.countByOwner(eq("player_Ryan"), anySet())).thenReturn(Map.of("cart", 2, "unknown", 5));
        assertEquals(Map.of(type, 3), manager.getVehiclesByOwner("player_Ryan"));
        verify(persistence).countByOwner("player_Ryan", Set.of("live"));
    }

    @Test
    void offlineLocationsUseLivePendingThenStoredCoordinatesWithoutLoadingChunks() {
        assertTrue(manager.getOfflineLocation(null).isEmpty()); assertTrue(manager.getOfflineLocation(" ").isEmpty());
        assertTrue(manager.getOfflineLocation("missing").isEmpty());
        ActiveVehicle v = vehicle("live"); register(v); assertEquals(v.getLocation(), manager.getOfflineLocation("live").orElseThrow());
        Location pending = new Location(world, 10, 64, 20);
        spawning.when(() -> SpawnManager.findSpawnLocation("pending")).thenReturn(Optional.of(pending));
        assertSame(pending, manager.getOfflineLocation("pending").orElseThrow());
        VehiclePersistence persistence = persistence(); VehicleSnapshot snapshot = mock(VehicleSnapshot.class);
        when(persistence.findLive("stored")).thenReturn(Optional.of(snapshot));
        assertTrue(manager.getOfflineLocation("stored").isEmpty());
        when(snapshot.getWorld()).thenReturn("world"); assertTrue(manager.getOfflineLocation("stored").isEmpty());
        bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
        when(snapshot.getX()).thenReturn(12d); when(snapshot.getY()).thenReturn(65d); when(snapshot.getZ()).thenReturn(-3d); when(snapshot.getYaw()).thenReturn(45f);
        assertEquals(new Location(world, 12, 65, -3, 45, 0), manager.getOfflineLocation("stored").orElseThrow());
        verify(world, never()).getChunkAt(anyInt(), anyInt());
    }

    @Test
    void diagnosticDescriptionsHandleMissingAndInvalidEntities() {
        assertEquals("unknown vehicle", VehicleManager.describeVehicle(null));
        ActiveVehicle empty = mock(ActiveVehicle.class); assertEquals("unknown (no-uuid)", VehicleManager.describeVehicle(empty));
        assertEquals("unknown location", VehicleManager.describeLocation(null)); assertEquals("unknown location", VehicleManager.describeLocation(empty));
        ActiveVehicle v = vehicle("v"); assertEquals("cart 'Cart v' (v)", VehicleManager.describeVehicle(v));
        assertEquals("world 0 64 0", VehicleManager.describeLocation(v));
        when(v.getEntity().getLocation()).thenThrow(new IllegalStateException("unloaded")); assertEquals("unknown location", VehicleManager.describeLocation(v));
        when(v.getEntity().isDead()).thenReturn(true); assertEquals("unknown location", VehicleManager.describeLocation(v));
    }

    @Test
    void cleanupRemovesIdleVehiclesOnCleanupWorldsLikeAnAdminKill() throws Exception {
        Set<String> worlds = Cache.cleanupWorlds; long idle = Cache.cleanupIdleMillis;
        try {
            Cache.cleanupWorlds = new HashSet<>(Set.of("world")); Cache.cleanupIdleMillis = 60_000L;
            ActiveVehicle v = vehicle("v"); register(v);
            when(v.getSeatHandler().getPassengers()).thenReturn(new ArrayList<>());
            VehiclePersistence persistence = persistence();
            when(persistence.tombstone("v")).thenReturn(false);
            manager.start();
            timers.get(3).run(); // first sight: the idle clock starts
            verify(v, never()).remove(any(VehicleRemoveReason.class));
            assertEquals(1, manager.runCleanup(System.currentTimeMillis() + 120_000L));
            verify(v).remove(VehicleRemoveReason.ADMIN_KILL);
            verify(persistence).tombstone("v");
            String described = VehicleManager.describeVehicle(v) + " at " + VehicleManager.describeLocation(v);
            logger.verify(() -> VFLogger.log("Failed to tombstone " + described + " after cleanup"));
            logger.verify(() -> VFLogger.info("Cleanup removed " + described + " (empty for 1 minutes)"));
            // a later vehicle on its own clock; the tombstone succeeds this time (no failure line)
            when(persistence.tombstone("w")).thenReturn(true);
            manager.get().remove(v.getEntity());
            ActiveVehicle w = vehicle("w"); register(w);
            when(w.getSeatHandler().getPassengers()).thenReturn(new ArrayList<>());
            assertEquals(0, manager.runCleanup(0));
            assertEquals(1, manager.runCleanup(120_000L));
            verify(w).remove(VehicleRemoveReason.ADMIN_KILL);
        } finally {
            Cache.cleanupWorlds = worlds; Cache.cleanupIdleMillis = idle;
        }
    }

    @Test
    void timersRunIndependentTicksAndSkipUnavailablePersistence() throws Exception {
        ActiveVehicle v = vehicle("v"); register(v); Player player = player("Ryan");
        manager.start(); assertEquals(4, timers.size()); verify(manager.getSpawnManager()).start();
        timers.get(0).run(); timers.get(1).run(); timers.get(2).run();
        verify(v).tick(); verify(v).slowTick();
        doThrow(new IllegalStateException("broken tick")).when(v).tick();
        doThrow(new IllegalStateException("broken slow tick")).when(v).slowTick();
        manager.towSelect(player, v); when(v.getEntity().getLocation()).thenReturn(new Location(world, 100, 64, 0));
        assertDoesNotThrow(() -> timers.get(0).run()); assertDoesNotThrow(() -> timers.get(1).run());
        assertTrue(map("tow").isEmpty());
        VehiclePersistence persistence = persistence(); ActiveVehicle saved = vehicle("saved"); register(saved);
        when(persistence.checkpointAsync(anyCollection(), anyBoolean(), any())).thenAnswer(call -> {
            java.util.function.BiConsumer<ActiveVehicle, VehiclePersistResult> onFail = call.getArgument(2);
            for (ActiveVehicle each : call.<Collection<ActiveVehicle>>getArgument(0)) {
                if (each == v && onFail != null) onFail.accept(each, VehiclePersistResult.failed("full"));
            }
            return java.util.concurrent.CompletableFuture.completedFuture(null);
        });
        timers.get(2).run(); verify(persistence).checkpointAsync(anyCollection(), eq(true), any());
        verify(persistence, never()).saveLiveResult(any());
        String failed = "Failed to persist " + VehicleManager.describeVehicle(v) + " at " + VehicleManager.describeLocation(v) + " during checkpoint: full";
        logger.verify(() -> VFLogger.log(failed));
        logger.verify(() -> VFLogger.log(contains("'Cart saved'")), never());
        when(v.isDestroyed()).thenReturn(true); timers.get(2).run();
        verify(persistence).checkpointAsync(eq(List.of(saved)), eq(false), any());
        // The backup copy runs on the first checkpoint and then every BACKUP_EVERY_CHECKPOINTS.
        for (int i = 2; i < VehicleManager.BACKUP_EVERY_CHECKPOINTS; i++) timers.get(2).run();
        verify(persistence, times(1)).checkpointAsync(anyCollection(), eq(true), any());
        timers.get(2).run(); verify(persistence, times(2)).checkpointAsync(anyCollection(), eq(true), any());
        verify(persistence, times(VehicleManager.BACKUP_EVERY_CHECKPOINTS + 1)).checkpointAsync(anyCollection(), anyBoolean(), any());
        manager.reload(); verify(manager.getSpawnManager()).reload();
    }

    @Test
    void menuRefreshUpdatesOnlyMatchingLiveVehicleMenus() {
        ActiveVehicle v = vehicle("v"); register(v); Player player = player("Ryan");
        bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(player));
        Inventory top = mock(Inventory.class); when(player.getOpenInventory().getTopInventory()).thenReturn(top);
        manager.updateInventory();
        for (VFGUI type : List.of(VFGUI.SEAT_SELECTION, VFGUI.SKIN_SELECTION, VFGUI.REPAIR, VFGUI.OWNERSHIP)) {
            when(top.getHolder()).thenReturn(new VFInventoryHolder("v", type)); manager.updateInventory();
        }
        InventoryManager inv = inventories.constructed().getFirst();
        verify(inv).seatSelection(top, player, v, false); verify(inv).skinSelection(top, player, v, false);
        verify(inv).repairWindow(top, player, v, false, null);
        when(top.getHolder()).thenReturn(new VFInventoryHolder("missing", VFGUI.SEAT_SELECTION)); manager.updateInventory();
        when(player.getOpenInventory().getTopInventory()).thenReturn(null); manager.updateInventory();
    }

    @Test
    void seatMenusAndMountsRespectTicketsAndExistingRiders() {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan"); register(v);
        v.getOwnerData().setWhiteListed(true); v.getOwnerData().setOwner("player_Other");
        manager.seatInteract(player, v); verify(inventories.constructed().getFirst(), never()).seatSelection(any(), any(), any(), anyBoolean());
        v.getOwnerData().setTicketsEnabled(true); manager.seatInteract(player, v);
        Said.times(1, player, "You need a ticket to board this vehicle.");
        tickets.when(() -> VehicleTicketItems.inventoryHas(player, v.getOwnerData().getTicketId())).thenReturn(true);
        manager.seatInteract(player, v); verify(inventories.constructed().getFirst()).seatSelection(null, player, v, true);
        Seat seat = mock(Seat.class); when(seat.getType()).thenReturn(SeatType.PASSENGER); when(seat.getBone()).thenReturn("passenger");
        when(v.getSeatHandler().getSeat("passenger")).thenReturn(seat);
        when(v.addPassenger(player, seat)).thenReturn(MountResult.MOUNTED);
        manager.mount(player, "missing", v); manager.mount(player, "passenger", v); verify(v).addPassenger(player, seat);
        manager.seatInteract(player, v); verify(inventories.constructed().getFirst(), times(1)).seatSelection(null, player, v, true);
    }

    @Test
    void aTicketPastTheWhitelistOnlyOpensPassengerSeatsAndRefusalsSayWhy() {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan"); register(v);
        v.getOwnerData().setWhiteListed(true); v.getOwnerData().setOwner("player_Other");
        Seat captain = mock(Seat.class); when(captain.getType()).thenReturn(SeatType.CAPTAIN);
        Seat passenger = mock(Seat.class); when(passenger.getType()).thenReturn(SeatType.PASSENGER);
        when(v.getSeatHandler().getSeat("captain")).thenReturn(captain);
        when(v.getSeatHandler().getSeat("passenger")).thenReturn(passenger);
        when(v.addPassenger(eq(player), any(Seat.class))).thenReturn(MountResult.MOUNTED);
        manager.mount(player, "passenger", v);
        Said.times(1, player, Texts.word(VehicleManager.NOT_ALLOWED_ABOARD));
        v.getOwnerData().setTicketsEnabled(true);
        manager.mount(player, "passenger", v);
        Said.times(1, player, Texts.word(VehicleManager.TICKET_NEEDED));
        tickets.when(() -> VehicleTicketItems.inventoryHas(player, v.getOwnerData().getTicketId())).thenReturn(true);
        manager.mount(player, "captain", v);
        Said.times(1, player, Texts.word(VehicleManager.TICKET_PASSENGER_ONLY));
        verify(v, never()).addPassenger(player, captain);
        manager.mount(player, "passenger", v);
        verify(v).addPassenger(player, passenger);
        v.getOwnerData().addToWhiteList("player_Ryan");
        manager.mount(player, "captain", v);
        verify(v).addPassenger(player, captain);
    }

    @Test
    void aPendingTakeoverConsumesTheNextVehicleClickThroughTheOwnershipEvents() {
        Player player = player("Ryan"); when(player.hasPermission("vf.admin")).thenReturn(true);
        ActiveVehicle v = vehicle("v"); register(v); v.getOwnerData().setOwner("player_Other");
        when(persistence().saveLive(v)).thenReturn(true);
        manager.startTakeover(player, "Bren"); Said.times(1, player, Texts.word("staff.takeover.names-mode"));
        manager.startTakeover(player);
        PlayerInteractEntityEvent event = interact(player, v.getEntity());
        manager.vehicleInteract(event);
        assertTrue(event.isCancelled()); assertEquals("player_Ryan", v.getOwnerData().getOwner());
        verify(plugins).callEvent(isA(VehicleOwnershipChangeEvent.class));
        verify(plugins, never()).callEvent(isA(VehiclePreInteractEvent.class));
    }

    @Test
    void interactionCancellationAndDeckMappingPrecedeOwnershipAndActions() {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("v"); register(v);
        Entity orphan = mock(Entity.class); decks.when(() -> DeckBody.isPart(orphan)).thenReturn(true);
        PlayerInteractEntityEvent event = interact(player, orphan); manager.vehicleInteract(event); assertTrue(event.isCancelled());
        Entity deck = mock(Entity.class); decks.when(() -> DeckBody.owner(deck)).thenReturn(v);
        doAnswer(call -> { if (call.getArgument(0) instanceof VehiclePreInteractEvent pre) pre.setCancelled(true); return null; }).when(plugins).callEvent(any(Event.class));
        event = interact(player, deck); manager.vehicleInteract(event); assertTrue(event.isCancelled()); assertEquals("none", v.getOwnerData().getOwner());
        Entity passenger = mock(Entity.class); when(v.isPassenger(passenger, true)).thenReturn(true);
        event = interact(player, passenger); manager.vehicleInteract(event); assertTrue(event.isCancelled());
    }

    @Test
    void interactionClaimsOwnershipAndRoutesToolsFuelSkinNamingAndSeatMenus() throws Exception {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("v"); register(v);
        when(v.getComponent(Component.HARNESS)).thenReturn(null);
        when(persistence().saveLive(v)).thenReturn(true);
        manager.vehicleInteract(interact(player, v.getEntity()));
        assertEquals("player_Ryan", v.getOwnerData().getOwner());
        verify(inventories.constructed().getFirst()).seatSelection(null, player, v, true);
        map("cooldown").clear();
        when(items.getChecker().checkItemWithPath(any(), eq(Cache.repairItem))).thenReturn(true);
        manager.vehicleInteract(interact(player, v.getEntity())); verify(manager.getRepairManager()).repair(player, v);
        when(items.getChecker().checkItemWithPath(any(), eq(Cache.repairItem))).thenReturn(false);
        map("cooldown").clear(); ItemStack nameTag = item(Material.NAME_TAG, null); when(player.getInventory().getItemInMainHand()).thenReturn(nameTag);
        manager.vehicleInteract(interact(player, v.getEntity()));
        AsyncPlayerChatEvent chat = new AsyncPlayerChatEvent(true, player, "Express_Cart", new HashSet<>());
        manager.getOwnershipManager().chat(chat); assertTrue(chat.isCancelled()); scheduled.removeLast().run(); verify(v).setName("Express Cart");
        map("cooldown").clear(); when(items.getChecker().checkItemWithPath(any(), eq(Cache.destroyItem))).thenReturn(true);
        manager.vehicleInteract(interact(player, v.getEntity())); verify(v).remove(VehicleRemoveReason.PLAYER_DESTROY);
    }

    @Test
    void seatSelectionMountsEjectsAndEstablishesEntitySeatSelection() throws Exception {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan"), rider = player("Rider"); register(v);
        v.getOwnerData().setOwner("player_Ryan"); manager.seatInteract(player, v);
        Seat seat = mock(Seat.class); when(seat.getBone()).thenReturn("seat"); when(seat.getType()).thenReturn(SeatType.PASSENGER);
        when(v.getSeat("seat")).thenReturn(seat); when(v.addPassenger(player, seat)).thenReturn(MountResult.MOUNTED);
        InventoryClickEvent event = click(player, v, VFGUI.SEAT_SELECTION, 0, item(Material.GREEN_CONCRETE, "seat"));
        manager.seatSelect(event); verify(v).addPassenger(player, seat);
        doReturn(item(Material.YELLOW_CONCRETE, "seat")).when(event).getCurrentItem(); when(seat.getEntity()).thenReturn(rider);
        manager.seatSelect(event); verify(v).dismountPassenger(rider, false);
        assertFalse(map("ejectCooldown").isEmpty());
        when(v.getSeatHandler().getSeat("seat")).thenReturn(seat); manager.mount(rider, "seat", v); verify(v, never()).addPassenger(rider, seat);
        doReturn(item(Material.CYAN_CONCRETE, "seat")).when(event).getCurrentItem(); when(seat.getType()).thenReturn(SeatType.ENTITY);
        manager.seatSelect(event); assertTrue(picking(player)); Said.times(1, player, "Right-click a creature within 60 seconds to seat it here. Type cancel in chat to stop.");
        Entity cow = mock(Entity.class); when(cow.getType()).thenReturn(EntityType.COW); when(v.getEntitySeatWhitelist()).thenReturn(List.of("v.cow"));
        when(v.addPassenger(cow, seat)).thenReturn(MountResult.MOUNTED);
        manager.vehicleInteract(interact(player, cow)); verify(v).addPassenger(cow, seat);
        doReturn(item(Material.GRAY_CONCRETE, "seat")).when(event).getCurrentItem(); when(seat.isOccupied()).thenReturn(true); when(seat.getEntity()).thenReturn(cow);
        manager.seatSelect(event); verify(v).dismountPassenger(cow, false); verify(cow).teleport(player.getLocation());
        when(event.getSlot()).thenReturn(25); manager.seatSelect(event); verify(ownership.constructed().getFirst()).ownershipGui(null, player, v, true);
        when(event.getSlot()).thenReturn(26); manager.seatSelect(event); verify(v).dismountPassenger(player, false);
    }

    @Test
    void vehicleInfoInTheSeatMenuIsNotASeat() {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan"); register(v);
        v.getOwnerData().setOwner("player_Ryan"); manager.seatInteract(player, v); clearInvocations(player);
        InventoryClickEvent event = click(player, v, VFGUI.SEAT_SELECTION, 24, item(Material.COAL, null));
        manager.seatSelect(event);
        verify(event).setCancelled(true); Said.total(0, player); verify(player, never()).closeInventory();
        verify(v, never()).addPassenger(any(), any()); verify(v, never()).dismountPassenger(any(), anyBoolean());
        verify(ownership.constructed().getFirst(), never()).ownershipGui(any(), any(), any(), anyBoolean());
    }

    @Test
    void skinSelectionValidatesModelAndRefreshesOnSuccessfulChange() {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan"); manager.skinInteract(player, v);
        when(v.getSkinHandler().getCurrentSkin().getId()).thenReturn("red");
        InventoryClickEvent event = click(player, v, VFGUI.SKIN_SELECTION, 0, item(Material.YELLOW_CONCRETE, "red"));
        manager.skinSelect(event); Said.times(1, player, "Already using this skin");
        // Icon menus show every skin as the same item, so the current skin is found by its id.
        doReturn(item(Material.COAL, "RED")).when(event).getCurrentItem();
        manager.skinSelect(event); Said.times(2, player, "Already using this skin");
        doReturn(item(Material.COAL, null)).when(event).getCurrentItem();
        manager.skinSelect(event); Said.times(1, player, "That skin is not available.");
        doReturn(item(Material.GREEN_CONCRETE, "blue")).when(event).getCurrentItem();
        net.tfminecraft.vehicleframework.vehicles.handlers.skins.VehicleSkin blue = mock(net.tfminecraft.vehicleframework.vehicles.handlers.skins.VehicleSkin.class);
        when(v.getSkinHandler().getSkins()).thenReturn(new HashMap<>(Map.of("blue", blue)));
        try (MockedStatic<SkinHandler> skins = mockStatic(SkinHandler.class)) {
            manager.skinSelect(event); Said.times(2, player, "That skin is not available.");
            skins.when(() -> SkinHandler.isModelAvailable(any(net.tfminecraft.vehicleframework.vehicles.handlers.skins.VehicleSkin.class))).thenReturn(true);
            // Someone else's website skin: painting rights alone are not enough.
            manager.skinSelect(event); Said.times(1, player, Texts.word(VehicleManager.NOT_YOUR_SKIN)); verify(v, never()).changeSkin(anyString());
            when(blue.mayUse(player)).thenReturn(true);
            manager.skinSelect(event); Said.times(1, player, "Could not change skin.");
            when(v.changeSkin("blue")).thenReturn(true); manager.skinSelect(event);
            verify(inventories.constructed().getFirst()).skinSelection(player.getOpenInventory().getTopInventory(), player, v, false);
        }
    }

    @Test
    void paintNeedsTheSameAccessAsTheCaptainSeat() {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan");
        v.getOwnerData().setWhiteListed(true); v.getOwnerData().setOwner("player_Other");
        v.getOwnerData().setTicketsEnabled(true);
        tickets.when(() -> VehicleTicketItems.inventoryHas(any(), any())).thenReturn(true);
        manager.skinInteract(player, v);
        Said.times(1, player, Texts.word(VehicleManager.NOT_ALLOWED_PAINT));
        verify(inventories.constructed().getFirst(), never()).skinSelection(any(), any(), any(), anyBoolean());
        v.getOwnerData().addToWhiteList("player_Ryan"); manager.skinInteract(player, v);
        verify(inventories.constructed().getFirst()).skinSelection(null, player, v, true);
        // Access gone since the menu opened: the click changes nothing.
        v.getOwnerData().removeFromWhiteList("player_Ryan");
        manager.skinSelect(click(player, v, VFGUI.SKIN_SELECTION, 0, item(Material.GREEN_CONCRETE, "blue")));
        Said.times(2, player, Texts.word(VehicleManager.NOT_ALLOWED_PAINT));
        verify(v, never()).changeSkin(anyString());
        // With the whitelist off anyone may paint, as anyone may board.
        v.getOwnerData().setWhiteListed(false); manager.skinInteract(player, v);
        verify(inventories.constructed().getFirst(), times(2)).skinSelection(null, player, v, true);
    }

    @ParameterizedTest
    @EnumSource(value = InventoryAction.class, names = {"PLACE_ALL", "PLACE_ONE", "PLACE_SOME", "SWAP_WITH_CURSOR", "MOVE_TO_OTHER_INVENTORY", "HOTBAR_SWAP", "HOTBAR_MOVE_AND_READD"})
    void containerRejectsEveryIncomingTransferOfDisallowedItems(InventoryAction action) {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan"); when(v.hasContainers()).thenReturn(true);
        Container container = mock(Container.class); when(v.getContainerHandler().get("v")).thenReturn(container);
        ItemStack incoming = item(Material.STONE, null);
        InventoryClickEvent event = click(player, v, VFGUI.CONTAINER, 0, incoming);
        when(event.getAction()).thenReturn(action); when(event.getCursor()).thenReturn(incoming);
        if (action == InventoryAction.MOVE_TO_OTHER_INVENTORY) { Inventory inventory = player.getInventory(); when(event.getClickedInventory()).thenReturn(inventory); }
        when(event.getHotbarButton()).thenReturn(2); when(player.getInventory().getItem(2)).thenReturn(incoming);
        manager.containerClick(event); verify(event).setCancelled(true);
        when(container.allows(incoming)).thenReturn(true); clearInvocations(event); manager.containerClick(event); verify(event, never()).setCancelled(anyBoolean());
    }

    @Test
    void containerDragsCheckTopSlotsAndCloseSanitizesSavedContents() {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan"); when(v.hasContainers()).thenReturn(true);
        Container container = mock(Container.class); when(v.getContainerHandler().get("v")).thenReturn(container);
        Inventory top = mock(Inventory.class); when(top.getSize()).thenReturn(27); when(top.getHolder()).thenReturn(new VFInventoryHolder("v", VFGUI.CONTAINER, v));
        InventoryDragEvent drag = mock(InventoryDragEvent.class, RETURNS_DEEP_STUBS);
        when(drag.getView().getTopInventory()).thenReturn(top); when(drag.getWhoClicked()).thenReturn(player);
        when(drag.getRawSlots()).thenReturn(Set.of(30)); manager.containerDrag(drag); verify(drag, never()).setCancelled(anyBoolean());
        when(drag.getRawSlots()).thenReturn(Set.of(1, 30)); manager.containerDrag(drag); verify(drag).setCancelled(true);
        InventoryCloseEvent close = mock(InventoryCloseEvent.class, RETURNS_DEEP_STUBS);
        when(close.getView().getTopInventory()).thenReturn(top); when(close.getPlayer()).thenReturn(player);
        manager.saveContainer(close); verify(container).stripDisallowed(top, player); verify(container).close(top);
        manager.closeInv(close);
    }

    @Test
    void harnessSuffocationCreativePassengersAndVehicleDamageHaveSeparateRules() {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("v"); register(v);
        EntityDamageEvent damage = mock(EntityDamageEvent.class); when(damage.getEntity()).thenReturn(player); when(damage.getCause()).thenReturn(DamageCause.SUFFOCATION);
        seated(player); when(v.isPassenger(player, SeatType.HARNESS)).thenReturn(true); manager.damagePassenger(damage); verify(damage).setCancelled(true);
        VFEntityDamageEvent direct = new VFEntityDamageEvent(v.getEntity(), null, "FIRE", 12); manager.damageVehicle(direct); assertTrue(direct.isCancelled()); verify(v).damage("FIRE", 12);
        when(player.getGameMode()).thenReturn(GameMode.CREATIVE);
        VFEntityDamageEvent passenger = new VFEntityDamageEvent(player, null, "FIRE", 12); manager.damageVehicle(passenger); assertTrue(passenger.isCancelled());
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL); when(v.isPassenger(player, false)).thenReturn(true);
        passenger = new VFEntityDamageEvent(player, null, "FIRE", 12); manager.damageVehicle(passenger); assertEquals(6, passenger.getDamage());
        manager.setDamaged(player, true); clearInvocations(damage); manager.damagePassenger(damage); verify(damage, never()).setCancelled(anyBoolean()); manager.setDamaged(player, false);
    }

    @Test
    void mountedMeleeCannotDamageTheRidersVehicleOrItsModelParts() {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("v"); register(v); mount(player, v);
        EntityDamageByEntityEvent event = mock(EntityDamageByEntityEvent.class);
        Entity chassis = v.getEntity();
        when(event.getDamager()).thenReturn(player); when(event.getEntity()).thenReturn(chassis); when(event.getCause()).thenReturn(DamageCause.ENTITY_ATTACK);
        manager.damagePassenger(event); verify(event).setCancelled(true); verify(v).key(player, Keybind.LEFT_CLICK);
        assertTrue(VehicleManager.isPassengerMeleeOnOwnVehicle(event, manager.get()));
        Entity part = mock(Entity.class); when(event.getEntity()).thenReturn(part);
        try (MockedStatic<ModelEngineAPI> models = mockStatic(ModelEngineAPI.class)) {
            ModeledEntity modeled = mock(ModeledEntity.class);
            models.when(() -> ModelEngineAPI.getModeledEntity(part)).thenReturn(modeled); models.when(() -> ModelEngineAPI.getModeledEntity(v.getEntity())).thenReturn(modeled);
            clearInvocations(event); manager.damagePassenger(event); verify(event).setCancelled(true);
        }
        when(event.getCause()).thenReturn(DamageCause.PROJECTILE); assertFalse(VehicleManager.isPassengerMeleeOnOwnVehicle(event, manager.get()));
        assertFalse(VehicleManager.isPassengerMeleeOnOwnVehicle(mock(EntityDamageEvent.class), manager.get()));
    }

    @Test
    void damageBridgePublishesCustomEventAndDamagesOnlyUncancelledLivingEntities() {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("v"); register(v);
        seated(player); when(v.isPassenger(player, true)).thenReturn(true);
        EntityDamageEvent event = mock(EntityDamageEvent.class); when(event.getEntity()).thenReturn(player); when(event.getCause()).thenReturn(DamageCause.FIRE); when(event.getDamage()).thenReturn(8d);
        Player igniter = player("Ann"); org.bukkit.damage.DamageSource source = mock(org.bukkit.damage.DamageSource.class);
        when(source.getCausingEntity()).thenReturn(igniter); when(event.getDamageSource()).thenReturn(source);
        try (MockedStatic<Damager> damager = mockStatic(Damager.class)) {
            manager.damagePassenger(event); verify(event).setCancelled(true); damager.verify(() -> Damager.damage(player, 8));
        }
        verify(plugins).callEvent(argThat(e -> e instanceof VFEntityDamageEvent d && d.getDamager() == igniter && d.getDamage() == 8));
    }

    @Test
    void redirectedDamageNamesTheHitterOrTheProjectileShooter() {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("v"); register(v);
        seated(player); when(v.isPassenger(player, true)).thenReturn(true);
        Player attacker = player("Ann");
        Arrow arrow = mock(Arrow.class); when(arrow.getShooter()).thenReturn(attacker);
        Arrow dispensed = mock(Arrow.class);
        List<Entity> damagers = new ArrayList<>();
        doAnswer(c -> { if (c.getArgument(0) instanceof VFEntityDamageEvent d) damagers.add(d.getDamager()); return null; })
            .when(plugins).callEvent(any(Event.class));
        try (MockedStatic<Damager> damager = mockStatic(Damager.class)) {
            manager.damagePassenger(hitBy(player, attacker, DamageCause.ENTITY_ATTACK));
            manager.damagePassenger(hitBy(player, arrow, DamageCause.PROJECTILE));
            manager.damagePassenger(hitBy(player, dispensed, DamageCause.PROJECTILE));
            damager.verify(() -> Damager.damage(player, 6), times(3));
        }
        assertEquals(List.of(attacker, attacker, dispensed), damagers);
    }

    /** Puts the entity in a seat, as mounting does; the vehicles' passenger answers are stubbed. */
    private static void seated(Entity entity) {
        new Seat(SeatType.PASSENGER, "seat").mount(entity);
    }

    @Test
    void damageToAnEntityInNoSeatSkipsBothPassengerSearches() {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("v"); register(v);
        // Stubbed answers that no real seat backs: no seat holds this entity, so neither search runs.
        when(v.isPassenger(player, SeatType.HARNESS)).thenReturn(true); when(v.isPassenger(player, true)).thenReturn(true);
        EntityDamageEvent damage = mock(EntityDamageEvent.class); when(damage.getEntity()).thenReturn(player); when(damage.getCause()).thenReturn(DamageCause.SUFFOCATION);
        manager.damagePassenger(damage);
        verify(v, never()).isPassenger(any(Entity.class), any(SeatType.class)); verify(v, never()).isPassenger(any(Entity.class), anyBoolean());
        verify(damage, never()).setCancelled(anyBoolean()); verify(plugins, never()).callEvent(any(VFEntityDamageEvent.class));
        // A vehicle's own entity holds no seat and still gets the damage bridge.
        Entity chassis = v.getEntity();
        EntityDamageEvent hull = mock(EntityDamageEvent.class); when(hull.getEntity()).thenReturn(chassis); when(hull.getCause()).thenReturn(DamageCause.FIRE);
        when(hull.getDamageSource()).thenReturn(mock(org.bukkit.damage.DamageSource.class));
        try (MockedStatic<Damager> damager = mockStatic(Damager.class)) { manager.damagePassenger(hull); }
        verify(plugins).callEvent(any(VFEntityDamageEvent.class));
        // Once seated, the harness rule applies as before.
        seated(player); manager.damagePassenger(damage); verify(damage).setCancelled(true);
    }

    private EntityDamageByEntityEvent hitBy(Entity victim, Entity damager, DamageCause cause) {
        EntityDamageByEntityEvent event = mock(EntityDamageByEntityEvent.class);
        when(event.getEntity()).thenReturn(victim); when(event.getDamager()).thenReturn(damager);
        when(event.getCause()).thenReturn(cause); when(event.getDamage()).thenReturn(6d);
        return event;
    }

    @Test
    void quitAndDeathDismountRiders() {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("v"); register(v); when(v.isPassenger(player, false)).thenReturn(true);
        PlayerQuitEvent quit = mock(PlayerQuitEvent.class); when(quit.getPlayer()).thenReturn(player);
        manager.playerLeave(quit); verify(v).dismountPassenger(player, false);
        PlayerDeathEvent death = mock(PlayerDeathEvent.class); when(death.getEntity()).thenReturn(player);
        manager.passengerDeath(death); verify(v, times(2)).dismountPassenger(player, false);
    }

    @Test
    void aStoppingPluginFreesTheSeatsOfPlayersInTheAirOnly() {
        Player pilot = player("Pilot"), driver = player("Driver"); Horse horse = mock(Horse.class);
        ActiveVehicle plane = vehicle("plane"), car = vehicle("car"), bare = vehicle("bare"); register(plane); register(car); register(bare);
        when(plane.isAirborne()).thenReturn(true); when(bare.isAirborne()).thenReturn(true); when(bare.getSeatHandler()).thenReturn(null);
        when(plane.getSeatHandler().getPassengers()).thenReturn(List.of(pilot, horse)); when(plane.getSeatHandler().isCaptain(pilot)).thenReturn(true);
        when(car.getSeatHandler().getPassengers()).thenReturn(List.of(driver)); when(plane.getSeat(pilot)).thenReturn(null);
        assertNotNull(manager.getSeatReturn()); manager.leaveAirborne();
        InOrder order = inOrder(plane); order.verify(plane).stabilizeOnPilotDisconnect(); order.verify(plane).dismountPassenger(pilot, false);
        verify(plane, never()).dismountPassenger(horse, false); verify(car, never()).dismountPassenger(any(), anyBoolean());
    }

    @Test
    void aReturningPlayerOnlyGetsAFreeSeatTheyMayTake() {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("v"); register(v); Location ship = v.getEntity().getLocation();
        Seat seat = mock(Seat.class); when(seat.getBone()).thenReturn("captain"); when(seat.getType()).thenReturn(SeatType.CAPTAIN);
        when(v.getSeat("captain")).thenReturn(null); assertEquals(MountResult.UNAVAILABLE, manager.seatAgain(player, v, "captain"));
        when(v.getSeat("captain")).thenReturn(seat); when(seat.isOccupied()).thenReturn(true);
        assertEquals(MountResult.UNAVAILABLE, manager.seatAgain(player, v, "captain"));
        when(seat.isOccupied()).thenReturn(false); OwnerData owned = new OwnerData(); owned.setOwner("Someone"); owned.setWhiteListed(true);
        when(v.getOwnerData()).thenReturn(owned); assertEquals(MountResult.UNAVAILABLE, manager.seatAgain(player, v, "captain"));
        Said.times(1, player, "The owner has not allowed you aboard this vehicle."); verify(player, never()).teleport(any(Location.class));
        when(v.getOwnerData()).thenReturn(new OwnerData()); when(player.teleport(ship)).thenReturn(false, true);
        assertEquals(MountResult.UNAVAILABLE, manager.seatAgain(player, v, "captain"));
        when(v.addPassenger(player, seat)).thenReturn(MountResult.REJECTED, MountResult.MOUNTED);
        Location ground = new Location(world, 5, 40, 5); when(player.getLocation()).thenReturn(ground);
        assertEquals(MountResult.REJECTED, manager.seatAgain(player, v, "captain")); verify(player, never()).setFallDistance(0);
        verify(player).teleport(ground);
        assertEquals(MountResult.MOUNTED, manager.seatAgain(player, v, "captain")); verify(player).setFallDistance(0); verify(player, times(1)).teleport(ground);
        assertTrue(manager.getActiveRiders().contains(player));
    }

    @Test
    void rejectedMountRecoveryDeduplicatesAndReleasesItsReservationWhenVehicleDisappears() {
        Player player = player("Ryan"); ActiveVehicle v = vehicle("v");
        manager.recoverRejectedMount(null, player, "seat", player);
        manager.recoverRejectedMount(v, player, "seat", player);
        manager.recoverRejectedMount(v, player, "seat", player); assertEquals(1, scheduled.size());
        bukkit.when(() -> Bukkit.getPlayer(player.getUniqueId())).thenReturn(player);
        scheduled.removeFirst().run();
        manager.recoverRejectedMount(v, player, "seat", player); assertEquals(1, scheduled.size());
        when(v.isDestroyed()).thenReturn(true); manager.recoverRejectedMount(v, player, "seat", player); assertEquals(1, scheduled.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"unload-failed", "storage-closed", "missing-save", "unknown-type", "spawn-failed", "missing-seat", "missing-rider", "mounted-elsewhere", "player", "rejected-player", "server-denied", "animal", "rejected-animal"})
    void rejectedMountReloadEitherRetriesTheSavedSeatOrReportsWhyItCannot(String outcome) {
        Player player = player("Ryan"); ActiveVehicle old = vehicle("v"), fresh = vehicle("v"); register(old);
        VehiclePersistence persistence = persistence();
        when(persistence.saveLiveResult(old)).thenReturn(outcome.equals("unload-failed") ? VehiclePersistResult.failed("locked") : VehiclePersistResult.saved());
        doAnswer(call -> { manager.unregister(old.getEntity()); return null; }).when(old).remove(VehicleRemoveReason.UNLOAD);
        IncompleteVehicle saved = mock(IncompleteVehicle.class); when(saved.getId()).thenReturn("cart");
        when(persistence.loadIncomplete("v")).thenReturn(outcome.equals("missing-save") ? Optional.empty() : Optional.of(saved));
        Vehicle type = mock(Vehicle.class);
        loader.when(() -> VehicleLoader.getByString("cart")).thenReturn(outcome.equals("unknown-type") ? null : type);
        when(spawners.constructed().getFirst().spawn(any(), eq(type), eq(manager), eq(saved)))
                .thenReturn(outcome.equals("spawn-failed") ? null : fresh);
        Seat seat = mock(Seat.class); when(seat.getBone()).thenReturn("seat");
        when(fresh.getSeat("seat")).thenReturn(outcome.equals("missing-seat") ? null : seat);
        Entity rider = outcome.contains("animal") ? mock(Entity.class) : player;
        UUID riderId = UUID.randomUUID(); when(rider.getUniqueId()).thenReturn(riderId); when(rider.isValid()).thenReturn(true);
        bukkit.when(() -> Bukkit.getEntity(riderId)).thenReturn(outcome.equals("missing-rider") ? null : rider);
        UUID notifyId = player.getUniqueId(); bukkit.when(() -> Bukkit.getPlayer(notifyId)).thenReturn(player);
        when(fresh.addPassenger(rider, seat)).thenReturn(outcome.startsWith("rejected-") ? MountResult.REJECTED : MountResult.MOUNTED);
        if (outcome.equals("storage-closed")) storage.when(VehiclePersistence::current).thenReturn(persistence, (VehiclePersistence) null);
        if (outcome.equals("server-denied")) fresh.getOwnerData().setOwner("server");
        if (outcome.equals("mounted-elsewhere")) manager.markActiveRider(player, vehicle("other"));
        manager.recoverRejectedMount(old, rider, "seat", player);
        assertEquals(1, scheduled.size()); scheduled.removeFirst().run();
        if (outcome.equals("mounted-elsewhere")) {
            verify(old, never()).remove(any(VehicleRemoveReason.class));
        } else if (outcome.equals("server-denied")) {
            verify(fresh, never()).addPassenger(any(), any());
            Said.times(1, player, "This is a server vehicle.");
        } else if (Set.of("player", "rejected-player", "animal", "rejected-animal").contains(outcome)) {
            verify(fresh).addPassenger(rider, seat);
            assertSame(fresh, manager.get(fresh.getEntity()));
        } else if (outcome.equals("unload-failed")) {
            verify(old, never()).remove(any(VehicleRemoveReason.class));
        } else {
            verify(old).remove(VehicleRemoveReason.UNLOAD);
        }
        assertTrue(scheduled.isEmpty(), "A rejected retry must not schedule an unbounded reload loop");
    }

    @ParameterizedTest
    @ValueSource(strings = {"destroyed", "forbidden", "missing-seat", "occupied", "rejected", "unavailable", "mythic-absent"})
    void pendingEntitySeatSelectionChecksAvailabilityBeforeMounting(String outcome) throws Exception {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan"); Entity animal = mock(Entity.class);
        when(animal.getType()).thenReturn(EntityType.COW);
        when(v.getEntitySeatWhitelist()).thenReturn(outcome.equals("mythic-absent") ? List.of("mm.pet") : List.of("v.cow"));
        if (outcome.equals("forbidden")) when(v.getEntitySeatWhitelist()).thenReturn(List.of("v.pig"));
        when(v.isDestroyed()).thenReturn(outcome.equals("destroyed"));
        Seat seat = mock(Seat.class); when(seat.getBone()).thenReturn("seat"); when(seat.isOccupied()).thenReturn(outcome.equals("occupied"));
        when(v.getSeat("seat")).thenReturn(outcome.equals("missing-seat") ? null : seat);
        when(v.addPassenger(animal, seat)).thenReturn(outcome.equals("rejected") ? MountResult.REJECTED : MountResult.UNAVAILABLE);
        manager.getOwnershipManager().getPending().startSeat(player, v, "seat");
        PlayerInteractEntityEvent event = interact(player, animal);
        manager.vehicleInteract(event); assertTrue(event.isCancelled());
        assertFalse(picking(player));
        if (Set.of("rejected", "unavailable").contains(outcome)) verify(v).addPassenger(animal, seat);
        else verify(v, never()).addPassenger(any(), any());
    }

    @Test
    void interactionHonorsCancelledOwnershipCooldownAndItemIntegrations() throws Exception {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan"); register(v);
        doAnswer(call -> { if (call.getArgument(0) instanceof VehicleOwnershipChangeEvent claim) claim.setCancelled(true); return null; }).when(plugins).callEvent(any(Event.class));
        manager.vehicleInteract(interact(player, v.getEntity())); assertEquals("none", v.getOwnerData().getOwner());
        map("cooldown").put(player, Long.MAX_VALUE);
        manager.vehicleInteract(interact(player, v.getEntity())); verify(plugins, times(1)).callEvent(isA(VehicleOwnershipChangeEvent.class));
        map("cooldown").clear(); tapeInteractions.when(() -> TrainTapeInteract.handle(player, v)).thenReturn(true);
        PlayerInteractEntityEvent event = interact(player, v.getEntity()); manager.vehicleInteract(event); assertTrue(event.isCancelled());
        map("cooldown").clear(); tapeInteractions.when(() -> TrainTapeInteract.handle(player, v)).thenReturn(false);
        ticketInteractions.when(() -> VehicleTicketInteract.handle(player, v)).thenReturn(true);
        event = interact(player, v.getEntity()); manager.vehicleInteract(event); assertTrue(event.isCancelled());
        map("cooldown").clear(); ticketInteractions.when(() -> VehicleTicketInteract.handle(player, v)).thenReturn(false);
        when(v.hasContainers()).thenReturn(true); when(v.getContainerHandler().open(player)).thenReturn(true);
        manager.vehicleInteract(interact(player, v.getEntity())); verify(v.getContainerHandler()).open(player);
        map("cooldown").clear(); when(v.hasContainers()).thenReturn(false);
        when(v.usesFuel()).thenReturn(true); when(items.getChecker().getAsStringPath(any())).thenReturn("fuel");
        try (MockedStatic<FuelLoader> fuel = mockStatic(FuelLoader.class)) {
            fuel.when(() -> FuelLoader.itemIsFuel("fuel")).thenReturn(true);
            manager.vehicleInteract(interact(player, v.getEntity())); verify(v).refuel(player, "fuel");
        }
    }

    @Test
    void theHoldButtonOpensAnOutsideHoldForThoseAllowedAboard() throws Exception {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan"); register(v);
        v.getOwnerData().setOwner("player_Ryan"); manager.seatInteract(player, v);
        Container hold = mock(Container.class);
        when(v.hasContainers()).thenReturn(true); when(v.getContainerHandler().outside()).thenReturn(hold);
        manager.seatSelect(click(player, v, VFGUI.SEAT_SELECTION, InventoryManager.HOLD_SLOT, item(Material.CHEST, null)));
        verify(hold).open(v, player);
        // Access gone since the menu opened, or a seat in that slot: nothing opens.
        v.getOwnerData().setOwner("player_Other");
        manager.seatSelect(click(player, v, VFGUI.SEAT_SELECTION, InventoryManager.HOLD_SLOT, item(Material.CHEST, null)));
        manager.seatSelect(click(player, v, VFGUI.SEAT_SELECTION, InventoryManager.HOLD_SLOT, item(Material.GREEN_CONCRETE, null)));
        verify(hold, times(1)).open(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"select", "attach", "train-attach", "cannot-tow", "detach", "attachable-train", "not-towable"})
    void sneakingInteractionRoutesTowSelectionAttachmentAndDetachment(String outcome) {
        ActiveVehicle v = vehicle("v"), selected = vehicle("selected"); Player player = player("Ryan"); register(v);
        when(player.isSneaking()).thenReturn(true);
        when(v.isTowable()).thenReturn(outcome.equals("select"));
        when(v.hasTowHandler()).thenReturn(Set.of("attach", "detach").contains(outcome));
        when(v.getTowHandler().isOccupied()).thenReturn(outcome.equals("detach"));
        when(v.getTowHandler().getTowLocation()).thenReturn(new Location(world, 0, 64, 0));
        when(v.isTrain()).thenReturn(Set.of("train-attach", "attachable-train").contains(outcome));
        when(v.getTrainHandler().isAttachable()).thenReturn(true);
        when(selected.getTrainHandler().attach(player, v)).thenReturn(true);
        if (Set.of("attach", "train-attach", "cannot-tow").contains(outcome)) manager.towSelect(player, selected);
        manager.vehicleInteract(interact(player, v.getEntity()));
        switch (outcome) {
            case "select", "attachable-train" -> Said.times(1, player, "Selected Cart v");
            case "attach" -> verify(v.getTowHandler()).attach(selected);
            case "train-attach" -> verify(selected.getTrainHandler()).attach(player, v);
            case "cannot-tow" -> Said.times(1, player, "This vehicle cannot tow anything");
            case "detach" -> verify(v.getTowHandler()).unattach();
            case "not-towable" -> Said.times(1, player, "This vehicle cannot be towed");
        }
    }

    @Test
    void interactionHandlesLeashedAnimalsLeadDismountSkinAndExistingSeat() throws Exception {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan"); register(v);
        Harness harness = mock(Harness.class); when(v.getComponent(Component.HARNESS)).thenReturn(harness);
        Horse horse = mock(Horse.class); when(horse.isLeashed()).thenReturn(true); when(horse.getLeashHolder()).thenReturn(player);
        when(player.getNearbyEntities(10, 10, 10)).thenReturn(List.of(mock(Entity.class), horse));
        manager.vehicleInteract(interact(player, v.getEntity())); verify(harness).mount(player, horse);
        map("cooldown").clear(); when(horse.getPassengers()).thenReturn(List.of(player));
        ItemStack lead = item(Material.LEAD, null); when(player.getInventory().getItemInMainHand()).thenReturn(lead);
        when(harness.dismount(player)).thenReturn(true); manager.vehicleInteract(interact(player, v.getEntity())); verify(harness).dismount(player);
        map("cooldown").clear(); when(harness.dismount(player)).thenReturn(false); when(v.getSeatHandler().isPassenger(player)).thenReturn(true);
        manager.vehicleInteract(interact(player, v.getEntity())); verify(v).key(player, Keybind.RIGHT_CLICK);
        map("cooldown").clear(); when(v.getSeatHandler().isPassenger(player)).thenReturn(false);
        when(items.getChecker().checkItemWithPath(any(), eq(Cache.skinItem))).thenReturn(true);
        manager.vehicleInteract(interact(player, v.getEntity())); verify(inventories.constructed().getFirst()).skinSelection(null, player, v, true);
    }

    @Test
    void seatActionsRejectSelfEjectionTicketsDestroyedVehiclesAndExpiredCooldowns() throws Exception {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan"); register(v); manager.seatInteract(player, v);
        Seat seat = mock(Seat.class); when(seat.getType()).thenReturn(SeatType.PASSENGER); when(seat.getEntity()).thenReturn(player);
        when(v.getSeat("seat")).thenReturn(seat); when(v.getSeatHandler().getSeat("seat")).thenReturn(seat);
        InventoryClickEvent event = click(player, v, VFGUI.SEAT_SELECTION, 0, item(Material.YELLOW_CONCRETE, "seat"));
        v.getOwnerData().setOwner("player_Ryan"); manager.seatSelect(event); Said.times(1, player, "You cannot eject yourself");
        v.getOwnerData().setOwner("player_Other"); manager.seatSelect(event); Said.times(1, player, "Seat is occupied");
        v.getOwnerData().setTicketsEnabled(true); ItemStack green = item(Material.GREEN_CONCRETE, "seat"); when(event.getCurrentItem()).thenReturn(green);
        manager.seatSelect(event); manager.mount(player, "seat", v); Said.times(2, player, "You need a ticket for this vehicle.");
        v.getOwnerData().setTicketsEnabled(false);
        Map<Player, HashMap<String, Long>> cooldowns = map("ejectCooldown"); cooldowns.put(player, new HashMap<>(Map.of("v", System.currentTimeMillis() + 100000)));
        manager.seatSelect(event); manager.seatInteract(player, v); verify(v, never()).addPassenger(any(), any());
        cooldowns.get(player).put("v", 0L); when(v.addPassenger(player, seat)).thenReturn(MountResult.UNAVAILABLE);
        manager.seatSelect(event); assertTrue(cooldowns.isEmpty());
        when(v.isDestroyed()).thenReturn(true); manager.seatSelect(event); Said.times(1, player, "The vehicle has been destroyed.");
        manager.skinInteract(player, v); InventoryClickEvent skin = click(player, v, VFGUI.SKIN_SELECTION, 0, green);
        manager.skinSelect(skin); Said.times(2, player, "The vehicle has been destroyed.");
        manager.mount(null, "seat", v);
    }

    @Test
    void containerGuardsIgnoreUnrelatedMissingAndOutgoingInventories() {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan");
        InventoryClickEvent event = click(player, v, VFGUI.SEAT_SELECTION, 0, item(Material.STONE, null));
        Inventory top = event.getView().getTopInventory();
        manager.containerClick(event);
        when(top.getHolder()).thenReturn(null); manager.containerClick(event);
        when(top.getHolder()).thenReturn(new VFInventoryHolder("v", VFGUI.CONTAINER)); manager.containerClick(event);
        when(top.getHolder()).thenReturn(new VFInventoryHolder("v", VFGUI.CONTAINER, v)); manager.containerClick(event);
        when(v.hasContainers()).thenReturn(true); when(v.getContainerHandler().get("v")).thenReturn(null); manager.containerClick(event);
        Container container = mock(Container.class); when(v.getContainerHandler().get("v")).thenReturn(container);
        when(event.getAction()).thenReturn(InventoryAction.PICKUP_ALL); manager.containerClick(event); verify(event, never()).setCancelled(anyBoolean());
        InventoryDragEvent drag = mock(InventoryDragEvent.class, RETURNS_DEEP_STUBS); when(drag.getView().getTopInventory()).thenReturn(top);
        when(top.getHolder()).thenReturn(null); manager.containerDrag(drag);
        when(top.getHolder()).thenReturn(new VFInventoryHolder("v", VFGUI.SEAT_SELECTION)); manager.containerDrag(drag);
        when(top.getHolder()).thenReturn(new VFInventoryHolder("v", VFGUI.CONTAINER)); manager.containerDrag(drag);
        when(top.getHolder()).thenReturn(new VFInventoryHolder("v", VFGUI.CONTAINER, v)); when(v.getContainerHandler().get("v")).thenReturn(null); manager.containerDrag(drag);
        verify(drag, never()).setCancelled(anyBoolean());
    }

    @Test
    void initializationFailureStillReturnsNullWhenCleanupSucceeds() {
        Vehicle type = mock(Vehicle.class); ActiveVehicle v = vehicle("v"); Location location = v.getLocation();
        when(spawners.constructed().getFirst().spawn(location, type, manager, null)).thenReturn(v);
        doThrow(new IllegalStateException("failed restoration")).when(v).restorePassengers(null);
        assertNull(manager.spawn(location, type)); verify(v).remove(VehicleRemoveReason.UNLOAD);
    }

    @Test
    void mythicWhitelistRecognizesOnlyTheConfiguredMobType() throws Exception {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan"); Entity pet = mock(Entity.class);
        UUID id = UUID.randomUUID(); when(pet.getUniqueId()).thenReturn(id);
        when(v.getEntitySeatWhitelist()).thenReturn(List.of("mm.other", "mm.pet"));
        Seat seat = mock(Seat.class); when(v.getSeat("seat")).thenReturn(seat);
        when(v.addPassenger(pet, seat)).thenReturn(MountResult.MOUNTED);
        try (MockedStatic<io.lumine.mythic.bukkit.MythicBukkit> mythic = mockStatic(io.lumine.mythic.bukkit.MythicBukkit.class)) {
            var plugin = mock(io.lumine.mythic.bukkit.MythicBukkit.class, RETURNS_DEEP_STUBS);
            var mob = mock(io.lumine.mythic.core.mobs.ActiveMob.class, RETURNS_DEEP_STUBS);
            when(mob.getType().getInternalName()).thenReturn("pet");
            when(plugin.getMobManager().getActiveMob(id)).thenReturn(Optional.of(mob));
            mythic.when(io.lumine.mythic.bukkit.MythicBukkit::inst).thenReturn(plugin);
            manager.getOwnershipManager().getPending().startSeat(player, v, "seat");
            manager.vehicleInteract(interact(player, pet));
        }
        verify(v).addPassenger(pet, seat);
    }

    @Test
    void passengerValidationHandlesStaleRidersAndRejectedMounts() throws Exception {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan"); register(v);
        when(v.isPassenger(player, true)).thenReturn(true);
        manager.seatInteract(player, v); verify(inventories.constructed().getFirst(), never()).seatSelection(any(), any(), any(), anyBoolean());
        when(v.isPassenger(player, true)).thenReturn(false);
        Seat seat = mock(Seat.class); when(seat.getType()).thenReturn(SeatType.CAPTAIN); when(seat.getBone()).thenReturn("seat");
        when(v.getSeatHandler().getSeat("seat")).thenReturn(seat); when(v.addPassenger(player, seat)).thenReturn(MountResult.REJECTED);
        manager.mount(player, "seat", v); verify(player).closeInventory(); assertEquals(1, scheduled.size());
        PlayerAnimationEvent event = mock(PlayerAnimationEvent.class); when(event.getPlayer()).thenReturn(player);
        when(event.getAnimationType()).thenReturn(PlayerAnimationType.OFF_ARM_SWING); manager.swingWhileMounted(event);
        when(event.getAnimationType()).thenReturn(PlayerAnimationType.ARM_SWING); manager.swingWhileMounted(event);
        when(event.getPlayer()).thenReturn(null); manager.swingWhileMounted(event);
        verify(v, never()).key(any(), any());
        Map<Player, HashMap<String, Long>> cooldowns = map("ejectCooldown"); cooldowns.put(player, new HashMap<>(Map.of("different-vehicle", Long.MAX_VALUE)));
        manager.seatInteract(player, v); verify(inventories.constructed().getFirst()).seatSelection(null, player, v, true);
    }

    @Test
    void cleanupWithoutPassengersStillUnregistersPacketsAndPreservesUnrelatedDamage() {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan"); register(v);
        try (MockedStatic<VehicleFramework> framework = mockStatic(VehicleFramework.class)) {
            var packets = mock(net.tfminecraft.vehicleframework.protocol.VehiclePacketListener.class);
            framework.when(VehicleFramework::getPacketListener).thenReturn(packets);
            PlayerQuitEvent quit = mock(PlayerQuitEvent.class); when(quit.getPlayer()).thenReturn(player);
            manager.playerLeave(quit); verify(packets).unregisterPlayer(player);
        }
        PlayerDeathEvent death = mock(PlayerDeathEvent.class); when(death.getEntity()).thenReturn(player);
        manager.passengerDeath(death); verify(v, never()).dismountPassenger(any(), anyBoolean());
        VFEntityDamageEvent damage = new VFEntityDamageEvent(player, null, "FIRE", 10);
        manager.damageVehicle(damage); assertEquals(10, damage.getDamage()); assertFalse(damage.isCancelled());
        when(v.isTrain()).thenReturn(true); when(v.hasParent()).thenReturn(true);
        ActiveVehicle locomotive = vehicle("locomotive"); when(v.getParent()).thenReturn(locomotive); when(locomotive.isLocomotive()).thenReturn(true);
        assertEquals(5, VehicleManager.passengerDamage(v, 20));
        when(v.getEntity().getLocation()).thenReturn(null); assertEquals("unknown location", VehicleManager.describeLocation(v));
    }

    @Test
    void meleeAliasesAreProtectedAndModelLookupErrorsDoNotCancelUnrelatedAttacks() {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan"); register(v);
        Entity alias = mock(Entity.class); manager.get().put(alias, v);
        EntityDamageByEntityEvent event = mock(EntityDamageByEntityEvent.class);
        when(event.getDamager()).thenReturn(player); when(event.getEntity()).thenReturn(alias); when(event.getCause()).thenReturn(DamageCause.ENTITY_ATTACK);
        manager.damagePassenger(event); verify(event, never()).setCancelled(anyBoolean());
        mount(player, v); manager.damagePassenger(event); verify(event).setCancelled(true);
        manager.get().remove(alias);
        try (MockedStatic<ModelEngineAPI> models = mockStatic(ModelEngineAPI.class)) {
            models.when(() -> ModelEngineAPI.getModeledEntity(alias)).thenThrow(new IllegalStateException("removed model"));
            clearInvocations(event); manager.damagePassenger(event); verify(event, never()).setCancelled(anyBoolean());
        }
        when(event.getDamager()).thenReturn(alias);
        assertFalse(VehicleManager.isPassengerMeleeOnOwnVehicle(event, manager.get()));
    }

    @Test
    void damageAdapterFailureIsReportedWithoutEscapingTheEventHandler() {
        ActiveVehicle v = vehicle("v"); Player player = player("Ryan"); register(v);
        seated(player); when(v.isPassenger(player, true)).thenReturn(true);
        EntityDamageEvent event = mock(EntityDamageEvent.class); when(event.getEntity()).thenReturn(player);
        when(event.getCause()).thenReturn(DamageCause.FIRE); when(event.getDamage()).thenReturn(4d);
        when(event.getDamageSource()).thenReturn(mock(org.bukkit.damage.DamageSource.class));
        java.io.PrintStream previous = System.err;
        java.io.ByteArrayOutputStream errors = new java.io.ByteArrayOutputStream();
        try (MockedStatic<Damager> damage = mockStatic(Damager.class);
             java.io.PrintStream output = new java.io.PrintStream(errors)) {
            damage.when(() -> Damager.damage(player, 4)).thenThrow(new IllegalStateException("damage adapter unavailable"));
            System.setErr(output);
            assertDoesNotThrow(() -> manager.damagePassenger(event));
        } finally { System.setErr(previous); }
        verify(event).setCancelled(true);
        assertTrue(errors.toString(java.nio.charset.StandardCharsets.UTF_8).contains("damage adapter unavailable"));
    }

    @Test
    void ownershipAndInputDefensiveHelpersRejectMissingParticipants() throws Exception {
        // These guards protect future event/API callers; assert their null contract without fabricated Bukkit events.
        var shifting = VehicleManager.class.getDeclaredMethod("mountedShifting", Player.class);
        shifting.setAccessible(true); assertEquals(false, shifting.invoke(manager, new Object[]{null}));
        var cooldown = VehicleManager.class.getDeclaredMethod("putEjectCooldown", Player.class, ActiveVehicle.class);
        cooldown.setAccessible(true); cooldown.invoke(manager, null, vehicle("v"));
        assertTrue(map("ejectCooldown").isEmpty());
    }

    @Test void serverAccessGatesClickSeatsMountAndEntityMenus() throws Exception {
        ActiveVehicle v = vehicle("server-v"); Player player = player("Ryan"); register(v);
        v.getOwnerData().setOwner("server");
        PlayerInteractEntityEvent interact = interact(player, v.getEntity());
        manager.vehicleInteract(interact); assertTrue(interact.isCancelled());
        manager.seatInteract(player, v);
        Seat seat = mock(Seat.class); when(seat.getType()).thenReturn(SeatType.PASSENGER);
        when(v.getSeat("seat")).thenReturn(seat); when(v.getSeatHandler().getSeat("seat")).thenReturn(seat);
        manager.mount(player, "seat", v); verify(v, never()).addPassenger(any(), any());
        map("tempVehicle").put(player, v);
        manager.seatSelect(click(player, v, VFGUI.SEAT_SELECTION, 0, item(Material.CYAN_CONCRETE, "seat")));
        assertFalse(picking(player));
        Entity animal = mock(Entity.class);
        manager.getOwnershipManager().getPending().startSeat(player, v, "seat");
        manager.vehicleInteract(interact(player, animal)); verify(v, never()).addPassenger(any(), any());
        when(player.hasPermission("vf.server.use")).thenReturn(true);
        manager.seatInteract(player, v);
        verify(inventories.constructed().getFirst()).seatSelection(null, player, v, true);
        when(v.addPassenger(player, seat)).thenReturn(MountResult.MOUNTED);
        manager.mount(player, "seat", v); verify(v).addPassenger(player, seat);
    }

    @Test void serverConversionClickRunsBeforePreInteractAndDeckChecksLocomotive() throws Exception {
        ActiveVehicle v = vehicle("server-v"); Player player = player("Ryan"); register(v);
        when(player.hasPermission("vf.admin")).thenReturn(true);
        when(persistence().saveLive(v)).thenReturn(true);
        manager.getOwnershipManager().startServer(player);
        PlayerInteractEntityEvent event = interact(player, v.getEntity()); manager.vehicleInteract(event);
        assertTrue(event.isCancelled()); assertEquals("server", v.getOwnerData().getOwner());
        verify(plugins, never()).callEvent(isA(VehiclePreInteractEvent.class));
        when(player.hasPermission("vf.admin")).thenReturn(false);
        ActiveVehicle car = vehicle("car"); register(car); when(car.ticketSource()).thenReturn(v);
        Entity deck = mock(Entity.class); decks.when(() -> DeckBody.owner(deck)).thenReturn(car);
        event = interact(player, deck); manager.vehicleInteract(event); assertTrue(event.isCancelled());
        Said.times(1, player, "This is a server vehicle.");
    }

}
