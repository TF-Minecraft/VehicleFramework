package net.tfminecraft.vehicleframework.vehicles.handlers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import com.ticxo.modelengine.api.ModelEngineAPI;
import com.ticxo.modelengine.api.model.ActiveModel;
import com.ticxo.modelengine.api.model.bone.type.Mount;
import com.ticxo.modelengine.api.mount.controller.MountController;
import com.ticxo.modelengine.api.model.bone.manager.MountManager;
import com.ticxo.modelengine.api.mount.controller.MountControllerTypes;

import net.tfminecraft.vehicleframework.VFLogger;
import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.database.PersistenceLog;
import net.tfminecraft.vehicleframework.enums.SeatType;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.Vehicle;
import net.tfminecraft.vehicleframework.vehicles.seat.Seat;

public class SeatHandler {
	public enum MountResult {
		MOUNTED,
		UNAVAILABLE,
		REJECTED
	}

	//Passengers and Seats
	private MountManager manager;
	
	private List<Seat> seats = new ArrayList<>();
	
	private List<Entity> passengers = new ArrayList<>();
	
	private ActiveVehicle v;

	// Incremented on model swaps, dismountAll, and clear to invalidate stale delayed mount retries.
	private int mountGeneration;
	private final java.util.Set<java.util.UUID> pendingMountRetries = new java.util.HashSet<>();

	public SeatHandler(List<String> seats, Vehicle v) {
		for(String seat : seats) {
			this.seats.add(new Seat(seat, v.getId()));
		}
	}
	
	public SeatHandler(ActiveVehicle vehicle, ActiveModel model, SeatHandler another) {
		v = vehicle;
		for(Seat s : another.getSeats()) {
			seats.add(new Seat(vehicle, s));
		}
		if(model.getMountManager().isEmpty()) {
			VFLogger.log("Model with no mount manager detected!");
			PersistenceLog.append("MOUNT_MANAGER_MISSING " + PersistenceLog.vehicle(vehicle));
			return;
		}
		manager = model.getMountManager().get();
	}
	
	public void updateModel(ActiveModel m) {
		mountGeneration++;
		pendingMountRetries.clear();
		manager = m.getMountManager().orElse(null);
	}
	
	public boolean hasPassengers() {
		if(passengers.size() > 0) return true;
		return false;
	}

	public boolean hasCaptain() {
		return captainPlayer() != null;
	}

	public boolean isCaptain(Player player) {
		if (player == null) {
			return false;
		}
		Player captain = captainPlayer();
		return captain != null && captain.getUniqueId().equals(player.getUniqueId());
	}

	public Player captainPlayer() {
		for (Seat seat : seats) {
			if (!seat.getType().equals(SeatType.CAPTAIN) || !seat.isOccupied()) {
				continue;
			}
			if (seat.getEntity() instanceof Player player) {
				return player;
			}
		}
		return null;
	}
	public List<Entity> getPassengers(){
		return passengers;
	}
	public boolean isPassenger(Entity e) {
		return passengers.contains(e);
	}
	/** Require the same seat in VF, ME's passenger map, and ME's rider update registry. */
	public boolean isMounted(Entity e) {
		if (!isPassenger(e) || manager == null) return false;
		return matchesMount(e, getSeat(e));
	}

	private boolean matchesMount(Entity e, Seat seat) {
		if (manager == null || seat == null) return false;
		Mount mount = manager.getPassengerSeatMap().get(e);
		if (mount == null || manager.getSeat(seat.getBone()).orElse(null) != mount
				|| !mount.getPassengers().contains(e)) return false;
		MountController controller = mountController(e);
		return controller != null && controller.getMount() == mount;
	}

	MountController mountController(Entity e) {
		return ModelEngineAPI.getMountPairManager().getController(e.getUniqueId());
	}
	public MountResult changeSeat(Entity e, Seat seat) {
		if (e == null || seat == null || seat.isOccupied()) {
			return MountResult.UNAVAILABLE;
		}
		if (e instanceof Player p && VehicleFramework.getPacketListener() != null) {
			VehicleFramework.getPacketListener().clearInput(p);
		}
		dismountPassenger(e, true);
		MountResult result = addPassenger(e, seat);
		if (result != MountResult.MOUNTED) {
			removePassenger(e);
		}
		return result;
	}
	public MountResult addPassenger(Entity e, Seat seat) {
		if (e == null || seat == null || seat.isOccupied()) {
			return MountResult.UNAVAILABLE;
		}
		if (!acceptMount(e, seat.getBone())) {
			if (e instanceof Player p) {
				PersistenceLog.mount(p, v, seat, manager != null, false);
			}
			return MountResult.REJECTED;
		}
		if(seat.getType().equals(SeatType.CAPTAIN) && e instanceof Player) {
			VehicleFramework.getLog().logEntry(((Player) e).getName()+" entered captain seat of "+v.getName()+" at "+e.getLocation().getX()+"x, "+e.getLocation().getZ()+"z");
		}
	    seat.mount(e);
		if(!isPassenger(e)) passengers.add(e);
		if (e instanceof Player p) {
			PersistenceLog.mount(p, v, seat, true, true);
		}
		return MountResult.MOUNTED;
	}

