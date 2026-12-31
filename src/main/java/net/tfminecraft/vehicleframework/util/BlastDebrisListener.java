package net.tfminecraft.vehicleframework.util;

import org.bukkit.entity.FallingBlock;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityChangeBlockEvent;

/** Debris places itself where it lands, so a landing on a protected block is stopped here. */
public class BlastDebrisListener implements Listener {

	private static final String TAG = "vf_blast_debris";
	private static final String STOPPED = "vf_blast_debris_stopped";

	static void mark(FallingBlock debris) {
		debris.addScoreboardTag(TAG);
	}

	/** Whether the debris came down on a protected block, so nothing was placed. */
	static boolean stopped(FallingBlock debris) {
		return debris.getScoreboardTags().contains(STOPPED);
	}

	@EventHandler(ignoreCancelled = true)
	public void land(EntityChangeBlockEvent e) {
		if (!(e.getEntity() instanceof FallingBlock debris) || !debris.getScoreboardTags().contains(TAG)) return;
		if (!BlastProtection.in(e.getBlock().getWorld()).test(e.getBlock())) return;
		e.setCancelled(true);
		debris.addScoreboardTag(STOPPED);
		debris.remove();
	}
}
