package net.tfminecraft.vehicleframework.tracks;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

import org.bukkit.World;

import net.tfminecraft.vehicleframework.bones.ConvertedAngle;
import net.tfminecraft.vehicleframework.cache.Cache;
import net.tfminecraft.vehicleframework.VehicleFramework;
import net.tfminecraft.vehicleframework.util.Texts;

public final class TrackRegistry {
	private static final double PRUNE_NESTED_MAX_LENGTH = 16.0;
	private static final double REHOME_REACH = 2.5;
	private static final double DROP_MARGIN = 0.5;
	/** How near a piece's end must stay to a branch's frog to keep that junction. */
	private static final double REATTACH_REACH = 0.01;
	/** How far off the stem's line a turnout must be to tell which side it leaves on. */
	private static final double SIDE_OFFSET = 0.25;

	private final TrackStore store;
	private final Map<UUID, TrackSpline> splines = new ConcurrentHashMap<>();
	private final Map<UUID, TrackJunction> junctions = new ConcurrentHashMap<>();
	// Bumped on every change to the splines or junctions, so a standing train can tell its
	// placements still hold. Changed only on the server thread.
	private volatile long version = 1L;
	private long damageVersion = -1;
	private boolean damaged;

	public boolean hasDamage() {
		if (damageVersion != version) {
			damaged = splines.values().stream().anyMatch(TrackSpline::hasDamage);
			damageVersion = version;
		}
		return damaged;
	}
	private BiConsumer<TrackSpline, List<TrackSpline>> rebuilt = (old, next) -> {
	};
	private Predicate<UUID> occupied = id -> false;
	private Predicate<UUID> junctionOccupied = id -> false;

	public TrackRegistry(File dataFolder) {
		this.store = new TrackStore(dataFolder);
	}

	/** Changes whenever a spline or junction is added, replaced, thrown or removed. */
	public long version() {
		return version;
	}

	public void onJunctionOccupied(Predicate<UUID> occupied) {
		junctionOccupied = occupied == null ? id -> false : occupied;
	}

	public boolean junctionOccupied(UUID id) {
		return junctionOccupied.test(id);
	}

	/**
	 * Called when a spline's geometry is rebuilt, with the old spline and the
	 * splines that now carry its track. Arc lengths are not preserved, so
	 * anything bound to the old spline must re-find its position.
	 */
	public void onRebuilt(BiConsumer<TrackSpline, List<TrackSpline>> listener) {
		rebuilt = listener == null ? (old, next) -> {
		} : listener;
	}

	/** Saves track files off the server thread until {@link #close()}. */
	public void writeInBackground() {
		store.writeInBackground();
	}

	/** Waits for pending track saves. */
	public void close() {
		store.close();
	}

	/** Tells the registry which splines have a train bound to them. */
	public void occupiedBy(Predicate<UUID> test) {
		occupied = test == null ? id -> false : test;
	}

	public void loadFromDisk() {
		store.flush();
		splines.clear();
		version++;
		junctions.clear();
		version++;
		for (TrackSpline spline : store.loadAll()) {
			// TrackSpline.fromJson already promotes legacy closed polylines.
			splines.put(spline.getId(), spline);
			version++;
		}
		for (TrackStore.LoadedJunction loaded : store.loadAllJunctions()) {
			TrackJunction junction = loaded.junction;
			TrackSpline stem = splines.get(junction.stemSplineId);
			if (stem == null || junction.branchSplineId == null) {
				String why = stem == null ? "no-stem" : "no-branch";
				TrackLog.junctionDrop(junction.id, junction.stemSplineId, why);
				store.deleteJunction(loaded.world, junction.id);
				continue;
			}
			TrackJunction placed = junction.withS(
					TrackJunction.wrapS(junction.s, stem.length(), stem.isLoop()));
			junctions.put(placed.id, placed);
			version++;
		}
		pruneNestedShortTracks();
		dumpToLog();
	}

	public TrackSpline createBetween(
			String world,
			double ax, double ay, double az,
			double bx, double by, double bz) {
		try {
			return lay(world, null, ax, ay, az, bx, by, bz).spline();
		} catch (TrackLayException e) {
			throw new IllegalArgumentException(e.getMessage());
		}
	}

    public TrackLayResult lay(
			String world,
			double ax, double ay, double az,
			double bx, double by, double bz) throws TrackLayException {
		return lay(world, null, ax, ay, az, bx, by, bz);
	}

	public TrackLayResult lay(
			String world,
			World bukkitWorld,
			double ax, double ay, double az,
			double bx, double by, double bz) throws TrackLayException {
		return lay(world, bukkitWorld, ax, ay, az, bx, by, bz, Integer.MAX_VALUE);
	}

	/** Connections must be affordable in full because they merge existing track records. */
	public TrackLayResult lay(
			String world, World bukkitWorld,
			double ax, double ay, double az,
			double bx, double by, double bz, int connectionBudget) throws TrackLayException {
		Optional<TrackEnd> atA = findEnd(world, ax, ay, az);
		Optional<TrackEnd> atB = findEnd(world, bx, by, bz);
		if (atA.filter(e -> TrackBuildAnimator.isBuilding(e.spline.getId())).isPresent()
				|| atB.filter(e -> TrackBuildAnimator.isBuilding(e.spline.getId())).isPresent()) {
			throw new TrackLayException(Texts.refusal("track.refused.building"));
		}
		TrackLog.layAttempt(world, ax, ay, az, bx, by, bz, atA.isPresent(), atB.isPresent());
		try {
			if (atA.isPresent() && atB.isPresent()
					&& atA.get().spline.getId().equals(atB.get().spline.getId())
					&& atA.get().prepend != atB.get().prepend) {
				StrokeLay laid = closeLoop(atA.get(), atB.get(), bukkitWorld, connectionBudget);
				TrackLog.layOk(laid.spline, "loop");
				return finishLay(TrackLayResult.of(TrackLayResult.Kind.CONNECT, laid.spline, laid.stroke, 0));
			}
			if (atA.isPresent() && atB.isPresent()
					&& !atA.get().spline.getId().equals(atB.get().spline.getId())) {
				StrokeLay laid = connect(atA.get(), atB.get(), bukkitWorld, connectionBudget);
				TrackLog.layOk(laid.spline, "connect");
				return finishLay(TrackLayResult.of(TrackLayResult.Kind.CONNECT, laid.spline, laid.stroke, 0));
			}
			Optional<Rejoin> rejoin = atA.isPresent() && atB.isEmpty()
					? rejoinAt(world, bx, by, bz, atA.get())
					: atB.isPresent() && atA.isEmpty() ? rejoinAt(world, ax, ay, az, atB.get()) : Optional.empty();
			if (rejoin.isPresent()) {
				TrackEnd from = atA.isPresent() ? atA.get() : atB.get();
				StrokeLay laid = extendInto(from, rejoin.get(), bukkitWorld, connectionBudget);
				TrackLog.layOk(laid.spline, "rejoin");
				return finishLay(TrackLayResult.of(TrackLayResult.Kind.CONNECT, laid.spline, laid.stroke, 0));
			}
			if (atA.isPresent()) {
				StrokeLay laid = extend(atA.get(), bx, by, bz, bukkitWorld);
				TrackLayResult.Kind kind = atA.get().prepend
						? TrackLayResult.Kind.PREPEND
						: TrackLayResult.Kind.APPEND;
				TrackLog.layOk(laid.spline, kind.name().toLowerCase());
				return finishLay(TrackLayResult.of(kind, laid.spline, laid.stroke, laid.previousCount)
						.withBefore(atA.get().spline));
			}
			if (atB.isPresent()) {
				StrokeLay laid = extend(atB.get(), ax, ay, az, bukkitWorld);
				TrackLayResult.Kind kind = atB.get().prepend
						? TrackLayResult.Kind.PREPEND
						: TrackLayResult.Kind.APPEND;
				TrackLog.layOk(laid.spline, kind.name().toLowerCase());
				return finishLay(TrackLayResult.of(kind, laid.spline, laid.stroke, laid.previousCount)
						.withBefore(atB.get().spline));
			}
			List<double[]> points = TrackCurve.between(
					ax, ay, az, bx, by, bz,
					Cache.trackMinLayDistance,
					Cache.trackDesiredGradeDegrees, Cache.trackMaxGradeDegrees, TrackGenerate.STEP);
			TrackClearance.check(bukkitWorld, points, this, Set.of());
			TrackSpline spline = TrackSpline.fromPoints(UUID.randomUUID(), world, false, points);
			splines.put(spline.getId(), spline);
			version++;
			store.save(spline);
			TrackLog.layOk(spline, "new");
			return finishLay(TrackLayResult.of(TrackLayResult.Kind.NEW, spline, points, 0));
		} catch (TrackLayException e) {
			TrackLog.layFail(e.getMessage(), e);
			throw e;
		}
	}

