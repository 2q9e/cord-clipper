package dev.q2e.cordclipper.capture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScoreboardRegionParserTest {
    @Test
    void handlesMissingAndNullScoreboardRows() {
        assertEquals(Optional.empty(), ScoreboardRegionParser.findRegion(null));
        assertEquals(Optional.empty(), ScoreboardRegionParser.findRegion(List.of()));
        assertEquals(Optional.of("Europe West (EUW)"),
                ScoreboardRegionParser.findRegion(Arrays.asList(null, "Europe West")));
    }

    @ParameterizedTest
    @CsvSource({
            "'Europe East', 'Europe East (EUE)'",
            "'Europe West', 'Europe West (EUW)'",
            "'Europe North', 'Europe North (EUN)'",
            "'Europe South', 'Europe South (EUS)'",
            "'Europe Central', 'Europe Central (EUC)'",
            "'Canada Central', 'Canada Central (CA Central)'",
            "'Canada East', 'Canada East (CA East)'",
            "'Canada West', 'Canada West (CA West)'",
            "'Africa East', 'Africa East (AFE)'",
            "'Africa West', 'Africa West (AFW)'",
            "'Africa South', 'Africa South (AFS)'"
    })
    void prefersSpecificFullRegionLabels(String label, String expected) {
        assertEquals(Optional.of(expected), ScoreboardRegionParser.findRegion(List.of(label)));
    }

    @Test
    void extractsRegionsBeforeLatencyValues() {
        assertEquals(Optional.of("NA1"),
                ScoreboardRegionParser.findRegion(List.of("NA1 | 45ms ping")));
        assertEquals(Optional.of("Europe West (EUW)"),
                ScoreboardRegionParser.findRegion(List.of("EUW | 45ms ping")));
    }

    @Test
    void prefersRegionCodesOverBracketedPingStatus() {
        assertEquals(Optional.of("Europe West (EUW)"),
                ScoreboardRegionParser.findRegion(List.of("Ping: 45ms (Good) (EUW)")));
        assertEquals(Optional.of("Europe West (EUW)"),
                ScoreboardRegionParser.findRegion(List.of("EUW | Ping: 45ms (Good)")));
        assertEquals(Optional.of("NA1"),
                ScoreboardRegionParser.findRegion(List.of("Ping: 45ms (NA1)")));
    }

    @Test
    void preservesNumberedUnknownIdentifiers() {
        assertEquals(Optional.of("CUSTOM-ZONE-42"),
                ScoreboardRegionParser.findRegion(List.of("Region: custom-zone-42")));
    }

    @Test
    void ignoresLatencyAndGameplayStatistics() {
        assertTrue(ScoreboardRegionParser.findRegion(List.of("12 TPS | 45ms ping")).isEmpty());
        assertTrue(ScoreboardRegionParser.findRegion(List.of("Survival | 12 TPS | 45ms")).isEmpty());
        assertTrue(ScoreboardRegionParser.findRegion(List.of("Ping: 45ms", "Online: 4")).isEmpty());
        assertTrue(ScoreboardRegionParser.findRegion(List.of("Welcome to server | 45ms ping")).isEmpty());
        assertTrue(ScoreboardRegionParser.findRegion(List.of("Lobby | 45ms ping")).isEmpty());
    }

    @Test
    void explicitRegionLabelsTakePrecedenceOverPingRows() {
        assertEquals(Optional.of("Asia (AS)"), ScoreboardRegionParser.findRegion(List.of(
                "Ping: 45ms (EUW)",
                "Region: Asia"
        )));
    }

    @Test
    void readsRegionLabelsWithoutConsumingAdjacentFields() {
        assertEquals(Optional.of("NA1"), ScoreboardRegionParser.findRegion(List.of(
                "Ping: 45ms | Region: NA1 | TPS: 20"
        )));
        assertEquals(Optional.of("Europe West (EUW)"), ScoreboardRegionParser.findRegion(List.of(
                "✦ Region: Unknown • Datacenter: EUW"
        )));
    }

    @Test
    void skipsRegionWordsInUnrelatedSidebarText() {
        assertEquals(Optional.of("Europe West (EUW)"), ScoreboardRegionParser.findRegion(List.of(
                "Visit any region to start",
                "Ping: 45 ms (EUW)"
        )));
    }
}
