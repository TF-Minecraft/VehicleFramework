package net.tfminecraft.vehicleframework.managers;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.*;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.*;
import org.mockito.MockedStatic;

import net.tfminecraft.tlibs.character.*;
import net.tfminecraft.tlibs.character.CharacterSessionEndEvent.Reason;
import net.tfminecraft.vehicleframework.*;
import net.tfminecraft.vehicleframework.database.*;
import net.tfminecraft.vehicleframework.ownership.CharacterLookup;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.handlers.SeatHandler.MountResult;
import net.tfminecraft.vehicleframework.vehicles.seat.Seat;

class SeatReturnTest {
    private static final UUID HERO = UUID.randomUUID(), OTHER = UUID.randomUUID();

    private final VehicleManager vehicles = mock(VehicleManager.class);
    private final SeatReturn returns = new SeatReturn(vehicles);
    private final World world = world();
    private final Player player = mock(Player.class);
    private final Map<Object, Object> saved = new HashMap<>();
    private final ActiveVehicle ship = mock(ActiveVehicle.class, RETURNS_DEEP_STUBS);
    private final VehicleRepository rows = mock(VehicleRepository.class);
    private final Location at = new Location(world, 10, 150, 10);
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<CharacterLookup> lookup;
    private MockedStatic<VehiclePersistence> storage;
    private MockedStatic<VFLogger> logger;
    private VehicleFramework before;
    private Runnable step;
    private final BukkitScheduler scheduler = mock(BukkitScheduler.class);
    private final PluginManager plugins = mock(PluginManager.class);

    private static World world() {
        World world = mock(World.class);
        when(world.getUID()).thenReturn(UUID.randomUUID());
        return world;
    }

    @BeforeEach
    void setup() throws Exception {
        before = VehicleFramework.plugin;
        VehicleFramework.plugin = mock(VehicleFramework.class);
        when(VehicleFramework.plugin.namespace()).thenReturn("vehicleframework");
        when(VehicleFramework.plugin.getName()).thenReturn("VehicleFramework");
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
        when(scheduler.runTaskTimer(any(), any(Runnable.class), anyLong(), anyLong())).thenAnswer(call -> {
            step = call.getArgument(1); return mock(BukkitTask.class);
        });
        lookup = mockStatic(CharacterLookup.class);
        lookup.when(() -> CharacterLookup.session(any())).thenAnswer(ignored -> Optional.empty());
        logger = mockStatic(VFLogger.class);
        VehiclePersistence persistence = mock(VehiclePersistence.class);
        when(persistence.repository()).thenReturn(rows);
        when(rows.findLive("ship")).thenReturn(Optional.of(mock(VehicleSnapshot.class)));
        storage = mockStatic(VehiclePersistence.class);
        storage.when(VehiclePersistence::current).thenReturn(persistence);

        PersistentDataContainer data = mock(PersistentDataContainer.class);
        when(data.get(any(), any())).thenAnswer(call -> saved.get(call.getArgument(0)));
        doAnswer(call -> saved.put(call.getArgument(0), call.getArgument(2))).when(data).set(any(), any(), any());
        doAnswer(call -> saved.remove(call.getArgument(0))).when(data).remove(any());
        when(player.getPersistentDataContainer()).thenReturn(data);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getLocation()).thenReturn(at);
        when(player.getBoundingBox()).thenAnswer(ignored -> new BoundingBox(0, 0, 0, 1, 2, 1));

