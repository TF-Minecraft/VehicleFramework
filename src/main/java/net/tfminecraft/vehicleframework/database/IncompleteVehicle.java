package net.tfminecraft.vehicleframework.database;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.google.gson.JsonObject;
import org.json.simple.JSONObject;

import net.tfminecraft.vehicleframework.api.AccessGroup;
import net.tfminecraft.vehicleframework.tracks.ThrottleTape;

public class IncompleteVehicle {
	private String id;
	private String uuid;
	private String name;

	private String skin;
	
	private List<IncompleteComponent> components = new ArrayList<>();
	private List<IncompleteWeapon> weapons = new ArrayList<>();

	private List<RotationData> rotators = new ArrayList<>();

	private int throttle = 0;
	private int gear = 1;
	private float yaw = 0f;
	private double fuel = 0.0;

	private List<PassengerData> passengers = new ArrayList<>();

	private List<JsonObject> containers = new ArrayList<>();

	private String owner = "none";
	private boolean whitelisted = false;
	private List<String> whitelist = new ArrayList<>();
	private ConsistData consist = ConsistData.unbound();
	private long lastDamage;
	public long getLastDamage() { return lastDamage; }
	public void setLastDamage(long timestamp) { lastDamage = timestamp; }

	private ThrottleTape throttleTape;
	private int[] tapeClock = {-1, 0};
	private JSONObject locomotiveOverdrive;
	private boolean ticketsEnabled = false;
	private String ticketId;
	private Set<AccessGroup> accessGroups = Set.of();

	public IncompleteVehicle(String uuid, String id, String name, String skin, List<IncompleteComponent> components, List<IncompleteWeapon> weapons, List<RotationData> rotations, List<PassengerData> passengers, List<JsonObject> containers, int throttle, int gear, float yaw, double fuel, String owner, boolean whitelisted, List<String> whitelist) {
		this(uuid, id, name, skin, components, weapons, rotations, passengers, containers, throttle, gear, yaw, fuel, owner, whitelisted, whitelist, ConsistData.unbound());
	}

	public IncompleteVehicle(String uuid, String id, String name, String skin, List<IncompleteComponent> components, List<IncompleteWeapon> weapons, List<RotationData> rotations, List<PassengerData> passengers, List<JsonObject> containers, int throttle, int gear, float yaw, double fuel, String owner, boolean whitelisted, List<String> whitelist, ConsistData consist) {
		this.uuid = uuid;
		this.id = id;
		this.name = name;
		this.skin = skin;
		this.components = components;
		this.weapons = weapons;
		rotators = rotations;
		this.passengers = passengers;
		this.throttle = throttle;
		this.gear = gear;
		this.yaw = yaw;
		this.fuel = fuel;
		this.containers = containers;
		this.owner = owner;
		this.whitelisted = whitelisted;
		this.whitelist = whitelist;
		this.consist = consist == null ? ConsistData.unbound() : consist;
	}

	public double getFuel() {
		return fuel;
	}

	public JSONObject getLocomotiveOverdrive() {
		return locomotiveOverdrive;
	}

	public void setLocomotiveOverdrive(JSONObject state) {
		locomotiveOverdrive = state;
	}

	public String getSkin() {
		return skin;
	}

	public float getYaw() {
		return yaw;
	}

	public String getUUID() {
		return uuid;
	}
	
	public String getId() {
		return id;
	}
	public String getName() {
		return name;
	}

	public List<IncompleteComponent> getComponents() {
		return components;
	}
	
	public List<IncompleteWeapon> getWeapons(){
		return weapons;
	}

	public List<RotationData> getRotations() {
		return rotators;
	}

	public Integer getThrottle() {
		return throttle;
	}

	public Integer getGear() {
		return gear;
	}

	public List<PassengerData> getPassengers() {
		return passengers;
	}

	public List<JsonObject> getContainers() {
		return containers;
	}

	public String getOwner() {
		return owner;
	}

	public boolean isWhitelisted() {
		return whitelisted;
	}

	public List<String> getWhitelist() {
		return whitelist;
	}

	public ConsistData getConsist() {
		return consist;
	}

	public ThrottleTape getThrottleTape() {
		return throttleTape;
	}

	public void setThrottleTape(ThrottleTape tape) {
		this.throttleTape = tape;
	}

	/** Where playback of the tape was: the sample in effect and ticks spent at it; -1 if unknown. */
	public int[] getTapeClock() {
		return tapeClock.clone();
	}

	public void setTapeClock(int cursor, int ticksAt) {
		tapeClock = new int[] {cursor, ticksAt};
	}

	public boolean isTicketsEnabled() {
		return ticketsEnabled;
	}

	public void setTicketsEnabled(boolean ticketsEnabled) {
		this.ticketsEnabled = ticketsEnabled;
	}

	public String getTicketId() {
		return ticketId;
	}

	public void setTicketId(String ticketId) {
		this.ticketId = ticketId;
	}

	public Set<AccessGroup> getAccessGroups() {
		return accessGroups;
	}

	public void setAccessGroups(Set<AccessGroup> accessGroups) {
		this.accessGroups = accessGroups == null ? Set.of() : Set.copyOf(accessGroups);
	}
}
