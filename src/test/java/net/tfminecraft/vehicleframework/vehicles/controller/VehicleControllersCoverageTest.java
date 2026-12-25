package net.tfminecraft.vehicleframework.vehicles.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.*;
import java.util.function.Function;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.scoreboard.*;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.*;
import com.ticxo.modelengine.api.ModelEngineAPI;
import com.ticxo.modelengine.api.animation.BlueprintAnimation;
import com.ticxo.modelengine.api.animation.property.IAnimationProperty;
import com.ticxo.modelengine.api.generator.blueprint.ModelBlueprint;
import com.ticxo.modelengine.api.model.ActiveModel;
import net.tfminecraft.vehicleframework.enums.Animation;
import net.tfminecraft.vehicleframework.enums.Component;
import net.tfminecraft.vehicleframework.enums.Direction;
import net.tfminecraft.vehicleframework.enums.Keybind;
import net.tfminecraft.vehicleframework.enums.State;
import net.tfminecraft.vehicleframework.enums.VehicleDeath;
import net.tfminecraft.vehicleframework.util.Said;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.component.*;
import net.tfminecraft.vehicleframework.vehicles.handlers.StateHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.state.*;
import net.tfminecraft.vehicleframework.vehicles.state.*;
import net.tfminecraft.vehicleframework.weapons.ActiveWeapon;

class VehicleControllersCoverageTest {
    @BeforeAll static void registry() { net.tfminecraft.vehicleframework.test.RegistryFixture.initialize(); }
    private final List<AutoCloseable> scopes = new ArrayList<>();
    @AfterEach void closeScopes() throws Exception {
        Collections.reverse(scopes); for (AutoCloseable scope : scopes) scope.close();
    }
    private <T extends AutoCloseable> T keep(T scope) { scopes.add(scope); return scope; }

    @Test void floatingRequiresAValidLivingEntityInEnoughWater() {
        Water f = new Water(); Vector motion = new Vector(1, -.2, 3); FloatController controller = new FloatController();
        when(f.vehicle.shouldFloat()).thenReturn(false);
        assertSame(motion, controller.calculateFloat(f.vehicle, motion)); assertEquals(-.2, motion.getY());
        when(f.vehicle.shouldFloat()).thenReturn(true); when(f.vehicle.getEntity()).thenReturn(null);
        assertEquals(-.2, controller.calculateFloat(f.vehicle, motion).getY());
        when(f.vehicle.getEntity()).thenReturn(f.entity); when(f.entity.isValid()).thenReturn(false);
        assertEquals(-.2, controller.calculateFloat(f.vehicle, motion).getY());
        Entity other = mock(Entity.class); when(other.isValid()).thenReturn(true); when(f.vehicle.getEntity()).thenReturn(other);
        assertEquals(-.2, controller.calculateFloat(f.vehicle, motion).getY());
        when(f.vehicle.getEntity()).thenReturn(f.entity); when(f.entity.isValid()).thenReturn(true);
        assertEquals(-.2, controller.calculateFloat(f.vehicle, motion).getY());
        f.grid.fill = p -> p.y == 64 ? Material.WATER : Material.AIR; f.location.setY(64.5);
        assertEquals(-FloatController.BOB_SPEED / 2, controller.calculateFloat(f.vehicle, motion).getY(), 1e-9);
        assertEquals(1, motion.getX()); assertEquals(3, motion.getZ());
    }

    @Test void deeplySubmergedBoatsRiseEvenWhenTheSurfaceIsOutsideTheScan() {
        Water f = new Water(); f.grid.fill = p -> Material.WATER;
        assertEquals(FloatController.BOB_SPEED, new FloatController().calculateFloat(f.vehicle, new Vector()).getY());
    }

    @Test void partialEdgeWaterWithoutACentreSurfacePreservesVerticalMotion() {
        Water f = new Water(); when(f.entity.getBoundingBox()).thenReturn(new BoundingBox(0, 64, 0, 2, 65, 2));
        f.grid.fill = p -> p.x > 0 && p.y == 64 ? Material.WATER : Material.AIR;
        assertEquals(.25, new FloatController().calculateFloat(f.vehicle, new Vector(0, .25, 0)).getY());
    }

    @Test void buoyancyFlipsAtTheDepthBoundsAndCapsGravityDrivenDescent() {
        Water f = new Water(); f.grid.fill = p -> p.y <= 64 ? Material.WATER : Material.AIR;
        FloatController controller = new FloatController(); f.location.setY(64);
        assertEquals(FloatController.BOB_SPEED, controller.calculateFloat(f.vehicle, new Vector()).getY());
        f.location.setY(64.5); when(f.entity.hasGravity()).thenReturn(true); when(f.entity.getVelocity()).thenReturn(new Vector(0, -2, 0));
        assertEquals(-FloatController.BOB_SPEED / 2, controller.calculateFloat(f.vehicle, new Vector()).getY());
        f.location.setY(64.2); when(f.entity.getVelocity()).thenReturn(new Vector(0, .2, 0));
        assertEquals(0, controller.calculateFloat(f.vehicle, new Vector()).getY());
        when(f.entity.hasGravity()).thenReturn(false);
        assertEquals(-FloatController.BOB_SPEED / 2, controller.calculateFloat(f.vehicle, new Vector()).getY());
        f.location.setY(64); assertEquals(FloatController.BOB_SPEED, controller.calculateFloat(f.vehicle, new Vector()).getY());
        f.location.setY(64.2); assertEquals(FloatController.BOB_SPEED, controller.calculateFloat(f.vehicle, new Vector()).getY());
    }

