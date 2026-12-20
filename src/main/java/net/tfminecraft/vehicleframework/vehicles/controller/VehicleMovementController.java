package net.tfminecraft.vehicleframework.vehicles.controller;

import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.bones.BoneRotator;
import net.tfminecraft.vehicleframework.bones.VectorBone;
import net.tfminecraft.vehicleframework.cache.Cache;
import net.tfminecraft.vehicleframework.enums.Animation;
import net.tfminecraft.vehicleframework.enums.Component;
import net.tfminecraft.vehicleframework.enums.Direction;
import net.tfminecraft.vehicleframework.enums.Input;
import net.tfminecraft.vehicleframework.enums.SeatType;
import net.tfminecraft.vehicleframework.enums.State;
import net.tfminecraft.vehicleframework.interfaces.MovementInterface;
import net.tfminecraft.vehicleframework.managers.InventoryManager;
import net.tfminecraft.vehicleframework.managers.VehicleManager;
import net.tfminecraft.vehicleframework.tracks.TrackJunction;
import net.tfminecraft.vehicleframework.util.Texts;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.component.Balloon;
import net.tfminecraft.vehicleframework.vehicles.component.Harness;
import net.tfminecraft.vehicleframework.vehicles.component.Wings;
import net.tfminecraft.vehicleframework.vehicles.component.propulsion.Throttle;
import net.tfminecraft.vehicleframework.vehicles.handlers.TowHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.state.TerrainFollowConfig;
import net.tfminecraft.vehicleframework.vehicles.seat.Seat;
import net.tfminecraft.vehicleframework.vehicles.state.VehicleState;

public class VehicleMovementController implements MovementInterface{
	protected VehicleState state;
	
	protected ActiveVehicle v;
	protected BoneRotator rotator;
	protected VectorBone vector;
	protected VehicleManager vehicleManager;
	//protected WeaponManager weaponManager;
	protected InventoryManager inv = new InventoryManager();
	protected Entity e;
	
	//Methods distributed to subcontrollers to avoid one massive class
	protected BaseController baseController = new BaseController();
	protected LiftController liftController = new LiftController();
	protected FloatController floatController = new FloatController();
	protected ThrottleController throttleController = new ThrottleController();
	protected RotateController rotateController = new RotateController();
	/** When this state's ground step may be left out for a vehicle standing idle. */
	private final TerrainRest terrainRest = new TerrainRest();
	/** When a parked floating vehicle may skip its water and state reads. */
	private final ParkedRest parkedRest = new ParkedRest();
	
	
	
	public VehicleMovementController(ActiveVehicle v, VehicleState state) {
		rotator = v.getBehaviourHandler().getRotator();
		vector = v.getBehaviourHandler().getVector();
		this.state = state;
		this.v = v;
		this.e = v.getEntity();
		vehicleManager = v.getVehicleManager();
	}
	public void input(Player p, Input i) {
		switch(i) {
			case THROTTLE_UP:
				throttleUp(p);
				break;
			case THROTTLE_DOWN:
				throttleDown(p);
				break;
			case TURN_LEFT:
				turnLeft(p);
				break;
			case TURN_RIGHT:
				turnRight(p);
				break;
			case TURN_LEFT_LOCAL:
				turnLeftLocal(p);
				break;
			case TURN_RIGHT_LOCAL:
				turnRightLocal(p);
				break;
			case JUNCTION_LEFT:
				junctionHold(p, TrackJunction.Side.LEFT);
				break;
			case JUNCTION_RIGHT:
				junctionHold(p, TrackJunction.Side.RIGHT);
				break;
			case SEAT_SELECTION:
				seatSelection(p);
				break;
			case MOVE:
				// See ActiveVehicle#pausedAtLoadedEdge: movement reads blocks around the vehicle.
				if (!v.isEdgePaused()) move();
				break;
			case PITCH_UP:
				pitchUp(p);
				break;
			case PITCH_DOWN:
				pitchDown(p);
				break;
			case ROLL_LEFT:
				rollLeft(p);
				break;
			case ROLL_RIGHT:
				rollRight(p);
				break;
			case FORWARD:
				forward(p);
				break;
			case BACKWARD:
				backward(p);
				break;
			case LIGHTS:
				v.toggleLights(p);
				break;
			case HORN:
				if(v.getSeat(p).getType().equals(SeatType.CAPTAIN)) v.honk(p);
				break;
			case UP:
				up(p);
				break;
			case DOWN:
				down(p);
				break;
			default:
				break;
			
		}
	}
	
