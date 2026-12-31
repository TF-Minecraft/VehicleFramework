package net.tfminecraft.vehicleframework.util;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.config.WorldConfiguration;
import com.sk89q.worldguard.internal.platform.WorldGuardPlatform;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.StateFlag.State;
import com.sk89q.worldguard.protection.flags.registry.SimpleFlagRegistry;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.managers.index.HashMapIndex;
import com.sk89q.worldguard.protection.managers.storage.RegionDatabase;
import com.sk89q.worldguard.protection.regions.GlobalProtectedRegion;
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import java.lang.reflect.Field;
import java.util.*;
import java.util.function.Function;
import net.tfminecraft.vehicleframework.VFLogger;
import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.cache.Cache;
import net.tfminecraft.vehicleframework.database.LogWriter;
import net.tfminecraft.vehicleframework.projectiles.ProjectilesCoverageTest.Rig;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.*;
import org.mockito.*;

/** Blasts against real WorldGuard regions; only the server around them is mocked. */
class BlastProtectionTest {
  /** Region "ruin" covers x 1 and up, so a blast at x 0 always straddles its edge. */
  static final int EDGE = 1;

  Rig r;
  MockedStatic<LogWriter> logs;
  MockedStatic<WorldGuard> worldGuard;
  WorldGuardPlatform platform;
  RegionManager regions;
  ProtectedRegion ruin;
  PluginManager plugins;
  Plugin worldGuardPlugin;
  final List<FallingBlock> debris = new ArrayList<>();
  Function<World, com.sk89q.worldedit.world.World> oldAdapter;
  boolean oldDamage;
  List<Material> oldExplode;

  @BeforeEach
  void setup() {
    r = new Rig();
    logs = mockStatic(LogWriter.class);
    oldDamage = Cache.blockDamage;
    Cache.blockDamage = true;
    oldExplode = new ArrayList<>(Cache.ignoreExplode);
    Cache.ignoreExplode.clear();
    plugins = mock(PluginManager.class);
    worldGuardPlugin = mock(Plugin.class);
    when(worldGuardPlugin.isEnabled()).thenReturn(true);
    when(plugins.getPlugin("WorldGuard")).thenReturn(worldGuardPlugin);
    r.bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
    r.bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of());
    r.bukkit
        .when(() -> Bukkit.createBlockData(any(Material.class)))
        .thenAnswer(c -> data(c.getArgument(0)));
    when(r.world.spawnFallingBlock(any(Location.class), any(BlockData.class)))
        .thenAnswer(
            c -> {
              FallingBlock falling = r.entity(FallingBlock.class, c.getArgument(0));
              Set<String> tags = new HashSet<>();
              when(falling.addScoreboardTag(any())).thenAnswer(t -> tags.add(t.getArgument(0)));
              when(falling.getScoreboardTags()).thenReturn(tags);
              debris.add(falling);
              return falling;
            });

