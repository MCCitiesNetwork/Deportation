package com.minecraftcitiesnetwork.deportation.concurrent;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

class NonOverlappingTaskTest {

    private final List<CompletableFuture<Void>> started = new ArrayList<>();
    private final NonOverlappingTask task = new NonOverlappingTask(() -> {
        this.started.add(new CompletableFuture<>());
        return this.started.getLast();
    });

    @Test
    void aSlowRunIsNotOverlapped() {
        this.task.run();
        this.task.run();
        Assertions.assertEquals(1, this.started.size());

        this.started.getLast().complete(null);
        this.task.run();

        Assertions.assertEquals(2, this.started.size());
    }

    @Test
    void aFailedRunDoesNotStopTheNextOne() {
        this.task.run();
        this.started.getLast().completeExceptionally(new IllegalStateException("broken"));
        this.task.run();

        Assertions.assertEquals(2, this.started.size());
    }

    @Test
    void workThatCannotStartDoesNotStopTheNextRun() {
        AtomicInteger attempts = new AtomicInteger();
        NonOverlappingTask broken = new NonOverlappingTask(() -> {
            attempts.incrementAndGet();
            throw new IllegalStateException("broken");
        });

        Assertions.assertThrows(IllegalStateException.class, broken::run);
        Assertions.assertThrows(IllegalStateException.class, broken::run);

        Assertions.assertEquals(2, attempts.get());
    }
}
