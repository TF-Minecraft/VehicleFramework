package net.tfminecraft.vehicleframework.data;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import com.ticxo.modelengine.api.model.bone.ModelBone;

import net.tfminecraft.vehicleframework.bones.VectorBone;
import net.tfminecraft.vehicleframework.tracks.TrackFx;
import net.tfminecraft.vehicleframework.tracks.TrackPose;
import net.tfminecraft.vehicleframework.util.ImpactVfx;
import net.tfminecraft.vehicleframework.util.RelativeMove;
import net.tfminecraft.vehicleframework.vehicles.handlers.train.DeckListener;
import net.tfminecraft.vehicleframework.vehicles.handlers.train.DeckRiders;

class ParticleOptimizationTest {

    @Test
    void ambientParticlesKeepDirectionalCountZeroNearbyThinMidRangeAndSkipFar() {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("particle", "SMOKE");
        cfg.set("amount", 2);
        cfg.set("spread", 0.0);
        cfg.set("speed", 0.1);
        ParticleData data = new ParticleData(cfg);
        assertEquals(Particle.SMOKE, data.getParticle());

        World world = mock(World.class);
        World otherWorld = mock(World.class);
        Location origin = new Location(world, 0, 64, 0);
        Player near = onlinePlayer(world, 10, 64, 0);
        Player mid = onlinePlayer(world, 45, 64, 0);
        Player far = onlinePlayer(world, 90, 64, 0);
        Player offline = onlinePlayer(world, 5, 64, 0);
        when(offline.isOnline()).thenReturn(false);
        Player wrongWorld = onlinePlayer(otherWorld, 5, 64, 0);
        List<Player> candidates = Arrays.asList(null, offline, wrongWorld, near, mid, far);

        // Even tick: near and mid receive forced count=0 directional particles; far/offline/wrongWorld receive none.
        data.spawnAmbient(origin, new Vector(0, 0, 1), candidates, 2L);
        verify(near, times(2)).spawnParticle(eq(Particle.SMOKE), eq(origin), eq(0), eq(0.0), eq(0.0), eq(1.0), eq(0.1), isNull(), eq(true));
        verify(mid, times(2)).spawnParticle(eq(Particle.SMOKE), eq(origin), eq(0), eq(0.0), eq(0.0), eq(1.0), eq(0.1), isNull(), eq(true));
        verify(far, never()).spawnParticle(any(), any(Location.class), anyInt(), anyDouble(), anyDouble(), anyDouble(), anyDouble(), any(), anyBoolean());

        // Odd tick: near still gets full emission; mid is thinned; far stays skipped.
        data.spawnAmbient(origin, new Vector(0, 0, 1), candidates, 3L);
        verify(near, times(4)).spawnParticle(eq(Particle.SMOKE), eq(origin), eq(0), eq(0.0), eq(0.0), eq(1.0), eq(0.1), isNull(), eq(true));
        verify(mid, times(2)).spawnParticle(eq(Particle.SMOKE), eq(origin), eq(0), eq(0.0), eq(0.0), eq(1.0), eq(0.1), isNull(), eq(true));

        // Only far candidates -> empty recipients early return.
        data.spawnAmbient(origin, new Vector(0, 0, 1), List.of(far), 2L);
        // Visible spawn with no players in world -> early return.
        when(world.getPlayers()).thenReturn(List.of());
        data.spawnParticleVisible(origin, new Vector(0, 0, 1));
    }