    @Test void forwardWaterRiseAddsBoundedLiftButLevelAndMissingWaterDoNot() {
        Water f = new Water(); when(f.vehicle.getAccessPanel().getSpeed()).thenReturn(.2);
        f.grid.fill = p -> p.y <= (p.z >= 1 ? 65 : 64) ? Material.WATER : Material.AIR;
        FloatController c = new FloatController(); assertEquals(FloatController.BOB_SPEED + .3, c.calculateFloat(f.vehicle, new Vector()).getY());
        f.grid.fill = p -> p.y <= 64 ? Material.WATER : Material.AIR;
        assertEquals(FloatController.BOB_SPEED, c.calculateFloat(f.vehicle, new Vector()).getY());
        f.grid.fill = p -> p.z >= 1 ? Material.AIR : p.y <= 64 ? Material.WATER : Material.AIR;
        assertEquals(FloatController.BOB_SPEED, c.calculateFloat(f.vehicle, new Vector()).getY());
        f.grid.fill = p -> Material.WATER;
        assertEquals(FloatController.BOB_SPEED, c.calculateFloat(f.vehicle, new Vector()).getY());
        f.location.setPitch(90); assertEquals(FloatController.BOB_SPEED, c.calculateFloat(f.vehicle, new Vector()).getY());
    }

    @Test void destroyedAndFloodedHullsDescendWhileSubmergedOrDrainedHullsRecover() {
        Water f = new Water(); f.grid.fill = p -> p.y <= 64 ? Material.WATER : Material.AIR;
        FloatController c = new FloatController(); when(f.vehicle.isDestroyed()).thenReturn(true);
        assertEquals(-.03, c.calculateFloat(f.vehicle, new Vector()).getY());
        when(f.vehicle.isDestroyed()).thenReturn(false);
        SinkableHull hull = mock(SinkableHull.class); when(f.vehicle.getComponent(Component.HULL)).thenReturn(hull);
        when(hull.hasSinkProgress()).thenReturn(true); when(hull.isSinking()).thenReturn(true); when(hull.getSinkProgress()).thenReturn(40);
        assertEquals(-.004, c.calculateFloat(f.vehicle, new Vector()).getY());
        f.grid.fill = p -> Material.WATER; assertEquals(.006, c.calculateFloat(f.vehicle, new Vector()).getY());
        when(hull.isSinking()).thenReturn(false); assertEquals(.006, c.calculateFloat(f.vehicle, new Vector()).getY());
    }

