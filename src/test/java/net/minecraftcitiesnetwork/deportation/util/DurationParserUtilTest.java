package net.minecraftcitiesnetwork.deportation.util;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.NoSuchElementException;
import java.util.Optional;

class DurationParserUtilTest {

    @Nested
    @DisplayName("Single unit parsing")
    class SingleUnit {

        @Test
        @DisplayName("parse seconds")
        void parseSeconds() {
            Assertions.assertEquals(Duration.ofSeconds(30), DurationParserUtil.parse("30s"));
        }

        @Test
        @DisplayName("parse minutes with 'm'")
        void parseMinutesShort() {
            Assertions.assertEquals(Duration.ofMinutes(5), DurationParserUtil.parse("5m"));
        }

        @Test
        @DisplayName("parse minutes with 'min'")
        void parseMinutesLong() {
            Assertions.assertEquals(Duration.ofMinutes(10), DurationParserUtil.parse("10min"));
        }

        @Test
        @DisplayName("parse hours with 'h'")
        void parseHoursShort() {
            Assertions.assertEquals(Duration.ofHours(2), DurationParserUtil.parse("2h"));
        }

        @Test
        @DisplayName("parse hours with 'hr'")
        void parseHoursLong() {
            Assertions.assertEquals(Duration.ofHours(3), DurationParserUtil.parse("3hr"));
        }

        @Test
        @DisplayName("parse days")
        void parseDays() {
            Assertions.assertEquals(Duration.ofDays(7), DurationParserUtil.parse("7d"));
        }

        @Test
        @DisplayName("parse weeks with 'w'")
        void parseWeeksShort() {
            Assertions.assertEquals(Duration.ofDays(14), DurationParserUtil.parse("2w"));
        }

        @Test
        @DisplayName("parse weeks with 'wk'")
        void parseWeeksLong() {
            Assertions.assertEquals(Duration.ofDays(21), DurationParserUtil.parse("3wk"));
        }
    }

    @Nested
    @DisplayName("Combined unit parsing")
    class CombinedUnits {

        @Test
        @DisplayName("days and hours: 1d3hr")
        void parseDaysAndHours() {
            Duration expected = Duration.ofDays(1).plusHours(3);
            Assertions.assertEquals(expected, DurationParserUtil.parse("1d3hr"));
        }

        @Test
        @DisplayName("hours and minutes: 2h30m")
        void parseHoursAndMinutes() {
            Duration expected = Duration.ofHours(2).plusMinutes(30);
            Assertions.assertEquals(expected, DurationParserUtil.parse("2h30m"));
        }

        @Test
        @DisplayName("weeks and days: 1w2d")
        void parseWeeksAndDays() {
            Duration expected = Duration.ofDays(9); // 7 + 2
            Assertions.assertEquals(expected, DurationParserUtil.parse("1w2d"));
        }

        @Test
        @DisplayName("days, hours, and minutes: 2d12h45m")
        void parseDaysHoursMinutes() {
            Duration expected = Duration.ofDays(2).plusHours(12).plusMinutes(45);
            Assertions.assertEquals(expected, DurationParserUtil.parse("2d12h45m"));
        }

        @Test
        @DisplayName("all units at once: 1w2d3h15min30s")
        void parseAllUnits() {
            Duration expected = Duration.ofDays(9)
                    .plusHours(3)
                    .plusMinutes(15)
                    .plusSeconds(30);
            Assertions.assertEquals(expected, DurationParserUtil.parse("1w2d3h15min30s"));
        }

        @Test
        @DisplayName("mixed long and short suffixes: 1wk2d3hr30min10s")
        void mixedLongAndShortSuffixes() {
            Duration expected = Duration.ofDays(9)
                    .plusHours(3)
                    .plusMinutes(30)
                    .plusSeconds(10);
            Assertions.assertEquals(expected, DurationParserUtil.parse("1wk2d3hr30min10s"));
        }

        @Test
        @DisplayName("repeated units accumulate: 1h1h")
        void repeatedUnitsAccumulate() {
            Assertions.assertEquals(Duration.ofHours(2), DurationParserUtil.parse("1h1h"));
        }
    }