	public Optional<TrackEnd> findEnd(String world, double x, double y, double z) {
		TrackEnd best = null;
		double bestD = Cache.trackJoinDistance;
		for (TrackSpline spline : inWorld(world)) {
			if (spline.isLoop()) {
				continue;
			}
			TrackSample first = spline.first();
			TrackSample last = spline.last();
			// An end that meets a frog is joined already; laying on from it would pull it off the stem.
			double dFirst = branchJunctionAt(spline.getId(), false).isPresent()
					? Double.POSITIVE_INFINITY : dist(first, x, y, z);
			double dLast = branchJunctionAt(spline.getId(), true).isPresent()
					? Double.POSITIVE_INFINITY : dist(last, x, y, z);
			if (dLast <= bestD) {
				bestD = dLast;
				best = new TrackEnd(spline, false);
			}
			if (dFirst <= bestD) {
				bestD = dFirst;
				best = new TrackEnd(spline, true);
			}
		}
		return Optional.ofNullable(best);
	}

	/**
	 * The sample a dig at this point would remove, and every stretch of track
	 * the dig may take with it, including turnouts it would drop.
	 */
	public record DigTarget(TrackSpline spline, int index, List<Span> spans) {
	}

	/** Track from {@code centreS - halfSpan} to {@code centreS + halfSpan} on {@code trackId}. */
	public record Span(UUID trackId, double centreS, double halfSpan) {
	}

	public Optional<DigTarget> digTarget(String world, double x, double y, double z) {
		TrackSpline spline = null;
		int index = -1;
		double best = Math.max(Cache.trackJoinDistance, 2.0);
		for (TrackSpline candidate : inWorld(world)) {
			List<TrackSample> samples = candidate.getSamples();
			for (int i = 0; i < samples.size(); i++) {
				double d = dist(samples.get(i), x, y, z);
				if (d <= best) {
					best = d;
					spline = candidate;
					index = i;
				}
			}
		}
		if (spline == null) {
			return Optional.empty();
		}
		List<TrackSample> samples = spline.getSamples();
		double digS = samples.get(index).s;
		Optional<TrackJunction> turnout = turnoutDug(spline, digS);
		if (turnout.isPresent()) {
			// Digging a turnout removes the branch all the way back to the stem.
			return Optional.of(new DigTarget(spline, index, List.of(turnoutSpan(turnout.get(), spline))));
		}
		double before = index > 0 ? digS - samples.get(index - 1).s : 0;
		double after = index < samples.size() - 1 ? samples.get(index + 1).s - digS : 0;
		if (spline.isLoop() && (index == 0 || index == samples.size() - 1)) {
			double seam = spline.length() - samples.get(samples.size() - 1).s;
			before = index == 0 ? seam : before;
			after = index == 0 ? after : seam;
		}
		List<Span> spans = new ArrayList<>();
		spans.add(new Span(spline.getId(), digS, Math.max(before, after)));
		// A junction whose frog ends up on a piece too short for it loses its
		// turnout when rehomed (see rehomeJunctions), so that turnout goes too.
		for (TrackJunction junction : junctionsOn(spline.getId())) {
			TrackSpline branch = junction.branchSplineId == null ? null : splines.get(junction.branchSplineId);
			// Resettling can change piece length slightly, so err towards protecting the turnout.
			if (branch != null
					&& frogPieceLength(spline, index, junction.s) < Cache.trackMinLayDistance + DROP_MARGIN) {
				spans.add(turnoutSpan(junction, branch));
			}
		}
		return Optional.of(new DigTarget(spline, index, spans));
	}

	private static Span turnoutSpan(TrackJunction junction, TrackSpline branch) {
		double cutoff = turnoutCutoff(junction, branch);
		double centre = junction.atEnd ? branch.length() - cutoff / 2 : cutoff / 2;
		return new Span(branch.getId(), centre, cutoff / 2 + TrackGenerate.STEP);
	}

	/**
	 * Length of the piece a frog at {@code frogS} is rehomed onto after digging
	 * {@code index}, following digAt and rehomeJunctions. Infinite when the
	 * turnout survives: the whole track is deleted (only the junction record
	 * goes), or no piece is near enough and just the junction is deleted.
	 */
	private static double frogPieceLength(TrackSpline spline, int index, double frogS) {
		List<TrackSample> samples = spline.getSamples();
		int n = samples.size();
		if (n <= 2) {
			return Double.POSITIVE_INFINITY;
		}
		List<double[]> pieces = new ArrayList<>();
		if (index == 0 || index == n - 1) {
			int first = index == 0 ? 1 : 0;
			int last = index == 0 ? n - 1 : n - 2;
			pieces.add(new double[] {samples.get(first).s, samples.get(last).s});
		} else {
			// A piece needs two samples; a one-sample stub is dropped.
			if (index >= 2) {
				pieces.add(new double[] {0, samples.get(index - 1).s});
			}
			if (index <= n - 3) {
				pieces.add(new double[] {samples.get(index + 1).s, samples.get(n - 1).s});
			}
		}
		double length = Double.POSITIVE_INFINITY;
		for (double[] piece : pieces) {
			// rehomeJunctions matches within 2.5 blocks, so a frog in the gap
			// can land on the end of either piece.
			if (frogS >= piece[0] - REHOME_REACH && frogS <= piece[1] + REHOME_REACH) {
				length = Math.min(length, piece[1] - piece[0]);
			}
		}
		return length;
	}

	public DigResult digAt(TrackSpline spline, int index) {
		return digAt(spline, index, null);
	}

	public DigResult digAt(TrackSpline spline, int index, World bukkitWorld) {
		List<double[]> xyz = spline.xyz();
		if (index < 0 || index >= xyz.size()) {
			return DigResult.none();
		}
		UUID id = spline.getId();
		Optional<TrackJunction> turnout = turnoutDug(spline, spline.getSamples().get(index).s);
		if (turnout.isPresent()) {
			return finishDig(removeJunctionTurnout(turnout.get(), bukkitWorld));
		}
		List<TrackJunction> saved = List.copyOf(junctionsOn(id));
		List<TrackJunction> branchSaved = junctionsByBranch(id);
		if (xyz.size() <= 2) {
			delete(id);
			return finishDig(DigResult.deleted(id));
		}
		if (index == 0 || index == xyz.size() - 1) {
			xyz.remove(index);
			boolean floorFirst = index == 0;
			boolean floorLast = index != 0;
			TrackResettle.resettle(bukkitWorld, xyz, floorFirst, floorLast);
			TrackSpline next = TrackSpline.fromPoints(id, spline.getWorld(), false, xyz)
					.retain(spline, floorFirst ? 1 : 0, 0, xyz.size() - 1, false);
			replace(next);
			rehomeJunctions(saved, spline, false, next);
			reattachBranches(branchSaved, spline, next);
			return finishDig(DigResult.updated(next));
		}
		List<double[]> head = new ArrayList<>(xyz.subList(0, index));
		List<double[]> tail = new ArrayList<>(xyz.subList(index + 1, xyz.size()));
		removeSplineRecord(id);
		TrackSpline start = null;
		TrackSpline rest = null;
		if (head.size() >= 2) {
			TrackResettle.resettle(bukkitWorld, head, false, true);
			start = TrackSpline.fromPoints(id, spline.getWorld(), false, head)
					.retain(spline, 0, 0, head.size() - 1, false);
			splines.put(start.getId(), start);
			version++;
			store.save(start);
		}
		if (tail.size() >= 2) {
			TrackResettle.resettle(bukkitWorld, tail, true, false);
			rest = TrackSpline.fromPoints(UUID.randomUUID(), spline.getWorld(), false, tail)
					.retain(spline, index + 1, 0, tail.size() - 1, false);
			splines.put(rest.getId(), rest);
			version++;
			store.save(rest);
		}
		if (start == null && rest == null) {
			dropJunctionsForSpline(id, spline.getWorld());
			return finishDig(DigResult.deleted(id));
		}
		List<TrackSpline> pieces = new ArrayList<>();
		if (start != null) {
			pieces.add(start);
		}
		if (rest != null) {
			pieces.add(rest);
		}
		rehomeJunctions(saved, spline, false, start, rest);
		reattachBranches(branchSaved, spline, start, rest);
		rebuilt.accept(spline, pieces);
		if (start != null && rest != null) {
			return finishDig(DigResult.split(start, rest));
		}
		if (start != null) {
			return finishDig(DigResult.updated(start));
		}
		return finishDig(DigResult.updated(id, rest));
	}

