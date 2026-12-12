package net.tfminecraft.vehicleframework.vehicles.component;

import java.util.List;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import com.ticxo.modelengine.api.model.ActiveModel;

import net.tfminecraft.vehicleframework.database.IncompleteComponent;
import net.tfminecraft.vehicleframework.enums.Component;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;

public class Balloon extends VehicleComponent {
    /** Health share where {@link #getLift()} reaches zero; below it the balloon sinks. */
    public static final double NEUTRAL_LIFT_HEALTH = 0.5;

    private double lift;
    private double climbSpeed;
    private double delta = 0.0;

    public Balloon(ConfigurationSection config) {
        super(Component.BALLOON, config);
        lift = config.getDouble("lift", 0.5);
        climbSpeed = Math.max(0.0, config.getDouble("climb-speed", lift));
    }

    public Balloon(Balloon another, ActiveVehicle v, ActiveModel m, IncompleteComponent ic) {
        super(another, v, m, ic);
        lift = another.getBaseLift();
        climbSpeed = another.getClimbSpeed();
        delta = another.getDelta(); // Carry over delta if needed
    }

    @Override
    public void slowTick(List<Player> nearby) {
        super.slowTick(nearby);
    }

    public double getBaseLift() {
        return lift;
    }

    public double getClimbSpeed() {
        return climbSpeed;
    }

    public void setDelta(double delta) {
        this.delta = delta;
    }

    public double getDelta() {
        double decay = climbSpeed * 0.10; // 10% of climb speed

        // Smoothly reduce delta toward 0
        if (delta > 0) {
            delta = Math.max(0, delta - decay);
        } else if (delta < 0) {
            delta = Math.min(0, delta + decay);
        }

        return delta;
    }

    private double healthLiftFactor() {
        double healthPercent = healthData.getHealthPercentage();
        if (v.isDestroyed()) healthPercent = 0;
        double h = healthPercent / 100.0; // normalize to [0, 1]

        return -6 * h * h + 11 * h - 4;
    }

    public double getLift() {
        return lift * healthLiftFactor();
    }

    public double getClimbLift() {
        return climbSpeed * healthLiftFactor();
    }
}