    @Nested
    @DisplayName("Case insensitivity")
    class CaseInsensitivity {

        @ParameterizedTest
        @CsvSource({
                "5S,    5",
                "5s,    5",
                "10M,   600",
                "10min, 600",
                "10MIN, 600",
                "3H,    10800",
                "2HR,   7200",
                "1D,    86400",
                "1W,    604800",
                "1WK,   604800",
                "5MIN,  300",
        })
        @DisplayName("unit suffixes are case-insensitive")
        void caseInsensitive(String input, long expectedSeconds) {
            Assertions.assertEquals(Duration.ofSeconds(expectedSeconds), DurationParserUtil.parse(input));
        }

        @ParameterizedTest
        @CsvSource({
                // 604800 + 172800 + 10800 + 1800 + 10
                "1WK2D3HR30MIN10S, 790210",
                "1wk2d3hr30min10s, 790210",
                "1Wk2D3Hr30MiN10s, 790210",
        })
        @DisplayName("mixed casing across a combined string")
        void caseInsensitiveCombined(String input, long expectedSeconds) {
            Assertions.assertEquals(Duration.ofSeconds(expectedSeconds), DurationParserUtil.parse(input));
        }
    }

    @Nested
    @DisplayName("Invalid input handling")
    class InvalidInput {

        @Test
        @DisplayName("empty string throws IllegalArgumentException")
        void emptyString() {
            Assertions.assertThrows(IllegalArgumentException.class, () -> DurationParserUtil.parse(""));
        }

        @ParameterizedTest
        @ValueSource(strings = {"abc", "hello", "xyz"})
        @DisplayName("non-numeric input throws IllegalArgumentException")
        void nonNumericInput(String input) {
            Assertions.assertThrows(IllegalArgumentException.class, () -> DurationParserUtil.parse(input));
        }

        @ParameterizedTest
        @ValueSource(strings = {"5", "100", "0"})
        @DisplayName("number without unit throws IllegalArgumentException")
        void numberWithoutUnit(String input) {
            Assertions.assertThrows(IllegalArgumentException.class, () -> DurationParserUtil.parse(input));
        }

        @ParameterizedTest
        @ValueSource(strings = {"5x", "10y", "3z", "1mo", "7dd"})
        @DisplayName("unknown unit throws IllegalArgumentException")
        void unknownUnit(String input) {
            Assertions.assertThrows(IllegalArgumentException.class, () -> DurationParserUtil.parse(input));
        }

        @ParameterizedTest
        @ValueSource(strings = {"0s", "0m", "0d", "0h0m0s"})
        @DisplayName("zero total duration throws IllegalArgumentException")
        void zeroDuration(String input) {
            Assertions.assertThrows(IllegalArgumentException.class, () -> DurationParserUtil.parse(input));
        }

        @ParameterizedTest
        @ValueSource(strings = {"1d abc", "5m 3h", " 1d", "1d ", "1 d"})
        @DisplayName("input with spaces throws IllegalArgumentException")
        void inputWithSpaces(String input) {
            Assertions.assertThrows(IllegalArgumentException.class, () -> DurationParserUtil.parse(input));
        }

        @ParameterizedTest
        @ValueSource(strings = {"-5m", "+5m", "5.5m", "5m!", "!5m", "d5"})
        @DisplayName("signs, decimals and stray characters throw IllegalArgumentException")
        void malformedSegments(String input) {
            Assertions.assertThrows(IllegalArgumentException.class, () -> DurationParserUtil.parse(input));
        }
    }

    @Nested
    @DisplayName("Overflow and range handling")
    class OverflowHandling {

        @Test
        @DisplayName("a digit run longer than Long.MAX_VALUE throws IllegalArgumentException, not NumberFormatException")
        void absurdlyLongDigitRun() {
            String input = "99999999999999999999999s"; // 23 digits, far beyond Long
            IllegalArgumentException thrown = Assertions.assertThrows(
                    IllegalArgumentException.class, () -> DurationParserUtil.parse(input));
            Assertions.assertFalse(thrown instanceof NumberFormatException,
                    "a NumberFormatException must never escape parse()");
        }