	private StrokeLay extend(TrackEnd end, double x, double y, double z, World bukkitWorld)
			throws TrackLayException {
		TrackSpline spline = end.spline;
		int previousCount = spline.getSamples().size();
		List<TrackJunction> saved = List.copyOf(junctionsOn(spline.getId()));
		TrackSample origin = end.prepend ? spline.first() : spline.last();
		List<double[]> extra = TrackCurve.layAligned(
				origin.x, origin.y, origin.z, endYaw(spline, end.prepend), x, y, z,
				Cache.trackMinLayDistance, Cache.trackMaxTurnDegrees, Cache.trackCurveRadius,
				Cache.trackDesiredGradeDegrees, Cache.trackMaxGradeDegrees, TrackGenerate.STEP);
		TrackClearance.check(bukkitWorld, extra, this, Set.of(spline.getId()));
		List<double[]> merged = new ArrayList<>();
		if (end.prepend) {
			for (int i = extra.size() - 1; i >= 1; i--) {
				merged.add(extra.get(i));
			}
			merged.addAll(spline.xyz());
		} else {
			merged.addAll(spline.xyz());
			for (int i = 1; i < extra.size(); i++) {
				merged.add(extra.get(i));
			}
		}
		TrackSpline next = TrackSpline.fromPoints(
				spline.getId(),
				spline.getWorld(),
				false,
				merged).extendFrom(spline, end.prepend);
		TrackSpline stored = replace(next);
		rehomeJunctions(saved, spline, false, stored);
		return new StrokeLay(stored, extra, previousCount);
	}

	/**
	 * Where a stroke ends mid-way along another track: the frog it would join
	 * at, running the way that track runs nearer the stroke's own heading.
	 */
	private record Rejoin(TrackSpline stem, double s, TrackPose frog, float arriveYaw, int facing) {
	}

	/** A rejoin for a stroke from {@code fromX, fromZ} ending near {@code (x, y, z)}, other than onto {@code exclude}. */
	private Optional<Rejoin> rejoinAt(String world, double x, double y, double z, double fromX, double fromZ,
			UUID exclude) {
		TrackSpline stem = null;
		double s = 0;
		// Only clicks on the track itself, which would otherwise overlap it, so a
		// line laid alongside another is not pulled into it.
		double best = TrackClearance.OVERLAP_HORIZ;
		for (TrackSpline candidate : inWorld(world)) {
			if (candidate.getId().equals(exclude)) {
				continue;
			}
			double at = candidate.nearestS(x, y, z);
			TrackPose pose = candidate.sampleAt(at);
			double horiz = Math.hypot(pose.x - x, pose.z - z);
			if (horiz <= best && Math.abs(pose.y - y) <= TrackClearance.OVERLAP_VERT) {
				best = horiz;
				stem = candidate;
				s = at;
			}
		}
		// Near an open end it is a join, not a junction.
		if (stem == null || (!stem.isLoop()
				&& (s < Cache.trackJoinDistance || s > stem.length() - Cache.trackJoinDistance))) {
			return Optional.empty();
		}
		TrackPose frog = stem.sampleAt(s);
		float chord = (float) Math.toDegrees(Math.atan2(-(frog.x - fromX), frog.z - fromZ));
		int along = Math.abs(ConvertedAngle.shortestDelta(frog.yaw, chord)) <= 90f ? 1 : -1;
		// A train arriving along the stroke carries on along the stem, so trains facing the other way can take it.
		return Optional.of(new Rejoin(stem, s, frog, along > 0 ? frog.yaw : frog.yaw + 180f, -along));
	}

	private Optional<Rejoin> rejoinAt(String world, double x, double y, double z, TrackEnd from) {
		TrackSample origin = from.prepend ? from.spline.first() : from.spline.last();
		return rejoinAt(world, x, y, z, origin.x, origin.z, from.spline.getId());
	}

	/** Extends a track end to a new frog part way along another track. */
	private StrokeLay extendInto(TrackEnd end, Rejoin rejoin, World bukkitWorld, int connectionBudget)
			throws TrackLayException {
		TrackSpline spline = end.spline;
		ensureFrogClear(rejoin.stem, rejoin.s, null);
		TrackSample origin = end.prepend ? spline.first() : spline.last();
		List<double[]> extra = arriving(origin.x, origin.y, origin.z, endYaw(spline, end.prepend),
				rejoin.frog.x, rejoin.frog.y, rejoin.frog.z, rejoin.arriveYaw);
		requireConnectionBudget(extra, connectionBudget);
		TrackClearance.check(bukkitWorld, extra, this, Set.of(spline.getId(), rejoin.stem.getId()));
		List<TrackJunction> saved = List.copyOf(junctionsOn(spline.getId()));
		List<double[]> merged = new ArrayList<>();
		if (end.prepend) {
			for (int i = extra.size() - 1; i >= 1; i--) {
				merged.add(extra.get(i));
			}
			merged.addAll(spline.xyz());
		} else {
			merged.addAll(spline.xyz());
			merged.addAll(extra.subList(1, extra.size()));
		}
		TrackSpline stored = replace(TrackSpline.fromPoints(spline.getId(), spline.getWorld(), false, merged)
				.extendFrom(spline, end.prepend));
		rehomeJunctions(saved, spline, false, stored);
		TrackJunction placed = putJunction(rejoinJunction(rejoin, stored.getId(), !end.prepend, extra));
		TrackLog.junctionBranch(stored, rejoin.stem.getId(), placed.id);
		return new StrokeLay(stored, extra, 0);
	}

	/** Track from A on {@code startYaw} that reaches B travelling on {@code arriveYaw}, or a refusal. */
	private static List<double[]> arriving(double ax, double ay, double az, float startYaw,
			double bx, double by, double bz, float arriveYaw) throws TrackLayException {
		List<double[]> extra = TrackCurve.join(
				ax, ay, az, startYaw, bx, by, bz, arriveYaw,
				Cache.trackMinLayDistance, Cache.trackMaxTurnDegrees, Cache.trackCurveRadius,
				Cache.trackDesiredGradeDegrees, Cache.trackMaxGradeDegrees, TrackGenerate.STEP);
		// TrackCurve.join falls back to a plain arc, which would meet the track at an angle.
		int n = extra.size();
		float arrives = TrackCurve.endYaw(n > 2 ? extra.get(n - 3) : null, extra.get(n - 2), extra.get(n - 1));
		if (Math.abs(ConvertedAngle.shortestDelta(arrives, arriveYaw)) > Cache.trackMaxTurnDegrees) {
			throw new TrackLayException(Texts.refusal("track.refused.curve"));
		}
		return extra;
	}

	/** The junction where a branch's start, or its end ({@code atEnd}), meets the rejoin's frog. */
	private static TrackJunction rejoinJunction(Rejoin rejoin, UUID branchId, boolean atEnd, List<double[]> stroke) {
		// Seen from the frog, the stroke leaves the stem from its last point back.
		List<double[]> fromFrog = new ArrayList<>(stroke);
		Collections.reverse(fromFrog);
		float facingYaw = rejoin.facing > 0 ? rejoin.frog.yaw : rejoin.frog.yaw + 180f;
		return new TrackJunction(UUID.randomUUID(), rejoin.stem.getId(), rejoin.s, rejoin.facing,
				departureSide(facingYaw, fromFrog), branchId, false, polylineLength(stroke), atEnd);
	}

	private static float endYaw(TrackSpline spline, boolean prepend) {
		List<double[]> xyz = spline.xyz();
		if (prepend) {
			Collections.reverse(xyz);
		}
		// Skip points that nearly repeat, so the chords give a real direction.
		double[] end = xyz.get(xyz.size() - 1);
		double[] mid = null;
		double[] back = null;
		for (int i = xyz.size() - 2; i >= 0 && back == null; i--) {
			double[] p = xyz.get(i);
			if (mid == null) {
				if (horizontal(p, end) >= 0.05) {
					mid = p;
				}
			} else if (horizontal(p, mid) >= 0.05) {
				back = p;
			}
		}
		if (mid == null) {
			TrackSample origin = prepend ? spline.first() : spline.last();
			return prepend ? origin.yaw + 180f : origin.yaw;
		}
		return TrackCurve.endYaw(back, mid, end);
	}

