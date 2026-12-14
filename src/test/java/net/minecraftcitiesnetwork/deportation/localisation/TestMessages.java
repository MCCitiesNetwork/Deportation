package net.minecraftcitiesnetwork.deportation.localisation;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minecraftcitiesnetwork.deportation.config.ShippedFiles;
import org.jetbrains.annotations.NotNull;

/** The shipped language.yml, so a wording assertion also proves the default exists. */
public final class TestMessages {

    private TestMessages() {
    }

    public static @NotNull MessageContainer shipped() {
        MessageContainer messages = new MessageContainer();
        messages.load(ShippedFiles.load("language.yml"));
        return messages;
    }

    public static @NotNull String plain(@NotNull Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }
}