        @Test
        @DisplayName("a value that would overflow when multiplied by its unit throws IllegalArgumentException")
        void multiplicationOverflow() {
            // 9_000_000_000_000_000_000 weeks overflows long when multiplied by 604800.
            String input = "9000000000000000000w";
            IllegalArgumentException thrown = Assertions.assertThrows(
                    IllegalArgumentException.class, () -> DurationParserUtil.parse(input));
            Assertions.assertFalse(thrown instanceof NumberFormatException,
                    "a NumberFormatException must never escape parse()");
        }

        @Test
        @DisplayName("a duration beyond the documented maximum throws IllegalArgumentException")
        void beyondMaximum() {
            Assertions.assertThrows(IllegalArgumentException.class,
                    () -> DurationParserUtil.parse("400000d"));
        }

        @Test
        @DisplayName("durations just inside the documented maximum are accepted")
        void insideMaximum() {
            Assertions.assertEquals(Duration.ofDays(365_000), DurationParserUtil.parse("365000d"));
        }
    }

    @Nested
    @DisplayName("Regression tests for TimeUtil.parseTime bugs")
    class Regressions {

        @Test
        @DisplayName("BUG: '50000d' silently wrapped int arithmetic to ~289 days")
        void bugIntOverflowWrappedToPlausibleWrongValue() {
            // 50000 * 86400 == 4_320_000_000, which exceeds Integer.MAX_VALUE (2_147_483_647)
            // and used to wrap to 25_032_704 seconds (~289 days) — a wrong value that looked real.
            Duration parsed = DurationParserUtil.parse("50000d");
            Assertions.assertEquals(Duration.ofDays(50000), parsed);
            Assertions.assertEquals(4_320_000_000L, parsed.getSeconds());
            Assertions.assertTrue(parsed.getSeconds() > Integer.MAX_VALUE,
                    "the regression is only meaningful if the value exceeds the int range");
        }

        @Test
        @DisplayName("BUG: '1d99999999999s' leaked a raw NumberFormatException out of the command handler")
        void bugNumberFormatExceptionLeaked() {
            IllegalArgumentException thrown = Assertions.assertThrows(
                    IllegalArgumentException.class,
                    () -> DurationParserUtil.parse("1d99999999999s"));
            Assertions.assertFalse(thrown instanceof NumberFormatException,
                    "must be a plain IllegalArgumentException, never a NumberFormatException");
        }

        @Test
        @DisplayName("BUG: 'perm' returned -1, which callers read as 'invalid time format'")
        void bugPermanentIndistinguishableFromInvalid() {
            Assertions.assertEquals(Optional.empty(), DurationParserUtil.parseAllowingPermanent("perm"));
            Assertions.assertEquals(Optional.empty(), DurationParserUtil.parseAllowingPermanent("permanent"));
            // ...and invalid input is a *different* outcome, not the same sentinel.
            Assertions.assertThrows(IllegalArgumentException.class,
                    () -> DurationParserUtil.parseAllowingPermanent("not-a-duration"));
        }

        @Test
        @DisplayName("BUG: '1h2y' silently parsed as '1h', discarding the unrecognised '2y'")
        void bugTrailingUnknownUnitSilentlyDiscarded() {
            Assertions.assertThrows(IllegalArgumentException.class,
                    () -> DurationParserUtil.parse("1h2y"));
        }

        @Test
        @DisplayName("BUG: '-5m' silently parsed as '5m', ignoring the sign")
        void bugNegativeSignSilentlyIgnored() {
            Assertions.assertThrows(IllegalArgumentException.class,
                    () -> DurationParserUtil.parse("-5m"));
        }

