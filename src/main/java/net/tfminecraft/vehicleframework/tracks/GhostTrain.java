package net.tfminecraft.vehicleframework.tracks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.json.simple.JSONArray;
import org.json.simple.JSONObject;

import net.tfminecraft.vehicleframework.cache.Cache;
import net.tfminecraft.vehicleframework.vehicles.handlers.train.LocomotiveOverdrive;

/**
 * A tape-driven train running "on paper": its cars are saved and their entities gone, and
 * it moves along its tape's timetable once a second without loading a chunk or reading a
 * block. Each car keeps its distance behind the locomotive along the track, so the train
 * stays together; when a player comes near it is spawned where it has got to.
 */
public final class GhostTrain {
	/** Where a car is: its track position and the world pose it faces. */
	public record Spot(UUID splineId, double s, int orientation, int sign, TrackPose pose) {
	}

	/** Samples looked through for switches the cars ahead of a pushing locomotive reach. */
	static final int LOOK_AHEAD = 256;

	final String world;
	final List<String> cars;
	final List<String> owners;
	final double[] offsets;
	final double[] reaches;
	double frontWheel;
	double rearWheel;
	// A stopped train can be behind its playback clock when its chunk unloads.
	private Double heldS;
	final ThrottleTape tape;
	TapeTimetable.Clock clock;
	final Map<UUID, Boolean> routes = new LinkedHashMap<>();
	double fuel;
	final boolean useFuel;
	final double burn;
	final boolean locomotive;
	final double capacity;
	// The fuel car's matching items: what it held, and how many the engine has used since saved.
	final String fuelPath;
	final int fuelPerItem;
	int reserve;
	int consumed;
	// Cars whose type the locomotive takes fuel from; null on runs saved before this was kept.
	boolean[] fuelCars;
	int stopSerial;
	// Items the docks at the current stop may still move.
	int dockBudget;
	int sinceSave;
	// Waiting behind another train; logged once each time it starts waiting.
	boolean held;
	List<Spot> spots = List.of();

	GhostTrain(String world, List<String> cars, List<String> owners, double[] offsets, double[] reaches,
			ThrottleTape tape, TapeTimetable.Clock clock, Map<UUID, Boolean> routes, double fuel, boolean useFuel,
			double burn, boolean locomotive, double capacity, String fuelPath, int fuelPerItem, int reserve) {
		this.world = world;
		this.cars = new ArrayList<>(cars);
		this.owners = new ArrayList<>(owners);
		this.offsets = offsets.clone();
		this.reaches = reaches.clone();
		// Older runs only stored coupler reaches.
		for (int i = 0; i < offsets.length; i++) {
			frontWheel = Math.max(frontWheel, reaches[i] - offsets[i]);
			rearWheel = Math.max(rearWheel, reaches[i] + offsets[i]);
		}
		this.tape = tape;
		this.clock = clock;
		this.routes.putAll(routes);
		this.fuel = fuel;
		this.useFuel = useFuel;
		this.burn = burn;
		this.locomotive = locomotive;
		this.capacity = capacity;
		this.fuelPath = fuelPath;
		this.fuelPerItem = fuelPerItem;
		this.reserve = reserve;
	}

	/** Whether car {@code index} is one of the locomotive's fuel cars, which docks leave alone. */
	public boolean isFuelCar(int index) {
		return fuelCars != null ? index < fuelCars.length && fuelCars[index] : index == 1 && fuelPath != null;
	}

	public String loco() {
		return cars.get(0);
	}

	public List<String> cars() {
		return List.copyOf(cars);
	}

	/** Out of fuel, with none left in the fuel car: it stands where it is. */
	public boolean stalled() {
		return useFuel && fuel <= 0 && reserve <= 0;
	}

	/**
	 * Runs {@code ticks} of the timetable: takes fuel from the fuel car as the engine would,
	 * burns it while under power, and follows the switches the tape crossed. Returns the
	 * recorded stops it arrived at.
	 */
	public List<Integer> run(int ticks, TrackRegistry registry) {
		refuel();
		if (stalled()) {
			return List.of();
		}
		boolean checkDamage = registry != null && registry.hasDamage();
		if (heldS != null) {
			holdIfBlocked(registry, heldS);
			if (heldS != null) {
				return List.of();
			}
		}
		TapeTimetable.Advance advance = TapeTimetable.advance(tape, clock, ticks, Cache.trainDockMinStopTicks,
				checkDamage ? (a, b) -> blocked(registry, a, b) : null);
		int from = clock.cursor();
		int to = advance.clock().cursor();
		for (int i = from; i != to; i = (i + 1) % tape.size()) {
			crossed(registry, tape.sample(i), tape.sample(i + 1), routes);
		}
		clock = advance.clock();
		switchesAhead(registry);
		if (useFuel && advance.maxThrottle() != 0) {
			double multiplier = locomotive ? LocomotiveOverdrive.fuelMultiplier(advance.maxThrottle()) : 1.0;
			fuel = Math.max(0, fuel - burn * multiplier * Cache.trainGhostFuel);
		}
		return advance.stops();
	}

