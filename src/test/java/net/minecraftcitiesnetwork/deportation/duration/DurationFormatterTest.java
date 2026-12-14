package net.minecraftcitiesnetwork.deportation.duration;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;

class DurationFormatterTest {

    @ParameterizedTest
    @CsvSource({
            "PT0S,         0s",
            "PT59S,        59s",
            "PT1M,         1m",
            "PT1M1S,       1m 1s",
            "PT1H,         1h",
            "PT1H1S,       1h 1s",
            "P1D,          1d",
            "P1DT1H,       1d 1h",
            "P3DT2H15M30S, 3d 2h 15m 30s",
            // Days are the largest unit, also past what an int of seconds can hold.
            "P10D,         10d",
            "P50000D,      50000d",
            "PT1M30.5S,    1m 30s",
    })
    void onlyTheUnitsThatCountAreShown(Duration duration, String expected) {
        Assertions.assertEquals(expected, DurationFormatter.format(duration));
    }
}
