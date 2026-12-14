package net.minecraftcitiesnetwork.deportation.libertybans;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.net.InetAddress;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Finds the other accounts of a player. */
public interface LinkedAccounts {

    /**
     * Finds accounts that share an address with {@code subject}, as {@code /alts} does.
     *
     * @param currentAddress the subject's address while they are online, read on the main thread, or {@code null} to
     *                       use the last one on record
     * @return the accounts without {@code subject}; empty when the lookup failed, which is logged. Completes on any
     *         thread, and never exceptionally
     */
    @NotNull CompletableFuture<Set<UUID>> linkedTo(@NotNull UUID subject, @Nullable InetAddress currentAddress);
}
