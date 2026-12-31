package net.tfminecraft.vehicleframework.util;

import java.util.function.Predicate;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;

import net.tfminecraft.vehicleframework.VFLogger;

/** Blocks a blast has to leave alone. WorldGuard types stay out of this class, because WorldGuard is optional. */
final class BlastProtection {

	private static boolean failureLogged;

	private BlastProtection() {}

	/**
	 * Tells which blocks of the world are protected. Ask once per blast and reuse the answer for its blocks.
	 * Without WorldGuard nothing is protected. When its lookup fails everything is, and the blast goes on.
	 */
	static Predicate<Block> in(World world) {
		if (!Bukkit.getPluginManager().isPluginEnabled("WorldGuard")) return block -> false;
		try {
			Predicate<Block> regions = WorldGuardBlastRules.in(world);
			return block -> {
				try {
					return regions.test(block);
				} catch (LinkageError | RuntimeException e) {
					return failed(e);
				}
			};
		} catch (LinkageError | RuntimeException e) {
			failed(e);
			return block -> true;
		}
	}

	private static boolean failed(Throwable e) {
		if (!failureLogged) {
			failureLogged = true;
			VFLogger.log("WorldGuard regions could not be read, so blasts leave blocks alone: " + e);
		}
		return true;
	}
}
