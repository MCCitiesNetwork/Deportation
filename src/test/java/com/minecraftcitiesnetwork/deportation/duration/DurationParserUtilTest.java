package com.minecraftcitiesnetwork.deportation.duration;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.Optional;

class DurationParserUtilTest {

    @ParameterizedTest
    @CsvSource({
            "30s,               PT30S",
            "5m,                PT5M",
            "10min,             PT10M",
            "2h,                PT2H",
            "3hr,               PT3H",
            "7d,                P7D",
            "2w,                P14D",
            "3wk,               P21D",
            "1d3hr,             P1DT3H",
            "2d12h45m,          P2DT12H45M",
            "1w2d3h15min30s,    P9DT3H15M30S",
            "1wk2d3hr30min10s,  P9DT3H30M10S",
            "1Wk2D3HR30MiN10S,  P9DT3H30M10S",
            "1h1h,              PT2H",
            "005s,              PT5S",
            "1h0m,              PT1H",
            // More seconds than an int can hold, and the most that is allowed.
            "50000d,            P50000D",
            "365000d,           P365000D",
    })
    void aDurationIsReadInAnyUnitAndCasing(String input, Duration expected) {
        Assertions.assertEquals(expected, DurationParserUtil.parse(input));
        Assertions.assertEquals(Optional.of(expected), DurationParserUtil.parseAllowingPermanent(input));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "abc", "5", "0", "5x", "1mo", "7dd", "1h2y", "d5", "permanently", "perma",
            "0s", "0h0m0s",
            "1d abc", "5m 3h", " 1d", "1d ", "1 d",
            "-5m", "+5m", "5.5m", "5m!", "!5m",
            // Beyond the maximum, in one unit and in total.
            "365001d", "365000d1s", "1d99999999999s",
            // Beyond a long: as written, and once multiplied by the unit.
            "99999999999999999999999s", "9000000000000000000w",
    })
    void anythingElseIsRefusedInTheOneDocumentedWay(String input) {
        // Not a subclass: a NumberFormatException would mean that a detail of the parsing has escaped.
        Assertions.assertThrowsExactly(IllegalArgumentException.class, () -> DurationParserUtil.parse(input));
        Assertions.assertThrowsExactly(IllegalArgumentException.class,
                () -> DurationParserUtil.parseAllowingPermanent(input));
    }

    @ParameterizedTest
    @ValueSource(strings = {"perm", "permanent", "PERM", "PeRmanent"})
    void permanentIsAnAnswerOnlyWhereItIsAllowed(String input) {
        Assertions.assertEquals(Optional.empty(), DurationParserUtil.parseAllowingPermanent(input));
        Assertions.assertThrowsExactly(IllegalArgumentException.class, () -> DurationParserUtil.parse(input));
    }
}