	/** Check the entire move to the recorded position on the arm the tape takes.
	 * Keep the actual position and the tape clock separately until repair. */
	void holdIfBlocked(TrackRegistry registry, double actual) {
		switchesAhead(registry);
		TapeTimetable.Place target = TapeTimetable.place(tape, clock, registry);
		TrackSpline spline = TapeTimetable.track(registry, target.splineId());
		if (spline == null) {
			return;
		}
		double delta = ThrottleTape.along(actual, target.s(), spline.length(), spline.isLoop());
		double travel = delta * target.orientation();
		TrainRoute.Position start = new TrainRoute.Position(spline.getId(), actual, target.orientation());
		boolean blocked = new TrainRoute(registry, routes).damagedUnder(start,
				frontWheel + Math.max(0, travel), rearWheel + Math.max(0, -travel));
		heldS = blocked ? actual : null;
	}

	// Check every interval before committing its clock, fuel or station events. A tape can
	// cross several edges, a switch or even a complete circuit in one server update.
	private boolean blocked(TrackRegistry registry, TapeTimetable.Clock from, TapeTimetable.Clock to) {
		TapeTimetable.Place a = TapeTimetable.place(tape, from, registry);
		TapeTimetable.Place b = TapeTimetable.place(tape, to, registry);
		TrackSpline first = TapeTimetable.track(registry, a.splineId());
		TrackSpline last = TapeTimetable.track(registry, b.splineId());
		if (first == null || last == null) {
			return false; // Missing track is handled by place().
		}
		// Speculative sweeps must never change the switches under the actual cars.
		Map<UUID, Boolean> choices = new HashMap<>(routes);
		double front = frontWheel, rear = rearWheel;
		TrainRoute route = new TrainRoute(registry, choices);
		TrainRoute.Position start = new TrainRoute.Position(first.getId(), a.s(), a.orientation());
		if (first == last) {
			double distance = ThrottleTape.along(a.s(), b.s(), first.length(), first.isLoop()) * a.orientation();
			switchesAhead(registry, from.cursor(), Math.abs(distance), choices);
			return route.damagedUnder(start, front + Math.max(0, distance), rear + Math.max(0, -distance));
		}
		// A switch transition jumps from one tape sample to another. Check both legs,
		// including the part between the last sample on each line and the frog.
		TrackJunction nearest = null;
		double shortest = Double.POSITIVE_INFINITY;
		for (TrackJunction j : registry.junctions()) {
			boolean leavingStem = first.getId().equals(j.stemSplineId) && last.getId().equals(j.branchSplineId);
			if (!leavingStem && !(last.getId().equals(j.stemSplineId) && first.getId().equals(j.branchSplineId))) {
				continue;
			}
			double distance = Math.abs(toFrog(first, a.s(), j)) + Math.abs(toFrog(last, b.s(), j));
			if (distance < shortest) {
				nearest = j;
				shortest = distance;
			}
		}
		TrainRoute.Position end = new TrainRoute.Position(last.getId(), b.s(), b.orientation());
		if (nearest != null) {
			switchesAhead(registry, from.cursor(), shortest, choices);
			choices.put(nearest.id, true);
			if (blockedBeforeFrog(first, a.s(), nearest) || blockedBeforeFrog(last, b.s(), nearest)) {
				return true;
			}
		}
		return route.damagedUnder(start, front, rear) || route.damagedUnder(end, front, rear);
	}

	private static boolean blockedBeforeFrog(TrackSpline track, double s, TrackJunction junction) {
		double leg = toFrog(track, s, junction);
		// Only the open interval is on this leg. The rail beyond the frog isn't used.
		return track.advance(s, Math.copySign(Math.max(0, Math.abs(leg) - 1e-8), leg)).stoppedAtBreak;
	}

	private static double toFrog(TrackSpline track, double s, TrackJunction junction) {
		double frog = track.getId().equals(junction.stemSplineId) ? junction.s : junction.branchFrogS(track.length());
		return ThrottleTape.along(s, frog, track.length(), track.isLoop());
	}