	public void update(ActiveVehicle v) {
		rotator = v.getBehaviourHandler().getRotator();
		vector = v.getBehaviourHandler().getVector();
	}

	private void throttleUp(Player p) {
		throttleController.throttle(v, p, false);
	}

	private void throttleDown(Player p) {
		throttleController.throttle(v, p, true);
	}
	
	private void turnLeft(Player p) {
		rotateController.turnLeft(rotator, v, p);
	}

	private void turnRight(Player p) {
		rotateController.turnRight(rotator, v, p);
	}
	
	private void turnLeftLocal(Player p) {
		rotateController.turnLeftLocal(rotator, v, p);
	}

	private void turnRightLocal(Player p) {
		rotateController.turnRightLocal(rotator, v, p);
	}

	private void junctionHold(Player p, TrackJunction.Side side) {
		if (p == null || !v.isTrain()) {
			return;
		}
		if (v.getSeatHandler() == null || !v.getSeatHandler().isCaptain(p)) {
			return;
		}
		if (v.hasParent()) {
			return;
		}
		v.getTrainHandler().holdJunction(side);
	}

	private void pitchUp(Player p) {
		rotateController.pitchUp(rotator, v, p, getPitchRollRate());
	}

	private void pitchDown(Player p) {
		rotateController.pitchDown(rotator, v, p, getPitchRollRate());
	}
	private void rollLeft(Player p) {
		rotateController.rollLeft(rotator, v, p, getPitchRollRate());
	}

	private void rollRight(Player p) {
		rotateController.rollRight(rotator, v, p, getPitchRollRate());
	}
	 
	private float getPitchRollRate() {
		float rate = 0;
		if(v.hasComponent(Component.WINGS)) {
			Wings wings = (Wings) v.getComponent(Component.WINGS);
			rate = wings.getTurnRate();
		}
		return rate;
	}

	private void seatSelection(Player p) {
        try {
            inv.seatSelection(null, p, v, true); // Trigger inventory action
        } catch (Exception ex) {
            Texts.send(p, "seat.menu-failed");
            ex.printStackTrace();
        }
		
	}
	
	private void forward(Player p) {
		if(!v.getSeat(p).getType().equals(SeatType.CAPTAIN)) return;
		if (state.isBreakState()) {
			zeroBreakVelocity();
			return;
		}
		if(baseController.getDirection(v).equals(Direction.STILL)) return;
		if (applyTerrainFollow(Direction.FORWARD)) {
			return;
		}
		Vector velocity = getSimpleMovements(Direction.FORWARD);
		apply(velocity, Direction.FORWARD);
	}
	private void backward(Player p) {
		if(!v.getSeat(p).getType().equals(SeatType.CAPTAIN)) return;
		if (state.isBreakState()) {
			zeroBreakVelocity();
			return;
		}
		if(baseController.getDirection(v).equals(Direction.STILL)) return;
		if (applyTerrainFollow(Direction.BACKWARD)) {
			return;
		}
		Vector velocity = getSimpleMovements(Direction.BACKWARD);
		apply(velocity, Direction.BACKWARD);
	}

	private void move() {
		if(v.hasParent()) return;
		if (state.isBreakState()) {
			zeroBreakVelocity();
			return;
		}
		if (isParked()) {
			moveParked();
			return;
		}
		if (applyTerrainFollow(baseController.getDirection(v))) {
			return;
		}
		liftController.checkHitWall(v);
		Vector velocity = getSimpleMovements(Direction.STILL);
		if(v.shouldFloat()) velocity = floatController.calculateFloat(v, velocity);
		if(v.hasComponent(Component.WINGS) || v.hasComponent(Component.BALLOON)) velocity= liftController.calculateLift(rotator, v, velocity);
		apply(velocity, baseController.getDirection(v));
		if (!v.isTrain()) {
			rotator.rotateSmoothed(0, 0, 0);
		}
	}

