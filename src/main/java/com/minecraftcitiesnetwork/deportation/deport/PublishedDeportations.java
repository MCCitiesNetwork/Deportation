package com.minecraftcitiesnetwork.deportation.deport;

import com.minecraftcitiesnetwork.deportation.api.Deportation;
import com.minecraftcitiesnetwork.deportation.api.DeportationApi;
import com.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * What other plugins see through {@link DeportationApi}: this server's copy of the deportations, without what is
 * internal to the plugin. A deportation whose time has passed is over for them at once, even before the release
 * that follows within seconds.
 */
public final class PublishedDeportations implements DeportationApi {

    private final Function<UUID, @Nullable DeportedPlayer> known;
    private final Supplier<Instant> clock;

    /** @param known normally {@link DeportationService#get}, which answers from memory */
    public PublishedDeportations(@NotNull Function<UUID, @Nullable DeportedPlayer> known,
                                 @NotNull Supplier<Instant> clock) {
        this.known = Objects.requireNonNull(known, "known");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public boolean isDeported(@NotNull UUID player) {
        return deportation(player).isPresent();
    }

    @Override
    public @NotNull Optional<Deportation> deportation(@NotNull UUID player) {
        return Optional.ofNullable(this.known.apply(Objects.requireNonNull(player, "player")))
                .filter(record -> !record.isExpired(this.clock.get()))
                .map(DeportedPlayer::published);
    }
}
