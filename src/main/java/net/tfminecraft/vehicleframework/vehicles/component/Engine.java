package net.tfminecraft.vehicleframework.vehicles.component;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;

import com.ticxo.modelengine.api.model.ActiveModel;

import net.tfminecraft.vehicleframework.VFLogger;
import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.bones.VectorBone;
import net.tfminecraft.vehicleframework.data.ParticleData;
import net.tfminecraft.vehicleframework.data.SoundData;
import net.tfminecraft.vehicleframework.database.IncompleteComponent;
import net.tfminecraft.vehicleframework.effects.CustomEffect;
import net.tfminecraft.vehicleframework.enums.Animation;
import net.tfminecraft.vehicleframework.enums.Component;
import net.tfminecraft.vehicleframework.enums.CustomAction;
import net.tfminecraft.vehicleframework.enums.Input;
import net.tfminecraft.vehicleframework.enums.State;
import net.tfminecraft.vehicleframework.util.ParticleLoader;
import net.tfminecraft.vehicleframework.util.SoundLoader;
import net.tfminecraft.vehicleframework.database.PersistenceLog;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.component.fuel.FuelTank;
import net.tfminecraft.vehicleframework.vehicles.component.propulsion.Throttle;
import net.tfminecraft.vehicleframework.vehicles.util.AccessPanel;
import net.tfminecraft.vehicleframework.vehicles.handlers.train.LocomotiveOverdrive;
import net.tfminecraft.vehicleframework.util.Texts;

public class Engine extends VehicleComponent{
	
	private boolean checkingStop = false;
	
	private Throttle throttle;
	
	//Engine start
	private boolean requireStart;
	private boolean started;
	private boolean starting;
	
	private List<VectorBone> bones = new ArrayList<>();
	private Entity entity;
	
	private double speed;
	private double turnrate;
	
	private List<SoundData> sounds = new ArrayList<>();
	private List<ParticleData> particles = new ArrayList<>();
	private List<String> boneList = new ArrayList<>();

	private FuelTank tank;
	
	@SuppressWarnings("unchecked")
	public Engine(ConfigurationSection config) {
		super(Component.ENGINE, config);
		requireStart = config.getBoolean("requires-start", false);
		throttle = new Throttle(config.getString("throttle-alias", "Throttle"), config.getInt("max"), config.getInt("min"), this);
		speed = config.getDouble("speed");
		turnrate = config.getDouble("turn-rate");
		if(config.isConfigurationSection("sounds")) {
			ConfigurationSection soundConfig = config.getConfigurationSection("sounds");
			sounds = SoundLoader.getSoundsFromConfig(soundConfig);
		}
		if(config.isConfigurationSection("particles")) {
			ConfigurationSection particleConfig = config.getConfigurationSection("particles");
			particles = ParticleLoader.getParticlesFromConfig(particleConfig);
		}
		boneList = (List<String>) config.getList("particle-bones", new ArrayList<String>());
		tank = new FuelTank(config);
	}

	public Engine(ActiveVehicle v, Engine another, Entity e, ActiveModel m, IncompleteComponent ic) {
		super(another, v, m, ic);
		entity = e;
		requireStart = another.requiresStart();
		started = !requireStart;
		starting = false;
		throttle = new Throttle(another.getThrottle().getName(), another.getThrottle().getMax(), another.getThrottle().getMin(), this);
		speed = another.getBaseSpeed();
		turnrate = another.getBaseTurnRate();
		sounds = another.getSounds();
		particles = another.getParticles();
		boneList = another.getParticleBones();
		for(String bone : boneList) {
			String base = bone.split("\\.")[0];
			String align = bone.split("\\.")[1];
			bones.add(new VectorBone(m.getBone(base).get(), m.getBone(align).get()));
		}
		tank = new FuelTank(another.getFuelTank());
	}	
	
	@Override
	public void updateModel(ActiveModel m) {
		super.updateModel(m);
		for(VectorBone bone : bones) {
			bone.updateModel(m);
		}
	}

	public void setStarted(boolean b) {
		started = b;
		starting = false;
	}

	public FuelTank getFuelTank() {
		return tank;
	}

	public List<String> getParticleBones() {
		return boneList;
	}
	public List<SoundData> getSounds() {
		return sounds;
	}
	public List<ParticleData> getParticles() {
		return particles;
	}
	
	public boolean requiresStart() {
		return requireStart;
	}
	public boolean isStarted() {
		return started;
	}

	public Throttle getThrottle() {
		return throttle;
	}

	public double getBaseSpeed() {
		return speed;
	}
	
	public double getBaseTurnRate() {
		return turnrate;
	}
	
	public double getSpeed() {
		return speed*(throttle.getCurrent()/100.0);
	}
	
	public double getTurnRate() {
		if(v == null) return turnrate;
		return v.getBehaviourHandler().turnScale() ? turnrate*(throttle.getCurrent()/100.0) : turnrate;
	}
	
	private void normalize() {
		if(!v.getSeatHandler().hasPassengers() && v.getStateHandler().getCurrentState().getType() != State.FLYING) {
			throttle.normalize();
    		if(throttle.getCurrent() == 0) {
    			stop();
    		}
    	}
		if(!checkingStop && started) {
    		checkingStop = true;
    		new BukkitRunnable() {
    	        @Override
    	        public void run() {
    	            if(throttle.getCurrent() == 0) {
    	            	stop();
    	            }
    	            checkingStop = false;
    	        }
    	    }.runTaskLater(VehicleFramework.plugin, 40L);
    	}
	}
	
