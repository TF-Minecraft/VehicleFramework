package net.tfminecraft.vehicleframework.vehicles;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;

import com.google.gson.JsonObject;
import com.ticxo.modelengine.api.ModelEngineAPI;
import com.ticxo.modelengine.api.model.ActiveModel;
import com.ticxo.modelengine.api.model.ModeledEntity;

import net.tfminecraft.vehicleframework.bones.BoneRotator;
import net.tfminecraft.vehicleframework.bones.ConvertedAngle;
import net.tfminecraft.vehicleframework.cache.Cache;
import net.tfminecraft.vehicleframework.data.DeathData;
import net.tfminecraft.vehicleframework.data.DeathOverride;
import net.tfminecraft.vehicleframework.data.OwnerData;
import net.tfminecraft.vehicleframework.database.IncompleteComponent;
import net.tfminecraft.vehicleframework.database.IncompleteVehicle;
import net.tfminecraft.vehicleframework.database.IncompleteWeapon;
import net.tfminecraft.vehicleframework.database.PassengerData;
import net.tfminecraft.vehicleframework.database.RotationData;
import net.tfminecraft.vehicleframework.effects.CustomEffect;
import net.tfminecraft.vehicleframework.enums.Animation;
import net.tfminecraft.vehicleframework.enums.Component;
import net.tfminecraft.vehicleframework.enums.CustomAction;
import net.tfminecraft.vehicleframework.enums.Keybind;
import net.tfminecraft.vehicleframework.enums.SeatType;
import net.tfminecraft.vehicleframework.enums.State;
import net.tfminecraft.vehicleframework.enums.VehicleDeath;
import net.tfminecraft.vehicleframework.enums.VehicleRemoveReason;
import net.tfminecraft.vehicleframework.data.VehicleRemovePayload;
import net.tfminecraft.vehicleframework.events.VehicleRemoveEvent;
import net.tfminecraft.vehicleframework.loaders.FuelLoader;
import net.tfminecraft.vehicleframework.managers.VehicleManager;
import net.tfminecraft.vehicleframework.util.ConditionChecker;
import net.tfminecraft.vehicleframework.util.LoadedArea;
import net.tfminecraft.vehicleframework.VFLogger;
import net.tfminecraft.vehicleframework.util.VehicleEntityCleanup;
import net.tfminecraft.vehicleframework.vehicles.component.Balloon;
import net.tfminecraft.vehicleframework.vehicles.component.Engine;
import net.tfminecraft.vehicleframework.vehicles.component.fuel.FuelTank;
import net.tfminecraft.vehicleframework.vehicles.component.GearedEngine;
import net.tfminecraft.vehicleframework.vehicles.component.gear.Gear;
import net.tfminecraft.vehicleframework.vehicles.component.propulsion.Throttle;
import net.tfminecraft.vehicleframework.vehicles.component.SinkableHull;
import net.tfminecraft.vehicleframework.vehicles.component.VehicleComponent;
import net.tfminecraft.vehicleframework.vehicles.controller.ScoreboardController;
import net.tfminecraft.vehicleframework.vehicles.controller.VehicleMovementController;
import net.tfminecraft.vehicleframework.vehicles.fuel.Fuel;
import net.tfminecraft.vehicleframework.vehicles.handlers.BehaviourHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.ComponentHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.container.Container;
import net.tfminecraft.vehicleframework.vehicles.handlers.container.ContainerHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.DeathHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.EffectHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.SeatHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.SeatHandler.MountResult;
import net.tfminecraft.vehicleframework.vehicles.handlers.SkinHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.state.AnimationHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.state.TerrainFollowConfig;
import net.tfminecraft.vehicleframework.vehicles.handlers.StateHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.TowHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.TrainHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.train.ConsistRelinker;
import net.tfminecraft.vehicleframework.vehicles.handlers.UtilityHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.VehicleIcon;
import net.tfminecraft.vehicleframework.vehicles.handlers.WeaponHandler;
import net.tfminecraft.vehicleframework.vehicles.seat.Seat;
import net.tfminecraft.vehicleframework.vehicles.state.VehicleState;
import net.tfminecraft.vehicleframework.vehicles.util.AccessPanel;
import net.tfminecraft.vehicleframework.weapons.ActiveWeapon;
import net.tfminecraft.vehicleframework.util.Texts;

public class ActiveVehicle {
	protected long spawnTime;
	
