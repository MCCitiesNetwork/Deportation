package net.minecraftcitiesnetwork.deportation.deport;

import net.kyori.adventure.text.Component;
import net.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import net.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/** Renders what {@code /deport} and {@code /undeport} say to the person who ran them and to the other staff online. */
public final class DeportReplies {

    private final MessageContainer messages;

    public DeportReplies(@NotNull MessageContainer messages) {
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    /**
     * @param amended   whether the player was already deported
     * @param requested the duration as ordered, or {@code null} for permanent. Not the deportation's
     *                  remaining time, which would turn {@code --time 1h} into "59m 59s"
     */
    public @NotNull Component confirmation(boolean amended, @NotNull String playerName, @NotNull String reason,
                                           @Nullable Duration requested) {
        return this.messages.messageFor(
                amended ? MessageKeys.DEPORTATION_UPDATED : MessageKeys.PLAYER_DEPORTED,
                MessageContainer.value("player", playerName),
                MessageContainer.value("reason", reason),
                MessageContainer.markup("time", this.messages.duration(requested)));
    }

    /** @param actorName the acting staff member, or {@code null} for the console */
    public @NotNull Component staffNotification(@NotNull String playerName, @NotNull String reason,
                                                @Nullable Duration requested, @Nullable String actorName) {
        Component actor = actorName == null
                ? this.messages.messageFor(MessageKeys.SENDER_CONSOLE)
                : Component.text(actorName);
        return this.messages.messageFor(MessageKeys.STAFF_DEPORTATION_NOTIFICATION,
                MessageContainer.value("player", playerName),
                MessageContainer.markup("sender", actor),
                MessageContainer.value("reason", reason),
                MessageContainer.markup("time", this.messages.duration(requested)));
    }

    /** One line per warning, so no case has to be joined to another in Java. */
    public @NotNull List<Component> warnings(@NotNull List<DeportWarning> warnings) {
        return warnings.stream()
                .map(warning -> this.messages.messageFor(MessageKeys.DEPORT_WARNING,
                        MessageContainer.markup("message", detail(warning))))
                .toList();
    }

    private @NotNull Component detail(@NotNull DeportWarning warning) {
        return switch (warning) {
            case DeportWarning.MutesEnded ended -> this.messages.messageFor(
                    MessageKeys.DEPORT_WARNING_MUTES_ENDED,
                    MessageContainer.value("ids", ended.muteIds().stream().map(id -> "#" + id)
                            .collect(Collectors.joining(", "))));
            case DeportWarning.MuteNotCreated ignored -> this.messages.messageFor(
                    MessageKeys.DEPORT_WARNING_MUTE_NOT_CREATED);
            case DeportWarning.MuteNotUpdated stale -> this.messages.messageFor(
                    MessageKeys.DEPORT_WARNING_MUTE_NOT_UPDATED,
                    MessageContainer.value("id", String.valueOf(stale.muteId())));
            case DeportWarning.GroupMissing missing -> this.messages.messageFor(
                    MessageKeys.DEPORT_WARNING_GROUP_MISSING, MessageContainer.value("group", missing.group()));
            case DeportWarning.GroupNotApplied failed -> this.messages.messageFor(
                    MessageKeys.DEPORT_WARNING_GROUP_NOT_APPLIED, MessageContainer.value("group", failed.group()));
            case DeportWarning.MuteNotEnded left -> this.messages.messageFor(
                    MessageKeys.DEPORT_WARNING_MUTE_NOT_ENDED,
                    MessageContainer.value("id", String.valueOf(left.muteId())));
            case DeportWarning.GroupNotRemoved left -> this.messages.messageFor(
                    MessageKeys.DEPORT_WARNING_GROUP_NOT_REMOVED, MessageContainer.value("group", left.group()));
        };
    }
}
