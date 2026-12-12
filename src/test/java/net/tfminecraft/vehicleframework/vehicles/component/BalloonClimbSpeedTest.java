package net.tfminecraft.vehicleframework.vehicles.component;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import com.ticxo.modelengine.api.model.ActiveModel;

import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;

class BalloonClimbSpeedTest {

    @Test
    void climbSpeedDefaultsToLiftWhenOmitted() {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("health", 80.0);
        cfg.set("lift", 0.2);

        Balloon template = new Balloon(cfg);
        assertEquals(0.2, template.getBaseLift(), 1e-9);
        assertEquals(0.2, template.getClimbSpeed(), 1e-9);

        ActiveVehicle vehicle = mock(ActiveVehicle.class);
        Balloon active = new Balloon(template, vehicle, mock(ActiveModel.class), null);
        assertEquals(0.2, active.getLift(), 1e-9);
        assertEquals(0.2, active.getClimbLift(), 1e-9);
    }

    @Test
    void climbSpeedOverrideSpeedsClimbWithoutIncreasingDamagedSinkRate() {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("health", 100.0);
        cfg.set("lift", 0.2);
        cfg.set("climb-speed", 0.4);

        Balloon template = new Balloon(cfg);
        assertEquals(0.2, template.getBaseLift(), 1e-9);
        assertEquals(0.4, template.getClimbSpeed(), 1e-9);

        ActiveVehicle vehicle = mock(ActiveVehicle.class);
        Balloon active = new Balloon(template, vehicle, mock(ActiveModel.class), null);

        // Full health: climb uses climb-speed, lift uses base lift
        assertEquals(0.2, active.getLift(), 1e-9);
        assertEquals(0.4, active.getClimbLift(), 1e-9);

        // Delta decays by 10% of climbSpeed
        active.setDelta(0.4);
        assertEquals(0.36, active.getDelta(), 1e-9);

        // Damaged (destroyed => 0% health, factor = -4.0): sinks at lift * -4 = -0.8, NOT climbSpeed * -4 = -1.6
        when(vehicle.isDestroyed()).thenReturn(true);
        assertEquals(-0.8, active.getLift(), 1e-9);
        assertTrue(active.getClimbLift() < 0);
    }

    @Test
    void negativeClimbSpeedOverrideIsClampedToZero() {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("health", 100.0);
        cfg.set("lift", 0.2);
        cfg.set("climb-speed", -0.4);

        Balloon template = new Balloon(cfg);
        assertEquals(0.0, template.getClimbSpeed(), 1e-9);
    }
}