	/** What a step changes, so a step that would run into another train can be taken back. */
	record State(TapeTimetable.Clock clock, Map<UUID, Boolean> routes, double fuel, int reserve, int consumed,
			List<Spot> spots, Double heldS) {
	}

	State state() {
		return new State(clock, new LinkedHashMap<>(routes), fuel, reserve, consumed, spots, heldS);
	}

	void restore(State state) {
		clock = state.clock();
		routes.clear();
		routes.putAll(state.routes());
		fuel = state.fuel();
		reserve = state.reserve();
		consumed = state.consumed();
		spots = state.spots();
		heldS = state.heldS();
	}

	// Pushing, the cars run ahead of the locomotive onto the switches it is about to take.
	private void switchesAhead(TrackRegistry registry) {
		switchesAhead(registry, clock.cursor(), 0, routes);
	}

	private void switchesAhead(TrackRegistry registry, int cursor, double travel, Map<UUID, Boolean> choices) {
		double length = Math.max(frontWheel, rearWheel);
		for (int i = 0; i < offsets.length; i++) {
			length = Math.max(length, offsets[i] + reaches[i]);
		}
		double went = 0;
		for (int k = 0; k < LOOK_AHEAD && went <= length + travel; k++) {
			ThrottleTape.Sample a = tape.sample(cursor + k);
			ThrottleTape.Sample b = tape.sample(cursor + k + 1);
			crossed(registry, a, b, choices);
			went += Math.min(Math.abs(b.s - a.s), 4);
		}
	}

	// The engine takes one fuel item from the fuel car each second the tank has room.
	private void refuel() {
		if (useFuel && fuel < capacity && reserve > 0 && fuelPerItem > 0) {
			fuel = Math.min(capacity, fuel + fuelPerItem);
			reserve--;
			consumed++;
		}
	}

	// Moving between a stem and its branch: the cars behind follow the locomotive's way.
	private void crossed(TrackRegistry registry, ThrottleTape.Sample a, ThrottleTape.Sample b, Map<UUID, Boolean> choices) {
		String from = a.resolvedSpline(tape.getSplineId());
		String to = b.resolvedSpline(tape.getSplineId());
		if (registry == null || from.equalsIgnoreCase(to)) {
			return;
		}
		for (TrackJunction junction : registry.junctions()) {
			String stem = junction.stemSplineId.toString();
			String branch = String.valueOf(junction.branchSplineId);
			if ((stem.equalsIgnoreCase(from) && branch.equalsIgnoreCase(to))
					|| (branch.equalsIgnoreCase(from) && stem.equalsIgnoreCase(to))) {
				choices.put(junction.id, true);
			}
		}
	}

	/**
	 * Where every car is now, from the locomotive's place in the timetable back along the
	 * track. Switches no car stands on any more are forgotten. Null if a track is gone.
	 */
	public List<Spot> place(TrackRegistry registry) {
		TapeTimetable.Place lead = TapeTimetable.place(tape, clock, registry);
		TrackSpline leadTrack = TapeTimetable.track(registry, lead.splineId());
		if (leadTrack == null) {
			return null;
		}
		TrainRoute route = new TrainRoute(registry, routes);
		TrainRoute.Position at = new TrainRoute.Position(leadTrack.getId(), heldS == null ? lead.s() : heldS, lead.orientation());
		int bodyTravel = lead.sign() * lead.orientation();
		Map<UUID, Boolean> used = new HashMap<>();
		List<Spot> out = new ArrayList<>();
		for (double offset : offsets) {
			TrainRoute.Walk walk = route.walk(at, -offset);
			used.putAll(walk.junctions());
			TrainRoute.Position car = walk.position();
			// A walk only ends on tracks the registry has.
			TrackSpline track = registry.get(car.splineId()).orElseThrow();
			TrackPose pose = TrainRoute.facing(track.sampleAt(car.s()), car.orientation());
			out.add(new Spot(car.splineId(), car.s(), car.orientation(), bodyTravel * car.orientation(), pose));
		}
		// A centre can clear a frog before its last wheel. Until that wheel clears
		// it, damage checks must follow the same arm the car actually used.
		if (!routes.isEmpty()) {
			used.putAll(route.walk(at, frontWheel).junctions());
			used.putAll(route.walk(at, -rearWheel).junctions());
		}
		routes.keySet().retainAll(used.keySet());
		spots = out;
		return out;
	}

