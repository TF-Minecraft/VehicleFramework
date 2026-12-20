package net.tfminecraft.vehicleframework.bones;

import org.bukkit.Location;
import org.bukkit.util.Vector;

import com.ticxo.modelengine.api.model.ActiveModel;
import com.ticxo.modelengine.api.model.bone.ModelBone;

public class VectorBone {
	private String id;
	
	private ModelBone base;
	private ModelBone align;
	private Vector lastValidDirection;
	
	public VectorBone(ModelBone b, ModelBone a) {
		id = b.getBoneId();
		base = b;
		align = a;
	}
	
	public void updateModel(ActiveModel m) {
		base = m.getBone(base.getBoneId()).get();
		align = m.getBone(align.getBoneId()).get();
	}
	
	public ActiveModel getModel() {
		return base.getActiveModel();
	}
	
	public String getId() {
		return id;
	}

	public ModelBone getBase() {
		return base;
	}

	public ModelBone getAlign() {
		return align;
	}
	
	public Location getBaseLocation() {
		return base.getLocation();
	}
	
	public Location getAlignLocation() {
		return align.getLocation();
	}
	
	public Vector getVector() {
		if (base == null || align == null) {
			return fallbackDirection();
		}
		Location spawnLocation = base.getLocation();
		Location alignmentLocation = align.getLocation();
		if (spawnLocation == null || alignmentLocation == null
				|| !isFiniteLocation(spawnLocation) || !isFiniteLocation(alignmentLocation)) {
			return fallbackDirection();
		}

		Vector direction = alignmentLocation.toVector().subtract(spawnLocation.toVector());
		double lenSq = direction.lengthSquared();
		if (!Double.isFinite(lenSq) || lenSq < 1e-12) {
			return fallbackDirection();
		}

		direction.normalize();
		lastValidDirection = direction.clone();
		return direction;
	}

	private Vector fallbackDirection() {
		return lastValidDirection != null ? lastValidDirection.clone() : new Vector(0, 0, 0);
	}

	private static boolean isFiniteLocation(Location loc) {
		return Double.isFinite(loc.getX()) && Double.isFinite(loc.getY()) && Double.isFinite(loc.getZ());
	}
}
