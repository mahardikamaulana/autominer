package com.xeraphire.autominer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class AutoMinerDefinitionTest {

    static Stream<AutoMinerDefinition> definitionProvider() {
        return Arrays.stream(AutoMinerDefinition.DEFINITIONS);
    }

    @Test
    @DisplayName("DEFINITIONS array should not be empty and have expected count")
    void definitionsArrayNotEmpty() {
        assertNotNull(AutoMinerDefinition.DEFINITIONS);
        assertEquals(75, AutoMinerDefinition.DEFINITIONS.length, "Expected 75 AutoMiner definitions");
    }

    @ParameterizedTest(name = "{index}: {0}")
    @MethodSource("definitionProvider")
    @DisplayName("Fuel miners are fuel-ratio locked; log miners cost only saplings and never beat planting per sapling")
    void woodMinersBalanced(AutoMinerDefinition def) {
        boolean producesLog = def.craftedItem.endsWith("log");
        boolean producesFuel = producesLog || "fuelskull".equals(def.craftedItem);
        assertEquals(producesFuel, def.isFuelRatioLocked(), "Exactly the miners that make fuel must be fuel-ratio locked: " + def.stringID);
        if (!producesLog) {
            return;
        }
        double logsPerLogBurned = (double) AutoMinerObjectEntity.logFuelTime / def.processTimeMs;
        assertEquals(AutoMinerDefinition.WOOD_LOG_RATIO, logsPerLogBurned);
        assertEquals(def.craftedItem.replace("log", "sapling"), def.ingredientItem, "Wood miner must cost its own sapling: " + def.stringID);
        assertEquals(1, def.craftedAmount);

        // Vanilla planting yield per sapling: 4.5 logs per ~37.5 min, Deadwood ~3 logs per ~52.5 min
        double plantingLogsPerMinPerSapling = "deadwoodlog".equals(def.craftedItem) ? 3.0 / 52.5 : 4.5 / 37.5;
        double minerNetLogsPerMin = logsPerLogBurned - 1;
        assertTrue(minerNetLogsPerMin > 0, "Wood miner must net positive wood: " + def.stringID);
        assertTrue(minerNetLogsPerMin / def.ingredientAmount <= plantingLogsPerMinPerSapling,
                "Wood miner out-produces planting the same saplings: " + def.stringID);
    }

    @Test
    @DisplayName("All stringIDs and techIDs must be globally unique")
    void uniqueStringIdsAndTechIds() {
        Set<String> stringIds = new HashSet<>();
        Set<String> techIds = new HashSet<>();

        for (AutoMinerDefinition def : AutoMinerDefinition.DEFINITIONS) {
            assertTrue(stringIds.add(def.stringID), "Duplicate stringID found: " + def.stringID);
            assertTrue(techIds.add(def.techID), "Duplicate techID found: " + def.techID);
        }
    }

    @ParameterizedTest(name = "{index}: {0}")
    @MethodSource("definitionProvider")
    @DisplayName("Each definition has valid non-blank parameters and positive quantities")
    void validDefinitionFields(AutoMinerDefinition def) {
        assertNotNull(def.stringID);
        assertFalse(def.stringID.isBlank(), "stringID must not be blank");
        assertEquals(def.stringID.toLowerCase(), def.stringID, "stringID must be lowercase: " + def.stringID);

        assertNotNull(def.texturePath);
        assertTrue(def.texturePath.startsWith("objects/"), "texturePath should start with objects/: " + def.texturePath);

        assertNotNull(def.techID);
        assertFalse(def.techID.isBlank(), "techID must not be blank");

        assertNotNull(def.craftedItem);
        assertFalse(def.craftedItem.isBlank(), "craftedItem must not be blank");
        assertTrue(def.craftedAmount > 0, "craftedAmount must be > 0 for " + def.stringID);

        assertNotNull(def.craftStation, "craftStation supplier must not be null for " + def.stringID);

        assertNotNull(def.ingredientItem);
        assertFalse(def.ingredientItem.isBlank(), "ingredientItem must not be blank");
        assertTrue(def.ingredientAmount > 0, "ingredientAmount must be > 0 for " + def.stringID);

        assertTrue(def.processTimeMs >= 1000, "processTimeMs must be >= 1000ms for " + def.stringID);
    }

    @Test
    @DisplayName("Default 9-arg constructor sets processTimeMs to 8000, and 10-arg allows an explicit process time")
    void convenienceConstructorDefaults() {
        AutoMinerDefinition def = new AutoMinerDefinition(
                "testminer", "objects/StoneAM", "TESTTECH", "stone", 1,
                () -> null, "stone", 10, null
        );
        assertEquals(8000, def.processTimeMs);

        AutoMinerDefinition explicitTime = new AutoMinerDefinition(
                "customminer", "objects/StoneAM", "CUSTOMTECH", "stone", 1,
                () -> null, "stone", 10, null, 12000
        );
        assertEquals(12000, explicitTime.processTimeMs);
    }

    @Test
    @DisplayName("Every showAfter target must be either 'forge' or a previously registered definition")
    void validShowAfterProgressionChain() {
        Set<String> seenIds = new HashSet<>();
        seenIds.add("forge");

        for (AutoMinerDefinition def : AutoMinerDefinition.DEFINITIONS) {
            if (def.showAfter != null) {
                assertTrue(
                        seenIds.contains(def.showAfter),
                        "Definition '" + def.stringID + "' references unknown or later showAfter '" + def.showAfter + "'"
                );
            }
            seenIds.add(def.stringID);
        }
    }

    @ParameterizedTest(name = "Textures for {0}")
    @MethodSource("definitionProvider")
    @DisplayName("Every definition has both an object texture PNG and an item texture PNG")
    void textureFilesExist(AutoMinerDefinition def) {
        File objectTexture = new File("src/main/resources/" + def.texturePath + ".png");
        assertTrue(objectTexture.isFile(), "Missing object texture file: " + objectTexture.getPath() + " for " + def.stringID);
        assertTrue(objectTexture.length() > 0, "Empty object texture file: " + objectTexture.getPath());

        // Overlay miners build their item icon at runtime from the base body plus the game's own item icon
        if (def.getIconOverlayTexture() != null) {
            assertEquals("items/" + def.craftedItem, def.getIconOverlayTexture());
            return;
        }

        File itemTexture = new File("src/main/resources/items/" + def.stringID + ".png");
        assertTrue(itemTexture.isFile(), "Missing item texture file: " + itemTexture.getPath() + " for " + def.stringID);
        assertTrue(itemTexture.length() > 0, "Empty item texture file: " + itemTexture.getPath());
    }
}