	/**
	 * An engine vehicle standing on the ground with nobody aboard, no throttle and nothing in tow.
	 * The result of its MOVE step then depends on neither the heading bone nor the blocks around
	 * it, so {@link #moveParked} can apply that result directly. Checked every tick: a driver,
	 * throttle, a state change (water, open air) or a tow brings back the full step that tick.
	 * A state that follows the terrain is never parked, because its step does read the blocks
	 * under it; {@link TerrainRest} thins that step out instead once the vehicle has settled.
	 * <p>
	 * A floating vehicle with a balloon (the airships) parks too while its float scan finds no
	 * water: the balloon then sets the vertical speed as in {@link #moveParked}, and the scan
	 * changes nothing. That scan, and the state checks, are reused for up to a second while it
	 * stands still; see {@link ParkedRest}.
	 */
	boolean isParked() {
		// The terrain rule first: a terrain vehicle is never parked, and its idle check runs once,
		// in the ground step.
		if (followsTerrain() || !standsIdle(true)) {
			parkedRest.reset();
			return false;
		}
		return !v.shouldFloat() || restsDry();
	}

	/** For a floating vehicle: no water touches it, by a scan taken where it still stands, under a second ago. */
	private boolean restsDry() {
		Location here = v.getEntity().getLocation();
		long now = v.getTicks();
		if (parkedRest.holds(here, now)) {
			return true;
		}
		if (floatController.touchesWater(v)) {
			parkedRest.reset();
			return false;
		}
		parkedRest.settle(here, now);
		return true;
	}

	/**
	 * Whether this tick may keep a parked floating vehicle on the ground without reading the blocks
	 * under it: it still stands idle exactly where a full read found it dry, under a second ago.
	 * Asked by {@link net.tfminecraft.vehicleframework.vehicles.handlers.StateHandler#tick} before
	 * this tick's step, which then gets the same answer.
	 */
	public boolean parkedRestHolds() {
		return parkedRest.isSettled() && v.shouldFloat() && !followsTerrain() && standsIdle(true)
				&& parkedRest.holds(v.getEntity().getLocation(), v.getTicks());
	}

	/** Makes the next tick read the blocks under a parked floating vehicle again. */
	public void resetParkedRest() {
		parkedRest.reset();
	}

	/**
	 * Forgets a settled terrain rest, so the ground step runs every tick again until the vehicle
	 * has settled anew. For whatever changes the vehicle without going through that step: its
	 * state swapped (the rest belongs to the ground it stood on in this state), or its bone reset
	 * (the step's tilt smoothing has to bring it back, and a resting vehicle only steps once a
	 * second). A parked floating vehicle's rest is forgotten too.
	 */
	public void resetTerrainRest() {
		terrainRest.reset();
		parkedRest.reset();
	}

	/** For tests: this controller's rest. */
	TerrainRest terrainRest() {
		return terrainRest;
	}

	/** Whether this controller's state places the vehicle on the ground it reads every step. */
	private boolean followsTerrain() {
		if (state.isDefault()) {
			return false;
		}
		TerrainFollowConfig follow = state.getTerrainFollow();
		return follow != null && follow.isEnabled();
	}

	/** {@link #isParked} without the terrain rule: nothing aboard, driving, towing or burning. */
	private boolean standsIdle() {
		return standsIdle(false);
	}

	/**
	 * {@link #standsIdle()}, and with {@code allowFloat} also a floating vehicle with a balloon. Its
	 * float scan is left to the caller; a child vehicle or a break state never reaches the parked step.
	 */
	private boolean standsIdle(boolean allowFloat) {
		// The full step reads the vehicle's current state, which is this controller's.
		if (v.getCurrentState() != state || state.getType() != State.GROUND) {
			return false;
		}
		if (v.isTrain() || v.isDestroyed()) {
			return false;
		}
		if (v.shouldFloat() && !(allowFloat && v.hasComponent(Component.BALLOON)
				&& !v.hasParent() && !state.isBreakState())) {
			return false;
		}
		if (v.hasComponent(Component.HARNESS)
				|| !(v.hasComponent(Component.ENGINE) || v.hasComponent(Component.GEARED_ENGINE))) {
			return false;
		}
		Throttle throttle = v.getThrottle();
		if (throttle == null || throttle.getCurrent() != 0 || v.getAccessPanel().getSpeed() != 0) {
			return false;
		}
		if (v.getSeatHandler().hasPassengers() || v.isOnFire()) {
			return false;
		}
		if (v.hasTowHandler() && v.getTowHandler().isOccupied()) {
			return false;
		}
		Entity entity = v.getEntity();
		return entity != null && entity.isValid() && entity instanceof LivingEntity;
	}

