package net.tfminecraft.vehicleframework.vehicles.controller;

import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import net.tfminecraft.vehicleframework.bones.VectorBone;
import net.tfminecraft.vehicleframework.enums.Component;
import net.tfminecraft.vehicleframework.enums.Direction;
import net.tfminecraft.vehicleframework.enums.State;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.component.Harness;

public class BaseController {

	/** Vertical speed that keeps a grounded vehicle without wings or a balloon pressed down. */
	static final double GROUND_PUSH_Y = -0.49;
	
	public Vector climbVector(ActiveVehicle v, Vector velocity) {
		return velocity;
	}

	public Vector horizontalMoveVector(ActiveVehicle v, VectorBone vector, Direction dir) {
		Entity e = v.getEntity();
		Vector velocity = v.getEntity().getVelocity();
		if(v.hasComponent(Component.ENGINE) || v.hasComponent(Component.GEARED_ENGINE)) velocity = engineVector(v, vector, e, velocity);
		if(v.hasComponent(Component.HARNESS)) velocity = harnessVector(v, vector, e, velocity, dir);
		velocity = velocity.clone();
		velocity.setY(0);
		return velocity;
	}
	
	public Vector calculateMoveVector(ActiveVehicle v, VectorBone vector, Direction dir) {
		Entity e = v.getEntity();
		Vector velocity = v.getEntity().getVelocity();
		double y = velocity.getY();
		if(v.hasComponent(Component.ENGINE) || v.hasComponent(Component.GEARED_ENGINE)) velocity = engineVector(v, vector, e, velocity);
		if(v.hasComponent(Component.HARNESS)) velocity = harnessVector(v, vector, e, velocity, dir);
		velocity = setY(v, velocity, y);
		return velocity;
	}
	
	private Vector setY(ActiveVehicle v, Vector velocity, double y) {
		if(v.getCurrentState().getType().equals(State.GROUND)
				&& !v.hasComponent(Component.WINGS)
				&& !v.hasComponent(Component.BALLOON)) {
			velocity.setY(GROUND_PUSH_Y);
		}
		if(v.shouldFloat()) {
			velocity.setY(y);
		}
		return velocity;
	}
	
	private Vector harnessVector(ActiveVehicle v, VectorBone vector, Entity e, Vector velocity, Direction dir) {
		Harness h = (Harness) v.getComponent(Component.HARNESS);
		if(h.hasMounts() && e != null && e.isValid() && e instanceof LivingEntity && vector != null) {
        	Vector direction = safeUnitDirection(vector.getVector());
        	double speed = h.getSpeed();
        	if (direction == null || !Double.isFinite(speed)) {
        		return new Vector(0, 0, 0);
        	}

        	if(dir.equals(Direction.FORWARD)) velocity = direction.multiply(speed); // Forward velocity  
        	if(dir.equals(Direction.BACKWARD)) velocity = direction.multiply(speed*-0.3); // Backward velocity  
        	
        }
		return velocity;
	}
	
	private Vector engineVector(ActiveVehicle v, VectorBone vector, Entity e, Vector velocity) {
		if (e != null && e.isValid() && e instanceof LivingEntity && vector != null) {
        	Vector direction = safeUnitDirection(vector.getVector());
        	if (direction == null) {
        		return new Vector(0, 0, 0);
        	}
			if(v.getCurrentState().getType().equals(State.FLYING) && v.hasComponent(Component.WINGS) && (v.getThrottle() != null && v.getThrottle().getCurrent() <= 10)) {
				double scale = (20-v.getThrottle().getCurrent())/20.0;
				//So you dont just stop mid air
				velocity = direction.multiply(0.65*scale); // Forward velocity 
			} else{
				double speed = v.getAccessPanel().getSpeed();
				if (!Double.isFinite(speed)) {
					return new Vector(0, 0, 0);
				}
				velocity = direction.multiply(speed); // Forward velocity 
			}
        }
		return velocity;
	}

	private static Vector safeUnitDirection(Vector raw) {
		if (raw == null || !Double.isFinite(raw.lengthSquared()) || raw.lengthSquared() < 1e-12) {
			return null;
		}
		return raw.clone().normalize();
	}
	
	public Direction getDirection(ActiveVehicle v) {
		if(v.hasComponent(Component.HARNESS)) {
			Harness h = (Harness) v.getComponent(Component.HARNESS);
			if(!h.hasMounts()) return Direction.STILL;
			return Direction.MOVING;
		}
		if(v.getAccessPanel().getSpeed() == 0) {
			return Direction.STILL;
		}
		if(v.getAccessPanel().isReverse()) return Direction.BACKWARD;
		return Direction.FORWARD;
	}
}
