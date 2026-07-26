package net.minecraftcitiesnetwork.deportation.util;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;

class DurationFormatterTest {

    @Nested
    @DisplayName("format")
    class Format {

        @Test
        @DisplayName("zero duration renders as '0s'")
        void zeroDuration() {
            Assertions.assertEquals("0s", DurationFormatter.format(Duration.ZERO));
        }

        @Test
        @DisplayName("seconds only")
        void secondsOnly() {
            Assertions.assertEquals("30s", DurationFormatter.format(Duration.ofSeconds(30)));
        }

        @Test
        @DisplayName("all components present")
        void allComponents() {
            Duration duration = Duration.ofDays(3).plusHours(2).plusMinutes(15).plusSeconds(30);
            Assertions.assertEquals("3d 2h 15m 30s", DurationFormatter.format(duration));
        }

        @ParameterizedTest
        @CsvSource({
                "1,      1s",
                "59,     59s",
                "60,     1m",
                "61,     1m 1s",
                "3600,   1h",
                "3660,   1h 1m",
                "3601,   1h 1s",
                "86400,  1d",
                "90000,  1d 1h",
                "86401,  1d 1s",
                "604800, 7d",
        })
        @DisplayName("zero components are omitted")
        void zeroComponentsOmitted(long seconds, String expected) {
            Assertions.assertEquals(expected, DurationFormatter.format(Duration.ofSeconds(seconds)));
        }

        @Test
        @DisplayName("days accumulate rather than rolling over into weeks")
        void daysDoNotRollOverIntoWeeks() {
            Assertions.assertEquals("10d", DurationFormatter.format(Duration.ofDays(10)));
        }

        @Test
        @DisplayName("durations beyond the int second range are rendered correctly")
        void largeDuration() {
            Assertions.assertEquals("50000d", DurationFormatter.format(Duration.ofDays(50000)));
        }

        @Test
        @DisplayName("sub-second precision is discarded")
        void subSecondPrecisionDiscarded() {
            Duration duration = Duration.ofSeconds(90).plusNanos(500_000_000);
            Assertions.assertEquals("1m 30s", DurationFormatter.format(duration));
        }

        @Test
        @DisplayName("output carries no user-facing vocabulary")
        void noUserFacingVocabulary() {
            // The formatter is purely mechanical: words like "Permanent" or "Expired" belong in
            // the language file, not here.
            String formatted = DurationFormatter.format(Duration.ZERO);
            Assertions.assertEquals("0s", formatted);
        }
    }
}