    @Test void lilyPadScanRunsOnTheFirstTickThenOnlyAfterTheBoatEntersAnotherBlock() {
        Water f = new Water(); FloatController c = new FloatController();
        f.grid.fill = p -> p.equals(new Cell(1, 65, 0)) ? Material.LILY_PAD : p.y <= 64 ? Material.WATER : Material.AIR;
        c.calculateFloat(f.vehicle, new Vector()); verify(f.grid.block(1, 65, 0), times(1)).breakNaturally();
        f.location.setX(.9); f.location.setY(64.4); c.calculateFloat(f.vehicle, new Vector());
        verify(f.grid.block(1, 65, 0), times(1)).breakNaturally();
        f.location.setX(1.1); c.calculateFloat(f.vehicle, new Vector()); verify(f.grid.block(1, 65, 0), times(2)).breakNaturally();
        f.location.setY(63.5); c.calculateFloat(f.vehicle, new Vector()); verify(f.grid.block(1, 65, 0), times(3)).breakNaturally();
        World other = mock(World.class); when(other.isChunkLoaded(anyInt(), anyInt())).thenReturn(true); when(other.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(f.grid.block(1, 65, 0));
        when(f.entity.getWorld()).thenReturn(other); c.calculateFloat(f.vehicle, new Vector());
        verify(f.grid.block(1, 65, 0), atLeast(4)).breakNaturally();
    }

    @Test void lilyPadScanClimbsEachColumnToTheSurfaceAndStopsAtTheFirstAir() {
        Water f = new Water(); when(f.entity.getBoundingBox()).thenReturn(new BoundingBox(.2, 60, .2, .8, 70, .8));
        // A sinking hull deep under the surface, with a riverbank step where the water stands higher.
        f.grid.fill = p -> p.x == -1 ? (p.y <= 66 ? Material.DIRT : p.y == 67 ? Material.WATER : p.y == 68 ? Material.LILY_PAD : Material.AIR)
                : p.equals(new Cell(0, 67, 0)) ? Material.LILY_PAD : p.y <= 66 ? Material.WATER : Material.CAVE_AIR;
        new FloatController().calculateFloat(f.vehicle, new Vector());
        verify(f.grid.block(0, 67, 0)).breakNaturally(); verify(f.grid.block(-1, 68, 0)).breakNaturally();
        verify(f.grid.block(0, 69, 0), never()).getType(); verify(f.grid.block(1, 68, 0), never()).getType();
        verify(f.grid.block(-1, 70, 0), never()).getType();
        assertTrue(FloatController.isAir(Material.AIR)); assertTrue(FloatController.isAir(Material.VOID_AIR));
        assertFalse(FloatController.isAir(Material.WATER));
    }

    @Test void noGravityArmorStandUsesCollisionMovementAndBreaksNearbyLilyPads() {
        Water f = new Water(); ArmorStand stand = mock(ArmorStand.class); f.bind(stand);
        f.grid.fill = p -> p.equals(new Cell(1, 64, 0)) ? Material.LILY_PAD : p.y <= 64 ? Material.WATER : Material.AIR;
        var api = keep(mockStatic(ModelEngineAPI.class, RETURNS_DEEP_STUBS)); var handler = ModelEngineAPI.getEntityHandler();
        assertEquals(0, new FloatController().calculateFloat(f.vehicle, new Vector()).getY());
        verify(handler).move(stand, 0, FloatController.BOB_SPEED, 0);
        verify(f.grid.block(1, 64, 0)).breakNaturally();
        verify(f.grid.world).playSound(eq(new Location(f.grid.world, 1, 64, 0)), eq(Sound.BLOCK_GRASS_BREAK), eq(1f), eq(1f));
    }

    @Test void animationStopSkipsAbsentAndIdleEntriesAndStillStopsLaterPlayingEntries() {
        ActiveModel model = mock(ActiveModel.class, RETURNS_DEEP_STUBS);
        BlueprintAnimation idle = mock(BlueprintAnimation.class), active = mock(BlueprintAnimation.class);
        when(model.getBlueprint().getAnimations()).thenReturn(Map.of("idle", idle, "active", active));
        when(model.getAnimationHandler().isPlayingAnimation("active")).thenReturn(true);
        YamlConfiguration config = yaml(); config.set("forward", List.of("missing", "idle", "active"));
        AnimationHandler handler = new AnimationHandler(model, new AnimationHandler(config));
        handler.stop(Animation.FORWARD); verify(model.getAnimationHandler()).stopAnimation("active");
        verify(model.getAnimationHandler(), never()).stopAnimation("missing"); verify(model.getAnimationHandler(), never()).stopAnimation("idle");
    }

    @Test void animationCommandsHonorConfiguredListsIndicesCurrentPlaybackAndSpeed() {
        keep(mockStatic(ModelEngineAPI.class, RETURNS_DEEP_STUBS));
        ActiveModel model = mock(ActiveModel.class, RETURNS_DEEP_STUBS); ModelBlueprint blueprint = mock(ModelBlueprint.class);
        when(model.getBlueprint()).thenReturn(blueprint); Map<String, BlueprintAnimation> clips = new HashMap<>();
        Map<String, IAnimationProperty> playing = new HashMap<>(); when(blueprint.getAnimations()).thenReturn(clips);
        YamlConfiguration config = yaml();
        for (Animation animation : Animation.values()) {
            String name = animation.name().toLowerCase(); BlueprintAnimation clip = new BlueprintAnimation(blueprint, name); clip.setLength(1);
            clip.setLoopMode(BlueprintAnimation.LoopMode.LOOP); clips.put(name, clip); config.set(name, List.of(name));
        }
        var engine = model.getAnimationHandler();
        when(engine.isPlayingAnimation(anyString())).thenAnswer(c -> playing.containsKey(c.getArgument(0)));
        when(engine.getAnimation(anyString())).thenAnswer(c -> playing.get(c.getArgument(0)));
        when(engine.playAnimation(any(IAnimationProperty.class), eq(true))).thenAnswer(c -> { IAnimationProperty property = c.getArgument(0); playing.put(property.getName(), property); return true; });
        doAnswer(c -> { playing.remove(c.getArgument(0)); return null; }).when(engine).stopAnimation(anyString());
        AnimationHandler template = new AnimationHandler(config), handler = new AnimationHandler(model, template);
        assertEquals(List.of("forward"), handler.get(Animation.FORWARD)); assertTrue(handler.hasModel());
        for (Animation animation : Animation.values()) handler.animate(animation);
        assertTrue(playing.containsKey("die")); handler.animate("die"); handler.animate("missing");
        verify(engine, times(Animation.values().length)).playAnimation(any(IAnimationProperty.class), eq(true));
        handler.animate(Animation.FORWARD, 5); handler.animate(Animation.FORWARD, 0); assertTrue(playing.containsKey("forward"));
        IAnimationProperty forward = mock(IAnimationProperty.class); playing.put("forward", forward);
        handler.setSpeed(Animation.FORWARD, 2); verify(forward).setSpeed(2); playing.remove("forward"); handler.setSpeed(Animation.FORWARD, 3);
        handler.stopAllAnimations(); assertTrue(playing.isEmpty());
        AnimationHandler unbound = new AnimationHandler(); unbound.setSpeed(Animation.FORWARD, 1); unbound.animateWheels(Direction.FORWARD, 1);
        assertFalse(unbound.hasModel()); handler.updateModel(model); assertTrue(handler.hasModel());
    }

    @Test void wheelAnimationSkipsMissingClipsAndStartsTheRemainingConfiguredLoop() {
        keep(mockStatic(ModelEngineAPI.class, RETURNS_DEEP_STUBS));
        ActiveModel model = mock(ActiveModel.class, RETURNS_DEEP_STUBS); ModelBlueprint blueprint = mock(ModelBlueprint.class);
        when(model.getBlueprint()).thenReturn(blueprint); BlueprintAnimation clip = new BlueprintAnimation(blueprint, "wheels");
        clip.setLength(2); clip.setLoopMode(BlueprintAnimation.LoopMode.LOOP); when(blueprint.getAnimations()).thenReturn(Map.of("wheels", clip));
        when(model.getAnimationHandler().getAnimation(anyString())).thenReturn(null);
        YamlConfiguration config = yaml(); config.set("forward", List.of("missing", "wheels"));
        AnimationHandler handler = new AnimationHandler(model, new AnimationHandler(config)); handler.animateWheels(Direction.FORWARD, 1);
        ArgumentCaptor<IAnimationProperty> started = ArgumentCaptor.forClass(IAnimationProperty.class);
        verify(model.getAnimationHandler()).playAnimation(started.capture(), eq(true)); assertEquals("wheels", started.getValue().getName());
        assertEquals(2, started.getValue().getSpeed());
    }

    @Test void terrainSettingsUseDefaultsAndCopyConfiguredGroundProbes() {
        TerrainFollowConfig defaults = TerrainFollowConfig.from(null); assertFalse(defaults.isEnabled());
        assertEquals(1, defaults.getStepHeight()); assertEquals(.25, defaults.getSnapSpeed()); assertEquals(3, defaults.getClimbLeadTicks());
        assertEquals(1, defaults.getClimbLeadFactor()); assertEquals(.08, defaults.getAirGravity()); assertEquals(.98, defaults.getAirDrag());
        assertFalse(defaults.hasGroundProbes());
        List<String> probes = new ArrayList<>(List.of("front"));
        TerrainFollowConfig custom = new TerrainFollowConfig(true, 2, .4, 4, 2, .1, .9, probes); probes.add("back");
        assertEquals(List.of("front"), custom.getGroundProbes()); assertTrue(custom.hasGroundProbes());
        assertThrows(UnsupportedOperationException.class, () -> custom.getGroundProbes().add("side"));
        assertTrue(new TerrainFollowConfig(true, 1, 1, 1, 1, 1, 1, null).getGroundProbes().isEmpty());
    }

    @Test void configuredStatesRetainInputsAndBoundsAndFillMissingDefaults() {
        Water f = new Water(); YamlConfiguration config = yaml();
        config.set("ground.keybinds.W", "lights"); config.set("ground.animations.default", List.of());
        config.set("ground.climb", 1); config.set("ground.break", true); config.set("ground.terrain-follow", true);
        config.set("ground.ground-probes", List.of("left", "right"));
        config.set("ground.switch-parameters.velocity.x", "-1,1"); config.set("ground.switch-parameters.velocity.y", "-2,2");
        config.set("ground.switch-parameters.velocity.z", "-3,3"); config.set("ground.switch-parameters.rotations.yaw", "-90,90");
        config.set("ground.switch-parameters.rotations.pitch", "-45,45"); config.set("ground.switch-parameters.rotations.roll", "-30,30");
        StateHandler template = new StateHandler(config); StateHandler handler = new StateHandler(f.vehicle, template);
        assertFalse(template.hasState(State.FLOATING)); assertNull(template.getVehicleState(State.FLOATING));
        handler.setState(State.GROUND); VehicleState current = handler.getCurrentState();
        assertEquals(State.GROUND, current.getType()); assertFalse(current.isDefault()); assertTrue(current.isBreakState());
        assertTrue(current.getClimbHandler().canClimb()); assertTrue(current.getTerrainFollow().isEnabled());
        assertEquals(List.of("left", "right"), current.getTerrainFollow().getGroundProbes());
        assertEquals(6, current.getSwitchParameter().getParameters().size());
        Parameter bounds = current.getSwitchParameter().getParameters().get("vX");
        assertEquals(-1, bounds.getMin()); assertEquals(1, bounds.getMax()); assertTrue(bounds.isWithin(-1)); assertFalse(bounds.isWithin(2));
        assertFalse(new Parameter(-1, 1).isWithin(-2));
        Player pilot = mock(Player.class); handler.key(pilot, Keybind.W); verify(f.vehicle).toggleLights(pilot);
        assertSame(current.getAnimationHandler(), handler.getAnimationHandler()); assertSame(current.getMoveControls(), handler.getMoveControls());
        assertTrue(handler.getVehicleState(State.FLYING).isDefault()); assertFalse(handler.getVehicleState(State.FLYING).hasSwitchParameter());
        handler.updateModel(mock(ActiveModel.class)); assertTrue(current.getAnimationHandler().hasModel());
        when(f.vehicle.getParameterValue("vY")).thenReturn(3d); handler.setState(State.GROUND); verify(f.vehicle).kill(VehicleDeath.EXPLODE);
        when(f.vehicle.isDestroyed()).thenReturn(true); handler.setState(State.FLYING); assertSame(current, handler.getCurrentState());
        when(f.vehicle.isDestroyed()).thenReturn(false); handler.setState(null); assertSame(current, handler.getCurrentState());
    }

    @Test void stateTicksSelectDeepWaterAirAndGroundAndBrakeConfiguredGroundState() {
        Water f = new Water(); YamlConfiguration config = yaml(); config.createSection("floating"); config.createSection("flying"); config.set("ground.break", true);
        StateHandler handler = new StateHandler(f.vehicle, new StateHandler(config));
        when(f.vehicle.getStateHandler()).thenReturn(handler);
        f.grid.fill = p -> p.y <= 66 ? Material.WATER : Material.AIR;
        handler.tick(); assertEquals(State.FLOATING, handler.getCurrentState().getType());
        handler.tick(); assertEquals(State.FLOATING, handler.getCurrentState().getType());
        f.grid.fill = p -> Material.AIR; handler.tick(); assertEquals(State.FLYING, handler.getCurrentState().getType());
        f.grid.fill = p -> p.y < 64 ? Material.STONE : Material.AIR;
        handler.tick(); assertEquals(State.GROUND, handler.getCurrentState().getType()); verify(f.vehicle).applyBreakBraking();
        f.grid.fill = p -> p.y == 64 ? Material.WATER : p.y < 64 ? Material.STONE : Material.AIR;
        handler.tick(); assertEquals(State.GROUND, handler.getCurrentState().getType());
    }

    @Test void anUnloadedNeighbourChunkOnlyDelaysAVehicleThatAlreadyHasAState() {
        Water f = new Water(); YamlConfiguration config = yaml(); config.createSection("flying");
        when(f.grid.world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false);
        StateHandler handler = new StateHandler(f.vehicle, new StateHandler(config));
        f.grid.fill = p -> Material.AIR;
        // Spawning needs a state for its first animation, whatever is loaded around it.
        handler.tick(); assertEquals(State.FLYING, handler.getCurrentState().getType());
        // In flight it keeps that state and never loads the next chunk to read it.
        f.grid.fill = p -> p.y < 64 ? Material.STONE : Material.AIR; clearInvocations(f.grid.world);
        handler.tick(); assertEquals(State.FLYING, handler.getCurrentState().getType());
        verify(f.grid.world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
        when(f.grid.world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        handler.tick(); assertEquals(State.GROUND, handler.getCurrentState().getType());
    }

    @Test void aStateSwapForgetsEveryStatesTerrainRest() {
        Water f = new Water(); YamlConfiguration config = yaml(); config.createSection("floating");
        StateHandler handler = new StateHandler(f.vehicle, new StateHandler(config));
        f.grid.fill = p -> p.y < 64 ? Material.STONE : Material.AIR;
        handler.tick(); assertEquals(State.GROUND, handler.getCurrentState().getType());
        TerrainRest ground = handler.getVehicleState(State.GROUND).getMoveControls().terrainRest();
        TerrainRest floating = handler.getVehicleState(State.FLOATING).getMoveControls().terrainRest();
        for (TerrainRest rest : List.of(ground, floating)) {
            for (int i = 0; i < TerrainRest.SETTLE_STEPS; i++) rest.observe(8, 64, 8, 8, 64, 8, false, false, 0f, 0f);
            assertTrue(rest.settled());
        }
        // Staying in the same state leaves a rest alone.
        handler.tick(); assertTrue(ground.settled()); assertTrue(floating.settled());
        // Water rises over it: whatever either state had settled on is no longer the ground it stands on.
        f.grid.fill = p -> p.y <= 66 ? Material.WATER : Material.AIR;
        handler.tick(); assertEquals(State.FLOATING, handler.getCurrentState().getType());
        assertFalse(ground.settled()); assertFalse(floating.settled());
        // The same when it comes back to the very spot it rested on.
        for (int i = 0; i < TerrainRest.SETTLE_STEPS; i++) ground.observe(8, 64, 8, 8, 64, 8, false, false, 0f, 0f);
        f.grid.fill = p -> p.y < 64 ? Material.STONE : Material.AIR;
        handler.tick(); assertEquals(State.GROUND, handler.getCurrentState().getType());
        assertFalse(ground.settled()); assertFalse(ground.skip(8, 64, 8));
    }

    @Test void stateTicksOnlyReadTheBlocksTheirConfiguredStatesNeed() {
        Water f = new Water();
        f.grid.fill = p -> p.y <= 66 ? Material.WATER : Material.AIR;
        StateHandler groundOnly = new StateHandler(f.vehicle, new StateHandler(yaml()));
        groundOnly.tick(); assertEquals(State.GROUND, groundOnly.getCurrentState().getType());
        verify(f.grid.world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
        YamlConfiguration boat = yaml(); boat.createSection("floating");
        StateHandler moored = new StateHandler(f.vehicle, new StateHandler(boat));
        // Deep water at the centre settles it: neither the feet ring nor the air below is sampled.
        moored.tick(); assertEquals(State.FLOATING, moored.getCurrentState().getType());
        verify(f.grid.world, times(1)).getBlockAt(anyInt(), anyInt(), anyInt());
        YamlConfiguration plane = yaml(); plane.createSection("flying");
        StateHandler parked = new StateHandler(f.vehicle, new StateHandler(plane));
        f.grid.fill = p -> p.y < 64 ? Material.STONE : Material.AIR; clearInvocations(f.grid.world);
        parked.tick(); assertEquals(State.GROUND, parked.getCurrentState().getType());
        verify(f.grid.world, times(9)).getBlockAt(anyInt(), anyInt(), anyInt());
        f.grid.fill = p -> Material.AIR;
        parked.tick(); assertEquals(State.FLYING, parked.getCurrentState().getType());
    }

    @Test void shallowWideWaterMayFloatWhenTheSampledWaterHasDepthAwayFromTheCentre() {
        Water f = new Water(); YamlConfiguration config = yaml(); config.createSection("floating");
        StateHandler handler = new StateHandler(f.vehicle, new StateHandler(config));
        f.grid.fill = p -> p.y <= 64 && (p.x != 0 || p.z != 0) ? Material.WATER : Material.AIR;
        handler.tick(); assertEquals(State.FLOATING, handler.getCurrentState().getType());
    }

    @Test void climbingRequiresMotionSupportAndHeadroomAndMayUseHarnessAnimals() {
        Water f = new Water(); YamlConfiguration config = yaml(); config.set("climb", 1); ClimbHandler climb = new ClimbHandler(config);
        assertFalse(new ClimbHandler().canClimb()); assertFalse(climb.shouldClimb(f.vehicle));
        when(f.vehicle.getAccessPanel().getSpeed()).thenReturn(.1); assertFalse(new ClimbHandler().shouldClimb(f.vehicle));
        assertFalse(climb.shouldClimb(f.vehicle));
        f.grid.fill = p -> p.y == 63 || p.equals(new Cell(1, 64, 0)) ? Material.STONE : Material.AIR;
        assertTrue(climb.shouldClimb(f.vehicle));
        f.grid.fill = p -> p.y == 63 || (p.x == 1 && p.z == 0 && p.y >= 64 && p.y <= 65) ? Material.STONE : Material.AIR;
        assertFalse(climb.shouldClimb(f.vehicle));
        LivingEntity horse = mock(LivingEntity.class); when(horse.getWorld()).thenReturn(f.grid.world);
        when(horse.getBoundingBox()).thenReturn(new BoundingBox(4, 64, 0, 5, 65, 1));
        Harness harness = mock(Harness.class); when(harness.getMountedEntities()).thenReturn(List.of(horse));
        when(f.vehicle.hasComponent(Component.HARNESS)).thenReturn(true); when(f.vehicle.getComponent(Component.HARNESS)).thenReturn(harness);
        f.grid.fill = p -> p.y == 63 || p.equals(new Cell(5, 65, 0)) ? Material.STONE : Material.AIR;
        assertTrue(climb.shouldClimb(f.vehicle));
    }

    @Test void scoreboardReportsComponentsWeaponAndOrderedLinesThenRemovesOnlyItsObjective() {
        ActiveVehicle vehicle = mock(ActiveVehicle.class, RETURNS_DEEP_STUBS); Player viewer = mock(Player.class);
        when(vehicle.getName()).thenReturn("River boat"); when(vehicle.getId()).thenReturn("river_boat");
        Engine engine = mock(Engine.class, RETURNS_DEEP_STUBS); Pump pump = mock(Pump.class, RETURNS_DEEP_STUBS);
        GearedEngine geared = mock(GearedEngine.class, RETURNS_DEEP_STUBS); SinkableHull hull = mock(SinkableHull.class, RETURNS_DEEP_STUBS);
        List<VehicleComponent> components = List.of(engine, pump, geared, hull); when(vehicle.getComponents()).thenReturn(components);
        for (VehicleComponent part : components) { when(part.getAlias()).thenReturn(part.getClass().getSimpleName()); when(part.getHealthData().getHealthKey()).thenReturn("part.health.good"); when(part.getHealthData().getHealthPercentage()).thenReturn(75); }
        when(engine.isOnFire()).thenReturn(true); when(engine.getFire().getFireKey()).thenReturn("part.fire.small"); when(engine.getFire().getProgress()).thenReturn(10);
        when(vehicle.getComponent(Component.ENGINE)).thenReturn(engine); when(vehicle.getComponent(Component.PUMP)).thenReturn(pump);
        when(vehicle.getComponent(Component.GEARED_ENGINE)).thenReturn(geared); when(vehicle.getComponent(Component.HULL)).thenReturn(hull);
        when(engine.getThrottle().getName()).thenReturn("Throttle"); when(engine.getThrottle().getCurrent()).thenReturn(25);
        when(engine.getFuelTank().useFuel()).thenReturn(true); when(engine.getFuelTank().getPercentage()).thenReturn(80);
        when(pump.getPower()).thenReturn(3); when(geared.getGear().getName()).thenReturn("First");
        when(geared.getGear().getThrottle().getName()).thenReturn("Power"); when(geared.getGear().getThrottle().getCurrent()).thenReturn(40);
        when(geared.getFuelTank().getPercentage()).thenReturn(60); when(vehicle.hasComponent(Component.HULL)).thenReturn(true);
        when(hull.hasSinkProgress()).thenReturn(true); when(hull.getSinkProgress()).thenReturn(15);
        when(vehicle.isPassenger(viewer, false)).thenReturn(true); when(vehicle.getSeat(viewer).hasWeapon()).thenReturn(true);
        ActiveWeapon gun = vehicle.getSeat(viewer).getWeapon(); when(gun.getName()).thenReturn("Cannon");
        when(gun.getAmmunitionHandler().hasAmmo()).thenReturn(true); when(gun.getAmmunitionHandler().getCount()).thenReturn(4);
        when(gun.getAmmunitionHandler().getAmmo().getName()).thenReturn("Shell");
        Scoreboard board = mock(Scoreboard.class); Objective objective = mock(Objective.class); ScoreboardManager manager = mock(ScoreboardManager.class);
        keep(mockStatic(Bukkit.class)).when(Bukkit::getScoreboardManager).thenReturn(manager);
        when(manager.getNewScoreboard()).thenReturn(board); when(board.registerNewObjective("vehicleDummy", Criteria.DUMMY, "River boat")).thenReturn(objective);
        Map<String, Integer> lines = new LinkedHashMap<>();
        when(objective.getScore(anyString())).thenAnswer(call -> { String[] line = {call.getArgument(0)}; Score score = mock(Score.class);
            doAnswer(set -> { line[0] = Said.plain(set.getArgument(0)); return null; }).when(score).customName(any());
            doAnswer(set -> { lines.put(line[0], set.getArgument(0)); return null; }).when(score).setScore(anyInt()); return score; });
        ScoreboardController controller = new ScoreboardController(vehicle); controller.scoreboard(viewer);
        assertTrue(lines.containsKey("Type: River Boat")); assertEquals(0, lines.get("Shell x4"));
        assertTrue(lines.containsKey("- Fuel: 80%")); assertTrue(lines.containsKey("- Power: 3"));
        assertTrue(lines.containsKey("- Gear: First")); assertTrue(lines.containsKey("Sinking! 15%"));
        assertEquals(List.of("Shell x4", "Weapon: Cannon", "Sinking! 15%", "- Health: 75%", "SinkableHull:", "- Fuel: 60%", "- Power: 40%",
                "- Gear: First"), List.copyOf(lines.keySet()).subList(0, 8));
        assertEquals("Small fire: 10%", List.copyOf(lines.keySet()).get(lines.size() - 4)); assertEquals(19, lines.get("=-=-=-=-=-=-=-=-=-=-="));
        verify(objective).setDisplaySlot(DisplaySlot.SIDEBAR); verify(viewer).setScoreboard(board);
        when(vehicle.isLocomotive()).thenReturn(true);
        when(vehicle.getTrainHandler().getOverdrive().cooldownSeconds(anyLong())).thenReturn(9L); lines.clear(); controller.scoreboard(viewer);
        assertTrue(lines.containsKey("- Overdrive cooldown: 9s"));
        when(vehicle.getTrainHandler().getOverdrive().cooldownSeconds(anyLong())).thenReturn(0L);
        when(vehicle.getTrainHandler().getOverdrive().remainingSeconds()).thenReturn(5L); lines.clear(); controller.scoreboard(viewer);
        assertTrue(lines.containsKey("- Overdrive left: 5s"));
        when(vehicle.getTrainHandler().getOverdrive().remainingSeconds()).thenReturn(0L); lines.clear(); controller.scoreboard(viewer);
        assertTrue(lines.containsKey("- Overdrive: Ready (W > 100%)"));
        when(viewer.getScoreboard()).thenReturn(board); controller.removeScoreboard(viewer);
        when(board.getObjective("vehicleDummy")).thenReturn(objective); controller.removeScoreboard(viewer); verify(objective).unregister();
    }

    @Test void floatScanStopsOnceTheWaterShareIsSettled() {
        Water f = new Water(); when(f.entity.getBoundingBox()).thenReturn(new BoundingBox(0, 64, 0, 3.9, 66, 3.9));
        FloatController controller = new FloatController();
        // 4 x 4 columns over two layers: 32 samples, 35% of them is 11.2.
        f.grid.fill = p -> Material.AIR;
        assertFalse(controller.touchesWater(f.vehicle));
        verify(f.grid.world, times(21)).getBlockAt(anyInt(), anyInt(), anyInt());
        f.grid.fill = p -> p.y == 64 ? Material.WATER : Material.AIR; clearInvocations(f.grid.world);
        assertTrue(controller.touchesWater(f.vehicle));
        verify(f.grid.world, times(12)).getBlockAt(anyInt(), anyInt(), anyInt());
        assertNull(FloatController.settledWaterShare(11, 1, 32)); assertEquals(Boolean.TRUE, FloatController.settledWaterShare(12, 0, 32));
        assertEquals(Boolean.FALSE, FloatController.settledWaterShare(0, 11, 32)); assertNull(FloatController.settledWaterShare(0, 12, 32));
    }

    @Test void floatScanGivesTheFullCountsAnswerForAnyBoxAndWater() {
        Random random = new Random(20261124);
        for (int round = 0; round < 400; round++) {
            Water f = new Water(); double x = random.nextDouble() * 2, z = random.nextDouble() * 2, y = 64 + random.nextDouble();
            BoundingBox box = new BoundingBox(x, y, z, x + .2 + random.nextDouble() * 4, y + .3 + random.nextDouble() * 3, z + .2 + random.nextDouble() * 4);
            when(f.entity.getBoundingBox()).thenReturn(box);
            int salt = random.nextInt(), wet = random.nextInt(256);
            f.grid.fill = p -> ((p.x * 73856093 ^ p.y * 19349663 ^ p.z * 83492791 ^ salt) & 0xff) < wet ? Material.WATER : Material.AIR;
            assertEquals(fullFloatCount(f, box), new FloatController().touchesWater(f.vehicle), "round " + round);
        }
    }

    /** The float check as it read every sample: deep water at the centre, or 35% of the box's two layers. */
    private static boolean fullFloatCount(Water f, BoundingBox box) {
        if (net.tfminecraft.vehicleframework.util.LocationChecker.hasDeepWaterAtCentre(f.location.getBlock())) return true;
        int minY = (int) Math.floor(box.getMinY()), midY = (int) Math.floor((box.getMinY() + box.getMaxY()) / 2.0), water = 0, samples = 0;
        for (int y : new int[] {minY, midY}) {
            for (int x = (int) Math.floor(box.getMinX()); x <= (int) Math.floor(box.getMaxX()); x++) {
                for (int z = (int) Math.floor(box.getMinZ()); z <= (int) Math.floor(box.getMaxZ()); z++) {
                    samples++;
                    if (net.tfminecraft.vehicleframework.util.LocationChecker.isLiquidOrWater(f.grid.block(x, y, z))) water++;
                }
            }
        }
        return samples > 0 && (double) water / samples >= .35;
    }

    @Test void aParkedAirshipSkipsItsBlockReadsForUnderASecondUnlessItMoves() {
        Water f = new Water(); YamlConfiguration config = yaml(); config.createSection("floating"); config.createSection("flying"); config.createSection("ground");
        StateHandler handler = new StateHandler(f.vehicle, new StateHandler(config));
        when(f.vehicle.getStateHandler()).thenReturn(handler); when(f.vehicle.getCurrentState()).thenAnswer(c -> handler.getCurrentState());
        when(f.vehicle.hasComponent(Component.ENGINE)).thenReturn(true); when(f.vehicle.hasComponent(Component.BALLOON)).thenReturn(true);
        when(f.vehicle.getThrottle().getCurrent()).thenReturn(0); when(f.vehicle.getAccessPanel().getSpeed()).thenReturn(0d);
        long[] tick = {0}; when(f.vehicle.getTicks()).thenAnswer(c -> tick[0]);
        f.grid.fill = p -> p.y < 64 ? Material.STONE : Material.AIR;
        handler.tick(); assertEquals(State.GROUND, handler.getCurrentState().getType());
        VehicleMovementController ground = handler.getCurrentState().getMoveControls();
        assertTrue(ground.isParked(), "its float scan found no water here");
        // Water rises around it: a parked, empty, motionless airship may see that up to a second late.
        f.grid.fill = p -> p.y <= 66 ? Material.WATER : Material.AIR;
        for (tick[0] = 1; tick[0] < ParkedRest.RECHECK_TICKS; tick[0]++) {
            clearInvocations(f.grid.world, f.entity);
            handler.tick(); assertTrue(ground.isParked());
            assertEquals(State.GROUND, handler.getCurrentState().getType());
            verify(f.grid.world, never()).getBlockAt(anyInt(), anyInt(), anyInt()); verify(f.grid.world, never()).getBlockAt(any(Location.class));
            verify(f.entity, never()).getBoundingBox();
        }
        handler.tick(); assertEquals(State.FLOATING, handler.getCurrentState().getType(), "seen a second after the last read");
        // Back on dry ground the swap forgot the rest; settle again, then move it.
        f.grid.fill = p -> p.y < 64 ? Material.STONE : Material.AIR;
        handler.tick(); assertEquals(State.GROUND, handler.getCurrentState().getType()); assertFalse(ground.parkedRestHolds());
        assertTrue(ground.isParked()); tick[0]++; assertTrue(ground.parkedRestHolds());
        f.location.add(.5, 0, 0); clearInvocations(f.grid.world);
        handler.tick(); verify(f.grid.world, atLeastOnce()).getBlockAt(anyInt(), anyInt(), anyInt());
        assertTrue(ground.isParked()); tick[0]++; assertTrue(ground.parkedRestHolds());
        handler.resetParkedRest(); assertFalse(ground.parkedRestHolds(), "damage: read again next tick");
        clearInvocations(f.grid.world); handler.tick(); verify(f.grid.world, atLeastOnce()).getBlockAt(anyInt(), anyInt(), anyInt());
    }

    @Test void scoreboardIsOnlyBuiltAndSentAgainWhenItsTextChangesOrThePlayerStopsShowingIt() {
        ActiveVehicle vehicle = mock(ActiveVehicle.class, RETURNS_DEEP_STUBS); Player viewer = mock(Player.class), other = mock(Player.class);
        when(vehicle.getName()).thenReturn("Cart"); when(vehicle.getId()).thenReturn("cart"); when(vehicle.getComponents()).thenReturn(List.of());
        when(viewer.getUniqueId()).thenReturn(UUID.randomUUID()); when(other.getUniqueId()).thenReturn(UUID.randomUUID());
        ScoreboardManager manager = mock(ScoreboardManager.class);
        keep(mockStatic(Bukkit.class)).when(Bukkit::getScoreboardManager).thenReturn(manager);
        // Like CraftBukkit, every lookup hands out a new objective wrapper, equal to the others for the same objective.
        List<Scoreboard> boards = new ArrayList<>(); Map<Scoreboard, Object> sidebars = new IdentityHashMap<>();
        when(manager.getNewScoreboard()).thenAnswer(call -> {
            Object registered = new Object(); Scoreboard[] board = new Scoreboard[1];
            board[0] = mock(Scoreboard.class, invocation -> switch (invocation.getMethod().getName()) {
                case "registerNewObjective" -> objectiveWrapper(registered);
                case "getObjective" -> invocation.getArgument(0) == DisplaySlot.SIDEBAR && sidebars.get(board[0]) != null
                        ? objectiveWrapper(sidebars.get(board[0])) : null;
                default -> RETURNS_DEFAULTS.answer(invocation);
            });
            sidebars.put(board[0], registered); boards.add(board[0]); return board[0]; });
        Scoreboard[] shown = new Scoreboard[1];
        doAnswer(call -> { shown[0] = call.getArgument(0); return null; }).when(viewer).setScoreboard(any());
        when(viewer.getScoreboard()).thenAnswer(call -> shown[0]);
        ScoreboardController controller = new ScoreboardController(vehicle);
        controller.scoreboard(viewer); assertEquals(1, boards.size()); assertSame(boards.get(0), shown[0]);
        controller.scoreboard(viewer); controller.scoreboard(viewer);
        assertEquals(1, boards.size(), "same text on the board the player shows"); verify(viewer, times(1)).setScoreboard(any());
        when(vehicle.getId()).thenReturn("cart_two"); controller.scoreboard(viewer); assertEquals(2, boards.size(), "a line changed");
        controller.scoreboard(viewer); assertEquals(2, boards.size());
        when(vehicle.getName()).thenReturn("Cart II"); controller.scoreboard(viewer); assertEquals(3, boards.size(), "the title changed");
        verify(boards.get(2)).registerNewObjective("vehicleDummy", Criteria.DUMMY, "Cart II");
        shown[0] = mock(Scoreboard.class); controller.scoreboard(viewer); assertEquals(4, boards.size(), "another plugin replaced the board");
        controller.scoreboard(viewer); assertEquals(4, boards.size(), "a fresh but equal sidebar wrapper still counts as shown");
        sidebars.put(boards.get(3), new Object());
        controller.scoreboard(viewer); assertEquals(5, boards.size(), "something else took the sidebar");
        sidebars.put(boards.get(4), null);
        controller.scoreboard(viewer); assertEquals(6, boards.size(), "the sidebar slot was cleared");
        controller.removeScoreboard(viewer); controller.scoreboard(viewer); assertEquals(7, boards.size(), "boarding again");
        controller.scoreboard(other); assertEquals(8, boards.size(), "each rider has a board of their own");
        controller.scoreboard(viewer); assertEquals(8, boards.size());
    }

    /** An objective wrapper as the server hands them out: a new object each time, equal by the objective it wraps. */
    private static Objective objectiveWrapper(Object handle) {
        return (Objective) java.lang.reflect.Proxy.newProxyInstance(Objective.class.getClassLoader(),
                new Class<?>[] {Objective.class}, new ObjectiveHandle(handle));
    }

    private record ObjectiveHandle(Object handle) implements java.lang.reflect.InvocationHandler {
        @Override public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args) {
            return switch (method.getName()) {
                case "equals" -> args[0] != null && java.lang.reflect.Proxy.isProxyClass(args[0].getClass())
                        && java.lang.reflect.Proxy.getInvocationHandler(args[0]) instanceof ObjectiveHandle other && other.handle == handle;
                case "hashCode" -> System.identityHashCode(handle);
                case "toString" -> "objective";
                case "getScore" -> mock(Score.class);
                default -> null;
            };
        }
    }

    private static YamlConfiguration yaml() { return new YamlConfiguration(); }
    private record Cell(int x, int y, int z) {}
    private static final class Grid {
        final World world = mock(World.class); final Map<Cell, Block> blocks = new HashMap<>();
        Function<Cell, Material> fill = p -> Material.AIR;
        Grid() {
            when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
            when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(c -> block(c.getArgument(0), c.getArgument(1), c.getArgument(2)));
            when(world.getBlockAt(any(Location.class))).thenAnswer(c -> { Location p = c.getArgument(0); return block(p.getBlockX(), p.getBlockY(), p.getBlockZ()); });
        }
        Block block(int x, int y, int z) {
            Cell cell = new Cell(x, y, z); return blocks.computeIfAbsent(cell, p -> {
                Block b = mock(Block.class); when(b.getLocation()).thenReturn(new Location(world, x, y, z));
                when(b.getWorld()).thenReturn(world); when(b.getType()).thenAnswer(c -> fill.apply(p));
                when(b.isLiquid()).thenAnswer(c -> fill.apply(p) == Material.WATER || fill.apply(p) == Material.LAVA);
                when(b.isPassable()).thenAnswer(c -> !fill.apply(p).isSolid());
                when(b.getRelative(any(BlockFace.class))).thenAnswer(c -> { BlockFace face = c.getArgument(0); return block(x + face.getModX(), y + face.getModY(), z + face.getModZ()); });
                when(b.getRelative(anyInt(), anyInt(), anyInt())).thenAnswer(c -> block(x + (int)c.getArgument(0), y + (int)c.getArgument(1), z + (int)c.getArgument(2)));
                return b;
            });
        }
    }
    private static final class Water {
        final Grid grid = new Grid(); final ActiveVehicle vehicle = mock(ActiveVehicle.class, RETURNS_DEEP_STUBS);
        final LivingEntity entity = mock(LivingEntity.class); final Location location = new Location(grid.world, .5, 64, .5);
        Water() { when(vehicle.shouldFloat()).thenReturn(true); bind(entity); when(vehicle.getComponents()).thenReturn(List.of()); }
        void bind(LivingEntity body) {
            when(vehicle.getEntity()).thenReturn(body); when(body.isValid()).thenReturn(true); when(body.getWorld()).thenReturn(grid.world);
            when(body.getLocation()).thenAnswer(c -> location.clone()); when(body.getVelocity()).thenReturn(new Vector());
            when(body.getBoundingBox()).thenReturn(new BoundingBox(.2, 64, .2, .8, 65, .8));
        }
    }
}
