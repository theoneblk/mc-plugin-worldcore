package dev.example.worldcore.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.Test;

class ConfigReaderTest {

    private final YamlConfiguration config = new YamlConfiguration();
    private final ConfigReader in = new ConfigReader();

    @Test
    void readsValuesInRangeIncludingTheLimits() {
        config.set("chance", 1);
        config.set("days", 3.0);
        config.set("on", true);
        assertEquals(1.0, in.chance(config, "chance", 0.5));
        assertEquals(3, in.integer(config, "days", 7, 3));
        assertTrue(in.bool(config, "on", false));
        assertEquals(List.of(), in.errors());
    }

    @Test
    void aValueOutOfRangeIsReportedWithItsPathAndReadingGoesOn() {
        ConfigurationSection limits = config.createSection("limits");
        limits.set("chance", 1.5);
        limits.set("cost", -1);
        limits.set("days", 2.5);
        limits.set("hours", 0);
        assertEquals(0.5, in.chance(limits, "chance", 0.5));
        assertEquals(4.0, in.atLeastZero(limits, "cost", 4));
        assertEquals(7, in.integer(limits, "days", 7, 1));
        assertEquals(12.0, in.aboveZero(limits, "hours", 12));
        assertEquals(List.of("limits.chance must be a number between 0.0 and 1.0",
                "limits.cost must be a number, 0 or higher",
                "limits.days must be a whole number, 1 or higher",
                "limits.hours must be a number greater than 0"), in.errors());
    }

    @Test
    void absentAndWronglyTypedValuesGiveTheFallbackWithoutAnError() {
        config.set("days", "many");
        config.set("cost", Double.NaN);
        assertEquals(7, in.integer(config, "days", 7, 1));
        assertEquals(2.0, in.number(config, "cost", 2));
        assertEquals(3.0, in.number(config, "absent", 3));
        assertNull(in.list(config, "absent"));
        assertNull(in.section(config, "absent"));
        assertEquals(List.of(), in.errors());
    }

    @Test
    void aRequiredSectionMustBeThere() {
        assertNull(in.requiredSection(config, "seasons"));
        assertEquals(List.of("seasons is missing"), in.errors());
    }

    @Test
    void materialsAndEntityTypesAreFoundByAnyUsualSpelling() {
        for (String name : List.of("BREAD", "bread", "minecraft:bread", " bread ")) {
            assertEquals(Material.BREAD, in.material("foods", name));
        }
        for (String name : List.of("PILLAGER", "pillager", "minecraft:pillager", " pillager ")) {
            assertEquals(EntityType.PILLAGER, in.entityType("mobs", name));
        }
        assertEquals(List.of(), in.errors());
    }

    @Test
    void unknownNamesAreErrors() {
        assertNull(in.material("foods", "braed"));
        assertNull(in.entityType("mobs", "pilager"));
        assertEquals(List.of("foods has an unknown material: braed", "mobs has an unknown entity type: pilager"),
                in.errors());
    }
}
