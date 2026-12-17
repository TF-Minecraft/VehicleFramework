package net.tfminecraft.vehicleframework.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.tlibs.feedback.SentMessages;

/** What players and the console were told in this test, as plain text. {@link SharedStateExtension} records it. */
public final class Said {
	private static final Pattern PLACEHOLDER = Pattern.compile("\\{[a-z-]+}");
	private static SentMessages sent;

	private Said() {
	}

	static void start() {
		sent = SentMessages.record();
	}

	/** Also fails a test that left a placeholder empty. */
	static void stop() {
		List<SentMessages.Sent> all = sent.all();
		sent.close();
		for (SentMessages.Sent one : all) {
			assertFalse(PLACEHOLDER.matcher(one.message().plain()).find(), one.toString());
		}
	}

	public static List<Message> messages(CommandSender to) {
		return sent.all().stream().filter(one -> one.to() == to).map(SentMessages.Sent::message).toList();
	}

	public static List<String> all(CommandSender to) {
		return messages(to).stream().map(Message::plain).toList();
	}

	/** How many messages hold this text. */
	public static void times(int times, CommandSender to, String fragment) {
		assertEquals(times, all(to).stream().filter(text -> text.contains(fragment)).count(),
				() -> '"' + fragment + "\" in " + all(to));
	}

	/** How many messages there were. */
	public static void total(int times, CommandSender to) {
		assertEquals(times, all(to).size(), () -> all(to).toString());
	}

	public static void clear() {
		sent.clear();
	}

	public static String plain(Component text) {
		return PlainTextComponentSerializer.plainText().serialize(text);
	}

	/** A title with its subtitle and the timing in ticks, on a mocked player. */
	public static void title(Player to, String title, String subtitle, int in, int stay, int out) {
		Title.Times times = Title.Times.times(Duration.ofMillis(in * 50L), Duration.ofMillis(stay * 50L),
				Duration.ofMillis(out * 50L));
		verify(to).showTitle(argThat((Title shown) -> times.equals(shown.times())
				&& plain(shown.title()).equals(title) && plain(shown.subtitle()).equals(subtitle)));
	}
}
