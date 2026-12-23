package net.tfminecraft.vehicleframework.vehicles.handlers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

import com.ticxo.modelengine.api.model.ActiveModel;

import net.tfminecraft.vehicleframework.VFLogger;
import net.tfminecraft.vehicleframework.enums.Animation;
import net.tfminecraft.vehicleframework.enums.Keybind;
import net.tfminecraft.vehicleframework.enums.State;
import net.tfminecraft.vehicleframework.enums.VehicleDeath;
import net.tfminecraft.vehicleframework.util.LocationChecker;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.controller.GroundEngineLog;
import net.tfminecraft.vehicleframework.vehicles.controller.VehicleMovementController;
import net.tfminecraft.vehicleframework.vehicles.handlers.state.AnimationHandler;
import net.tfminecraft.vehicleframework.vehicles.state.Parameter;
import net.tfminecraft.vehicleframework.vehicles.state.VehicleState;
import net.tfminecraft.vehicleframework.vehicles.state.VehicleStateRules;

public class StateHandler {
	private ActiveVehicle vehicle;
	
	private VehicleState state;
	
	private HashMap<State, VehicleState> states = new HashMap<>();
	
	public StateHandler(ConfigurationSection config) {
		for (State state : State.values()) {
	        String enumString = state.name().toLowerCase();
	        if (config.contains(enumString)) {
	            states.put(state, new VehicleState(state, config.getConfigurationSection(enumString)));
	        }
	    }
	}
	
	public StateHandler(ActiveVehicle vehicle, StateHandler another) {
		this.vehicle = vehicle;
		for(Map.Entry<State, VehicleState> entry : another.getStateMap().entrySet()) {
			states.put(entry.getKey(), new VehicleState(vehicle, entry.getValue()));
		}
		for(State state : State.values()) {
			if(!states.containsKey(state)) states.put(state, new VehicleState(state, vehicle));
		}
	}
	
	public void updateModel(ActiveModel m) {
		for(Map.Entry<State, VehicleState> state : states.entrySet()) {
			state.getValue().getAnimationHandler().updateModel(m);
			state.getValue().getMoveControls().update(vehicle);
		}
	}
	
	public void setState(State s) {
		if(vehicle.isDestroyed()) return;
		if(!hasState(s)) return;
		state = states.get(s);
		state.getAnimationHandler().animate(Animation.DEFAULT);
		if(state.hasSwitchParameter()) {
			/*
			//For debugging parameters
			Player p = Bukkit.getPlayer("drefvelin");
			p.sendMessage("switched to "+state.getType().name());
			p.sendMessage("§eState parameters");
			for(Map.Entry<String, Parameter> entry : state.getSwitchParameter().getParameters().entrySet()) {
				p.sendMessage("§a"+entry.getKey()+": §cmin: §e"+entry.getValue().getMin()+", max: §e"+entry.getValue().getMax()+" §7Current: §e"+vehicle.getParameterValue(entry.getKey()));
			}
			*/
			for(Map.Entry<String, Parameter> entry : state.getSwitchParameter().getParameters().entrySet()) {
				Parameter param = entry.getValue();
				if(!param.isWithin(vehicle.getParameterValue(entry.getKey()))) {
					vehicle.kill(VehicleDeath.EXPLODE);
					/*
					for(Player p : Bukkit.getOnlinePlayers()) {
						p.sendMessage("§4PARAMETER " + entry.getKey() + " EXCEEDED!!");
					}
					*/
					return;
				}
			}
		}
	}
	public VehicleState getCurrentState() {
		return state;
	}

	// Tick
	public void tick() {
	    if (state != null) state.getMoveControls().setAnimation();
	    // A parked floating vehicle that has not moved since a full read found it on dry ground,
	    // under a second ago, stays on the ground without reading again.
	    if (state == null || !state.getMoveControls().parkedRestHolds()) swapByBlocks();

	    if (state != null && state.isBreakState()) {
	    	vehicle.applyBreakBraking();
	    }
	}

