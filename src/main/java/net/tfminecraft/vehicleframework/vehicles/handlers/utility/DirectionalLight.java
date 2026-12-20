package net.tfminecraft.vehicleframework.vehicles.handlers.utility;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import com.ticxo.modelengine.api.model.ActiveModel;

import net.tfminecraft.vehicleframework.bones.VectorBone;
import net.tfminecraft.vehicleframework.util.LightEffect;

public class DirectionalLight {
	
	private String vectorString;
	private VectorBone vector;
	
	private int falloff;
	private int power;
	
	private boolean active = false;
	
	public DirectionalLight(ConfigurationSection config) {
		vectorString = config.getString("vector");
		power = config.getInt("power", 8);
		if(power < 1 || power > 15) power = 8;
		falloff = config.getInt("falloff", 1);
		if(falloff < 1) falloff = 1;
	}
	
	public DirectionalLight(DirectionalLight another, ActiveModel m) {
		vectorString = another.getVectorString();
		vector = new VectorBone(m.getBone(vectorString.split("\\.")[0]).get(), m.getBone(vectorString.split("\\.")[1]).get());
		falloff = another.getFalloff();
		power = another.getPower();
	}
	
	public void updateModel(ActiveModel m) {
		vector.updateModel(m);
	}
	
	public void tick(List<Player> nearby) {
		if(!active) {
			LightEffect.releaseOwner(this);
			return;
		}
		if (vector == null) {
			LightEffect.releaseOwner(this);
			return;
		}
		Location start = vector.getBaseLocation();
		Vector rawDirection = vector.getVector();
		if (start == null || start.getWorld() == null
				|| !Double.isFinite(start.getX()) || !Double.isFinite(start.getY()) || !Double.isFinite(start.getZ())
				|| rawDirection == null
				|| !Double.isFinite(rawDirection.getX()) || !Double.isFinite(rawDirection.getY()) || !Double.isFinite(rawDirection.getZ())) {
			LightEffect.releaseOwner(this);
			return;
		}
		double lenSq = rawDirection.lengthSquared();
		if (!Double.isFinite(lenSq) || lenSq < 1e-12) {
			LightEffect.releaseOwner(this);
			return;
		}

		Vector direction = rawDirection.clone().normalize();
		World world = start.getWorld();
		UUID worldId = world.getUID();
		Map<LightEffect.BlockKey, Integer> desired = new LinkedHashMap<>();

		int tp = power;
		int m = 1;
		while(tp > 0) {
			double lx = start.getX() + direction.getX() * m;
			double ly = start.getY() + direction.getY() * m;
			double lz = start.getZ() + direction.getZ() * m;
			if (Double.isFinite(lx) && Double.isFinite(ly) && Double.isFinite(lz)) {
				LightEffect.BlockKey key = new LightEffect.BlockKey(
						worldId,
						(int) Math.floor(lx),
						(int) Math.floor(ly),
						(int) Math.floor(lz));
				desired.put(key, 15);
			}
			m++;
			tp -= falloff;
		}
		LightEffect.syncOwner(this, world, desired);
	}

	public void clear() {
		LightEffect.releaseOwner(this);
	}

	public String getVectorString() {
		return vectorString;
	}

	public VectorBone getVector() {
		return vector;
	}

	public int getFalloff() {
		return falloff;
	}

	public int getPower() {
		return power;
	}

	public boolean isActive() {
		return active;
	}
	
	public void toggle() {
		active = !active;
		if (!active) {
			clear();
		}
	}
	
}
