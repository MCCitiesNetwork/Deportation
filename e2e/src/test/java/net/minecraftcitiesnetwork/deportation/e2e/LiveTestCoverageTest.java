package net.minecraftcitiesnetwork.deportation.e2e;

import net.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Fails when no live spec asks for a message by its key, with {@code text('key')}. It proves only that a spec
 * mentions the message; the spec itself runs with {@code :e2e:plugwrightTest}.
 */
class LiveTestCoverageTest {

    /** What a live server cannot be made to say on demand, and where it is tested instead. */
    private static final Set<String> NOT_REACHABLE_LIVE = Set.of(
            // LibertyBans and LuckPerms have to fail for these: DeportationServiceTest, DeportRepliesTest.
            MessageKeys.DEPORT_WARNING_MUTE_NOT_CREATED,
            MessageKeys.DEPORT_WARNING_MUTE_NOT_UPDATED,
            MessageKeys.DEPORT_WARNING_GROUP_NOT_APPLIED,
            MessageKeys.DEPORT_WARNING_MUTE_NOT_ENDED,
            MessageKeys.DEPORT_WARNING_GROUP_NOT_REMOVED,
            // Only between a deportation ending and the next sweep: MessageKeysTest renders it.
            MessageKeys.TIME_EXPIRED,
            // Minecraft answers "unknown command" before Cloud can refuse; the permissions specs show it.
            MessageKeys.NO_PERMISSION);

    private static final Pattern TEXT_CALL = Pattern.compile("\\btext\\(\\s*'([a-z-]+)'");

    @Test
    void everyMessageHasALiveSpec() throws IOException, IllegalAccessException {
        Set<String> expected = new TreeSet<>();
        for (Field key : MessageKeys.class.getFields()) {
            expected.add((String) key.get(null));
        }
        expected.removeAll(NOT_REACHABLE_LIVE);

        Assertions.assertEquals(expected, askedFor());
    }

    private static @NotNull Set<String> askedFor() throws IOException {
        Set<String> keys = new TreeSet<>();
        for (String directory : List.of("tests", "support")) {
            try (Stream<Path> files = Files.list(Path.of("src/test/e2e", directory))) {
                for (Path file : files.toList()) {
                    TEXT_CALL.matcher(Files.readString(file)).results()
                            .map((MatchResult call) -> call.group(1)).forEach(keys::add);
                }
            }
        }
        return keys;
    }
}