	protected VehicleManager vehicleManager;
	
	protected ActiveVehicle parent;
	
	protected String id;
	protected String uuid;
	protected String name;
	protected VehicleIcon icon;
	
	protected boolean fixed;
	
	protected boolean towable;

	protected boolean civilian;
	
	protected ActiveModel model;
	protected Entity entity;
	
	//Booleans
	protected boolean initialized;
	protected boolean destroyed;
	/** Set each tick: state and movement wait because a chunk beside the vehicle is not loaded. */
	private boolean edgePaused;
	private final LoadedArea.Memo loadedArea = new LoadedArea.Memo();
	protected boolean removed = false;
	protected VehicleDeath pendingDeathCause;
	
	//Data
	protected final OwnerData ownerData;
	protected List<DeathData> deathData = new ArrayList<>();
	protected AccessPanel panel = new AccessPanel();
	
	//Components
	protected ComponentHandler componentHandler;
		
	//Seats
	protected SeatHandler seatHandler;
	
	//States
	protected StateHandler stateHandler;
	
	//Weapons
	protected WeaponHandler weaponHandler;
	
	//Effects
	protected EffectHandler effectHandler;
	
	//Behaviour
	protected BehaviourHandler behaviourHandler;
	
	//Death
	protected DeathHandler deathHandler;
	
	//Scoreboard
	protected ScoreboardController sb;
	
	//Skins
	protected SkinHandler skinHandler;
	
	//Towing
	protected TowHandler towHandler;
	
	//Utilities
	protected UtilityHandler utilityHandler;

	//Containers
	protected ContainerHandler containerHandler;

	//Entity seat whitelist
	protected List<String> entitySeatWhitelist = new ArrayList<>();
	
	protected List<Player> nearby = new ArrayList<>();

	/** Ticks this vehicle has run, for checks reused over a few ticks. */
	private long ticks;
	
	public ActiveVehicle(Vehicle stored, Entity e, ActiveModel m, VehicleManager manager, IncompleteVehicle i) {
		spawnTime = System.currentTimeMillis();
		vehicleManager = manager;
		// The spawner already selected the saved model; bind every handler to it once.
		skinHandler = new SkinHandler(this, i == null ? stored.getModel() : i.getSkin(), stored.getSkinHandler());
		entity = e;
		model = m;
		fixed = stored.isFixed();
		towable = stored.isTowable();
		civilian = stored.isCivilian();
		id = stored.getId();
		name = stored.getName();
		icon = stored.getIcon();
		uuid = UUID.randomUUID().toString();
		destroyed = false;
		initialized = false;
		ownerData = new OwnerData();
		
		//handlers
		behaviourHandler = new BehaviourHandler(this, e, m, stored.getBehaviourHandler());
		stateHandler = new StateHandler(this, stored.getStateHandler());
		componentHandler = new ComponentHandler(this, entity, model, i, stored.getComponentHandler());
		seatHandler = new SeatHandler(this, model, stored.getSeatHandler());
		weaponHandler = new WeaponHandler(model, this, stored.getWeapons(), seatHandler);
		effectHandler = new EffectHandler(stored.getEffectHandler());
		deathHandler = new DeathHandler(this);
		if(stored.getContainerHandler() != null) containerHandler = new ContainerHandler(this, m, stored.getContainerHandler());
		if(stored.getTowHandler() != null) towHandler = new TowHandler(this, stored.getTowHandler());
		if(stored.getUtilityHandler() != null) utilityHandler = new UtilityHandler(m, stored.getUtilityHandler());
		
		deathData = stored.getDeathData();
		entitySeatWhitelist = stored.getEntitySeatWhitelist();
		sb = new ScoreboardController(this);
		initialize(i);
	}

	//Getters and some Setters, low level stuff basically
	public Location getLocation() {
		return entity.getLocation();
	}
	
	public long getSpawnTime() {
		return spawnTime;
	}
	
	public VehicleManager getVehicleManager() {
		return vehicleManager;
	}
	
	public ActiveModel getModel() {
		return model;
	}

	public Entity getEntity() {
		return entity;
	}
	
	public boolean hasDeathData(VehicleDeath type) {
		for(DeathData d : deathData) {
			if(d.getType().equals(type)) return true;
		}
		return false;
	}
	public DeathData getDeathData(VehicleDeath type) {
		for(DeathData d : deathData) {
			if(d.getType().equals(type)) return d;
		}
		return null;
	}
	