	/**
	 * The full MOVE step for a {@link #isParked} vehicle, without its lookups. With zero speed the
	 * engine pushes nowhere, so only the vertical part is left: the ground push for plain vehicles,
	 * nothing for planes (lift needs throttle or flight), and a balloon's own climb or sink. That
	 * part, the stop of the drive animations and the rotation settling all happen as before.
	 */
	private void moveParked() {
		double y;
		if (v.hasComponent(Component.BALLOON)) {
			Balloon balloon = (Balloon) v.getComponent(Component.BALLOON);
			// Reading the delta decays it, exactly as the lift step does every tick.
			y = LiftController.balloonVerticalY(balloon.getLift(), balloon.getDelta());
		} else if (v.hasComponent(Component.WINGS)) {
			y = 0;
		} else {
			y = BaseController.GROUND_PUSH_Y;
		}
		apply(new Vector(0, y, 0), Direction.STILL);
		rotator.rotateSmoothed(0, 0, 0);
	}

	private void up(Player p) {
		if(!v.getSeat(p).getType().equals(SeatType.CAPTAIN)) return;
		if (!v.hasComponent(Component.BALLOON)) return;
		Balloon balloon = (Balloon) v.getComponent(Component.BALLOON);
		double lift = balloon.getClimbLift();
		if (lift < 0) return;
		Vector velocity = v.getEntity().getVelocity();
		velocity.setY(lift);
		v.getEntity().setVelocity(velocity);
		balloon.setDelta(lift); // Set delta instead of directly setting velocity
	}

	private void down(Player p) {
		if(!v.getSeat(p).getType().equals(SeatType.CAPTAIN)) return;
		if (!v.hasComponent(Component.BALLOON)) return;
		Balloon balloon = (Balloon) v.getComponent(Component.BALLOON);
		double lift = balloon.getClimbSpeed();
		if (lift < 0) return;
		Vector velocity = v.getEntity().getVelocity();
		if(velocity.getY() < -lift) return;
		velocity.setY(-lift);
		v.getEntity().setVelocity(velocity);
		balloon.setDelta(-lift); // Set delta to negative for downward force
	}
	
	private boolean applyTerrainFollow(Direction dir) {
		if (state.isDefault()) {
			return false;
		}
		TerrainFollowConfig follow = state.getTerrainFollow();
		if (follow == null || !follow.isEnabled()) {
			return false;
		}
		if (v.isTrain()) {
			return false;
		}
		// The debug view draws the probes from inside the step, so it keeps every step. The ground
		// engine log does not: with it on, a resting vehicle logs one step a second, not twenty.
		boolean idle = !Cache.terrainFollowDebug && standsIdle();
		Location before = idle ? e.getLocation() : null;
		if (idle && terrainRest.skip(before.getX(), before.getY(), before.getZ())) {
			// Settled and found where the last step left it: that step would put it here again.
			Vector none = new Vector();
			e.setVelocity(none);
			propagate(none, dir);
			animateMove(dir);
			return true;
		}
		TerrainFollowEngine.Result result = TerrainFollowEngine.step(v, vector, dir, baseController, follow);
		if (result == null) {
			terrainRest.reset();
			return true;
		}
		if (idle) {
			TerrainFollowMath.Tilt tilt = result.tilt;
			terrainRest.observe(
					before.getX(), before.getY(), before.getZ(),
					result.location.getX(), result.location.getY(), result.location.getZ(),
					result.velocity.lengthSquared() > 0,
					tilt != null, tilt == null ? 0 : tilt.pitchDeg, tilt == null ? 0 : tilt.rollDeg);
		} else {
			terrainRest.reset();
		}
		if (isFiniteLocation(result.location)) {
			e.teleport(result.location);
		}
		Vector safeVelocity = isFiniteVector(result.velocity) ? result.velocity : new Vector(0, 0, 0);
		e.setVelocity(safeVelocity);
		if (v.hasComponent(Component.HARNESS)) {
			((Harness) v.getComponent(Component.HARNESS)).syncMountedEntities();
		}
		if (result.tilt != null && Float.isFinite(result.tilt.pitchDeg) && Float.isFinite(result.tilt.rollDeg)) {
			rotator.rotateToTarget(
					rotator.getDriveYaw(),
					result.tilt.pitchDeg,
					result.tilt.rollDeg,
					0.25f,
					true,
					true,
					true);
		}
		propagate(safeVelocity, dir);
		if (!v.isTrain()) {
			animateMove(dir);
		}
		return true;
	}

