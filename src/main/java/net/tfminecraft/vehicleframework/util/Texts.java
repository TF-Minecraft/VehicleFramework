package net.tfminecraft.vehicleframework.util;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.PluginMessages;
import net.tfminecraft.vehicleframework.VehicleFramework;

/**
 * The plugin's wording, from {@code messages.yml}, which also says what type each message is. Until {@link #load} it
 * is the copy in the jar.
 *
 * <p>Placeholders are passed as name and value in turn. A {@link Component} value keeps its colours, anything else is
 * inserted as plain text.
 */
public final class Texts {
	private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();

	private static final PluginMessages SHIPPED = PluginMessages.bundled(VehicleFramework.class);
	private static volatile PluginMessages messages = SHIPPED;
	private static Plugin owner;

	private Texts() {
	}

	/** Reads the server's file. Reading it again keeps the old texts if it is broken. */
	public static synchronized void load(Plugin plugin) {
		if (plugin == owner) {
			messages.reload();
			return;
		}
		messages = PluginMessages.load(plugin);
		owner = plugin;
	}

	/** Back to the copy in the jar; for tests. */
	static synchronized void unload() {
		messages = SHIPPED;
		owner = null;
	}

	/** Whether the server's file is broken or holds texts that cannot be used; the log lists them. */
	public static boolean hasProblems() {
		return !messages.problems().isEmpty();
	}

	public static Message get(String key, Object... values) {
		return messages.get(key, MessageType.INFO, args(values));
	}

	/** A refusal for the player, and the jar's wording of it for the log. */
	public record Refusal(Message shown, String logged) {
	}

	/** A refusal that is also logged, so that the log does not depend on the server's wording. */
	public static Refusal refusal(String key, Object... values) {
		return new Refusal(get(key, values), shipped(key, values));
	}

	/** The jar's wording without colours, whatever the server's file says. */
	public static String shipped(String key, Object... values) {
		return SHIPPED.get(key, MessageType.INFO, args(values)).plain();
	}

	public static void send(CommandSender to, String key, Object... values) {
		get(key, values).send(to);
	}

	/** A part of another text. */
	public static Component part(String key, Object... values) {
		return get(key, values).component();
	}

	/** Only the characters, for a word that goes into another text. */
	public static String word(String key, Object... values) {
		return get(key, values).plain();
	}

	/** A menu title, in the colours for a light background. */
	public static Component menuTitle(String key) {
		return get(key).onLightBackground().component();
	}

	/** Lines for an item in a menu; none when the text is blank. */
	public static List<Component> lines(String key, Object... values) {
		Message message = get(key, values);
		return message.isEmpty() ? new ArrayList<>() : new ArrayList<>(message.itemLines());
	}

	public static Component chatButton(String id, String command) {
		return messages.chatButton(id, command);
	}

	public static Component button(String id) {
		return messages.button(id).item();
	}

	/** Names a menu icon: the first line is its name, the others its lore. */
	public static void describe(ItemMeta meta, List<Component> lines) {
		meta.displayName(lines.isEmpty() ? Component.empty() : lines.getFirst());
		meta.lore(lines.size() > 1 ? List.copyOf(lines.subList(1, lines.size())) : null);
	}

	/** Names a menu icon: the first line is its name, the others its lore. */
	public static ItemStack icon(ItemStack stack, List<Component> lines) {
		ItemMeta meta = stack.getItemMeta();
		describe(meta, lines);
		stack.setItemMeta(meta);
		return stack;
	}

	/**
	 * Shows a title for this many ticks.
	 *
	 * @param title    key, or {@code null} for none
	 * @param subtitle line under it
	 */
	public static void title(Player player, String title, Component subtitle, int in, int stay, int out) {
		Component top = title == null ? Component.empty() : part(title);
		if (top.equals(Component.empty()) && subtitle.equals(Component.empty())) return;
		player.showTitle(Title.title(top, subtitle, Title.Times.times(ticks(in), ticks(stay), ticks(out))));
	}

	private static Duration ticks(int ticks) {
		return Duration.ofMillis(ticks * 50L);
	}

	/** A configured or player-chosen name that may hold colour codes, as text that keeps only those colours. */
	public static Component name(String coloured) {
		return coloured == null ? Component.empty() : LEGACY.deserialize(coloured);
	}

	private static Arg[] args(Object... values) {
		if (values.length % 2 != 0) {
			throw new IllegalArgumentException("A placeholder has no value: " + Arrays.toString(values));
		}
		Arg[] args = new Arg[values.length / 2];
		for (int i = 0; i < args.length; i++) {
			String name = (String) values[2 * i];
			Object value = values[2 * i + 1];
			args[i] = value instanceof Component part ? Arg.component(name, part) : Arg.text(name, value);
		}
		return args;
	}
}
