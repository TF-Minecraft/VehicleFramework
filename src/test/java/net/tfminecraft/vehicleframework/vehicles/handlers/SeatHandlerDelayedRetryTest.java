package net.tfminecraft.vehicleframework.vehicles.handlers;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import com.ticxo.modelengine.api.ModelEngineAPI;
import com.ticxo.modelengine.api.model.ActiveModel;
import com.ticxo.modelengine.api.model.bone.manager.MountManager;
import com.ticxo.modelengine.api.model.bone.type.Mount;
import com.ticxo.modelengine.api.mount.controller.MountController;
import com.ticxo.modelengine.api.mount.controller.MountControllerTypes;

import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.database.PersistenceLog;
import net.tfminecraft.vehicleframework.enums.SeatType;
import net.tfminecraft.vehicleframework.managers.VehicleManager;
import net.tfminecraft.vehicleframework.protocol.VehiclePacketListener;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.seat.Seat;

class SeatHandlerDelayedRetryTest {

    @Test
    void delayedMountRetrySucceedsChecksGuardsAndDedupesBeforeEscalation() throws Exception {
        VehicleFramework prevPlugin = VehicleFramework.plugin;
        VehicleFramework plugin = mock(VehicleFramework.class);
        VehicleFramework.plugin = plugin;
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        List<Runnable> tasks = new ArrayList<>();
        when(scheduler.runTaskLater(any(), any(Runnable.class), anyLong())).thenAnswer(c -> {
            tasks.add(c.getArgument(1));
            return mock(BukkitTask.class);
        });

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<ModelEngineAPI> me = mockStatic(ModelEngineAPI.class, RETURNS_DEEP_STUBS);
             MockedStatic<PersistenceLog> plog = mockStatic(PersistenceLog.class);
             MockedStatic<VehicleFramework> vf = mockStatic(VehicleFramework.class)) {
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            VehiclePacketListener pkt = mock(VehiclePacketListener.class);
            vf.when(VehicleFramework::getPacketListener).thenReturn(pkt);

            World world = mock(World.class);
            World otherWorld = mock(World.class);
            ActiveVehicle vehicle = mock(ActiveVehicle.class, RETURNS_DEEP_STUBS);
            Entity vEntity = mock(Entity.class);
            when(vEntity.isValid()).thenReturn(true);
            when(vEntity.getWorld()).thenReturn(world);
            when(vehicle.getEntity()).thenReturn(vEntity);
            when(vehicle.getUUID()).thenReturn("veh-1");
            when(vehicle.getName()).thenReturn("Car");
            when(vehicle.isDestroyed()).thenReturn(false);

            VehicleManager vm = new VehicleManager();
            assertTrue(vm.getActiveRiders().isEmpty());
            VehicleManager spyVm = spy(vm);
            when(vehicle.getVehicleManager()).thenReturn(spyVm);
            doReturn(vehicle).when(spyVm).getByUUID("veh-1");

            MountManager mm = mock(MountManager.class);
            Mount mount = mock(Mount.class);
            MountController controller = mock(MountController.class);
            when(controller.getMount()).thenReturn(mount);
            doReturn(Optional.of(mount)).when(mm).getSeat("driver");

            Player rider = mock(Player.class);
            UUID riderId = UUID.randomUUID();
            when(rider.getUniqueId()).thenReturn(riderId);
            when(rider.getName()).thenReturn("Driver");
            when(rider.isValid()).thenReturn(true);
            when(rider.isOnline()).thenReturn(true);
            when(rider.isDead()).thenReturn(false);
            when(rider.getWorld()).thenReturn(world);
            when(rider.getLocation()).thenReturn(new Location(world, 0, 64, 0));
            bukkit.when(() -> Bukkit.getEntity(riderId)).thenReturn(rider);

            when(mm.mountPassenger(eq("driver"), eq(rider), eq(MountControllerTypes.WALKING))).thenReturn(true);
            when(mm.getPassengerSeatMap()).thenReturn(java.util.Map.of(rider, mount));
            when(mount.getPassengers()).thenReturn(Set.of(rider));
            me.when(() -> ModelEngineAPI.getMountPairManager().getController(riderId)).thenReturn(controller);

            SeatHandler handler = new SeatHandler(List.of(), null);
            Seat seat = new Seat(SeatType.PASSENGER, "driver");
            handler.getSeats().add(seat);
            setField(handler, "v", vehicle);
            setField(handler, "manager", mm);

            // Duplicate scheduling returns true (already pending) without scheduling a second task.
            AtomicInteger escalations = new AtomicInteger();
            assertTrue(handler.scheduleDelayedMountRetry(rider, "driver", rider, escalations::incrementAndGet));
            assertTrue(handler.scheduleDelayedMountRetry(rider, "driver", rider, escalations::incrementAndGet));
            assertEquals(1, tasks.size());

            // Delayed retry runs while rider has no active ME controller -> succeeds!
            me.when(() -> ModelEngineAPI.getMountPairManager().getController(riderId)).thenReturn(null, controller);
            tasks.removeFirst().run();
            assertEquals(0, escalations.get());
            assertTrue(handler.isPassenger(rider));
            assertEquals(1, spyVm.getActiveRiders().size());
            me.when(() -> ModelEngineAPI.getMountPairManager().getController(riderId)).thenReturn(controller);

            // Dismount clears active rider and packet listener input.
            spyVm.dismount(rider);
            verify(pkt, atLeastOnce()).clearInput(rider);
            assertTrue(spyVm.getActiveRiders().isEmpty());

            // Generation mismatch (updateModel) aborts pending retry cleanly.
            handler.dismountAll();
            assertTrue(handler.scheduleDelayedMountRetry(rider, "driver", rider, escalations::incrementAndGet));
            ActiveModel newModel = mock(ActiveModel.class);
            doReturn(Optional.of(mm)).when(newModel).getMountManager();
            handler.updateModel(newModel);
            tasks.removeFirst().run();
            assertEquals(0, escalations.get());

            // Vehicle mismatch aborts cleanly.
            doReturn(null).when(spyVm).getByUUID("veh-1");
            assertTrue(handler.scheduleDelayedMountRetry(rider, "driver", rider, escalations::incrementAndGet));
            tasks.removeFirst().run();
            doReturn(vehicle).when(spyVm).getByUUID("veh-1");

            // Offline rider aborts cleanly.
            when(rider.isOnline()).thenReturn(false);
            assertTrue(handler.scheduleDelayedMountRetry(rider, "driver", rider, escalations::incrementAndGet));
            tasks.removeFirst().run();
            when(rider.isOnline()).thenReturn(true);

            // Wrong world aborts cleanly.
            when(rider.getWorld()).thenReturn(otherWorld);
            assertTrue(handler.scheduleDelayedMountRetry(rider, "driver", rider, escalations::incrementAndGet));
            tasks.removeFirst().run();
            when(rider.getWorld()).thenReturn(world);

            // Rider already has a live ModelEngine mount controller -> aborts cleanly.
            assertTrue(handler.scheduleDelayedMountRetry(rider, "driver", rider, escalations::incrementAndGet));
            tasks.removeFirst().run();
            assertEquals(0, escalations.get());
            me.when(() -> ModelEngineAPI.getMountPairManager().getController(riderId)).thenReturn(null);

            // Rider mounted in another vehicle -> aborts cleanly (both activeVehicle map and vehicles list).
            ActiveVehicle otherVehicle = mock(ActiveVehicle.class);
            spyVm.markActiveRider(rider, otherVehicle);
            assertTrue(spyVm.isMountedElsewhere(rider, vehicle));
            assertFalse(spyVm.isMountedElsewhere(null, vehicle));
            assertTrue(handler.scheduleDelayedMountRetry(rider, "driver", rider, escalations::incrementAndGet));
            tasks.removeFirst().run();
            assertEquals(0, escalations.get());
            spyVm.dismount(rider);
            when(otherVehicle.isPassenger(rider, true)).thenReturn(true);
            Entity otherEntity = mock(Entity.class);
            spyVm.get().put(otherEntity, otherVehicle);
            assertTrue(spyVm.isMountedElsewhere(rider, vehicle));
            spyVm.get().remove(otherEntity);
            assertFalse(spyVm.isMountedElsewhere(rider, vehicle));

            // Rider already mounted in another seat aborts cleanly without double-mounting.
            Seat otherSeat = new Seat(SeatType.PASSENGER, "other");
            handler.getSeats().add(otherSeat);
            otherSeat.mount(rider);
            assertTrue(handler.scheduleDelayedMountRetry(rider, "driver", rider, escalations::incrementAndGet));
            tasks.removeFirst().run();
            assertEquals(0, escalations.get());
            assertFalse(seat.isOccupied());
            otherSeat.dismount();

            // Occupied seat aborts cleanly without escalating.
            seat.mount(mock(Entity.class));
            assertTrue(handler.scheduleDelayedMountRetry(rider, "driver", rider, escalations::incrementAndGet));
            tasks.removeFirst().run();
            assertEquals(0, escalations.get());
            seat.dismount();

            // Missing entity aborts cleanly.
            bukkit.when(() -> Bukkit.getEntity(riderId)).thenReturn(null);
            assertTrue(handler.scheduleDelayedMountRetry(rider, "driver", rider, escalations::incrementAndGet));
            tasks.removeFirst().run();
            bukkit.when(() -> Bukkit.getEntity(riderId)).thenReturn(rider);

            // Null rider or null scheduler returns false cleanly.
            assertFalse(handler.scheduleDelayedMountRetry(null, "driver", null, null));
            bukkit.when(Bukkit::getScheduler).thenReturn(null);
            assertFalse(handler.scheduleDelayedMountRetry(rider, "driver", rider, escalations::incrementAndGet));

            // Null player markActiveRider is safe no-op.
            spyVm.markActiveRider(null, vehicle);
        } finally {
            VehicleFramework.plugin = prevPlugin;
        }
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = SeatHandler.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }
}
