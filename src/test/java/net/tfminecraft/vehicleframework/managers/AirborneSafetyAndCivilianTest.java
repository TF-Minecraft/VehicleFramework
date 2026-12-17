package net.tfminecraft.vehicleframework.managers;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.lang.reflect.Field;
import java.util.*;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.MockedStatic;

import com.ticxo.modelengine.api.ModelEngineAPI;
import com.ticxo.modelengine.api.generator.blueprint.ModelBlueprint;

import net.kyori.adventure.text.Component;
import net.tfminecraft.tlibs.feedback.Channel;
import net.tfminecraft.vehicleframework.enums.State;
import net.tfminecraft.vehicleframework.enums.VFGUI;
import net.tfminecraft.vehicleframework.managers.inventory.VFInventoryHolder;
import net.tfminecraft.vehicleframework.util.Said;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.Vehicle;
import net.tfminecraft.vehicleframework.vehicles.component.Balloon;
import net.tfminecraft.vehicleframework.vehicles.component.propulsion.Throttle;
import net.tfminecraft.vehicleframework.vehicles.handlers.SeatHandler;
import net.tfminecraft.vehicleframework.vehicles.state.VehicleState;

class AirborneSafetyAndCivilianTest {

    @BeforeAll
    static void initRegistries() {
        net.tfminecraft.vehicleframework.test.RegistryFixture.initialize();
    }

    @Test
    void vehicleTemplateParsesCivilianFlagDefaultFalseAndTrue() {
        YamlConfiguration minimal = new YamlConfiguration();
        minimal.createSection("skins.default").set("model", "m");
        minimal.createSection("states.ground");
        minimal.createSection("components");
        minimal.set("model", "m");
        minimal.set("seats", List.of("captain(captain)"));

        try (MockedStatic<ModelEngineAPI> me = mockStatic(ModelEngineAPI.class);
             MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            me.when(() -> ModelEngineAPI.getBlueprint("m")).thenReturn(mock(ModelBlueprint.class));
            bukkit.when(Bukkit::getLogger).thenReturn(Logger.getAnonymousLogger());

            Vehicle defaultVehicle = new Vehicle("tank", minimal);
            assertFalse(defaultVehicle.isCivilian());

            minimal.set("civilian", true);
            Vehicle civilianVehicle = new Vehicle("windrider", minimal);
            assertTrue(civilianVehicle.isCivilian());
        }
    }

    @Test
    void activeVehicleIsCivilianIsAirborneAndStabilizeOnPilotDisconnect() throws Exception {
        ActiveVehicle vehicle = mock(ActiveVehicle.class, CALLS_REAL_METHODS);

        Field civilianField = ActiveVehicle.class.getDeclaredField("civilian");
        civilianField.setAccessible(true);
        civilianField.setBoolean(vehicle, true);
        assertTrue(vehicle.isCivilian());

        // Null state -> not airborne
        doReturn(null).when(vehicle).getCurrentState();
        assertFalse(vehicle.isAirborne());

        // Ground state -> not airborne
        VehicleState ground = mock(VehicleState.class);
        when(ground.getType()).thenReturn(State.GROUND);
        doReturn(ground).when(vehicle).getCurrentState();
        assertFalse(vehicle.isAirborne());

        // Flying state -> airborne
        VehicleState flying = mock(VehicleState.class);
        when(flying.getType()).thenReturn(State.FLYING);
        doReturn(flying).when(vehicle).getCurrentState();
        assertTrue(vehicle.isAirborne());

        // Stabilize with throttle, access panel, balloon, and entity
        Throttle throttle = new Throttle("Throttle", 100, -20, null);
        throttle.setThrottle(80);
        doReturn(throttle).when(vehicle).getThrottle();

        net.tfminecraft.vehicleframework.vehicles.util.AccessPanel panel =
                new net.tfminecraft.vehicleframework.vehicles.util.AccessPanel();
        panel.setSpeed(0.7);
        panel.setReverse(true);
        Field panelField = ActiveVehicle.class.getDeclaredField("panel");
        panelField.setAccessible(true);
        panelField.set(vehicle, panel);

        Balloon balloon = mock(Balloon.class);
        doReturn(true).when(vehicle).hasComponent(net.tfminecraft.vehicleframework.enums.Component.BALLOON);
        doReturn(balloon).when(vehicle).getComponent(net.tfminecraft.vehicleframework.enums.Component.BALLOON);

        Entity entity = mock(Entity.class);
        Field entityField = ActiveVehicle.class.getDeclaredField("entity");
        entityField.setAccessible(true);
        entityField.set(vehicle, entity);

        vehicle.stabilizeOnPilotDisconnect();
        assertEquals(0, throttle.getCurrent());
        assertEquals(0.0, panel.getSpeed(), 1e-9);
        assertFalse(panel.isReverse());
        verify(balloon).setDelta(0.0);
        verify(entity).setVelocity(new Vector(0, 0, 0));

        // Stabilize safely when throttle, panel, balloon, and entity are absent
        doReturn(null).when(vehicle).getThrottle();
        panelField.set(vehicle, null);
        doReturn(false).when(vehicle).hasComponent(net.tfminecraft.vehicleframework.enums.Component.BALLOON);
        entityField.set(vehicle, null);
        assertDoesNotThrow(vehicle::stabilizeOnPilotDisconnect);
    }

    @Test
    void airborneDismountRequiresSecondClickWithinTwoSeconds() throws Exception {
        VehicleManager manager = new VehicleManager();
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());

        ActiveVehicle airborne = mock(ActiveVehicle.class);
        when(airborne.isAirborne()).thenReturn(true);