    regions = new RegionManager(mock(RegionDatabase.class), new HashMapIndex.Factory(), new SimpleFlagRegistry());
    ProtectedRegion global = new GlobalProtectedRegion("__global__");
    global.setFlag(Flags.TNT, State.ALLOW);
    global.setFlag(Flags.FIRE_SPREAD, State.DENY);
    regions.addRegion(global);
    ruin = new ProtectedCuboidRegion("ruin", BlockVector3.at(EDGE, -64, -50), BlockVector3.at(50, 319, 50));
    regions.addRegion(ruin);
    WorldGuard instance = mock(WorldGuard.class);
    platform = mock(WorldGuardPlatform.class, RETURNS_DEEP_STUBS);
    when(instance.getPlatform()).thenReturn(platform);
    useRegions(true);
    when(platform.getRegionContainer().get(any())).thenReturn(regions);
    clearInvocations(platform.getRegionContainer());
    worldGuard = mockStatic(WorldGuard.class);
    worldGuard.when(WorldGuard::getInstance).thenReturn(instance);
    oldAdapter = WorldGuardBlastRules.adapter;
    WorldGuardBlastRules.adapter = world -> mock(com.sk89q.worldedit.world.World.class);
  }

  @AfterEach
  void cleanup() {
    WorldGuardBlastRules.adapter = oldAdapter;
    worldGuard.close();
    Cache.blockDamage = oldDamage;
    Cache.ignoreExplode.clear();
    Cache.ignoreExplode.addAll(oldExplode);
    logs.close();
    r.close();
  }

  private void useRegions(boolean use) {
    WorldConfiguration config = mock(WorldConfiguration.class);
    config.useRegions = use;
    when(platform.getGlobalStateManager().get(any())).thenReturn(config);
  }

  private static BlockData data(Material type) {
    BlockData data = mock(BlockData.class);
    when(data.getMaterial()).thenReturn(type);
    return data;
  }

  /** A dirt floor 5 wide under an incendiary blast at x 0, with every random roll succeeding. */
  private void blast() {
    for (int x = -2; x <= 2; x++) r.block(x, 64, 0, Material.DIRT);
    try (var random =
        mockConstruction(Random.class, (rng, context) -> when(rng.nextDouble()).thenReturn(0d))) {
      ExplosionCreator.triggerExplosion(new Location(r.world, 0, 64, 0), 2, 3, 6, "cannon", true);
    }
  }

  private void assertCrater(boolean outside, boolean inside) {
    for (int x = -2; x <= 2; x++) {
      boolean broken = x < EDGE ? outside : inside;
      Block block = r.block(x, 64, 0);
      if (broken) assertNotEquals(Material.DIRT, block.getType(), "x " + x);
      else assertEquals(Material.DIRT, block.getType(), "x " + x);
      logs.verify(() -> LogWriter.logBreak("cannon", block), times(broken ? 1 : 0));
    }
  }

  @Test
  void blastBreaksWhatIsOutsideAndNothingInsideARegion() {
    LivingEntity visitor = r.entity(LivingEntity.class, new Location(r.world, 1, 64, 0));
    r.nearby.add(visitor);
    blast();
    assertCrater(true, false);
    verify(visitor).damage(6);
    assertNotEquals(new Vector(), visitor.getVelocity());
    verify(platform.getRegionContainer(), times(1)).get(any());
  }

  @Test
  void fireStaysOutOfARegion() {
    for (int x = -2; x <= 2; x++) r.block(x, 60, 0, Material.STONE);
    blast();
    for (int x = -1; x <= 1; x++)
      assertEquals(x < EDGE ? Material.FIRE : Material.AIR, r.block(x, 61, 0).getType(), "x " + x);
  }

  @Test
  void regionsPlayersBuildInTakeDamageUnlessTheyDenyOtherExplosions() {
    ruin.setFlag(Flags.PASSTHROUGH, State.ALLOW);
    blast();
    assertCrater(true, true);
    logs.clearInvocations();
    ruin.setFlag(Flags.OTHER_EXPLOSION, State.DENY);
    blast();
    assertCrater(true, false);
  }

  @Test
  void aRegionWhereAnybodyMayBuildTakesDamage() {
    ruin.setFlag(Flags.BUILD, State.ALLOW);
    blast();
    assertCrater(true, true);
  }

  @Test
  void withoutWorldGuardOrItsRegionsBlastsWorkAsBefore() {
    when(plugins.getPlugin("WorldGuard")).thenReturn(null);
    blast();
    assertCrater(true, true);
    worldGuard.verifyNoInteractions();
    logs.clearInvocations();
    when(plugins.getPlugin("WorldGuard")).thenReturn(worldGuardPlugin);
    useRegions(false);
    blast();
    assertCrater(true, true);
  }

  @Test
  void aFailingLookupProtectsBlocksLogsOnceAndTheBlastGoesOn() throws Exception {
    Field logged = BlastProtection.class.getDeclaredField("failureLogged");
    logged.setAccessible(true);
    logged.set(null, false);
    LivingEntity target = r.entity(LivingEntity.class, new Location(r.world, 0, 64, 0));
    r.nearby.add(target);
    when(worldGuardPlugin.isEnabled()).thenReturn(false);
    blast();
    assertCrater(false, false);
    r.logger.verify(() -> VFLogger.log(contains("WorldGuard is installed but not enabled")), times(1));
    when(worldGuardPlugin.isEnabled()).thenReturn(true);
    when(platform.getRegionContainer().get(any())).thenReturn(null);
    blast();
    assertCrater(false, false);
    WorldGuardBlastRules.adapter = world -> { throw new NoSuchMethodError("changed"); };
    blast();
    assertCrater(false, false);
    RegionManager broken = mock(RegionManager.class);
    when(broken.getApplicableRegions(any(BlockVector3.class))).thenThrow(new IllegalStateException("broken"));
    when(platform.getRegionContainer().get(any())).thenReturn(broken);
    WorldGuardBlastRules.adapter = world -> mock(com.sk89q.worldedit.world.World.class);
    blast();
    assertCrater(false, false);
    verify(target, times(4)).damage(6);
    r.logger.verify(() -> VFLogger.log(contains("WorldGuard regions could not be read")), times(1));
  }

  @Test
  void debrisVanishesInsteadOfLandingInARegion() {
    blast();
    assertFalse(debris.isEmpty());
    FallingBlock inside = debris.get(0), outside = debris.get(1);
    assertTrue(land(inside, 5).isCancelled());
    verify(inside).remove();
    assertTrue(BlastDebrisListener.stopped(inside));
    assertFalse(land(outside, -5).isCancelled());
    assertFalse(BlastDebrisListener.stopped(outside));
    verify(outside, never()).remove();

    FallingBlock sand = r.entity(FallingBlock.class, new Location(r.world, 5, 64, 0));
    when(sand.getScoreboardTags()).thenReturn(Set.of());
    assertFalse(land(sand, 5).isCancelled());
    assertFalse(land(r.entity(LivingEntity.class, new Location(r.world, 5, 64, 0)), 5).isCancelled());
  }

  private EntityChangeBlockEvent land(Entity entity, int x) {
    var event = new EntityChangeBlockEvent(entity, r.block(x, 64, 0), data(Material.DIRT));
    new BlastDebrisListener().land(event);
    return event;
  }
}