	private boolean acceptMount(Entity e, String bone) {
		if (manager == null || e == null || bone == null) {
			return false;
		}
		boolean accepted = manager.mountPassenger(bone, e, MountControllerTypes.WALKING);
		boolean attached = accepted && matchesMount(e, getSeat(bone));
		if (accepted && !attached) manager.dismountPassenger(e);
		return attached;
	}
	public void dismountPassenger(Entity e, boolean change) {
		if (manager != null) {
			manager.dismountPassenger(e);
		}
		if(!change) {
			removePassenger(e);
			if(e instanceof Player) {
				Player p = (Player) e;
				p.closeInventory();
			}
		}
		resetSeat(e);
		PersistenceLog.dismount(e, v, change);
	}
	private void removePassenger(Entity e) {
		if(isPassenger(e)) {
			passengers.remove(e);
			if(e instanceof Player) {
				Player p = (Player) e;
				v.getVehicleManager().dismount(p);
				v.removeBoard(p);
			}
			resetSeat(e);
		}
	}
	public void dismountAll() {
		mountGeneration++;
		pendingMountRetries.clear();
		for(Seat s : seats) {
			if(!s.isOccupied()) continue;
			Entity e = s.getEntity();
			dismountPassenger(e, false);
		}
	}
	public void resetSeat(Entity e) {
		for(Seat s : seats) {
			if(!s.isOccupied()) continue;
			if(s.getEntity().equals(e)) {
				s.dismount();
			}
		}
	}
	public Seat getSeat(String s) {
		for(Seat seat : seats) {
			if(seat.getBone().equalsIgnoreCase(s)) return seat;
		}
		return null;
	}
	public Seat getSeat(Entity e) {
		for(Seat seat : seats) {
			if(!seat.isOccupied()) continue;
			if(seat.getEntity().equals(e)) return seat;
		}
		return null;
	}
	
	public List<Seat> getSeats(){
		return seats;
	}
	
	public void slowTick() {
		//check that everyone is in their seats
		if(manager == null) {
			for (Seat s : new ArrayList<>(seats)) {
				if (!s.isOccupied()) continue;
				rejectOccupied(s.getEntity(), s.getBone(), false);
			}
			return;
		}
		List<Entity> verify = new ArrayList<>(passengers);
		for(Seat s : new ArrayList<>(seats)) {
			if(!s.isOccupied()) continue;
			Entity e = s.getEntity();
			verify.remove(e);
			if(isMounted(e)) continue;
			PersistenceLog.remount(e, v, s.getBone());
			// Clear stale ME membership before attempting recovery.
			manager.dismountPassenger(e);
			if (acceptMount(e, s.getBone())) {
				continue;
			}
			rejectOccupied(e, s.getBone(), true);
		}
		if(verify.size() > 0) {
			for(Entity e : verify) {
				if(e instanceof Player) {
					Player p = (Player) e;
					v.removeBoard(p);
				}
				passengers.remove(e);
			}
		}
	}

	/**
	 * Attempts one bounded delayed remount (2 ticks later) with identity, occupancy, and generation
	 * checks before escalating to a full SQLite vehicle unload/reload. Returns {@code true} if a
	 * delayed retry was scheduled or is already pending for this rider (so duplicate interactions
	 * during the 2-tick window do not bypass deduplication and trigger an immediate reload).
	 */
	public boolean scheduleDelayedMountRetry(Entity rider, String seatBone, Player notify, Runnable escalate) {
		if (v == null || v.isDestroyed() || manager == null || rider == null || seatBone == null
				|| VehicleFramework.plugin == null || rider.getUniqueId() == null) {
			return false;
		}
		java.util.UUID riderId = rider.getUniqueId();
		if (!pendingMountRetries.add(riderId)) {
			return true;
		}
		int expectedGeneration = mountGeneration;
		String vehicleUuid = v.getUUID();
		org.bukkit.scheduler.BukkitScheduler scheduler = org.bukkit.Bukkit.getScheduler();
		if (scheduler == null) {
			pendingMountRetries.remove(riderId);
			return false;
		}
		scheduler.runTaskLater(VehicleFramework.plugin, () -> {
			pendingMountRetries.remove(riderId);
			if (mountGeneration != expectedGeneration || v.isDestroyed() || manager == null) {
				return;
			}
			if (v.getVehicleManager() != null && vehicleUuid != null && v.getVehicleManager().getByUUID(vehicleUuid) != v) {
				return;
			}
			Entity currentRider = org.bukkit.Bukkit.getEntity(riderId);
			if (currentRider != rider || !rider.isValid() || rider.isDead()) {
				return;
			}
			if (rider instanceof Player player && !player.isOnline()) {
				return;
			}
			if (v.getEntity() == null || !v.getEntity().isValid() || rider.getWorld() != v.getEntity().getWorld()) {
				return;
			}
			if (getSeat(rider) != null || isPassenger(rider) || mountController(rider) != null) {
				return;
			}
			if (v.getVehicleManager() != null && v.getVehicleManager().isMountedElsewhere(rider, v)) {
				return;
			}
			Seat seat = getSeat(seatBone);
			if (seat == null || seat.isOccupied()) {
				return;
			}
			manager.dismountPassenger(rider);
			MountResult retryResult = addPassenger(rider, seat);
			if (retryResult == MountResult.MOUNTED) {
				if (rider instanceof Player player && v.getVehicleManager() != null) {
					v.getVehicleManager().markActiveRider(player, v);
				}
				return;
			}
			if (retryResult == MountResult.REJECTED && escalate != null) {
				escalate.run();
			}
		}, 2L);
		return true;
	}

	private void rejectOccupied(Entity e, String bone, boolean allowDelayedRetry) {
		dismountPassenger(e, false);
		if (v == null) {
			return;
		}
		Player notify = e instanceof Player player ? player : null;
		Runnable escalate = () -> v.getVehicleManager().recoverRejectedMount(v, e, bone, notify);
		if (allowDelayedRetry && scheduleDelayedMountRetry(e, bone, notify, escalate)) {
			return;
		}
		escalate.run();
	}
}