	public boolean isFixed() {
		return fixed;
	}
	
	public boolean isTowable() {
		return towable;
	}

	public boolean isCivilian() {
		return civilian;
	}

	public boolean isAirborne() {
		VehicleState current = getCurrentState();
		return current != null && current.getType() == State.FLYING;
	}

	/** Zero throttle, cached speed, balloon vertical delta, and velocity so an airborne vehicle hovers/stops safely. */
	public void stabilizeOnPilotDisconnect() {
		Throttle throttle = getThrottle();
		if (throttle != null) {
			throttle.setThrottle(0);
		}
		if (panel != null) {
			panel.setSpeed(0);
			panel.setReverse(false);
		}
		if (hasComponent(Component.BALLOON)) {
			((Balloon) getComponent(Component.BALLOON)).setDelta(0.0);
		}
		if (entity != null) {
			entity.setVelocity(new Vector(0, 0, 0));
		}
	}
	
	public AccessPanel getAccessPanel() {
		return panel;
	}

	public OwnerData getOwnerData() {
		return ownerData;
	}
	
	public boolean hasParent() {
		return parent != null;
	}
	public ActiveVehicle getParent() {
		return parent;
	}
	public void setParent(ActiveVehicle v) {
		if (v != null && this.equals(v)) {
			return;
		}
		parent = v;
		if (v != null && isTrain()) {
			getTrainHandler().setPendingParent(null);
		}
	}
	
	public String getId() {
		return id;
	}
	public String getUUID() {
		return uuid;
	}

	public void setName(String name) {
		this.name = name;
	}
	
	public String getName() {
		return name;
	}
	
	
	public List<Player> getNearbyPlayers(){
		return nearby;
	}
	
	//Handlers
	public ComponentHandler getComponentHandler() {
		return componentHandler;
	}

	public SeatHandler getSeatHandler() {
		return seatHandler;
	}
	
	public StateHandler getStateHandler() {
		return stateHandler;
	}
	
	public EffectHandler getEffectHandler() {
		return effectHandler;
	}
	
	public BehaviourHandler getBehaviourHandler() {
		return behaviourHandler;
	}
	
	public DeathHandler getDeathHandler() {
		return deathHandler;
	}
	
	public SkinHandler getSkinHandler() {
		return skinHandler;
	}
	
	public boolean hasTowHandler() {
		return towHandler != null;
	}
	public TowHandler getTowHandler() {
		return towHandler;
	}
	
	public boolean hasUtilityHandler() {
		return utilityHandler != null;
	}
	public UtilityHandler getUtilityHandler() {
		return utilityHandler;
	}

	public WeaponHandler getWeaponHandler() {
		return weaponHandler;
	}

	public boolean hasContainers() {
		return containerHandler != null;
	}

	public ContainerHandler getContainerHandler() {
		return containerHandler;
	}

	public List<String> getEntitySeatWhitelist() {
		return entitySeatWhitelist;
	}

	/** The vehicle's menu and ticket icon, or null when its config has none. */
	public VehicleIcon getIcon() {
		return icon;
	}
	
	//Model
	public boolean changeSkin(String id) {
		return changeSkin(id, false);
	}

	private boolean changeSkin(String id, boolean override) {
		if(!skinHandler.canChangeSkin(id, override)) return false;
		String skinId = skinHandler.changeSkin(id);
		ModeledEntity modeledEntity = ModelEngineAPI.getModeledEntity(entity);
		model.destroy();
		modeledEntity.removeModel(model.getBlueprint().getName());
		ActiveModel m = ModelEngineAPI.createActiveModel(skinId);
		modeledEntity.addModel(m, true);
		m.getMountManager().get().setCanRide(true);
		model = m;
		behaviourHandler.updateModel(m);
		stateHandler.updateModel(m);
		componentHandler.updateModel(m);
		seatHandler.updateModel(m);
		weaponHandler.updateModel(m);
		return true;
	}
	
	//Spawn
	public boolean isInitialized() {
		return initialized;
	}
	private void initialize(IncompleteVehicle i) {
		stateHandler.tick();
		updateNearby();
		getAnimationHandler().animate(Animation.DEFAULT);
		entity.setRotation(entity.getLocation().getYaw(), 0);
		initialized = true;
		if(i != null) loadIncomplete(i);
	}

