package net.tfminecraft.vehicleframework.vehicles.controller;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;

import net.tfminecraft.vehicleframework.util.Text;
import net.tfminecraft.vehicleframework.enums.Component;
import net.tfminecraft.vehicleframework.vehicles.ActiveVehicle;
import net.tfminecraft.vehicleframework.vehicles.component.Engine;
import net.tfminecraft.vehicleframework.vehicles.component.GearedEngine;
import net.tfminecraft.vehicleframework.vehicles.component.Pump;
import net.tfminecraft.vehicleframework.vehicles.component.SinkableHull;
import net.tfminecraft.vehicleframework.vehicles.component.VehicleComponent;
import net.tfminecraft.vehicleframework.weapons.ActiveWeapon;
import net.tfminecraft.vehicleframework.weapons.handlers.AmmunitionHandler;
import net.tfminecraft.vehicleframework.util.Texts;

public class ScoreboardController {
	
	private ActiveVehicle vehicle;
	
	public ScoreboardController(ActiveVehicle v) {
		vehicle = v;
	}
	
	/**
	 * The sidebar last sent to each rider: its title, its lines and the board they are on. Riders'
	 * keys call {@link #scoreboard} every tick, so a board is only built and sent again when its
	 * text changed or the player no longer shows it.
	 */
	private final Map<UUID, Shown> shown = new HashMap<>();

	private record Shown(String title, List<Line> lines, Scoreboard board, Objective objective) {}

	/** A line before it is built: its key in {@code messages.yml} and its placeholders, which may be lines too. */
	private record Line(String key, List<Object> values) {
		static Line of(String key, Object... values) {
			return new Line(key, List.of(values));
		}

		net.kyori.adventure.text.Component text() {
			Object[] built = values.toArray();
			for(int i = 1; i < built.length; i += 2) {
				if(built[i] instanceof Line part) built[i] = part.text();
				else if(built[i] instanceof Name name) built[i] = Texts.name(name.coloured());
			}
			return Texts.part(key, built);
		}
	}

	/** A name that may hold colour codes. */
	private record Name(String coloured) {}

	@SuppressWarnings("deprecation") // The title is the vehicle's name as it is stored.
	public void scoreboard(Player p) {
		String title = vehicle.getName();
		List<Line> lines = lines(p);
		Shown last = shown.get(p.getUniqueId());
		if (last != null && Objects.equals(last.title(), title) && last.lines().equals(lines) && showing(p, last)) return;
		ScoreboardManager manager = Bukkit.getScoreboardManager();
		Scoreboard board = manager.getNewScoreboard();
		Objective obj = board.registerNewObjective("vehicleDummy", Criteria.DUMMY, title);
		obj.setDisplaySlot(DisplaySlot.SIDEBAR);
		int i = 0;
		for(Line line : lines) {
			Score s = obj.getScore("line" + i);
			s.customName(line.text());
			s.setScore(i);
			i++;
		}
		p.setScoreboard(board);
		shown.put(p.getUniqueId(), new Shown(title, lines, board, obj));
	}

	/**
	 * Whether the player still shows that sidebar: on its board, with nothing else put in its slot.
	 * Compared with equals: the server hands out a new objective wrapper on every call.
	 */
	private static boolean showing(Player p, Shown last) {
		return Objects.equals(p.getScoreboard(), last.board())
				&& Objects.equals(last.board().getObjective(DisplaySlot.SIDEBAR), last.objective());
	}

	/** The sidebar's lines from the bottom up. */
	private List<Line> lines(Player p) {
		List<Line> lines = new ArrayList<>();
		lines.add(Line.of("sidebar.divider"));
		lines.add(Line.of("sidebar.vehicle", "type", Text.capitalize(new String(vehicle.getId()).replace("_", " "))));
		for(VehicleComponent c : vehicle.getComponents()) {
			lines.add(Line.of("sidebar.part", "part", new Name(c.getAlias())));
			if(c.isOnFire()) {
				lines.add(Line.of(c.getFire().getFireKey(), "percent", c.getFire().getProgress()));
			}
			lines.add(Line.of("sidebar.health", "health",
					Line.of(c.getHealthData().getHealthKey(), "percent", c.getHealthData().getHealthPercentage())));
			if(c instanceof Engine) {
				Engine engine = (Engine) vehicle.getComponent(Component.ENGINE);
				lines.add(Line.of("sidebar.throttle", "throttle", new Name(engine.getThrottle().getName()),
						"percent", engine.getThrottle().getCurrent()));
				if(engine.getFuelTank().useFuel()) lines.add(Line.of("sidebar.fuel", "percent", engine.getFuelTank().getPercentage()));
			} else if(c instanceof Pump) {
				Pump pump = (Pump) vehicle.getComponent(Component.PUMP);
				lines.add(Line.of("sidebar.power", "power", pump.getPower()));
			} else if(c instanceof GearedEngine) {
				GearedEngine engine = (GearedEngine) vehicle.getComponent(Component.GEARED_ENGINE);
				lines.add(Line.of("sidebar.gear", "gear", new Name(engine.getGear().getName())));
				lines.add(Line.of("sidebar.throttle", "throttle", new Name(engine.getGear().getThrottle().getName()),
						"percent", engine.getGear().getThrottle().getCurrent()));
				lines.add(Line.of("sidebar.fuel", "percent", engine.getFuelTank().getPercentage()));
			}
		}
		if (vehicle.isLocomotive() && !vehicle.hasParent()) {
			var overdrive = vehicle.getTrainHandler().getOverdrive();
			long cooldown = overdrive.cooldownSeconds(System.currentTimeMillis());
			long remaining = overdrive.remainingSeconds();
			lines.add(cooldown > 0 ? Line.of("sidebar.overdrive-cooldown", "seconds", cooldown)
					: remaining > 0 ? Line.of("sidebar.overdrive-left", "seconds", remaining)
					: Line.of("sidebar.overdrive"));
		}
		if(vehicle.hasComponent(Component.HULL)) {
			if(vehicle.getComponent(Component.HULL) instanceof SinkableHull) {
				SinkableHull sHull = (SinkableHull) vehicle.getComponent(Component.HULL);
				if(sHull.hasSinkProgress()) {
					lines.add(Line.of("sidebar.sinking", "percent", sHull.getSinkProgress()));
				}
			}
		}
		if(vehicle.isPassenger(p, false) && vehicle.getSeat(p).hasWeapon()) {
			ActiveWeapon w = vehicle.getSeat(p).getWeapon();
			lines.add(Line.of("sidebar.weapon", "weapon", new Name(w.getName())));
			AmmunitionHandler h = w.getAmmunitionHandler();
			if(h.hasAmmo()) {
				if(h.getCount() > 0) lines.add(Line.of("sidebar.ammo", "ammo", new Name(h.getAmmo().getName()), "count", h.getCount()));
			}
		}
		Collections.reverse(lines);
		return lines;
	}
	
	public void removeScoreboard(Player p) {
		shown.remove(p.getUniqueId());
		Scoreboard board = p.getScoreboard();
		Objective obj = board.getObjective("vehicleDummy");
		if(obj != null) obj.unregister();
	}
}
