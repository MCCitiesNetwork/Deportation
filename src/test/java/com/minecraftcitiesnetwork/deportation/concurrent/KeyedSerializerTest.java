package com.minecraftcitiesnetwork.deportation.concurrent;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

class KeyedSerializerTest {

    private final KeyedSerializer<String> serializer = new KeyedSerializer<>();

    @Test
    void theSecondOperationWaitsForTheFirstOnTheSameKeyOnly() {
        List<String> started = new ArrayList<>();
        CompletableFuture<Void> first = new CompletableFuture<>();
        this.serializer.serialize("a", () -> {
            started.add("a1");
            return first;
        });
        this.serializer.serialize("a", () -> {
            started.add("a2");
            return CompletableFuture.completedFuture(null);
        });
        this.serializer.serialize("b", () -> {
            started.add("b1");
            return CompletableFuture.completedFuture(null);
        });
        Assertions.assertEquals(List.of("a1", "b1"), started);

        first.complete(null);

        Assertions.assertEquals(List.of("a1", "b1", "a2"), started);
        Assertions.assertEquals(0, this.serializer.activeKeys());
    }

    @Test
    void aFailureReachesItsCallerAndDoesNotStrandTheNextOperation() {
        CompletableFuture<String> failed = this.serializer.serialize("a", () -> {
            throw new IllegalStateException("broken");
        });
        Assertions.assertTrue(failed.isCompletedExceptionally());
        Assertions.assertEquals("ok",
                this.serializer.serialize("a", () -> CompletableFuture.completedFuture("ok")).join());
    }
}