	private void loadIncomplete(IncompleteVehicle inc) {
		lastDamage = inc.getLastDamage();
		if (inc.getUUID() != null && !inc.getUUID().isBlank()) {
			uuid = inc.getUUID();
		}
		entity.setRotation(inc.getYaw(), 0);
		initializeWeapons(inc.getWeapons());
		initializeComponents(inc.getComponents());
		initializeRotations(inc.getRotations());
		initializeContainers(inc.getContainers());
		name = inc.getName();
		ownerData.setOwner(inc.getOwner());
		ownerData.setWhiteListed(inc.isWhitelisted());
		ownerData.setWhiteList(inc.getWhitelist());
		ownerData.setTicketId(inc.getTicketId());
		ownerData.setTicketsEnabled(inc.isTicketsEnabled());
		ownerData.setAccessGroups(inc.getAccessGroups());
		setFuel(inc.getFuel());
		if(hasComponent(Component.ENGINE)) {
			Engine e = (Engine) getComponent(Component.ENGINE);
			if(inc.getThrottle() != 0) e.setStarted(true);
			e.getThrottle().setThrottle(inc.getThrottle());
		} else if(hasComponent(Component.GEARED_ENGINE)) {
			GearedEngine e = (GearedEngine) getComponent(Component.GEARED_ENGINE);
			if(inc.getThrottle() != 0) e.setStarted(true);
			e.setCurrentGear(inc.getGear());
			e.getGear().getThrottle().setThrottle(inc.getThrottle());
		}
		if (isTrain()) {
			getTrainHandler().applyConsist(inc.getConsist());
			getTrainHandler().getOverdrive().restore(inc.getLocomotiveOverdrive());
			if (inc.getThrottleTape() != null) {
				getTrainHandler().setInstalledTape(inc.getThrottleTape());
				int[] clock = inc.getTapeClock();
				getTrainHandler().setTapeClock(clock[0], clock[1]);
			}
		}
	}

	private void initializeContainers(List<JsonObject> containers) {
		if(!hasContainers()) return;
		for(JsonObject json : containers) {
			String id = json.get("id").getAsString();
			Container c = containerHandler.get(id);
			if(c != null) {
				c.loadFromJson(json);
			}
		}
	}

	public void restorePassengers(IncompleteVehicle saved) {
		if (saved != null) initializePassengers(saved.getPassengers());
	}

	private void initializePassengers(List<PassengerData> passengers) {
		for(PassengerData passenger : passengers) {
			if(passenger.isEntity()) {
				Entity e = Bukkit.getEntity(passenger.getEntityUUID());
				if(e == null || e.isDead()) continue;
				Seat s = getSeat(passenger.getSeat());
				if(s == null || s.isOccupied()) continue;
				if (addPassenger(e, s) == MountResult.REJECTED) {
					vehicleManager.recoverRejectedMount(this, e, s.getBone(), null);
				}
			} else {
				Player p = Bukkit.getPlayerExact(passenger.getPassenger());
				if(p == null || !p.isOnline()) continue;
				vehicleManager.mount(p, passenger.getSeat(), this);
			}
		}
	}

	private void initializeRotations(List<RotationData> rotations) {
		for(RotationData rotation : rotations) {
			for(BoneRotator rotator : panel.getRotators()) {
				if(rotator.getId().equalsIgnoreCase(rotation.getRotator())) {
					rotator.rawSet(rotation.getX(), rotation.getY(), rotation.getZ(), rotation.getW());
				}
			}
		}
	}

	private void initializeComponents(List<IncompleteComponent> components) {
		for(IncompleteComponent i : components) {
			for(VehicleComponent c : componentHandler.getComponents()) {
				if(c.getType().equals(i.getType())) {
					c.getHealthData().setDamage(i.getDamage());
					if(i.isSinking()) ((SinkableHull) c).setSinkProgress(i.getSinkProgress());
					if(i.hasFire()) {
						c.startFire();
						c.getFire().setProgress(i.getFireProgress());
					}
				}
			}
		}
	}

	private void initializeWeapons(List<IncompleteWeapon> incWeapons) {
		for(IncompleteWeapon i : incWeapons) {
			for(ActiveWeapon w : weaponHandler.getWeapons()) {
				if(w.getId().equalsIgnoreCase(i.getId())) {
					w.getHealthData().setDamage(i.getDamage());
					w.getAmmunitionHandler().setAmmo(i.getAmmo(), i.getCount());
				}
			}
		}
	}
	