        // First click warns and blocks dismount
        assertFalse(manager.confirmAirborneDismount(player, airborne, 1000L));
        Said.times(1, player, "Click Dismount again within 2s to dismount.");

        assertEquals(Set.of(Channel.ACTION_BAR, Channel.CHAT), Said.messages(player).getFirst().channels());

        // Second click after 2s window expires warns again and blocks
        assertFalse(manager.confirmAirborneDismount(player, airborne, 3001L));
        Said.times(2, player, "Click Dismount again within 2s to dismount.");

        // Second click within 2s confirms dismount
        assertTrue(manager.confirmAirborneDismount(player, airborne, 5000L));
        Said.times(2, player, "Click Dismount again within 2s to dismount.");

        // Grounded vehicle dismounts immediately without warning
        ActiveVehicle grounded = mock(ActiveVehicle.class);
        when(grounded.isAirborne()).thenReturn(false);
        assertTrue(manager.confirmAirborneDismount(player, grounded, 6000L));
        Said.times(2, player, "Click Dismount again within 2s to dismount.");
    }

    @Test
    void seatSelectSlot26BlocksFirstAirborneClickAndAllowsSecond() throws Exception {
        VehicleManager manager = new VehicleManager();
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());

        ActiveVehicle vehicle = mock(ActiveVehicle.class);
        when(vehicle.isAirborne()).thenReturn(true);
        when(vehicle.isDestroyed()).thenReturn(false);
        when(vehicle.getUUID()).thenReturn("veh-1");

        Field activeField = VehicleManager.class.getDeclaredField("activeVehicle");
        activeField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<Player, ActiveVehicle> activeMap = (Map<Player, ActiveVehicle>) activeField.get(manager);
        activeMap.put(player, vehicle);

        Inventory top = mock(Inventory.class);
        when(top.getHolder()).thenReturn(new VFInventoryHolder("veh-1", VFGUI.SEAT_SELECTION));
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(top);
        when(view.getPlayer()).thenReturn(player);
        ItemStack dismountBtn = mock(ItemStack.class);
        when(dismountBtn.getType()).thenReturn(Material.BARRIER);

        InventoryClickEvent click = mock(InventoryClickEvent.class);
        when(click.getWhoClicked()).thenReturn(player);
        when(click.getInventory()).thenReturn(top);
        when(click.getView()).thenReturn(view);
        when(click.getSlot()).thenReturn(26);
        when(click.getCurrentItem()).thenReturn(dismountBtn);
        when(click.getClick()).thenReturn(ClickType.LEFT);
        when(click.getAction()).thenReturn(InventoryAction.PICKUP_ALL);
        when(click.getSlotType()).thenReturn(InventoryType.SlotType.CONTAINER);

        // First click: blocked, warning sent
        manager.seatSelect(click);
        verify(vehicle, never()).dismountPassenger(player, false);
        Said.times(1, player, "Click Dismount again within 2s to dismount.");

        // Immediate second click: dismounts
        manager.seatSelect(click);
        verify(vehicle, times(1)).dismountPassenger(player, false);
    }

    @Test
    void playerLeaveStabilizesOnlyWhenAirborneCaptainDisconnects() throws Exception {
        VehicleManager manager = new VehicleManager();
        Field vehiclesField = VehicleManager.class.getDeclaredField("vehicles");
        vehiclesField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<Entity, ActiveVehicle> vehicles = (Map<Entity, ActiveVehicle>) vehiclesField.get(manager);

        // Case 1: Airborne captain disconnects -> stabilize BEFORE dismount
        Player captain = mock(Player.class);
        when(captain.getUniqueId()).thenReturn(UUID.randomUUID());
        Entity e1 = mock(Entity.class);
        ActiveVehicle v1 = mock(ActiveVehicle.class);
        SeatHandler sh1 = mock(SeatHandler.class);
        when(v1.isPassenger(captain, false)).thenReturn(true);
        when(v1.isAirborne()).thenReturn(true);
        when(v1.getSeatHandler()).thenReturn(sh1);
        when(sh1.isCaptain(captain)).thenReturn(true);
        vehicles.put(e1, v1);

        manager.playerLeave(new PlayerQuitEvent(captain, Component.empty()));
        InOrder order = inOrder(v1);
        order.verify(v1).stabilizeOnPilotDisconnect();
        order.verify(v1).dismountPassenger(captain, false);

        // Case 2: Airborne non-captain passenger disconnects -> no stabilize
        vehicles.clear();
        Player passenger = mock(Player.class);
        when(passenger.getUniqueId()).thenReturn(UUID.randomUUID());
        ActiveVehicle v2 = mock(ActiveVehicle.class);
        SeatHandler sh2 = mock(SeatHandler.class);
        when(v2.isPassenger(passenger, false)).thenReturn(true);
        when(v2.isAirborne()).thenReturn(true);
        when(v2.getSeatHandler()).thenReturn(sh2);
        when(sh2.isCaptain(passenger)).thenReturn(false);
        vehicles.put(mock(Entity.class), v2);

        manager.playerLeave(new PlayerQuitEvent(passenger, Component.empty()));
        verify(v2, never()).stabilizeOnPilotDisconnect();
        verify(v2).dismountPassenger(passenger, false);

        // Case 3: Grounded captain disconnects -> no stabilize
        vehicles.clear();
        ActiveVehicle v3 = mock(ActiveVehicle.class);
        when(v3.isPassenger(captain, false)).thenReturn(true);
        when(v3.isAirborne()).thenReturn(false);
        vehicles.put(mock(Entity.class), v3);

        manager.playerLeave(new PlayerQuitEvent(captain, Component.empty()));
        verify(v3, never()).stabilizeOnPilotDisconnect();
        verify(v3).dismountPassenger(captain, false);
    }
}