	/** The run's state, saved in the locomotive's row so it carries on after a restart. */
	@SuppressWarnings("unchecked")
	public JSONObject toJson() {
		JSONObject json = new JSONObject();
		json.put("world", world);
		JSONArray carIds = new JSONArray();
		carIds.addAll(cars);
		json.put("cars", carIds);
		JSONArray ownerIds = new JSONArray();
		ownerIds.addAll(owners);
		json.put("owners", ownerIds);
		JSONArray offsetList = new JSONArray();
		JSONArray reachList = new JSONArray();
		for (int i = 0; i < offsets.length; i++) {
			offsetList.add(offsets[i]);
			reachList.add(reaches[i]);
		}
		json.put("offsets", offsetList);
		json.put("reaches", reachList);
		if (heldS != null) {
			json.put("heldS", heldS);
		}
		json.put("frontWheel", frontWheel);
		json.put("rearWheel", rearWheel);
		json.put("cursor", (long) clock.cursor());
		json.put("ticks", (long) clock.ticksAt());
		JSONObject switches = new JSONObject();
		routes.forEach((id, diverge) -> switches.put(id.toString(), diverge));
		json.put("routes", switches);
		json.put("fuel", fuel);
		json.put("useFuel", useFuel);
		json.put("burn", burn);
		json.put("locomotive", locomotive);
		json.put("capacity", capacity);
		if (fuelPath != null) {
			json.put("fuelPath", fuelPath);
		}
		json.put("fuelPerItem", (long) fuelPerItem);
		json.put("reserve", (long) reserve);
		if (fuelCars != null) {
			JSONArray fuel = new JSONArray();
			for (boolean car : fuelCars) {
				fuel.add(car);
			}
			json.put("fuelCars", fuel);
		}
		return json;
	}

	/** Reads a saved run; null if it is incomplete. */
	public static GhostTrain fromJson(JSONObject json, ThrottleTape tape) {
		if (json == null || tape == null || tape.isEmpty() || !(json.get("cars") instanceof JSONArray carIds)
				|| carIds.isEmpty() || !(json.get("offsets") instanceof JSONArray offsetList)
				|| offsetList.size() != carIds.size() || json.get("world") == null) {
			return null;
		}
		List<String> cars = new ArrayList<>();
		List<String> owners = new ArrayList<>();
		JSONArray ownerIds = json.get("owners") instanceof JSONArray list ? list : new JSONArray();
		JSONArray reachList = json.get("reaches") instanceof JSONArray list ? list : new JSONArray();
		double[] offsets = new double[carIds.size()];
		double[] reaches = new double[carIds.size()];
		for (int i = 0; i < carIds.size(); i++) {
			cars.add(String.valueOf(carIds.get(i)));
			owners.add(i < ownerIds.size() ? String.valueOf(ownerIds.get(i)) : "none");
			offsets[i] = number(offsetList.get(i), 0);
			reaches[i] = i < reachList.size() ? number(reachList.get(i), 1) : 1;
		}
		Map<UUID, Boolean> routes = new LinkedHashMap<>();
		if (json.get("routes") instanceof JSONObject switches) {
			for (Object key : switches.keySet()) {
				try {
					routes.put(UUID.fromString(String.valueOf(key)), Boolean.TRUE.equals(switches.get(key)));
				} catch (IllegalArgumentException ignored) {
					// A switch id that cannot be read is one the cars no longer need.
				}
			}
		}
		TapeTimetable.Clock clock = new TapeTimetable.Clock((int) number(json.get("cursor"), 0),
				(int) number(json.get("ticks"), 0));
		boolean[] fuelCars = null;
		if (json.get("fuelCars") instanceof JSONArray fuel) {
			fuelCars = new boolean[fuel.size()];
			for (int i = 0; i < fuel.size(); i++) {
				fuelCars[i] = Boolean.TRUE.equals(fuel.get(i));
			}
		}
		GhostTrain ghost = new GhostTrain(String.valueOf(json.get("world")), cars, owners, offsets, reaches, tape, clock, routes,
				number(json.get("fuel"), 0), Boolean.TRUE.equals(json.get("useFuel")), number(json.get("burn"), 0),
				Boolean.TRUE.equals(json.get("locomotive")), number(json.get("capacity"), 0),
				json.get("fuelPath") == null ? null : String.valueOf(json.get("fuelPath")),
				(int) number(json.get("fuelPerItem"), 0), (int) number(json.get("reserve"), 0));
		ghost.fuelCars = fuelCars;
		ghost.heldS = json.get("heldS") instanceof Number held ? held.doubleValue() : null;
		ghost.frontWheel = number(json.get("frontWheel"), ghost.frontWheel);
		ghost.rearWheel = number(json.get("rearWheel"), ghost.rearWheel);
		return ghost;
	}

	private static double number(Object raw, double fallback) {
		return raw instanceof Number n ? n.doubleValue() : fallback;
	}
}