	//Death
	public boolean isDestroyed() {
		return destroyed;
	}
	public void forceDestroy() {
		destroyed = true;
	}
	public void kill(VehicleDeath type) {
		if(!hasDeathData(type)) {
			VFLogger.log(name+" has no "+type.toString()+" data");
			return;
		}
		if (!vehicleManager.persistDestroy(this)) {
			VFLogger.log("SQLite tombstone failed for " + name + ", continuing destroy");
		}
		DeathData data = getDeathData(type);
		if(data.hasOverrides()) {
			for(DeathOverride o : data.getOverrides()) {
				if(!ConditionChecker.checkConditions(this, o.getConditions())) continue;
				kill(o.getDeath());
				return;
			}
		}
		destroyed = true;
		pendingDeathCause = type;
		dismountAll();
		closeStorage();
		switch(type) {
		case CRASH:
			deathHandler.crash();
			break;
		case EXPLODE:
			deathHandler.explode(true);
			break;
		case SINK:
			deathHandler.sink();
			break;
		case DIE:
			deathHandler.die();
			break;
		default:
			break;
		
		}
		if(hasContainers()) containerHandler.destroy(getLocation());
	}
	
	public void remove() {
		remove(VehicleRemoveReason.GENERIC);
	}

	public void remove(VehicleRemoveReason reason) {
		remove(buildRemovePayload(reason));
	}

	public void remove(VehicleRemovePayload payload) {
		if (removed) {
			return;
		}
		removed = true;
		pendingDeathCause = null;
		try {
			seatHandler.dismountAll();
			closeStorage();
			if (utilityHandler != null) utilityHandler.clearLights();
			VehicleRemovePayload resolved = payload != null
				? payload
				: VehicleRemovePayload.remove(VehicleRemoveReason.GENERIC);
			ConsistRelinker.onRemove(this, resolved);
			Bukkit.getPluginManager().callEvent(new VehicleRemoveEvent(this, resolved));
		} finally {
			try {
				vehicleManager.unregister(entity);
			} finally {
				try {
					if (isTrain()) {
						getTrainHandler().removeDeck();
					}
				} finally {
					VehicleEntityCleanup.remove(entity);
				}
			}
		}
	}

	private VehicleRemovePayload buildRemovePayload(VehicleRemoveReason reason) {
		if (pendingDeathCause != null) {
			return VehicleRemovePayload.death(pendingDeathCause);
		}
		if (destroyed) {
			return VehicleRemovePayload.death(VehicleDeath.DIE);
		}
		VehicleRemoveReason resolved = reason != null ? reason : VehicleRemoveReason.GENERIC;
		return VehicleRemovePayload.remove(resolved);
	}
	//Tick
	public void slowTick() {
		for(VehicleComponent c : componentHandler.getComponents()) {
			c.slowTick(nearby);
			if(c instanceof SinkableHull) {
				SinkableHull sh = (SinkableHull) c;
				if(sh.hasSinkProgress() && sh.getSinkProgress() >= 100) kill(VehicleDeath.SINK);
			}
		}
		componentHandler.fireSpread();
		seatHandler.slowTick();
		updateNearby();
		updateBoard();
	}
	
	public void tick() {
		ticks++;
		behaviourHandler.tick(this);
		edgePaused = pausedAtLoadedEdge();
		if (!edgePaused) stateHandler.tick();
		if(hasTowHandler()) towHandler.tick();
		if(hasUtilityHandler()) {
			utilityHandler.tick(nearby);
		}
		for(VehicleComponent c : componentHandler.getComponents()) {
			if(c.isFatal() && c.getHealthData().getHealthPercentage() == 0 && !destroyed) {
				kill(VehicleDeath.EXPLODE);
			}
			if(c.isOnFire() && !destroyed) {
				if(c.getFire().getProgress() == 100) {
					kill(VehicleDeath.EXPLODE);
				}
			}
			c.tick(nearby);
		}
		weaponHandler.tick();
	}
	
	
	/**
	 * Blocks the state and movement code reads around a vehicle (state rings, float, lily pads,
	 * terrain follow, climb and wall checks) stay within its box grown by {@link #EDGE_MARGIN}.
	 * Reading a block in a chunk that is not loaded makes Paper load it on the main thread, and an
	 * unmanned vehicle left at the edge of the loaded area did that every tick. Paper fully loads
	 * one ring of chunks past each player's view distance and never sends that ring to anyone, and
	 * a vehicle in a sent chunk has all its neighbours loaded. So only vehicles nobody can see are
	 * paused: their state and movement wait until the chunk loads, while fire, fuel, weapons and
	 * everything else keep ticking. Trains keep their own rules, a vehicle always gets its first
	 * state, and a vehicle with anyone aboard is never paused.
	 */
	boolean pausedAtLoadedEdge() {
		if (isTrain() || stateHandler.getCurrentState() == null || seatHandler.hasPassengers() || entity == null) return false;
		BoundingBox box = entity.getBoundingBox();
		// At most MAX_MARGIN: the chunks beside any chunk a player is sent are always loaded, so a
		// margin under 16 can never pause a vehicle a player can see, whatever its speed.
		return box != null && !loadedArea.covers(entity.getWorld(), box, Math.min(MAX_MARGIN, EDGE_MARGIN + lookaheadMargin()));
	}