    @Test
    void zeroVelocityAndNonFiniteInputsNeverProduceNaNParticlesOrRelativeMoves() throws Exception {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("particle", "SMOKE");
        cfg.set("amount", 1);
        cfg.set("spread", 0.0);
        cfg.set("speed", 0.0);
        ParticleData data = new ParticleData(cfg);

        World world = mock(World.class);
        Player near = onlinePlayer(world, 5, 64, 0);
        Location origin = new Location(world, 0, 64, 0);

        // Zero vector with spread=0 stays finite (0,0,0) instead of normalizing to NaN.
        data.spawnAmbient(origin, new Vector(0, 0, 0), List.of(near), 0L);
        verify(near).spawnParticle(eq(Particle.SMOKE), eq(origin), eq(0), eq(0.0), eq(0.0), eq(0.0), eq(0.0), isNull(), eq(true));

        // NaN location or vector is safely dropped.
        data.spawnAmbient(new Location(world, Double.NaN, 64, 0), new Vector(1, 0, 0), List.of(near), 0L);
        data.spawnAmbient(origin, new Vector(Double.NaN, 0, 0), List.of(near), 0L);
        verify(near, times(1)).spawnParticle(any(), any(Location.class), anyInt(), anyDouble(), anyDouble(), anyDouble(), anyDouble(), any(), anyBoolean());

        // BulletShooter guards zero/NaN direction vectors cleanly.
        new net.tfminecraft.vehicleframework.weapons.shooter.BulletShooter(null)
                .shoot(List.of(), null, origin, new Vector(0, 0, 0), null, null, null);
        ImpactVfx.spawnForcedTo(List.of(), origin, Particle.SMOKE, 0, 0, 0, 0, 0, null);

        // RelativeMove rejects non-finite deltas or yaw.
        assertFalse(RelativeMove.send(near, Double.NaN, 0, 0, 0f));
        assertFalse(RelativeMove.send(near, 0, Double.POSITIVE_INFINITY, 0, 0f));
        assertFalse(RelativeMove.send(near, 0, 0, 0, Float.NaN));
        assertFalse(RelativeMove.send(null, 0, 0, 0, 0f));

        // TrackFx ignores NaN pose coordinates.
        TrackFx.crumbs(world, new TrackPose(Double.NaN, 64, 0, 0, 0));

        // VectorBone handles null align bone cleanly.
        ModelBone base = mock(ModelBone.class);
        when(base.getBoneId()).thenReturn("base");
        VectorBone halfNull = new VectorBone(base, null);
        assertEquals(new Vector(0, 0, 0), halfNull.getVector());

        // CustomEffect skips non-finite bone locations cleanly.
        var ceModel = mock(com.ticxo.modelengine.api.model.ActiveModel.class);
        when(base.getLocation()).thenReturn(new Location(world, Double.NaN, 64, 0));
        ModelBone align = mock(ModelBone.class);
        when(align.getBoneId()).thenReturn("align");
        when(align.getLocation()).thenReturn(new Location(world, 0, 64, 1));
        when(ceModel.getBone("base")).thenReturn(java.util.Optional.of(base));
        when(ceModel.getBone("align")).thenReturn(java.util.Optional.of(align));
        var ce = new net.tfminecraft.vehicleframework.effects.CustomEffect(List.of());
        var ceMethod = net.tfminecraft.vehicleframework.effects.CustomEffect.class
                .getDeclaredMethod("particle", List.class, com.ticxo.modelengine.api.model.ActiveModel.class, String.class);
        ceMethod.setAccessible(true);
        ceMethod.invoke(ce, List.of(near), ceModel, "SMOKE;base.align;1;0.0;0.1");

        // DeckListener forgets riders on teleport, world change, respawn, and quit.
        DeckListener listener = new DeckListener();
        UUID id = UUID.randomUUID();
        when(near.getUniqueId()).thenReturn(id);
        PlayerTeleportEvent tp = mock(PlayerTeleportEvent.class); when(tp.getPlayer()).thenReturn(near);
        PlayerChangedWorldEvent cw = mock(PlayerChangedWorldEvent.class); when(cw.getPlayer()).thenReturn(near);
        PlayerRespawnEvent rs = mock(PlayerRespawnEvent.class); when(rs.getPlayer()).thenReturn(near);
        PlayerQuitEvent qt = mock(PlayerQuitEvent.class); when(qt.getPlayer()).thenReturn(near);
        listener.onTeleport(tp);
        listener.onChangedWorld(cw);
        listener.onRespawn(rs);
        listener.onQuit(qt);
        DeckRiders.forget(null);
    }

    @Test
    void impactVfxSeparatesAmbientRangeFromCombatRangeAndRejectsNaN() {
        World world = mock(World.class);
        World other = mock(World.class);
        Player mid = onlinePlayer(world, 100, 64, 0);
        Player wrongWorld = onlinePlayer(other, 0, 64, 0);
        when(world.getPlayers()).thenReturn(Arrays.asList(null, wrongWorld, mid));
        Location origin = new Location(world, 0, 64, 0);

        assertTrue(ImpactVfx.collectRecipients(null, 0, 0, 0, 10).isEmpty());
        assertTrue(ImpactVfx.collectRecipients(world, Double.NaN, 0, 0, 10).isEmpty());
        ImpactVfx.spawnTo(List.of(), origin, Particle.SMOKE, 1, 0, 0, 0, 0, null);
        ImpactVfx.spawnTo(Arrays.asList((Player) null), origin, Particle.SMOKE, 1, 0, 0, 0, 0, null);

        ImpactVfx.spawnAmbient(origin, Particle.SMOKE, 1, 0, 0, 0, 0, null);
        verify(mid, never()).spawnParticle(any(), any(Location.class), anyInt(), anyDouble(), anyDouble(), anyDouble(), anyDouble());

        ImpactVfx.spawn(origin, Particle.SMOKE, 1, 0, 0, 0, 0, null);
        verify(mid, times(1)).spawnParticle(Particle.SMOKE, origin, 1, 0, 0, 0, 0);

        ImpactVfx.spawn(new Location(world, Double.NaN, 64, 0), Particle.SMOKE, 1, 0, 0, 0, 0, null);
        verify(mid, times(1)).spawnParticle(Particle.SMOKE, origin, 1, 0, 0, 0, 0);
    }

    @Test
    void defaultResourcesUseValid121SmokeParticleInsteadOfSmokeNormal() {
        for (String resource : List.of(
                "vehicles/small_car.yml",
                "ammunition/bullet.yml",
                "ammunition/flak_bullet.yml")) {
            var stream = getClass().getClassLoader().getResourceAsStream(resource);
            assertNotNull(stream, "Missing resource: " + resource);
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(
                    new InputStreamReader(Objects.requireNonNull(stream), StandardCharsets.UTF_8));
            String raw = yaml.saveToString();
            assertFalse(raw.contains("SMOKE_NORMAL"), resource + " must not contain invalid SMOKE_NORMAL");
            assertTrue(raw.contains("SMOKE"), resource + " should configure SMOKE");
        }
    }

    private static Player onlinePlayer(World world, double x, double y, double z) {
        Player p = mock(Player.class);
        when(p.isOnline()).thenReturn(true);
        when(p.getWorld()).thenReturn(world);
        when(p.getLocation()).thenReturn(new Location(world, x, y, z));
        return p;
    }
}
