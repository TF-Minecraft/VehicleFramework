package net.tfminecraft.vehicleframework.util;


import net.tfminecraft.vehicleframework.enums.Input;
import net.tfminecraft.vehicleframework.enums.Keybind;
import java.util.Locale;

/** The words for keys and what they do, from {@code messages.yml}. */
public class EnumDisplayConverter {

    public static String getInputDisplayName(Input input) {
        return Texts.word("input." + id(input));
    }

    public static String getKeybindDisplayName(Keybind keybind) {
        return Texts.word("key." + id(keybind));
    }

    private static String id(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