	private Vector getSimpleMovements(Direction dir) {
		Vector velocity = baseController.calculateMoveVector(v, vector, dir);
		velocity = baseController.climbVector(v, velocity);
		velocity = flatten(velocity);
		return velocity;
	}

	private Vector flatten(Vector velocity) {
		if(!v.hasComponent(Component.WINGS)) {
			if(v.getCurrentState().getType().equals(State.FLOATING) && !v.shouldFloat()) {
				velocity.setY(0);
			}
			return velocity;
		}
		if(!v.hasComponent(Component.ENGINE)) return velocity;
		if(v.getThrottle().getCurrent() < 20) {
			Location below = v.getLocation().clone().add(0, -0.5, 0);
			if (below.getWorld() != null
					&& below.getWorld().isChunkLoaded(below.getBlockX() >> 4, below.getBlockZ() >> 4)
					&& !below.getBlock().isPassable()) {
				velocity.setY(0);
			}
		}
		return velocity;
	}

	private static boolean isFiniteLocation(Location loc) {
		return loc != null
				&& Double.isFinite(loc.getX())
				&& Double.isFinite(loc.getY())
				&& Double.isFinite(loc.getZ())
				&& Float.isFinite(loc.getYaw())
				&& Float.isFinite(loc.getPitch());
	}

	private static boolean isFiniteVector(Vector vec) {
		return vec != null
				&& Double.isFinite(vec.getX())
				&& Double.isFinite(vec.getY())
				&& Double.isFinite(vec.getZ());
	}
	
	public void setAnimation() {
		if(v.shouldAutoMove()) return;
		if(v.hasParent()) return;
		if(e.getVelocity().length() < 0.08) {
			animateMove(Direction.STILL);
			propagate(e.getVelocity(), Direction.STILL);
		}
	}
	
	private void apply(Vector velocity, Direction dir) {
		if(state.isDefault()) return;
		if (state.isBreakState()) return;
		if(System.currentTimeMillis()-5000 > v.getSpawnTime()) {
			if(v.isTrain()) {
				v.getTrainHandler().splineTick();
			} else {
				e.setVelocity(velocity);
			}
		} else {
			e.setVelocity(velocity);
		}
		propagate(velocity, dir);
		
		if(!v.isTrain()) animateMove(dir);
	}
	
	private void propagate(Vector velocity, Direction dir) {
		if(v.hasTowHandler()) {
			TowHandler h = v.getTowHandler();
			Seat s = h.getTowPoint();
			if(s.isOccupied()) {
				h.animate(dir);
				s.getEntity().setVelocity(velocity);
			}
		}
	}
	
	public void animateMove(Direction dir) {
		if(dir.equals(Direction.STILL)) {
			v.stopAnimation(Animation.FORWARD);
			v.stopAnimation(Animation.BACKWARD);
			return;
		}
		if(dir.equals(Direction.FORWARD)) {
			v.animate(Animation.FORWARD);
		}
		if(dir.equals(Direction.BACKWARD)) {
			v.animate(Animation.BACKWARD);
		}
	}
	
	public BaseController getBaseController() {
		return baseController;
	}
	public LiftController getLiftController() {
		return liftController;
	}
	public FloatController getFloatController() {
		return floatController;
	}
	public ThrottleController getThrottleController() {
		return throttleController;
	}
	public RotateController getRotateController() {
		return rotateController;
	}

	private void zeroBreakVelocity() {
		Vector velocity = e.getVelocity();
		velocity.setX(0);
		velocity.setZ(0);
		e.setVelocity(velocity);
	}
	
	

}
