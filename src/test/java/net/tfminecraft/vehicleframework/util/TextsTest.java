package net.tfminecraft.vehicleframework.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import net.tfminecraft.tlibs.feedback.Channel;
import net.tfminecraft.vehicleframework.api.AccessGroup;
import net.tfminecraft.vehicleframework.enums.Input;
import net.tfminecraft.vehicleframework.enums.Keybind;

class TextsTest {
	/** Anything in the code that looks like a key of one of the file's sections. */
	private static final Pattern QUOTED = Pattern.compile("\"((?:[a-z][a-z-]*(?:\\.[a-z][a-z-]*)+|rail-[a-z]+))(\\.?)\"");
	/** Keys the code completes itself. {@link #everyBuiltKeyHasItsText} checks that each of them exists. */
	private static final List<String> BUILT = List.of("input.", "key.", "menu.ownership.group.",
			"menu.ownership.members.", "menu.ownership.whitelist-", "menu.ownership.tickets-");

	@Test
	void everyKeyInTheCodeIsInTheFileAndEveryTextIsUsed() throws IOException {
		Set<String> keys = keys();
		Set<String> sections = new TreeSet<>();
		keys.forEach(key -> sections.add(key.substring(0, key.indexOf('.') + 1)));
		sections.remove("");
		Set<String> used = new TreeSet<>();
		Set<String> started = new TreeSet<>();
		try (var sources = Files.walk(Path.of("src/main/java"))) {
			for (Path source : sources.filter(path -> path.toString().endsWith(".java")).toList()) {
				String code = Files.readString(source);
				if (!code.contains("Texts") && !code.contains("messages.yml")) continue;
				// "input." and the like, with nothing after the dot.
				for (String built : BUILT) if (code.contains('"' + built + '"')) started.add(built);
				var quoted = QUOTED.matcher(code);
				while (quoted.find()) {
					String key = quoted.group(1);
					if (!key.startsWith("rail-") && sections.stream().noneMatch(key::startsWith)
							|| key.endsWith(".yml")) continue;
					if (quoted.group(2).isEmpty() && !key.endsWith("-")) used.add(key);
					else started.add(key + quoted.group(2));
				}
			}
		}
		Set<String> missing = new TreeSet<>(used);
		missing.removeAll(keys);
		assertEquals(Set.of(), missing, "Not in messages.yml");
		assertEquals(new TreeSet<>(BUILT), started, "A new kind of built key needs its own check");
		Set<String> unused = new TreeSet<>(keys);
		unused.removeAll(used);
		unused.removeIf(key -> BUILT.stream().anyMatch(key::startsWith));
		assertEquals(Set.of(), unused, "Never shown");
	}

	@Test
	void everyBuiltKeyHasItsText() {
		Set<String> expected = new TreeSet<>();
		for (Input input : Input.values()) expected.add("input." + id(input));
		for (Keybind key : Keybind.values()) expected.add("key." + id(key));
		for (AccessGroup group : AccessGroup.values()) {
			expected.add("menu.ownership.group." + id(group));
			expected.add("menu.ownership.members." + id(group));
		}
		for (String state : List.of("on", "off")) {
			expected.add("menu.ownership.whitelist-" + state);
			expected.add("menu.ownership.tickets-" + state);
		}
		Set<String> inFile = keys();
		inFile.removeIf(key -> BUILT.stream().noneMatch(key::startsWith));
		assertEquals(expected, inFile);
	}

	@Test
	void everyTextCanBeUsed() {
		assertFalse(Texts.hasProblems());
	}

	@Test
	void readingABrokenFileAgainKeepsTheServersTexts(@TempDir Path folder) throws IOException {
		Plugin plugin = mock(Plugin.class);
		when(plugin.getName()).thenReturn("VehicleFramework");
		when(plugin.getDataFolder()).thenReturn(folder.toFile());
		when(plugin.getLogger()).thenReturn(Logger.getLogger("texts"));
		when(plugin.getResource(anyString())).thenAnswer(
				call -> TextsTest.class.getResourceAsStream("/" + call.getArgument(0)));
		Files.writeString(folder.resolve("messages.yml"), "rail-repaired: \"Mended.\"\n");
		Texts.load(plugin);
		assertEquals("Mended.", Texts.word("rail-repaired"));
		assertFalse(Texts.hasProblems());
		Texts.Refusal refusal = Texts.refusal("rail-repaired");
		assertEquals("Mended.", refusal.shown().plain());
		assertEquals("Rail repaired.", refusal.logged());
		Files.writeString(folder.resolve("messages.yml"), "rail-repaired: [\"");
		Texts.load(plugin);
		assertEquals("Mended.", Texts.word("rail-repaired"));
		assertTrue(Texts.hasProblems());
	}

	@Test
	void playersNeverSeeThePluginsName() {
		for (String key : keys()) {
			if (!key.startsWith("staff.")) {
				assertFalse(Texts.word(key).toLowerCase(Locale.ROOT).replace(" ", "").contains("vehicleframework"), key);
			}
		}
	}

	@Test
	void refusalsGivenWhileAMenuIsOpenReachChat() {
		for (String key : keys()) {
			if (key.startsWith("skin.") || key.startsWith("storage.") || key.startsWith("ownership.")) {
				assertEquals(Set.of(Channel.CHAT), Texts.get(key).channels(), key);
			}
		}
		for (String key : List.of("repair.part-busy", "repair.weapon-busy", "repair.busy", "seat.occupied",
				"seat.eject-self", "seat.destroyed", "seat.airborne")) {
			assertTrue(Texts.get(key).channels().contains(Channel.CHAT), key);
		}
	}

	@Test
	void aNameKeepsItsColoursAndNothingElse() {
		Component name = Texts.name("§x§f§f§0§0§0§0<click:run_command:/op me>Cart");
		assertEquals("<click:run_command:/op me>Cart", Said.plain(name));
		Component sent = Texts.part("tow.selected", "vehicle", name);
		assertTrue(Said.plain(sent).contains("<click:run_command:/op me>Cart"));
		assertFalse(sent.toString().contains("RUN_COMMAND"));
		assertEquals(Component.empty(), Texts.name(null));
	}

	@Test
	void blankTextsShowNothing() {
		ItemMeta meta = mock(ItemMeta.class);
		Texts.describe(meta, List.of());
		verify(meta).displayName(Component.empty());
		verify(meta).lore(null);
		Player player = mock(Player.class);
		Texts.title(player, null, Component.empty(), 0, 10, 0);
		verify(player, never()).showTitle(any(Title.class));
	}

	@Test
	void aPlaceholderWithoutAValueIsAMistakeInTheCode() {
		assertThrows(IllegalArgumentException.class, () -> Texts.word("repair.done", "part"));
	}

	private static String id(Enum<?> value) {
		return value.name().toLowerCase(Locale.ROOT).replace('_', '-');
	}

	private static Set<String> keys() {
		var file = YamlConfiguration.loadConfiguration(new InputStreamReader(
				TextsTest.class.getResourceAsStream("/messages.yml"), StandardCharsets.UTF_8));
		Set<String> keys = new TreeSet<>();
		for (String key : file.getKeys(true)) {
			var section = file.getConfigurationSection(key);
			if (section != null ? section.isSet("text") : !key.matches(".*\\.(text|type|channel|sound)")) keys.add(key);
		}
		return keys;
	}
}