	/** Called as a chunk unloads, so the next tick asks again whether this vehicle's chunks are loaded. */
	public void chunkUnloading(World world, int chunkX, int chunkZ) {
		loadedArea.forget(world, chunkX, chunkZ);
	}

	/** Called as a world unloads, which may drop its chunks without an event for each. */
	public void worldUnloading(World world) {
		loadedArea.forget(world);
	}

	/**
	 * Terrain follow also traces ahead of the box: its forward and climb rays reach the drive speed
	 * times the configured lead ticks. A moving vehicle's checked area grows by that reach.
	 */
	int lookaheadMargin() {
		TerrainFollowConfig follow = stateHandler.getCurrentState().getTerrainFollow();
		if (follow == null || !follow.isEnabled()) return 0;
		Vector velocity = entity.getVelocity();
		double speed = velocity == null ? 0 : Math.hypot(velocity.getX(), velocity.getZ());
		if (panel != null) speed = Math.max(speed, Math.abs(panel.getSpeed()));
		// Gliding wings move at 0.65 blocks a tick at full throttle, and somewhat faster at a
		// negative one; no flying state uses terrain follow today, and the cap above bounds it.
		if (hasComponent(Component.WINGS)) speed = Math.max(speed, 0.65);
		return (int) Math.ceil(speed * (Math.max(1, follow.getClimbLeadTicks()) + 1));
	}

	/** Blocks around the box whose chunks must be loaded for state and movement to run. */
	static final int EDGE_MARGIN = 2;
	/** The widest checked margin; beyond 16 a vehicle a player can see could pause. */
	static final int MAX_MARGIN = 14;

	public boolean isEdgePaused() {
		return edgePaused;
	}

	/** How many times {@link #tick} has run. */
	public long getTicks() {
		return ticks;
	}

	public void updateNearby() {
		nearby.clear();
		for(Player p : Bukkit.getOnlinePlayers()) {
			if(p.getWorld() != entity.getWorld()) continue;
			if(p.getLocation().distanceSquared(entity.getLocation()) < Cache.despawnDistance) {
				nearby.add(p);
			}
		}
	}
	
	
	public void updateBoard() {
		for(Entity e : seatHandler.getPassengers()) {
			if(!(e instanceof Player)) continue;
			Player p = (Player) e;
			sb.scoreboard(p);
		}
	}
	public void removeBoard(Player p) {
		sb.removeScoreboard(p);
	}
	//Damage
	private long lastDamage;

	public long getLastDamage() { return lastDamage; }

	public boolean recentlyDamaged() {
		return recentlyDamaged(lastDamage);
	}

	public static boolean recentlyDamaged(long timestamp) {
		return timestamp > System.currentTimeMillis() - 30_000L;
	}

	public void damage(String cause, double a) {
		if(cause.equalsIgnoreCase("suffocation")) return;
		stateHandler.resetParkedRest();
		lastDamage = System.currentTimeMillis();
		weaponHandler.damage(cause, a);
		componentHandler.damage(cause, a);
		updateBoard();
	}
	
	public void randomFire() {
		componentHandler.randomFire();
	}
	
	public boolean isOnFire() {
		for(VehicleComponent c : componentHandler.getComponents()) {
			if(c.isOnFire()) return true;
		}
		return false;
	}
	//Input
	public void key(Player p, Keybind key) {
		// Mouse/weapon bindings must obey the same rider validation as movement packets.
		if (removed || !seatHandler.isMounted(p)) return;
		stateHandler.key(p, key);
		weaponHandler.input(nearby, key, p);
		updateBoard();
	}
	
