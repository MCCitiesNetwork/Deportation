package net.minecraftcitiesnetwork.deportation.tasks;

import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import net.minecraftcitiesnetwork.deportation.service.DeportationService;
import net.minecraftcitiesnetwork.deportation.service.UndeportCause;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Periodically releases deportations whose release time has passed.
 *
 * <p>This class does exactly two things: find expired records, and hand each one to
 * {@link DeportationService#undeport}. Ending the LibertyBans mute, removing the LuckPerms group,
 * firing {@code PlayerUndeportedEvent}, notifying the player and restoring their visibility all live
 * behind that one call, because this task, {@code /undeport} and the expired-on-join path had all
 * grown their own partial copies of the transition and had drifted apart.
 *
 * <h2>Re-entrancy</h2>
 * The sweep is scheduled on a repeating timer but its work is <em>asynchronous</em>: {@code run()}
 * returns as soon as the undeport futures are launched, long before they finish. A sweep that takes
 * longer than the timer period would therefore be re-entered on another scheduler thread, see the
 * same still-present records, and undeport each of them twice - duplicate events and duplicate group
 * removals.
 *
 * <p>{@link #running} prevents that with a compare-and-set claim rather than a lock, so a slow
 * database never blocks a scheduler thread. The subtlety is the release: it happens when the
 * <em>futures</em> settle, not when {@code run()} returns. A guard released at the end of the method
 * body would expire the instant the sweep started and protect nothing at all, which is strictly
 * worse than no guard, because it would look like protection in review. The {@code finally} block
 * therefore only releases the claim on the paths where no future ever took ownership of it.
 */
public final class ExpirationTask implements Runnable {

    /**
     * {@code true} while a sweep's undeport futures are still in flight. Not a lock: a claim. A
     * timer firing during a slow sweep silently skips its turn and tries again next period.
     */
    private final AtomicBoolean running = new AtomicBoolean();

    private final DeportationService service;

    /**
     * Takes no logger: every outcome of a release, including failure, is logged by
     * {@link DeportationService#undeport} itself, and logging it again here produced two lines
     * describing one event.
     *
     * @param service the service every release goes through
     */
    public ExpirationTask(@NotNull DeportationService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @Override
    public void run() {
        if (!this.running.compareAndSet(false, true)) {
            // Previous sweep still in flight; its records are still expired next period.
            return;
        }

        boolean handedOff = false;
        try {
            Instant now = Instant.now();
            // Snapshot before undeporting: undeport mutates the cache this collection views.
            List<DeportedPlayer> expired = this.service.all().stream()
                    .filter(record -> record.isExpired(now))
                    .toList();
            if (expired.isEmpty()) {
                return;
            }

            CompletableFuture<?>[] releases = expired.stream()
                    // handle() has no body on purpose: the service already logs and reports every
                    // failure. It is here only to launder the failure, so that one player's
                    // database error cannot stop allOf from completing and releasing the guard.
                    .map(record -> this.service.undeport(record.uuid(), UndeportCause.EXPIRED)
                            .handle((result, thrown) -> null))
                    .toArray(CompletableFuture[]::new);

            CompletableFuture<Void> sweep = CompletableFuture.allOf(releases);
            // From here the guard belongs to the future, not to this method.
            handedOff = true;
            sweep.whenComplete((ignored, thrown) -> this.running.set(false));
        } finally {
            if (!handedOff) {
                this.running.set(false);
            }
        }
    }
}