	private static double horizontal(double[] a, double[] b) {
		return Math.hypot(b[0] - a[0], b[2] - a[2]);
	}

	private StrokeLay closeLoop(TrackEnd from, TrackEnd to, World bukkitWorld, int connectionBudget) throws TrackLayException {
		TrackSpline spline = from.spline;
		TrackSample originA = from.prepend ? spline.first() : spline.last();
		TrackSample originB = to.prepend ? spline.first() : spline.last();
		List<double[]> extra = joinCurve(from, originA, to, originB);
		requireConnectionBudget(extra, connectionBudget);
		TrackClearance.check(bukkitWorld, extra, this, Set.of(spline.getId()));
		// Close the loop in the track's own direction. Reversing it would turn
		// round any train on it and leave its junctions facing the wrong way.
		List<double[]> merged = spline.xyz();
		int last = extra.size() - 1;
		if (from.prepend) {
			for (int i = last - 1; i >= 1; i--) {
				merged.add(extra.get(i));
			}
		} else {
			for (int i = 1; i < last; i++) {
				merged.add(extra.get(i));
			}
		}
		TrackDisplayManager displays = VehicleFramework.getTrackDisplayManager();
		if (displays != null) {
			displays.despawnSpline(spline.getId());
		}
		TrackSpline next = TrackSpline.fromPoints(spline.getId(), spline.getWorld(), true, merged).extendFrom(spline, false);
		return new StrokeLay(replace(next), extra, 0);
	}

	private StrokeLay connect(TrackEnd from, TrackEnd to, World bukkitWorld, int connectionBudget) throws TrackLayException {
		TrackSample originA = from.prepend ? from.spline.first() : from.spline.last();
		TrackSample originB = to.prepend ? to.spline.first() : to.spline.last();
		List<double[]> extra = joinCurve(from, originA, to, originB);
		requireConnectionBudget(extra, connectionBudget);
		TrackClearance.check(
				bukkitWorld, extra, this, Set.of(from.spline.getId(), to.spline.getId()));
		return joinWith(from, to, extra);
	}

	/** Joins two track ends with {@code extra}, which runs from {@code from}'s end to {@code to}'s. */
	private StrokeLay joinWith(TrackEnd from, TrackEnd to, List<double[]> extra) throws TrackLayException {
		// Laid from `from` to `to`, joining from a start reverses `from` and
		// joining to an end reverses `to`. Building the joined track the other
		// way round flips both. Trains face +s, so a track with a train on it
		// must keep its direction. Reversing a branch moves where it meets its
		// frog to its other end, so prefer keeping it.
		boolean fromReversedAsLaid = from.prepend;
		boolean toReversedAsLaid = !to.prepend;
		boolean fromOccupied = occupied.test(from.spline.getId());
		boolean toOccupied = occupied.test(to.spline.getId());
		boolean asLaidOk = !(fromReversedAsLaid && fromOccupied) && !(toReversedAsLaid && toOccupied);
		boolean flippedOk = !(!fromReversedAsLaid && fromOccupied) && !(!toReversedAsLaid && toOccupied);
		if (!asLaidOk && !flippedOk) {
			throw new TrackLayException(Texts.refusal("track.refused.train"));
		}
		// The dropped track's junction refs are cleared anyway, so only the kept track's branch matters.
		int fromBranchCost = junctionByBranch(from.spline.getId()).isPresent() ? 5 : 1;
		int asLaidCost = (fromReversedAsLaid ? fromBranchCost : 0) + (toReversedAsLaid ? 1 : 0);
		int flippedCost = (fromReversedAsLaid ? 0 : fromBranchCost) + (toReversedAsLaid ? 0 : 1);
		boolean flip = !asLaidOk || (flippedOk && flippedCost < asLaidCost);
		boolean keepReversed = flip != fromReversedAsLaid;
		boolean dropReversed = flip != toReversedAsLaid;
		UUID fromId = from.spline.getId();
		UUID toId = to.spline.getId();
		for (TrackJunction junction : junctions.values()) {
			boolean links = (junction.stemSplineId.equals(fromId) && branchIdEquals(junction, toId))
					|| (junction.stemSplineId.equals(toId) && branchIdEquals(junction, fromId));
			if (links) {
				throw new TrackLayException(Texts.refusal("track.refused.own-end"));
			}
		}
		List<double[]> fromPart = points(from.spline, keepReversed);
		List<double[]> toPart = points(to.spline, dropReversed);
		List<double[]> stroke = new ArrayList<>(extra);
		if (flip) {
			Collections.reverse(stroke);
		}
		List<double[]> merged = new ArrayList<>(flip ? toPart : fromPart);
		merged.addAll(stroke.subList(1, stroke.size()));
		List<double[]> tail = flip ? fromPart : toPart;
		merged.addAll(tail.subList(1, tail.size()));
		UUID drop = to.spline.getId();
		UUID keep = from.spline.getId();
		List<TrackJunction> keepSaved = List.copyOf(junctionsOn(keep));
		List<TrackJunction> dropSaved = List.copyOf(junctionsOn(drop));
		List<TrackJunction> keepBranches = junctionsByBranch(keep);
		List<TrackJunction> dropBranches = junctionsByBranch(drop);
		TrackSpline oldKeep = from.spline;
		TrackSpline oldDrop = to.spline;
		TrackDisplayManager displays = VehicleFramework.getTrackDisplayManager();
		if (displays != null) {
			displays.despawnSpline(drop);
			displays.despawnSpline(keep);
		}
		removeSplineRecord(drop);
		TrackSpline next = TrackSpline.fromPoints(
				keep,
				from.spline.getWorld(),
				false,
				merged)
				.retain(oldKeep, 0, flip ? merged.size() - fromPart.size() : 0, fromPart.size() - 1, keepReversed)
				.retain(oldDrop, 0, flip ? 0 : merged.size() - toPart.size(), toPart.size() - 1, dropReversed);
		TrackSpline stored = replaceQuietly(next);
		rehomeJunctions(keepSaved, oldKeep, keepReversed, stored);
		rehomeJunctions(dropSaved, oldDrop, dropReversed, stored);
		// Branches that met a frog with their far ends still do, at one end of the joined track.
		reattachBranches(keepBranches, oldKeep, stored);
		reattachBranches(dropBranches, oldDrop, stored);
		// Retrack only once junctions sit on the joined spline, so train routes survive.
		rebuilt.accept(oldKeep, List.of(stored));
		rebuilt.accept(oldDrop, List.of(stored));
		return new StrokeLay(stored, extra, 0);
	}

	private static void requireConnectionBudget(List<double[]> stroke, int budget) throws TrackLayException {
		int cost = TrackPieces.cost(stroke);
		if (cost > budget) {
			throw new TrackLayException(Texts.refusal("track.refused.cost", "cost", cost, "have", budget));
		}
	}

	/** The stroke from one track end to another, leaving the first and entering the second along their own headings. */
	private static List<double[]> joinCurve(TrackEnd from, TrackSample originA, TrackEnd to, TrackSample originB)
			throws TrackLayException {
		// Travelling into the far end runs against the heading off it.
		float arrive = endYaw(to.spline, to.prepend) + 180f;
		return TrackCurve.join(
				originA.x, originA.y, originA.z, endYaw(from.spline, from.prepend),
				originB.x, originB.y, originB.z, arrive,
				Cache.trackMinLayDistance, Cache.trackMaxTurnDegrees, Cache.trackCurveRadius,
				Cache.trackDesiredGradeDegrees, Cache.trackMaxGradeDegrees, TrackGenerate.STEP);
	}

	private record StrokeLay(TrackSpline spline, List<double[]> stroke, int previousCount) {
	}

	private static List<double[]> points(TrackSpline spline, boolean reversed) {
		List<double[]> xyz = spline.xyz();
		if (reversed) {
			Collections.reverse(xyz);
		}
		return xyz;
	}

