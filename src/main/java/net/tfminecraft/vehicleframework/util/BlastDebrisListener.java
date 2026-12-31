package net.tfminecraft.vehicleframework.util;

import org.bukkit.entity.FallingBlock;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityChangeBlockEvent;

/** Debris places itself where it lands, so a landing on a protected block is stopped here. */
public class BlastDebrisListener implements Listener {

	private static final String TAG = "vf_blast_debris";

	static void mark(FallingBlock debris) {
		debris.addScoreboardTag(TAG);
	}

	@EventHandler(ignoreCancelled = true)
	public void land(EntityChangeBlockEvent e) {
		if (!(e.getEntity() instanceof FallingBlock debris) || !debris.getScoreboardTags().contains(TAG)) return;
		if (!BlastProtection.in(e.getBlock().getWorld()).test(e.getBlock())) return;
		e.setCancelled(true);
		debris.remove();
	}
}