	private void swapByBlocks() {
	    Entity e = vehicle.getEntity();
	    if (e == null || e.getWorld() == null) {
	    	return;
	    }
	    World world = e.getWorld();
	    BoundingBox box = e.getBoundingBox();
	    if (box == null
	    		|| !Double.isFinite(box.getCenterX())
	    		|| !Double.isFinite(box.getMinY())
	    		|| !Double.isFinite(box.getCenterZ())) {
	    	return;
	    }
	    int centerX = (int) Math.floor(box.getCenterX());
	    int centerZ = (int) Math.floor(box.getCenterZ());
	    if (state != null && !isRingLoaded(world, centerX, centerZ)) {
	    	// Never synchronously load chunks from an occupied vehicle crossing into unloaded terrain.
	    	// A vehicle that is still spawning has no state yet and needs one, so it reads them anyway.
	    	return;
	    }

	    VehicleState floating = states.get(State.FLOATING);
	    VehicleState flying = states.get(State.FLYING);
	    boolean floatingConfigured = floating != null && !floating.isDefault();
	    boolean flyingConfigured = flying != null && !flying.isDefault();
	    // Each block read below only feeds the swap rule it is written for, so a vehicle without
	    // that state, or one whose answer is already settled, skips it. The rules see the same values.
	    boolean deepCentre = floatingConfigured && LocationChecker.hasDeepWaterAtCentre(world.getBlockAt(
			centerX, (int) Math.floor(box.getMinY()), centerZ));
	    List<Block> blocks = floatingConfigured && !deepCentre ? getBlocksBoundingBox(box, world, 0.0) : null;
	    boolean waterAtFeet = deepCentre || (blocks != null && isMostlyWater(blocks, 0.75));
	    boolean shallowWadable = waterAtFeet && !deepCentre
	    		&& LocationChecker.isMostlyShallowWadableWater(blocks, 0.75);
	    if (VehicleStateRules.shouldSwapToFloating(
	    		floatingConfigured,
	    		waterAtFeet,
			shallowWadable)) {
			swapState(State.FLOATING, "water");
		} else if (VehicleStateRules.shouldSwapToFlying(
				flyingConfigured,
				flyingConfigured && allBlocksInAir(getBlocksBoundingBox(box, world, -0.3)))) {
	        swapState(State.FLYING, "air");
	    } else {
	        swapState(State.GROUND, "ground");
	    }
	}

	private static boolean isRingLoaded(World world, int centerX, int centerZ) {
		int minCx = (centerX - 1) >> 4;
		int maxCx = (centerX + 1) >> 4;
		int minCz = (centerZ - 1) >> 4;
		int maxCz = (centerZ + 1) >> 4;
		for (int cx = minCx; cx <= maxCx; cx++) {
			for (int cz = minCz; cz <= maxCz; cz++) {
				if (!world.isChunkLoaded(cx, cz)) {
					return false;
				}
			}
		}
		return true;
	}

	private boolean isMostlyWater(List<Block> blocks, double requiredFraction) {
		int waterCount = 0;

		for (Block block : blocks) {
			if (LocationChecker.isWaterBlock(block)) {
				waterCount++;
			}
		}

		double fraction = (double) waterCount / blocks.size();
		return fraction >= requiredFraction;
	}

	// The nine distinct blocks under the box's centre. Only counted, so a list does.
	private List<Block> getBlocksBoundingBox(BoundingBox box, World world, double yOffset) {
		List<Block> blocks = new ArrayList<>(9);

		int cx = (int) Math.floor(box.getCenterX());
		int cz = (int) Math.floor(box.getCenterZ());
		int y = (int) Math.floor(box.getMinY() + yOffset);

		for (int x = cx - 1; x <= cx + 1; x++) {
			for (int z = cz - 1; z <= cz + 1; z++) {
				blocks.add(world.getBlockAt(x, y, z));
			}
		}

		return blocks;
	}

	private boolean allBlocksInAir(List<Block> blocks) {
		for (Block block : blocks) {
			if (!LocationChecker.isInAir(block.getLocation())) return false;
		}
		return true;
	}


	private void swapState(State s, String reason) {
		if(!hasState(s)) return;
		if(states.get(s) == state) return;
		if(state != null) state.getAnimationHandler().stopAllAnimations();
		VehicleState next = states.get(s);
		String from = state == null || state.getType() == null ? "none" : state.getType().name();
		String to = s == null ? "null" : s.name();
		String id = vehicle == null ? "null" : vehicle.getId();
		GroundEngineLog.append(GroundEngineLog.formatStateSwap(
				id,
				from,
				to,
				reason,
				next != null && next.isDefault()));
		// A rest settled in the state it leaves, or in the one it returns to, is about other ground.
		resetTerrainRest();
		setState(s);
	}

	/** A parked floating vehicle reads the blocks under it again next tick; see {@link VehicleMovementController#parkedRestHolds}. */
	public void resetParkedRest() {
		for (VehicleState each : states.values()) {
			each.getMoveControls().resetParkedRest();
		}
	}

	/** Every state's ground step runs each tick again; see {@link VehicleMovementController#resetTerrainRest}. */
	public void resetTerrainRest() {
		for (VehicleState each : states.values()) {
			each.getMoveControls().resetTerrainRest();
		}
	}
	
	//Currentstate getters and methods
	
	public void key(Player p, Keybind key) {
		state.key(p, key);
	}
	
	public AnimationHandler getAnimationHandler() {
		return state.getAnimationHandler();
	}
	
	public VehicleMovementController getMoveControls() {
		return state.getMoveControls();
	}
	
	public boolean hasState(State s) {
		return states.containsKey(s);
	}
	
	public VehicleState getVehicleState(State s) {
		if(!hasState(s)) return null;
		return states.get(s);
	}
	
	public HashMap<State, VehicleState> getStateMap(){
		return states;
	}
}