	public boolean shouldAutoMove() {
		return hasComponent(Component.ENGINE);
	}
	
	
	//Lower Level Getters (to avoid long lines of code)
	//Components
	public void setFuel(double amount) {
		if(!usesFuel()) return;
		FuelTank tank = null;
		if(hasComponent(Component.ENGINE)) {
			Engine engine = (Engine) getComponent(Component.ENGINE);
			tank = engine.getFuelTank();
		} else if(hasComponent(Component.GEARED_ENGINE)) {
			GearedEngine engine = (GearedEngine) getComponent(Component.GEARED_ENGINE);
			tank = engine.getFuelTank();
		}
		if(tank == null) return;
		tank.setFuel(amount);
	}
	public boolean usesFuel() {
		FuelTank tank = null;
		if(hasComponent(Component.ENGINE)) {
			Engine engine = (Engine) getComponent(Component.ENGINE);
			tank = engine.getFuelTank();
		} else if(hasComponent(Component.GEARED_ENGINE)) {
			GearedEngine engine = (GearedEngine) getComponent(Component.GEARED_ENGINE);
			tank = engine.getFuelTank();
		}
		if(tank == null) return false;
		if(tank.hasInput()) return true;
		return false;
	}
	public void refuel(Player p, String path) {
		Fuel fuel = FuelLoader.getByInput(path);
		if(fuel == null) return;
		FuelTank tank = null;
		if(hasComponent(Component.ENGINE)) {
			Engine engine = (Engine) getComponent(Component.ENGINE);
			tank = engine.getFuelTank();
		} else if(hasComponent(Component.GEARED_ENGINE)) {
			GearedEngine engine = (GearedEngine) getComponent(Component.GEARED_ENGINE);
			tank = engine.getFuelTank();
		}
		if(tank == null) return;
		if(!tank.hasInput()) return;
		if(!tank.getInput().getId().equalsIgnoreCase(fuel.getId())) {
			Texts.send(p, "fuel.wrong", "fuel", Texts.name(tank.getInput().getName()));
			return;
		}
		tank.refuel(p, this, fuel.getAmount());
	}
	public boolean hasFuel() {
		FuelTank tank = null;
		if(hasComponent(Component.ENGINE)) {
			Engine engine = (Engine) getComponent(Component.ENGINE);
			tank = engine.getFuelTank();
		} else if(hasComponent(Component.GEARED_ENGINE)) {
			GearedEngine engine = (GearedEngine) getComponent(Component.GEARED_ENGINE);
			tank = engine.getFuelTank();
		}
		if(tank == null) return false;
		return tank.getCurrent() > 0;
	}
	public Throttle getThrottle() {
		Throttle t = null;
		if(hasComponent(Component.ENGINE)) {
			Engine engine = (Engine) getComponent(Component.ENGINE);
			t = engine.getThrottle();
		} else if(hasComponent(Component.GEARED_ENGINE)) {
			GearedEngine engine = (GearedEngine) getComponent(Component.GEARED_ENGINE);
			t = engine.getGear().getThrottle();
		}
		return t;
	}
	public List<VehicleComponent> getComponents(){
		return componentHandler.getComponents();
	}
	public List<VehicleComponent> getComponents(Component c) {
		return componentHandler.getComponents(c);
	}
	public VehicleComponent getComponent(Component c) {
		return componentHandler.getComponent(c);
	}
	public boolean hasComponent(Component c) {
		return componentHandler.hasComponent(c);
	}
	public double getSpeed() {
		if(getComponent(Component.ENGINE) != null) {
			Engine engine = (Engine) getComponent(Component.ENGINE);
			return engine.getSpeed();
		}
		return 0.0;
	}
	//Animations
	public void animate(Animation a) {
		getAnimationHandler().animate(a);
	}
	public void stopAnimation(Animation a) {
		getAnimationHandler().stop(a);
	}
	public void setAnimationSpeed(Animation a, double speed) {
		getAnimationHandler().setSpeed(a, speed);
	}
	//Behaviour
	public boolean shouldFloat() {
		return getBehaviourHandler().shouldFloat();
	}

