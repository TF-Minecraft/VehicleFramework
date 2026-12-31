package net.tfminecraft.vehicleframework.util;

import java.util.function.Function;
import java.util.function.Predicate;

import org.bukkit.World;
import org.bukkit.block.Block;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.domains.Association;
import com.sk89q.worldguard.internal.platform.WorldGuardPlatform;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.association.Associables;
import com.sk89q.worldguard.protection.association.RegionAssociable;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.StateFlag;
import com.sk89q.worldguard.protection.managers.RegionManager;

/** WorldGuard's answer for blasts. Only loaded once WorldGuard is known to be enabled. */
final class WorldGuardBlastRules {

	private static final RegionAssociable OUTSIDER = Associables.constant(Association.NON_MEMBER);

	/** WorldEdit's adapter; tests swap it because it cannot initialise without a server. */
	static Function<World, com.sk89q.worldedit.world.World> adapter = BukkitAdapter::adapt;

	private WorldGuardBlastRules() {}

	static Predicate<Block> in(World world) {
		WorldGuardPlatform platform = WorldGuard.getInstance().getPlatform();
		com.sk89q.worldedit.world.World adapted = adapter.apply(world);
		if (!platform.getGlobalStateManager().get(adapted).useRegions) return block -> false;
		RegionManager regions = platform.getRegionContainer().get(adapted);
		// WorldGuard refuses everyone while a world's regions failed to load.
		if (regions == null) return block -> true;
		return block -> isProtected(
			regions.getApplicableRegions(BlockVector3.at(block.getX(), block.getY(), block.getZ())));
	}

	/** Somebody who is no member may not build here, or other explosions are denied. */
	private static boolean isProtected(ApplicableRegionSet regions) {
		return !regions.testState(OUTSIDER, Flags.BUILD)
			|| regions.queryState(OUTSIDER, Flags.OTHER_EXPLOSION) == StateFlag.State.DENY;
	}
}