	private static double dist(TrackSample sample, double x, double y, double z) {
		double dx = sample.x - x;
		double dy = sample.y - y;
		double dz = sample.z - z;
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	public Optional<TrackSpline> get(UUID id) {
		return Optional.ofNullable(splines.get(id));
	}

	public TrackSpline replace(TrackSpline spline) {
		TrackSpline previous = splines.get(spline.getId());
		TrackSpline next = replaceQuietly(spline);
		// Segment-only changes keep every position valid. Retracking also ends
		// unloaded timetable runs, so reserve it for a change in geometry.
		if (previous != null && previous != next && (previous.isLoop() != next.isLoop()
				|| !previous.getWorld().equals(next.getWorld()) || !previous.getSamples().equals(next.getSamples()))) {
			rebuilt.accept(previous, List.of(next));
		}
		return next;
	}

	private TrackSpline replaceQuietly(TrackSpline spline) {
		TrackSpline next = spline.promotedLoop(Cache.trackJoinDistance);
		next.invalidateVisuals();
		splines.put(next.getId(), next);
		version++;
		store.save(next);
		return next;
	}

	public void persistPoints(UUID id, List<double[]> points) {
		persistPoints(id, points, false);
	}

	void persistPoints(UUID id, List<double[]> points, boolean prepend) {
		TrackSpline current = splines.get(id);
		if (current == null) {
			return;
		}
		if (points == null || points.size() < 2) {
			delete(id);
			return;
		}
		replace(TrackSpline.fromPoints(
				id,
				current.getWorld(),
				false,
				points).retain(current, prepend ? current.getSamples().size() - points.size() : 0,
						0, points.size() - 1, false));
	}

	public TrackSpline layBranch(
			UUID stemId,
			double s,
			int facingSign,
			String world,
			World bukkitWorld,
			double x, double y, double z) throws TrackLayException {
		return layTurnout(stemId, s, facingSign, world, bukkitWorld, x, y, z, Integer.MAX_VALUE).spline();
	}

	/**
	 * Lays a turnout from a frog on the stem. Ending on another track's end
	 * joins that track; ending part way along a track joins it at a second
	 * frog. Either join must be affordable in full.
	 */
	public TrackLayResult layTurnout(
			UUID stemId,
			double s,
			int facingSign,
			String world,
			World bukkitWorld,
			double x, double y, double z,
			int connectionBudget) throws TrackLayException {
		try {
			TrackSpline stem = splines.get(stemId);
			if (stem == null) {
				throw new TrackLayException(Texts.refusal("track.refused.junction-stem-missing"));
			}
			double frogS = TrackJunction.wrapS(s, stem.length(), stem.isLoop());
			ensureFrogClear(stem, frogS, null);
			TrackPose pose = stem.sampleAt(frogS);
			float yaw = pose.yaw;
			if (facingSign < 0) {
				yaw = yaw + 180f;
			}
			int facing = facingSign < 0 ? -1 : 1;
			Optional<TrackEnd> end = findEnd(world, x, y, z).filter(found -> !found.spline.getId().equals(stemId));
			if (TrackBuildAnimator.isBuilding(stemId)
					|| end.filter(e -> TrackBuildAnimator.isBuilding(e.spline.getId())).isPresent()) {
				throw new TrackLayException(Texts.refusal("track.refused.building"));
			}
			if (end.isPresent()) {
				TrackEnd to = end.get();
				TrackSample target = to.prepend ? to.spline.first() : to.spline.last();
				List<double[]> extra = branchCurve(pose, yaw, world, bukkitWorld,
						target.x, target.y, target.z, endYaw(to.spline, to.prepend) + 180f);
				requireConnectionBudget(extra, connectionBudget);
				// The branch stops one step short and the join lays that step, keeping both tracks' junctions.
				List<double[]> stub = extra.subList(0, extra.size() - 1);
				TrackSpline branch = commitBranch(stem, frogS, facing, stub, yaw,
						TrackSpline.fromPoints(UUID.randomUUID(), world, false, stub));
				StrokeLay laid = joinWith(new TrackEnd(branch, false), to, extra.subList(extra.size() - 2, extra.size()));
				TrackLog.layOk(laid.spline, "turnout-connect");
				return finishLay(TrackLayResult.of(TrackLayResult.Kind.CONNECT, laid.spline, extra, 0));
			}
			Optional<Rejoin> rejoin = rejoinAt(world, x, y, z, pose.x, pose.z, null);
			if (rejoin.isPresent()) {
				Rejoin into = rejoin.get();
				ensureFrogClear(into.stem, into.s, null);
				if (into.stem == stem && TrackJunction.arcDistance(frogS, into.s, stem.length(), stem.isLoop())
						< Cache.trackMinJunctionSpacing) {
					throw new TrackLayException(Texts.refusal("track.refused.junction-spacing",
							"blocks", (int) Math.round(Cache.trackMinJunctionSpacing)));
				}
				TrackPose frog = into.frog;
				List<double[]> extra = branchCurve(pose, yaw, world, bukkitWorld, frog.x, frog.y, frog.z, into.arriveYaw);
				requireConnectionBudget(extra, connectionBudget);
				TrackSpline branch = commitBranch(stem, frogS, facing, extra, yaw,
						TrackSpline.fromPoints(UUID.randomUUID(), world, false, extra));
				TrackJunction placed = putJunction(rejoinJunction(into, branch.getId(), true, extra));
				TrackLog.junctionBranch(branch, into.stem.getId(), placed.id);
				return TrackLayResult.of(TrackLayResult.Kind.CONNECT, branch, extra, 0);
			}
			List<double[]> extra = branchCurve(pose, yaw, world, bukkitWorld, x, y, z, null);
			TrackSpline branch = commitBranch(stem, frogS, facing, extra, yaw,
					TrackSpline.fromPoints(UUID.randomUUID(), world, false, extra));
			return TrackLayResult.of(TrackLayResult.Kind.NEW, branch, branch.xyz(), 0);
		} catch (TrackLayException e) {
			TrackLog.layFail(e.getMessage(), e);
			throw e;
		}
	}

	public TrackSpline layBranch(
			UUID junctionId,
			String world,
			World bukkitWorld,
			double x, double y, double z) throws TrackLayException {
		try {
			TrackJunction junction = junctions.get(junctionId);
			if (junction == null) {
				throw new TrackLayException(Texts.refusal("track.refused.junction-missing"));
			}
			if (junction.branchSplineId != null) {
				throw new TrackLayException(Texts.refusal("track.refused.junction-taken"));
			}
			TrackSpline stem = splines.get(junction.stemSplineId);
			ensureFrogClear(stem, junction.s, junction.id);
			TrackPose pose = stem.sampleAt(junction.s);
			float yaw = pose.yaw;
			if (junction.facingSign < 0) {
				yaw = yaw + 180f;
			}
			List<double[]> extra = branchCurve(pose, yaw, world, bukkitWorld, x, y, z, null);
			TrackSpline branch = TrackSpline.fromPoints(UUID.randomUUID(), world, false, extra);
			splines.put(branch.getId(), branch);
			version++;
			store.save(branch);
			try {
				TrackJunction.Side side = branchSide(yaw, extra);
				putJunction(junction.withSide(side).withBranch(branch.getId()).withTurnoutEndS(branch.length()));
			} catch (TrackLayException e) {
				removeSplineRecord(branch.getId());
				throw e;
			}
			TrackLog.junctionBranch(branch, stem.getId(), junction.id);
			dumpToLog();
			return finishLayBranch(branch);
		} catch (TrackLayException e) {
			TrackLog.layFail(e.getMessage(), e);
			throw e;
		}
	}

	private TrackSpline finishLayBranch(TrackSpline branch) {
		pruneNestedShortTracks();
		return branch;
	}

	private TrackSpline commitBranch(
			TrackSpline stem,
			double frogS,
			int facing,
			List<double[]> extra,
			float yaw,
			TrackSpline branch) throws TrackLayException {
		splines.put(branch.getId(), branch);
		version++;
		store.save(branch);
		try {
			TrackJunction placed = putJunction(new TrackJunction(
					UUID.randomUUID(),
					stem.getId(),
					frogS,
					facing,
					branchSide(yaw, extra),
					branch.getId(),
					false,
					branch.length()));
			TrackLog.junctionBranch(branch, stem.getId(), placed.id);
			dumpToLog();
			return finishLayBranch(branch);
		} catch (TrackLayException e) {
			removeSplineRecord(branch.getId());
			throw e;
		}
	}

	private List<double[]> branchCurve(
			TrackPose pose,
			float yaw,
			String world,
			World bukkitWorld,
			double x, double y, double z,
			Float arriveYaw) throws TrackLayException {
		double chord = Math.sqrt(
				(x - pose.x) * (x - pose.x)
						+ (y - pose.y) * (y - pose.y)
						+ (z - pose.z) * (z - pose.z));
		if (chord > Cache.trackMaxJunctionLength) {
			throw new TrackLayException(Texts.refusal("track.refused.junction-length",
					"blocks", (int) Math.round(Cache.trackMaxJunctionLength)));
		}
		List<double[]> extra = arriveYaw == null
				? TrackCurve.lay(
						pose.x, pose.y, pose.z, yaw, x, y, z,
						Cache.trackMinLayDistance, Cache.trackMaxTurnDegrees,
						Cache.trackDesiredGradeDegrees, Cache.trackMaxGradeDegrees, TrackGenerate.STEP)
				: arriving(pose.x, pose.y, pose.z, yaw, x, y, z, arriveYaw);
		if (polylineLength(extra) > Cache.trackMaxJunctionLength + 1e-6) {
			throw new TrackLayException(Texts.refusal("track.refused.junction-length",
					"blocks", (int) Math.round(Cache.trackMaxJunctionLength)));
		}
		Set<UUID> ignoreTracks = new HashSet<>();
		for (TrackSpline spline : splines.values()) {
			ignoreTracks.add(spline.getId());
		}
		if (bukkitWorld != null) {
			TrackClearance.check(bukkitWorld, extra, this, ignoreTracks);
		} else {
			TrackClearance.checkOverlap(world, extra, this, ignoreTracks, null);
		}
		return extra;
	}

	private static TrackJunction.Side branchSide(float yaw, List<double[]> extra) {
		return departureSide(yaw, extra);
	}

	/**
	 * Which side of the stem a stroke leaves on, {@code fromFrog} running away
	 * from the frog. A stroke can leave along the stem before it bends away, so
	 * this goes by the first point clearly off the stem's line.
	 */
	private static TrackJunction.Side departureSide(float facingYaw, List<double[]> fromFrog) {
		double[] frog = fromFrog.get(0);
		double yawRad = Math.toRadians(facingYaw);
		double fx = -Math.sin(yawRad);
		double fz = Math.cos(yawRad);
		double[] off = fromFrog.get(fromFrog.size() - 1);
		for (double[] p : fromFrog) {
			if (Math.abs(fx * (p[2] - frog[2]) - fz * (p[0] - frog[0])) > SIDE_OFFSET) {
				off = p;
				break;
			}
		}
		return TrackJunction.sideFrom(facingYaw, off[0] - frog[0], off[2] - frog[2]);
	}

	public boolean delete(UUID id) {
		if (!deleteWithoutPrune(id)) {
			return false;
		}
		pruneNestedShortTracks();
		return true;
	}

	private boolean deleteWithoutPrune(UUID id) {
		TrackBuildAnimator.cancel(id);
		TrackSpline spline = splines.get(id);
		if (spline == null) {
			return false;
		}
		dropJunctionsForSpline(id, spline.getWorld());
		removeSplineRecord(id);
		// Pruned tracks and dropped turnouts have no caller that knows to clear their pieces,
		// and pieces without a track cannot be dug.
		TrackDisplayManager displays = VehicleFramework.getTrackDisplayManager();
		if (displays != null) {
			displays.despawnSpline(id);
		}
		return true;
	}

	private void removeSplineRecord(UUID id) {
		TrackSpline spline = splines.remove(id);
		version++;
		if (spline != null) {
			store.delete(spline);
		}
	}

	private void rehomeJunctions(
			List<TrackJunction> saved,
			TrackSpline from,
			boolean flipFacing,
			TrackSpline... onto) {
		if (saved == null || saved.isEmpty() || from == null) {
			return;
		}
		List<TrackJunction> moved = new ArrayList<>();
		for (TrackJunction junction : saved) {
			TrackPose pose = from.sampleAt(junction.s);
			TrackSpline best = null;
			double bestD = REHOME_REACH;
			double bestS = 0;
			for (TrackSpline target : onto) {
				if (target == null) {
					continue;
				}
				double s = target.nearestS(pose.x, pose.y, pose.z);
				TrackPose at = target.sampleAt(s);
				double horiz = Math.hypot(at.x - pose.x, at.z - pose.z);
				if (horiz <= bestD) {
					bestD = horiz;
					best = target;
					bestS = s;
				}
			}
			if (best == null) {
				deleteJunction(junction.id);
				continue;
			}
			if (!best.isLoop() && best.length() < Cache.trackMinLayDistance - 1e-9) {
				dropJunctionAndBranch(junction);
				continue;
			}
			int facing = flipFacing ? -junction.facingSign : junction.facingSign;
			moved.add(junction.withStem(best.getId(), bestS).withFacing(facing));
		}
		// Check spacing between the new places, not against where the others stood before the move.
		for (TrackJunction next : moved) {
			junctions.remove(next.id);
			version++;
		}
		for (TrackJunction next : moved) {
			try {
				putJunction(next);
			} catch (TrackLayException e) {
				junctions.put(next.id, next);
				version++;
				dropJunctionAndBranch(next);
			}
		}
	}

	/** Re-points junctions whose branch was {@code from} at whichever piece still meets each frog with one of its ends. */
	private void reattachBranches(List<TrackJunction> saved, TrackSpline from, TrackSpline... onto) {
		for (TrackJunction junction : saved) {
			TrackJunction current = junctions.get(junction.id);
			if (current == null) {
				continue;
			}
			TrackPose frog = from.sampleAt(junction.branchFrogS(from.length()));
			TrackJunction next = null;
			double best = REATTACH_REACH;
			for (TrackSpline piece : onto) {
				if (piece == null) {
					continue;
				}
				for (boolean atEnd : new boolean[] {false, true}) {
					TrackSample end = atEnd ? piece.last() : piece.first();
					double d = Math.hypot(end.x - frog.x, end.z - frog.z);
					if (d <= best) {
						best = d;
						next = current.withBranch(piece.getId()).withAtEnd(atEnd);
					}
				}
			}
			if (next == null) {
				deleteJunction(junction.id);
				continue;
			}
			junctions.put(next.id, next);
			version++;
			store.saveJunction(from.getWorld(), next);
			refreshSwitchDisplay(next);
		}
	}

	public TrackJunction putJunction(TrackJunction junction) throws TrackLayException {
		if (junction == null) {
			throw new TrackLayException(Texts.refusal("track.refused.junction-missing"));
		}
		TrackSpline stem = splines.get(junction.stemSplineId);
		if (stem == null) {
			throw new TrackLayException(Texts.refusal("track.refused.junction-stem-missing"));
		}
		ensureStemLongEnoughForJunction(stem);
		double s = TrackJunction.wrapS(junction.s, stem.length(), stem.isLoop());
		TrackJunction placed = junction.withS(s);
		TrackJunction existing = junctions.get(placed.id);
		if (existing != null
				&& existing.branchSplineId != null
				&& placed.branchSplineId != null
				&& !existing.branchSplineId.equals(placed.branchSplineId)) {
			throw new TrackLayException(Texts.refusal("track.refused.junction-taken"));
		}
		double min = Cache.trackMinJunctionSpacing;
		for (TrackJunction other : junctions.values()) {
			if (other.id.equals(placed.id)) {
				continue;
			}
			if (!other.stemSplineId.equals(placed.stemSplineId)) {
				continue;
			}
			if (other.branchSplineId == null) {
				continue;
			}
			if (TrackJunction.arcDistance(placed.s, other.s, stem.length(), stem.isLoop()) < min) {
				throw new TrackLayException(Texts.refusal("track.refused.junction-spacing",
							"blocks", (int) Math.round(min)));
			}
		}
		junctions.put(placed.id, placed);
		version++;
		store.saveJunction(stem.getWorld(), placed);
		refreshSwitchDisplay(placed);
		return placed;
	}

	public boolean setThrown(UUID id, boolean thrown) {
		TrackJunction junction = junctions.get(id);
		if (junction == null) {
			return false;
		}
		if (junction.thrown == thrown || junctionOccupied(id)) {
			return false;
		}
		TrackJunction next = junction.withThrown(thrown);
		junctions.put(next.id, next);
		version++;
		TrackSpline stem = splines.get(next.stemSplineId);
		if (stem != null) {
			store.saveJunction(stem.getWorld(), next);
		}
		return true;
	}

	private static void despawnSwitchDisplay(UUID junctionId) {
		TrackDisplayManager displays = VehicleFramework.getTrackDisplayManager();
		if (displays != null) {
			displays.despawnSwitch(junctionId);
		}
	}

	private static void refreshSwitchDisplay(TrackJunction junction) {
		TrackDisplayManager displays = VehicleFramework.getTrackDisplayManager();
		if (displays != null) {
			displays.refreshSwitch(junction);
		}
	}

	public void dropIncompleteJunctions() {
		List<TrackJunction> drop = new ArrayList<>();
		for (TrackJunction junction : junctions.values()) {
			if (junction.branchSplineId == null) {
				drop.add(junction);
			}
		}
		for (TrackJunction junction : drop) {
			TrackLog.junctionDrop(junction.id, junction.stemSplineId, "incomplete");
			deleteJunction(junction.id);
		}
	}

	public void ensureFrogClear(TrackSpline stem, double s, UUID ignoreId) throws TrackLayException {
		if (stem == null) {
			throw new TrackLayException(Texts.refusal("track.refused.junction-stem-missing"));
		}
		ensureStemLongEnoughForJunction(stem);
		double frogS = TrackJunction.wrapS(s, stem.length(), stem.isLoop());
		double min = Cache.trackMinJunctionSpacing;
		for (TrackJunction other : junctions.values()) {
			if (ignoreId != null && other.id.equals(ignoreId)) {
				continue;
			}
			if (!other.stemSplineId.equals(stem.getId())) {
				continue;
			}
			if (other.branchSplineId == null) {
				continue;
			}
			double dist = TrackJunction.arcDistance(frogS, other.s, stem.length(), stem.isLoop());
			if (dist <= 1.0) {
				throw new TrackLayException(Texts.refusal("track.refused.junction-taken"));
			}
			if (dist < min) {
				throw new TrackLayException(Texts.refusal("track.refused.junction-spacing",
							"blocks", (int) Math.round(min)));
			}
		}
	}

	public Optional<TrackJunction> getJunction(UUID id) {
		return Optional.ofNullable(junctions.get(id));
	}

	/** Every junction, in the order {@link #junctionsOn} visits them. */
	public List<TrackJunction> junctions() {
		return List.copyOf(junctions.values());
	}

	public List<TrackJunction> junctionsOn(UUID stemId) {
		List<TrackJunction> out = new ArrayList<>();
		for (TrackJunction junction : junctions.values()) {
			if (junction.stemSplineId.equals(stemId)) {
				out.add(junction);
			}
		}
		return out;
	}

	/** Every junction this track is the branch of: at most one at each end. */
	public List<TrackJunction> junctionsByBranch(UUID branchId) {
		List<TrackJunction> out = new ArrayList<>();
		for (TrackJunction junction : junctions.values()) {
			if (branchIdEquals(junction, branchId)) {
				out.add(junction);
			}
		}
		return out;
	}

	/** The junction whose frog meets this branch at its end ({@code atEnd}) or at its start. */
	public Optional<TrackJunction> branchJunctionAt(UUID branchId, boolean atEnd) {
		for (TrackJunction junction : junctionsByBranch(branchId)) {
			if (junction.atEnd == atEnd) {
				return Optional.of(junction);
			}
		}
		return Optional.empty();
	}

	/** A junction this track is the branch of, at either end. */
	public Optional<TrackJunction> junctionByBranch(UUID branchId) {
		if (branchId == null) {
			return Optional.empty();
		}
		for (TrackJunction junction : junctions.values()) {
			if (branchId.equals(junction.branchSplineId)) {
				return Optional.of(junction);
			}
		}
		return Optional.empty();
	}

	public TrackJunction attachBranch(UUID junctionId, UUID branchId) throws TrackLayException {
		if (junctionId == null || branchId == null) {
			throw new TrackLayException(Texts.refusal("track.refused.junction-branch-missing"));
		}
		TrackJunction existing = junctions.get(junctionId);
		if (existing == null) {
			throw new TrackLayException(Texts.refusal("track.refused.junction-missing"));
		}
		if (existing.branchSplineId != null && !existing.branchSplineId.equals(branchId)) {
			throw new TrackLayException(Texts.refusal("track.refused.junction-taken"));
		}
		return putJunction(existing.withBranch(branchId));
	}

	public boolean deleteJunction(UUID id) {
		TrackJunction junction = junctions.remove(id);
		version++;
		if (junction == null) {
			return false;
		}
		TrackSpline stem = splines.get(junction.stemSplineId);
		String world = stem != null ? stem.getWorld() : "unknown";
		store.deleteJunction(world, id);
		despawnSwitchDisplay(id);
		return true;
	}

	private void dropJunctionsForSpline(UUID splineId, String world) {
		List<UUID> drop = new ArrayList<>();
		for (TrackJunction junction : junctions.values()) {
			if (junction.stemSplineId.equals(splineId) || branchIdEquals(junction, splineId)) {
				drop.add(junction.id);
			}
		}
		for (UUID junctionId : drop) {
			junctions.remove(junctionId);
			version++;
			store.deleteJunction(world, junctionId);
			despawnSwitchDisplay(junctionId);
		}
	}

	private static boolean branchIdEquals(TrackJunction junction, UUID splineId) {
		return junction.branchSplineId != null && junction.branchSplineId.equals(splineId);
	}

	private static double polylineLength(List<double[]> points) {
		double len = 0;
		for (int i = 1; i < points.size(); i++) {
			double[] a = points.get(i - 1);
			double[] b = points.get(i);
			len += Math.sqrt(
					(b[0] - a[0]) * (b[0] - a[0])
							+ (b[1] - a[1]) * (b[1] - a[1])
							+ (b[2] - a[2]) * (b[2] - a[2]));
		}
		return len;
	}

	public Collection<TrackSpline> all() {
		return List.copyOf(splines.values());
	}

	public void invalidateAllVisuals() {
		for (TrackSpline spline : splines.values()) {
			spline.invalidateVisuals();
		}
		version++;
	}

	public List<TrackSpline> inWorld(String world) {
		List<TrackSpline> out = new ArrayList<>();
		for (TrackSpline spline : splines.values()) {
			if (spline.getWorld().equals(world)) {
				out.add(spline);
			}
		}
		return out;
	}

	private static final double MIN_SAMPLE_SPACING = 0.5;

	/** Samples every spline in the world by arc length, defaulting invalid spacing to 4 blocks and enforcing a 0.5-block minimum. */
	public List<TrackSamplePoint> sampleTrack(String world, double spacing) {
		if (world == null || world.isBlank()) {
			return List.of();
		}
		if (!Double.isFinite(spacing) || spacing <= 0) {
			spacing = 4;
		} else {
			spacing = Math.max(spacing, MIN_SAMPLE_SPACING);
		}
		List<TrackSamplePoint> out = new ArrayList<>();
		for (TrackSpline spline : inWorld(world)) {
			double len = spline.length();
			for (int i = 0; i * spacing < len - 1e-9; i++) {
				double s = i * spacing;
				TrackPose pose = spline.sampleAt(s);
				out.add(new TrackSamplePoint(spline.getId(), pose.x, pose.y, pose.z));
			}
			// A loop's end is the start again, so only open tracks need it.
			if (!spline.isLoop()) {
				TrackPose end = spline.sampleAt(len);
				out.add(new TrackSamplePoint(spline.getId(), end.x, end.y, end.z));
			}
		}
		return out;
	}

	/**
	 * Length in blocks of the shortest route along track from any point within
	 * {@code radiusA} of {@code (ax, az)} to any point within {@code radiusB}
	 * of {@code (bx, bz)} in {@code world}. Empty when no such route exists.
	 * A broken segment blocks the route.
	 * Other plugins reach this through {@link VehicleFramework#getTrackRegistry()}.
	 * <p>
	 * Call on the server thread. Splines and junctions live in separate maps
	 * and are not one snapshot off that thread, so a route read elsewhere can
	 * mix a new junction with an old spline. This does not load chunks, touch
	 * entities, or modify the registry.
	 */
	public OptionalDouble shortestRouteLength(
			String world,
			double ax, double az, double radiusA,
			double bx, double bz, double radiusB) {
		return TrackRouteQuery.shortestRouteLength(
				splines.values(), junctions.values(),
				world, ax, az, radiusA, bx, bz, radiusB);
	}

	/**
	 * The shortest route along track from any point within {@code radiusA}
	 * of {@code (ax, az)} to any point within {@code radiusB} of {@code (bx, bz)}
	 * in {@code world}, with points ordered from A to B and sampled by arc length.
	 * Empty when no such route exists. A broken segment blocks the route.
	 * Invalid spacing defaults to 4 blocks, with a minimum of 0.5 blocks.
	 * Each spline piece's exit is included; overlapping areas give one point
	 * and length 0. Height is ignored when finding the areas on track.
	 * Other plugins reach this through {@link VehicleFramework#getTrackRegistry()}.
	 * <p>
	 * Call on the server thread. Splines and junctions live in separate maps
	 * and are not one snapshot off that thread, so a route read elsewhere can
	 * mix a new junction with an old spline. This does not load chunks, touch
	 * entities, or modify the registry.
	 */
	public Optional<TrackRoute> shortestRoute(
			String world,
			double ax, double az, double radiusA,
			double bx, double bz, double radiusB,
			double spacing) {
		return TrackRouteQuery.shortestRoute(
				splines.values(), junctions.values(),
				world, ax, az, radiusA, bx, bz, radiusB, spacing);
	}

	public void dumpToLog() {
		TrackLog.append("DUMP splines=" + splines.size() + " junctions=" + junctions.size());
		for (TrackSpline spline : splines.values()) {
			TrackSample first = spline.first();
			TrackSample last = spline.last();
			TrackLog.spline(
					spline.getId(),
					spline.getWorld(),
					spline.isLoop(),
					spline.length(),
					spline.getSamples().size(),
					first.x, first.y, first.z,
					last.x, last.y, last.z);
			double len = spline.length();
			double step = 32;
			for (double s = 0; s < len - 1e-6; s += step) {
				TrackPose p = spline.sampleAt(s);
				TrackLog.pt(spline.getId(), s, p.x, p.y, p.z);
			}
			TrackPose end = spline.sampleAt(len);
			TrackLog.pt(spline.getId(), len, end.x, end.y, end.z);
		}
		for (TrackJunction junction : junctions.values()) {
			TrackSpline stem = splines.get(junction.stemSplineId);
			TrackPose frog = stem == null ? null : stem.sampleAt(junction.s);
			TrackSpline branch = junction.branchSplineId == null ? null : splines.get(junction.branchSplineId);
			TrackSample branchLast = branch == null ? null : branch.last();
			TrackLog.junction(
					junction.id,
					junction.stemSplineId,
					junction.s,
					frog == null ? 0 : frog.x,
					frog == null ? 0 : frog.y,
					frog == null ? 0 : frog.z,
					frog != null,
					junction.side.name(),
					junction.facingSign,
					junction.branchSplineId,
					branch == null ? 0 : branch.length(),
					branchLast == null ? 0 : branchLast.x,
					branchLast == null ? 0 : branchLast.z,
					branch != null,
					junction.thrown);
		}
	}

	public Optional<TrackSpline> nearest(String world, double x, double y, double z, double maxHoriz) {
		TrackSpline best = null;
		double bestD = maxHoriz;
		for (TrackSpline spline : inWorld(world)) {
			double s = spline.nearestS(x, y, z);
			TrackPose pose = spline.sampleAt(s);
			double dx = pose.x - x;
			double dz = pose.z - z;
			double horiz = Math.hypot(dx, dz);
			if (horiz <= bestD) {
				bestD = horiz;
				best = spline;
			}
		}
		return Optional.ofNullable(best);
	}

	private TrackLayResult finishLay(TrackLayResult result) {
		pruneNestedShortTracks();
		return result;
	}

	private Optional<TrackJunction> turnoutDug(TrackSpline spline, double digS) {
		for (TrackJunction junction : junctionsByBranch(spline.getId())) {
			if (junction.turnoutEndS > 0
					&& junction.fromFrog(digS, spline.length()) <= junction.turnoutEndS + 1e-9) {
				return Optional.of(junction);
			}
		}
		return Optional.empty();
	}

	private DigResult finishDig(DigResult result) {
		if (result.kind != DigResult.Kind.NONE) {
			pruneNestedShortTracks();
		}
		return result;
	}

	private void ensureStemLongEnoughForJunction(TrackSpline stem) throws TrackLayException {
		if (!stem.isLoop() && stem.length() < Cache.trackMinLayDistance - 1e-9) {
			throw new TrackLayException(Texts.refusal("track.refused.junction-short",
					"blocks", (int) Math.round(Cache.trackMinLayDistance)));
		}
	}

	private void dropJunctionAndBranch(TrackJunction junction) {
		TrackSpline branch = junction.branchSplineId == null ? null : splines.get(junction.branchSplineId);
		removeJunctionTurnout(junction, null);
		// The edit that dropped this turnout only redraws its own track.
		TrackDisplayManager displays = VehicleFramework.getTrackDisplayManager();
		if (displays != null && branch != null) {
			displays.refreshSpline(branch, branch.getId());
		}
		pruneNestedShortTracks();
	}

	private DigResult removeJunctionTurnout(TrackJunction junction, World bukkitWorld) {
		UUID branchId = junction.branchSplineId;
		deleteJunction(junction.id);
		if (branchId == null) {
			return DigResult.none();
		}
		TrackSpline branch = splines.get(branchId);
		if (branch == null) {
			return DigResult.none();
		}
		double cutoff = turnoutCutoff(junction, branch);
		List<TrackSample> samples = branch.getSamples();
		List<double[]> xyz = branch.xyz();
		List<double[]> rest = new ArrayList<>();
		for (int i = 0; i < samples.size(); i++) {
			if (junction.fromFrog(samples.get(i).s, branch.length()) > cutoff + 1e-9) {
				rest.add(xyz.get(i));
			}
		}
		if (rest.size() < 2) {
			// Takes the junction at the branch's other end too, as on a crossover.
			deleteWithoutPrune(branchId);
			return DigResult.deletedJunctionTurnout(branchId);
		}
		// The new open end is where the turnout was cut off; a frog at the other end keeps its place.
		TrackResettle.resettle(bukkitWorld, rest, !junction.atEnd, junction.atEnd);
		TrackSpline next = replace(TrackSpline.fromPoints(branchId, branch.getWorld(), false, rest)
				.retain(branch, junction.atEnd ? 0 : xyz.size() - rest.size(), 0, rest.size() - 1, false));
		return DigResult.removedJunctionTurnout(next);
	}

	private static double turnoutCutoff(TrackJunction junction, TrackSpline branch) {
		return junction.turnoutEndS > 0 ? junction.turnoutEndS : branch.length();
	}

	public void pruneNestedShortTracks() {
		boolean changed = true;
		while (changed) {
			changed = false;
			List<UUID> toDelete = new ArrayList<>();
			for (TrackSpline candidate : splines.values()) {
				if (candidate.isLoop() || candidate.length() > PRUNE_NESTED_MAX_LENGTH + 1e-9) {
					continue;
				}
				if (isFullyNestedInLongerTrack(candidate)) {
					toDelete.add(candidate.getId());
				}
			}
			for (UUID id : toDelete) {
				if (deleteWithoutPrune(id)) {
					changed = true;
				}
			}
		}
	}

	private boolean isFullyNestedInLongerTrack(TrackSpline candidate) {
		for (TrackSpline host : inWorld(candidate.getWorld())) {
			if (host.getId().equals(candidate.getId())) {
				continue;
			}
			if (host.length() <= candidate.length() + 1e-9) {
				continue;
			}
			if (allSamplesOverlap(host, candidate)) {
				return true;
			}
		}
		return false;
	}

	private static boolean allSamplesOverlap(TrackSpline host, TrackSpline candidate) {
		for (TrackSample sample : candidate.getSamples()) {
			if (!anyHostSampleOverlaps(host, sample)) {
				return false;
			}
		}
		return true;
	}

	private static boolean anyHostSampleOverlaps(TrackSpline host, TrackSample sample) {
		for (TrackSample hostSample : host.getSamples()) {
			double dx = hostSample.x - sample.x;
			double dz = hostSample.z - sample.z;
			if (Math.hypot(dx, dz) > TrackClearance.OVERLAP_HORIZ) {
				continue;
			}
			if (Math.abs(hostSample.y - sample.y) > TrackClearance.OVERLAP_VERT) {
				continue;
			}
			return true;
		}
		return false;
	}
}