	public void applyBreakBraking() {
		if (hasComponent(Component.GEARED_ENGINE)) {
			GearedEngine engine = (GearedEngine) getComponent(Component.GEARED_ENGINE);
			Gear gear = engine.getGear();
			Throttle throttle = gear.getThrottle();
			if (throttle.getCurrent() > throttle.getMin()) {
				throttle.change(gear.getAcceleration() * -1);
			}
		} else if (hasComponent(Component.ENGINE)) {
			Engine engine = (Engine) getComponent(Component.ENGINE);
			Throttle throttle = engine.getThrottle();
			if (throttle.getCurrent() > throttle.getMin()) {
				throttle.decrease();
			}
		}
	}

	public boolean isTrain() {
		return getBehaviourHandler().isTrain();
	}
	public boolean isLocomotive() {
		return isTrain() && getTrainHandler().isLocomotive();
	}
	public TrainHandler getTrainHandler() {
		return getBehaviourHandler().getTrainHandler();
	}

	public ActiveVehicle ticketSource() {
		if (!isTrain() || !hasParent()) {
			return this;
		}
		ActiveVehicle loco = this;
		while (loco.hasParent()) {
			loco = loco.getParent();
		}
		return loco;
	}
	//Seats
	public boolean isPassenger(Entity e, boolean checkAll) {
		if(!checkAll) return seatHandler.isPassenger(e);
		for(Seat s : panel.getSeats()) {
			if(!s.isOccupied()) continue;
			if(s.getEntity().equals(e)) return true;
		}
		return false;
	}
	public boolean isPassenger(Entity e, SeatType type) {
		for(Seat s : panel.getSeats()) {
			if(!s.isOccupied()) continue;
			if(!s.getType().equals(type)) continue;
			if(s.getEntity().equals(e)) return true;
		}
		return false;
	}
	public Seat getSeat(String seat) {
		return seatHandler.getSeat(seat);
	}
	public Seat getSeat(Entity e) {
		return seatHandler.getSeat(e);
	}
	public void dismountPassenger(Entity e, boolean change) {
		seatHandler.dismountPassenger(e, change);
	}
	public MountResult addPassenger(Entity e, Seat s) {
		MountResult result = seatHandler.addPassenger(e, s);
		if (result == MountResult.MOUNTED) {
			updateBoard();
		}
		return result;
	}
	public MountResult changeSeat(Entity e, Seat s) {
		if(seatHandler.getSeat(e) == null) return MountResult.UNAVAILABLE;
		MountResult result = seatHandler.changeSeat(e, s);
		if (result == MountResult.MOUNTED) {
			updateBoard();
		}
		return result;
	}
	/** Closes the storage windows anyone has open on this vehicle, seated or not. */
	public void closeStorage() {
		if(hasContainers()) containerHandler.closeViewers();
	}

	public void dismountAll() {
		seatHandler.dismountAll();
		for(Seat s : panel.getSeats()) {
			if(!s.isOccupied()) continue;
			s.dismount();
		}
	}
	//States
	public AnimationHandler getAnimationHandler() {
		return stateHandler.getAnimationHandler();
	}
	
	public VehicleMovementController getMoveControls() {
		return stateHandler.getMoveControls();
	}
	
	public VehicleState getCurrentState() {
		return stateHandler.getCurrentState();
	}
	
	//Effects
	public boolean hasEffect(CustomAction a) {
		return effectHandler.hasEffect(a);
	}
	public CustomEffect playEffect(CustomAction a) {
		return effectHandler.playEffect(nearby, this, a);
	}
	
	//Utilities
	public void toggleLights(Player p) {
		if(!hasUtilityHandler()) return;
		utilityHandler.toggleLights(p);
	}
	
	public void honk(Player p) {
		if(!hasUtilityHandler()) return;
		utilityHandler.honk(p, entity.getLocation());
	}
	
	//Parameters
	public double getParameterValue(String parameter) {
		Vector velocity = entity.getVelocity();
		Quaternionf rotations = new Quaternionf(behaviourHandler.getRotator().getAngles());
		ConvertedAngle angles = new ConvertedAngle(rotations);
		
		if(parameter.equalsIgnoreCase("vX")) return velocity.getX();
		else if(parameter.equalsIgnoreCase("vY")) return velocity.getY();
		else if(parameter.equalsIgnoreCase("vZ")) return velocity.getZ();
		else if(parameter.equalsIgnoreCase("yaw")) return angles.getYaw();
		else if(parameter.equalsIgnoreCase("pitch")) return angles.getPitch();
		else if(parameter.equalsIgnoreCase("roll")) return angles.getRoll();
		
		return 0.0;
	}
}
