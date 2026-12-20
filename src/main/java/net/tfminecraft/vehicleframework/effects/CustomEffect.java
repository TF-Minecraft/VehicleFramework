package net.tfminecraft.vehicleframework.effects;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import com.ticxo.modelengine.api.animation.BlueprintAnimation;
import com.ticxo.modelengine.api.animation.property.SimpleProperty;
import com.ticxo.modelengine.api.model.ActiveModel;
import com.ticxo.modelengine.api.model.bone.ModelBone;
import com.ticxo.modelengine.api.model.bone.SimpleManualAnimator;

import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.bones.VectorBone;
import net.tfminecraft.vehicleframework.enums.Component;
import net.tfminecraft.vehicleframework.enums.VehicleDeath;
import net.tfminecraft.vehicleframework.util.ConditionChecker;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;

public class CustomEffect {
	private List<String> commands = new ArrayList<>();
	private boolean finished;
	
	public CustomEffect(List<String> list) {
		finished = true;
		commands = list;
	}
	
	public boolean isFinished() {
		return finished;
	}
	
	public boolean isEmpty() {
		return commands.size() == 0;
	}
	
	public List<String> getCommands() {
		return commands;
	}
	
	public void play(List<Player> players, ActiveVehicle v) {
		finished = false;
		run(players, v, 0);
	}
	
	private void run(List<Player> players, ActiveVehicle v, int i) {
		if(i >= commands.size()) {
			finished = true;
			return;
		}
		ActiveModel m = v.getModel();
		String command = commands.get(i).split("\\(")[0];
		String info = commands.get(i).split("\\(")[1].replace(")", "");
		if(command.equalsIgnoreCase("delay")) {
			int time = Integer.parseInt(info);
			new BukkitRunnable() {
		        @Override
		        public void run() {
		            CustomEffect.this.run(players, v, i+1);
		        }
		    }.runTaskLater(VehicleFramework.plugin, time*1L);
		    return;
		}
		else if(command.equalsIgnoreCase("sound")) sound(m, info);
		else if(command.equalsIgnoreCase("particle")) particle(players, m, info);
		else if(command.equalsIgnoreCase("animation")) animation(m, info);
		else if(command.equalsIgnoreCase("death")) death(v, info);
		else if(command.equalsIgnoreCase("start_fire")) startFire(v, info);
		else if(command.equalsIgnoreCase("freeze_bone")) freezeBone(m, info);
		else if(command.equalsIgnoreCase("condition")) {
			if (!checkEffectCondition(v, info)) {
				finished = true;
				return;
			}
		}
		run(players, v, i+1);
	}

	private static boolean checkEffectCondition(ActiveVehicle v, String info) {
		if (info == null || info.isBlank()) {
			return false;
		}
		int sep = info.indexOf(';');
		if (sep < 0) {
			return ConditionChecker.checkCondition(v, info, "");
		}
		String type = info.substring(0, sep).trim();
		String value = info.substring(sep + 1).trim();
		if (type.isEmpty()) {
			return false;
		}
		return ConditionChecker.checkCondition(v, type, value);
	}
	
	private void particle(List<Player> players, ActiveModel m, String info) {
		Particle particle = Particle.valueOf(info.split("\\;")[0].toUpperCase(java.util.Locale.ROOT));
		VectorBone bone = new VectorBone(m.getBone(info.split("\\;")[1].split("\\.")[0]).get(), m.getBone(info.split("\\;")[1].split("\\.")[1]).get());
		int amount = Integer.parseInt(info.split("\\;")[2]);
		double spread = Double.parseDouble(info.split("\\;")[3]);
		double speed = Double.parseDouble(info.split("\\;")[4]);
		Location baseLoc = bone.getBaseLocation();
		Vector baseDir = bone.getVector();
		if (baseLoc == null || baseLoc.getWorld() == null
				|| !Double.isFinite(baseLoc.getX()) || !Double.isFinite(baseLoc.getY()) || !Double.isFinite(baseLoc.getZ())
				|| !Double.isFinite(spread) || !Double.isFinite(speed)) {
			return;
		}
		for(Player p : players) {
			if (p == null || !p.isOnline() || p.getWorld() != baseLoc.getWorld()) continue;
			for (int i = 0; i < amount; i++) {
	            Vector particleDirection = baseDir.clone();

	            double randomX = (Math.random() - 0.5) * spread;
	            double randomY = (Math.random() - 0.5) * spread;
	            double randomZ = (Math.random() - 0.5) * spread;
	            
	            particleDirection.add(new Vector(randomX, randomY, randomZ));

	            if (particleDirection.lengthSquared() >= 1e-12) {
	            	particleDirection.normalize();
	            }

	            p.spawnParticle(
	                particle,
	                baseLoc,
	                0,
	                particleDirection.getX(), particleDirection.getY(), particleDirection.getZ(),
	                speed
	            );
	        }
		}
	}
	
	private void sound(ActiveModel m, String info) {
		Location loc = m.getBone(info.split("\\;")[0]).get().getLocation();
		String sound = info.split("\\;")[1];
		float volume = (float) Double.parseDouble(info.split("\\;")[2]);
		float pitch = (float) Double.parseDouble(info.split("\\;")[3]);
		loc.getWorld().playSound(loc, sound, volume, pitch);
	}
	
	private void animation(ActiveModel m, String info) {
		BlueprintAnimation anim = m.getBlueprint().getAnimations().get(info);
		if(anim == null) return;
		if(m.getAnimationHandler().isPlayingAnimation(info)) return;
		m.getAnimationHandler().playAnimation(new SimpleProperty(m, anim), true);
	}
	
	private void death(ActiveVehicle v, String death) {
		if(v.isDestroyed()) return;
		v.kill(VehicleDeath.valueOf(death.toUpperCase(java.util.Locale.ROOT)));
	}
	
	private void startFire(ActiveVehicle v, String component) {
		Component c = Component.valueOf(component.toUpperCase(java.util.Locale.ROOT));
		if(v.hasComponent(c) && !v.getComponent(c).isOnFire()) v.getComponent(c).startFire();
	}
	
	private void freezeBone(ActiveModel m, String info) {
		String b = info.split("\\;")[0];
		boolean freeze = Boolean.parseBoolean(info.split("\\;")[1]);
		if(m.getBone(b).isEmpty()) return;
		ModelBone bone = m.getBone(b).get();
		if(bone.getManualAnimator() != null && freeze) return;
		if(bone.getManualAnimator() == null && !freeze) return;
		if(freeze) bone.setManualAnimator(new SimpleManualAnimator(bone));
		else bone.setManualAnimator(null);
	}
}