        @Test
        @DisplayName("BUG: '0s' was rejected via the same -1 sentinel as 'permanent'")
        void bugZeroSharedTheSentinelWithPermanent() {
            Assertions.assertThrows(IllegalArgumentException.class,
                    () -> DurationParserUtil.parse("0s"));
            Assertions.assertThrows(IllegalArgumentException.class,
                    () -> DurationParserUtil.parseAllowingPermanent("0s"));
        }
    }

    @Nested
    @DisplayName("parseAllowingPermanent")
    class ParseAllowingPermanent {

        @ParameterizedTest
        @ValueSource(strings = {"perm", "permanent", "PERM", "PERMANENT", "Permanent", "PeRm"})
        @DisplayName("permanent keywords return an empty Optional, in any casing")
        void permanentKeywords(String input) {
            Assertions.assertTrue(DurationParserUtil.parseAllowingPermanent(input).isEmpty(),
                    "empty Optional means permanent");
        }

        @Test
        @DisplayName("a real duration returns a present Optional")
        void realDuration() {
            Optional<Duration> result = DurationParserUtil.parseAllowingPermanent("1h");
            Assertions.assertTrue(result.isPresent());
            Assertions.assertEquals(Duration.ofHours(1), result.orElseThrow());
        }

        @Test
        @DisplayName("a combined duration returns a present Optional")
        void combinedDuration() {
            Optional<Duration> result = DurationParserUtil.parseAllowingPermanent("2d12h");
            Assertions.assertEquals(Optional.of(Duration.ofDays(2).plusHours(12)), result);
        }

        @ParameterizedTest
        @ValueSource(strings = {"abc", "", "5", "0s", "-5m", "1h2y", "permanently", "perma"})
        @DisplayName("invalid input throws rather than returning empty")
        void invalidInputThrows(String input) {
            Assertions.assertThrows(IllegalArgumentException.class,
                    () -> DurationParserUtil.parseAllowingPermanent(input));
        }

        @Test
        @DisplayName("PERMANENT_KEYWORDS is the documented, unmodifiable keyword set")
        void permanentKeywordsConstant() {
            Assertions.assertTrue(DurationParserUtil.PERMANENT_KEYWORDS.contains("perm"));
            Assertions.assertTrue(DurationParserUtil.PERMANENT_KEYWORDS.contains("permanent"));
            Assertions.assertEquals(2, DurationParserUtil.PERMANENT_KEYWORDS.size());
            Assertions.assertThrows(UnsupportedOperationException.class,
                    () -> DurationParserUtil.PERMANENT_KEYWORDS.add("forever"));
        }

        @Test
        @DisplayName("empty and present are distinct outcomes, so callers cannot confuse them")
        void emptyAndPresentAreDistinct() {
            Optional<Duration> permanent = DurationParserUtil.parseAllowingPermanent("perm");
            Optional<Duration> temporary = DurationParserUtil.parseAllowingPermanent("1s");
            Assertions.assertNotEquals(permanent, temporary);
            Assertions.assertThrows(NoSuchElementException.class, permanent::orElseThrow);
        }
    }

    @Nested
    @DisplayName("Edge cases")
    class EdgeCases {

        @Test
        @DisplayName("large values are supported")
        void largeValues() {
            Assertions.assertEquals(Duration.ofDays(365), DurationParserUtil.parse("365d"));
        }

        @Test
        @DisplayName("single unit with value 1")
        void singleUnitValue1() {
            Assertions.assertEquals(Duration.ofSeconds(1), DurationParserUtil.parse("1s"));
        }

        @Test
        @DisplayName("leading zeros are accepted")
        void leadingZeros() {
            Assertions.assertEquals(Duration.ofSeconds(5), DurationParserUtil.parse("005s"));
        }

        @Test
        @DisplayName("a zero component is fine as long as the total is positive")
        void zeroComponentWithPositiveTotal() {
            Assertions.assertEquals(Duration.ofHours(1), DurationParserUtil.parse("1h0m"));
        }

        @Test
        @DisplayName("the parsed duration never carries sub-second precision")
        void noSubSecondPrecision() {
            Assertions.assertEquals(0, DurationParserUtil.parse("1h30m").getNano());
        }
    }
}