        Seat seat = mock(Seat.class);
        when(seat.getBone()).thenReturn("seat_2");
        when(ship.getUUID()).thenReturn("ship");
        when(ship.isAirborne()).thenReturn(true);
        when(ship.getSeat(player)).thenReturn(seat);
        when(ship.getEntity().getLocation()).thenReturn(new Location(world, 12, 150, 12));
    }

    @AfterEach
    void teardown() {
        for (MockedStatic<?> scope : List.of(bukkit, lookup, storage, logger)) scope.close();
        VehicleFramework.plugin = before;
    }

    private void playing(UUID character) {
        CharacterSession session = session(character);
        lookup.when(() -> CharacterLookup.session(player)).thenReturn(Optional.ofNullable(session));
    }
    private CharacterSession session(UUID character) {
        if (character == null) return null;
        return new CharacterSession(new CharacterRef(UUID.randomUUID(), character), 1);
    }
    private void live(ActiveVehicle v) { when(vehicles.getByUUID("ship")).thenReturn(v); }
    private void leave() { returns.remember(player, ship, HERO); assertEquals(1, saved.size()); }
    private void back() { step = null; playing(HERO); returns.sessionStart(new CharacterSessionStartEvent(player, session(HERO))); }
    private void steps(int count) { for (int i = 0; i < count; i++) step.run(); }
    private EntityDamageEvent hit(DamageCause cause) {
        EntityDamageEvent event = mock(EntityDamageEvent.class);
        when(event.getEntity()).thenReturn(player); when(event.getCause()).thenReturn(cause);
        returns.fall(event); return event;
    }
    private void leftAgo(long ms) {
        Object key = saved.keySet().iterator().next();
        String[] part = saved.get(key).toString().split(";"); part[6] = Long.toString(System.currentTimeMillis() - ms);
        saved.put(key, String.join(";", part));
    }

    @Test void onlySeatsInAnIntactVehicleInTheAirAreRemembered() {
        when(ship.isAirborne()).thenReturn(false); returns.remember(player, ship, HERO);
        when(ship.isAirborne()).thenReturn(true); when(ship.isDestroyed()).thenReturn(true); returns.remember(player, ship, HERO);
        when(ship.isDestroyed()).thenReturn(false);
        ActiveVehicle none = mock(ActiveVehicle.class); when(none.isAirborne()).thenReturn(true); returns.remember(player, none, HERO);
        assertTrue(saved.isEmpty());
        leave();
        // The later notice from this plugin stopping no longer knows the character: the first one counts.
        when(plugins.getPlugin("RPCharacters")).thenReturn(mock(Plugin.class));
        returns.remember(player, ship, null); assertEquals(1, saved.size());
        // Two characters can each have a seat waiting.
        returns.remember(player, ship, OTHER); assertEquals(2, saved.size());
    }

    @Test void theSameSeatIsGivenBackAtOnce() {
        leave(); live(ship); back();
        when(vehicles.seatAgain(player, ship, "seat_2")).thenReturn(MountResult.REJECTED, MountResult.MOUNTED);
        steps(1); assertEquals(1, saved.size());
        steps(1); assertTrue(saved.isEmpty());
        verify(hit(DamageCause.FALL), never()).setCancelled(true);
        steps(1); verify(vehicles, times(2)).seatAgain(any(), any(), any());
    }

    @Test void aVehicleThatNeverCarriesThemStopsPullingThemBack() {
        leave(); live(ship); back();
        when(vehicles.seatAgain(player, ship, "seat_2")).thenReturn(MountResult.REJECTED);
        steps(SeatReturn.MOUNT_TRIES + 5); verify(vehicles, times(SeatReturn.MOUNT_TRIES)).seatAgain(any(), any(), any());
        verify(hit(DamageCause.FALL)).setCancelled(true);
    }

    @Test void aTakenSeatOnlySoftensTheFirstLanding() {
        leave(); live(ship); back();
        when(vehicles.seatAgain(player, ship, "seat_2")).thenReturn(MountResult.UNAVAILABLE);
        steps(3); verify(vehicles, times(1)).seatAgain(any(), any(), any());
        verify(hit(DamageCause.PROJECTILE), never()).setCancelled(true);
        verify(hit(DamageCause.FALL)).setCancelled(true);
        verify(hit(DamageCause.FALL), never()).setCancelled(true);
        steps(1); assertTrue(saved.isEmpty());
        verify(hit(DamageCause.FALL), never()).setCancelled(true);
    }

    @Test void landingOnGroundOrInWaterEndsTheProtection() {
        leave(); live(ship); when(vehicles.seatAgain(any(), any(), any())).thenReturn(MountResult.UNAVAILABLE); back();
        // Right after a teleport the client still reports the ground it came from.
        when(player.isOnGround()).thenReturn(true); steps(1); assertEquals(1, saved.size());
        when(player.wouldCollideUsing(any())).thenReturn(true); steps(1); assertTrue(saved.isEmpty());
        when(player.isOnGround()).thenReturn(false);
        leave(); back(); steps(1); when(player.isInWater()).thenReturn(true); steps(1); assertTrue(saved.isEmpty());
    }

    @Test void aVehicleStillLoadingIsWaitedForAndStillSeatsSomeoneWhoJustLanded() {
        leave(); back(); steps(2); assertEquals(1, saved.size());
        // Landing uses the note up at once: leaving again now does not bring the protection back.
        verify(hit(DamageCause.FALL)).setCancelled(true); assertTrue(saved.isEmpty()); steps(1);
        when(vehicles.seatAgain(player, ship, "seat_2")).thenReturn(MountResult.MOUNTED);
        live(ship); steps(2); verify(vehicles).seatAgain(player, ship, "seat_2");
        // It never loads: whoever stands on the ground stops waiting soon, whoever still falls stays safe.
        live(null); leave(); back(); when(player.isInWater()).thenReturn(true);
        steps(SeatReturn.LANDED_WAIT_TICKS / SeatReturn.STEP_TICKS); assertTrue(saved.isEmpty());
        when(player.isInWater()).thenReturn(false); leave(); back();
        steps(SeatReturn.WAIT_TICKS / SeatReturn.STEP_TICKS); live(ship); steps(1);
        verify(vehicles, times(1)).seatAgain(any(), any(), any());
        verify(hit(DamageCause.FALL)).setCancelled(true);
    }

    @Test void aDestroyedVehicleGivesNothing() throws Exception {
        // Gone before the login, with or without its wreck still falling.
        leave(); when(rows.findLive("ship")).thenReturn(Optional.empty()); back(); assertNull(step); assertTrue(saved.isEmpty());
        leave(); live(ship); when(ship.isDestroyed()).thenReturn(true); back(); assertNull(step); assertTrue(saved.isEmpty());
        // Shot down after the login, loaded or not.
        when(ship.isDestroyed()).thenReturn(false); leave(); back();
        when(ship.isDestroyed()).thenReturn(true); steps(1); assertTrue(saved.isEmpty());
        verify(hit(DamageCause.FALL), never()).setCancelled(true);
        when(ship.isDestroyed()).thenReturn(false); live(null);
        Optional<VehicleSnapshot> row = Optional.of(mock(VehicleSnapshot.class)); when(rows.findLive("ship")).thenReturn(row); leave(); back(); steps(1);
        when(rows.findLive("ship")).thenReturn(Optional.empty()); steps(4); assertTrue(saved.isEmpty());
        // Shot down between two looks, just before they hit the ground.
        live(ship); leave(); back(); when(ship.isDestroyed()).thenReturn(true);
        verify(hit(DamageCause.FALL), never()).setCancelled(true); assertTrue(saved.isEmpty());
        EntityDamageEvent cow = mock(EntityDamageEvent.class); when(cow.getCause()).thenReturn(DamageCause.FALL);
        returns.fall(cow); verify(cow, never()).setCancelled(true);
        verify(vehicles, never()).seatAgain(any(), any(), any());
    }

    @Test void anUnreadableStoreCountsAsStillLoading() throws Exception {
        leave(); when(rows.findLive("ship")).thenThrow(new IllegalStateException("busy")); back(); steps(1);
        assertEquals(1, saved.size()); logger.verify(() -> VFLogger.log(contains("ship")), atLeastOnce());
        returns.quit(new PlayerQuitEvent(player, net.kyori.adventure.text.Component.empty()));
        storage.when(VehiclePersistence::current).thenReturn(null); back(); steps(1);
        verify(hit(DamageCause.FALL)).setCancelled(true);
    }

    @Test void aLongAbsenceDoesNotCarryAnyoneAcrossTheMap() {
        when(vehicles.seatAgain(any(), any(), any())).thenReturn(MountResult.UNAVAILABLE); live(ship);
        Location far = new Location(world, 5000, 150, 10);
        when(ship.getEntity().getLocation()).thenReturn(far);
        leave(); back(); steps(1); verify(vehicles, times(1)).seatAgain(any(), any(), any());
        leave(); leftAgo(SeatReturn.FOLLOW_MS + 1000); back(); steps(1); verify(vehicles, times(1)).seatAgain(any(), any(), any());
        when(ship.getEntity().getLocation()).thenReturn(new Location(world, 60, 150, 10));
        leave(); leftAgo(SeatReturn.FOLLOW_MS + 1000); back(); steps(1); verify(vehicles, times(2)).seatAgain(any(), any(), any());
        // Moved elsewhere at login, or the vehicle is in another world.
        leave(); back(); when(player.getLocation()).thenReturn(far); steps(1);
        Location elsewhere = new Location(world(), 10, 150, 10);
        when(player.getLocation()).thenReturn(elsewhere); back(); steps(1);
        when(player.getLocation()).thenReturn(at); when(ship.getEntity().getLocation()).thenReturn(elsewhere); back(); steps(1);
        verify(vehicles, times(2)).seatAgain(any(), any(), any());
    }

    @Test void theSeatBelongsToTheCharacterThatLeftIt() {
        leave(); live(ship); when(vehicles.seatAgain(any(), any(), any())).thenReturn(MountResult.UNAVAILABLE);
        PlayerJoinEvent join = mock(PlayerJoinEvent.class); when(join.getPlayer()).thenReturn(player);
        returns.join(join); assertNull(step);
        returns.sessionStart(new CharacterSessionStartEvent(player, session(OTHER))); assertNull(step); assertEquals(1, saved.size());
        // Back as the first one, then switched away again while still falling: kept for the next time.
        back(); playing(OTHER); steps(1); assertEquals(1, saved.size()); verify(vehicles, never()).seatAgain(any(), any(), any());
        verify(hit(DamageCause.FALL), never()).setCancelled(true);
        // A second login in mid-fall starts over.
        back(); Runnable first = step; returns.quit(new PlayerQuitEvent(player, net.kyori.adventure.text.Component.empty()));
        first.run(); verify(vehicles, never()).seatAgain(any(), any(), any());
        back(); steps(1); verify(vehicles).seatAgain(any(), any(), any());
    }

    @Test void withoutCharactersTheJoinIsTheReturn() {
        returns.remember(player, ship, null); live(ship); when(vehicles.seatAgain(any(), any(), any())).thenReturn(MountResult.MOUNTED);
        PlayerJoinEvent join = mock(PlayerJoinEvent.class); when(join.getPlayer()).thenReturn(player);
        returns.join(join); steps(1); assertTrue(saved.isEmpty());
        saved.put(new org.bukkit.NamespacedKey(VehicleFramework.plugin, "left_seat"), "broken"); step = null;
        returns.join(join); assertNull(step);
    }

    @Test void deathOrAnotherVehicleEndsIt() {
        PlayerDeathEvent death = mock(PlayerDeathEvent.class); when(death.getEntity()).thenReturn(player);
        leave(); returns.death(death); assertEquals(1, saved.size());
        back(); returns.death(death); assertTrue(saved.isEmpty());
        when(player.isDead()).thenReturn(true); leave(); back(); assertTrue(saved.isEmpty());
        when(player.isDead()).thenReturn(false); leave(); back();
        when(vehicles.getByPassenger(player)).thenReturn(mock(ActiveVehicle.class)); steps(1); assertTrue(saved.isEmpty());
    }

    @Test void switchingFreesTheSeatAndAStoppingServerNotesIt() {
        returns.sessionEnd(new CharacterSessionEndEvent(player, session(HERO), Reason.SWITCH)); verify(vehicles).leaveSeat(player, HERO);
        returns.sessionEnd(new CharacterSessionEndEvent(player, session(HERO), Reason.QUIT));
        returns.sessionEnd(new CharacterSessionEndEvent(player, session(HERO), Reason.SHUTDOWN)); assertTrue(saved.isEmpty());
        when(vehicles.getByPassenger(player)).thenReturn(ship);
        returns.sessionEnd(new CharacterSessionEndEvent(player, session(HERO), Reason.SHUTDOWN)); assertEquals(1, saved.size());
        saved.clear(); playing(HERO); returns.remember(player, ship, null);
        assertTrue(saved.keySet().toString().contains(HERO.toString()));
        verify(vehicles, times(1)).leaveSeat(any(), any());
    }
}