	public void playSound(List<Player> players) {
		Location loc = entity.getLocation();
		if(throttle.getCurrent() == 0) return;
		float pitch = (float) (0.5f+(throttle.getCurrent()/100.0));
		if(pitch < 0.5f) {
			pitch = 0.5f;
		}
		if(pitch > 1.6f) {
			pitch = 1.6f;
		}
		for(SoundData sound : sounds) {
			sound.playSound(players, loc, entity.getVelocity(), pitch);
		}	
	}
	@Override
	public void slowTick(List<Player> nearby) {
		super.slowTick(nearby);
		if (v != null && v.isTrain() && !v.hasParent()) {
			v.getTrainHandler().drainFromChild(tank);
		}
		if(started) {
			double multiplier = v != null && v.isLocomotive() && !v.hasParent()
					? LocomotiveOverdrive.fuelMultiplier(throttle.getCurrent()) : 1.0;
			tank.tick(throttle, multiplier);
		}
		playSound(nearby);
	}
	
	@Override
	public void tick(List<Player> nearby) {
		super.tick(nearby);
		v.getMoveControls().input(null, Input.MOVE);
		Integer tapeThrottle = v != null && v.isTrain() && !v.hasParent()
				? v.getTrainHandler().playbackThrottle(tank)
				: null;
		if (tapeThrottle != null) {
			throttle.stepToward(tapeThrottle);
			if (tapeThrottle != 0 && !started && (!tank.useFuel() || tank.getCurrent() > 0)) {
				setStarted(true);
			}
		}
		boolean locomotive = v.isLocomotive() && !v.hasParent();
		int healthLimit = healthData.getHealthPercentage();
		if (locomotive) {
			// Preserve the damaged-engine limit; a healthy locomotive can overdrive forward.
			int requested = Math.clamp(throttle.getCurrent(), -healthLimit, healthLimit == 100 ? 120 : healthLimit);
			throttle.setThrottle(v.getTrainHandler().getOverdrive().update(requested, System.currentTimeMillis()));
		}
		int current = throttle.getCurrent();
		AccessPanel panel = v.getAccessPanel();
		boolean reverse = false;
		if(current < 0) {
			current = current*-1;
			reverse = true;
		}
		if(!locomotive && current > healthData.getHealthPercentage()) {
			current = healthData.getHealthPercentage();
			if(reverse) {
				current = current*-1;
			}
			throttle.setThrottle(current);
		}
		if(healthData.getHealthPercentage() < 1 && started) stop();
		if (tapeThrottle == null) {
			if (v == null || !v.isTrain() || v.hasParent() || !v.getTrainHandler().isRecording()) {
				normalize();
			}
			if (v != null && v.isTrain() && !v.hasParent()) {
				v.getTrainHandler().maybeRecordSample(throttle.getCurrent());
			}
		}
		if (tank.useFuel() && tank.getCurrent() == 0) {
			if (started) stop();
			throttle.setThrottle(0);
		}
		panel.setSpeed(getSpeed());
		panel.setTurnRate(getTurnRate());
		panel.setReverse(throttle.getCurrent() < 0);
		if(throttle.getCurrent() == 0) {
			return;
		}
		v.animate(Animation.ENGINE_ACTIVE);
		if (nearby != null && !nearby.isEmpty() && !bones.isEmpty() && !particles.isEmpty()) {
			long tick = v != null ? v.getTicks() : 0L;
			for(VectorBone bone : bones) {
				Location baseLoc = bone.getBaseLocation();
				org.bukkit.util.Vector dir = bone.getVector();
				for(ParticleData pd : particles) {
					pd.spawnAmbient(baseLoc, dir, nearby, tick);
				}
			}
		}
		if (v != null && v.getEntity() != null && !bones.isEmpty()) {
			PersistenceLog.particleOffset(v, bones.get(0).getBaseLocation(), v.getEntity().getLocation());
		}
	}
	
	public void start(Player p) {
		if(starting) return;
		if(cooldown.containsKey(p)) {
			if(cooldown.get(p) > System.currentTimeMillis()) return;
		}
		cooldown.put(p, System.currentTimeMillis()+1000);
		if(tank.getCurrent() == 0 && tank.useFuel()) {
			Texts.send(p, "engine.no-fuel", "engine", Texts.name(alias));
			return;
		}
		starting = true;
		Texts.send(p, "engine.starting", "engine", Texts.name(alias));
		if(rollStartChance() > healthData.getHealthPercentage()) {
			if(!v.hasEffect(CustomAction.ENGINE_START_FAIL)) defaultFail(p);
			else {
				CustomEffect effect = v.playEffect(CustomAction.ENGINE_START_FAIL);
				new BukkitRunnable() {
			        @Override
			        public void run() {
			            if(effect.isFinished()) {
			            	defaultFail(p);
			            	cancel();
			            }
			        }
			    }.runTaskTimer(VehicleFramework.plugin, 0L, 1L);
			}
			return;
		}
		if(!v.hasEffect(CustomAction.ENGINE_START)) defaultStart(p);
		else {
			CustomEffect effect = v.playEffect(CustomAction.ENGINE_START);
			new BukkitRunnable() {
		        @Override
		        public void run() {
		            if(effect.isFinished()) {
		            	defaultStart(p);
		            	cancel();
		            }
		        }
		    }.runTaskTimer(VehicleFramework.plugin, 0L, 1L);
		}
	}
	double rollStartChance() {
		return Math.random() * 100;
	}

	private void defaultStart(Player p) {
		Texts.send(p, "engine.started", "engine", Texts.name(alias));
		started = true;
		starting = false;
		throttle.increase();
		v.animate(Animation.ENGINE_ACTIVE);
	}
	private void defaultFail(Player p) {
		Texts.send(p, "engine.failed", "engine", Texts.name(alias));
		starting = false;
	}
	public void stop() {
		if(!requireStart) return;
		started = false;
		throttle.setThrottle(0);
		v.stopAnimation(Animation.ENGINE_ACTIVE);
	}
}
