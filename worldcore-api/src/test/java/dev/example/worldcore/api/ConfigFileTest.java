package dev.example.worldcore.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

class ConfigFileTest {

    private static final String BUNDLED = """
            config-version: 2
            enabled: true
            chance: 0.5
            message: hello
            worlds: []
            limits:
              daily: 5
            crops:
              wheat: 1.0
            wait: off
            """;

    private static final ConfigFile.Examples EXAMPLES = (path, bundled) -> path.startsWith("crops.") ? 1.0
            : path.equals("wait") ? ConfigFile.ANYTHING : null;

    private static ConfigFile.Loaded<Integer> read(String yaml) throws ConfigException {
        return ConfigFile.parse(yaml, BUNDLED, EXAMPLES, (config, warnings) -> {
            int daily = config.getInt("limits.daily");
            if (daily < 0) {
                throw new ConfigException(List.of("limits.daily must not be negative"));
            }
            return daily;
        });
    }

    private static List<String> errors(String yaml) {
        return assertThrows(ConfigException.class, () -> read(yaml)).errors();
    }

    @Test
    void whatIsMissingComesFromTheBundledFile() throws ConfigException {
        assertEquals(new ConfigFile.Loaded<>(5, List.of()), read("config-version: 2"));
        assertEquals(new ConfigFile.Loaded<>(7, List.of()), read(BUNDLED.replace("5\n", "7\n").replace("0.7", "1")));
    }

    @Test
    void aBrokenFileIsRefused() {
        List<String> errors = errors("enabled: true\n\tbad: 1");
        assertEquals(1, errors.size());
        assertTrue(errors.getFirst().startsWith("not valid YAML"), errors.getFirst());
    }

    @Test
    void valuesOfTheWrongTypeAreReportedTogetherWithTheReadersErrors() {
        assertEquals(List.of("enabled must be true or false, not text (false)",
                        "chance must be a finite number, not NaN",
                        "worlds must be a list, not text (lobby)",
                        "crops.oats must be a number, not text (fast)",
                        "limits.daily must not be negative"),
                errors("config-version: 2\nenabled: \"false\"\nchance: .nan\nworlds: lobby\ncrops: {oats: fast}\n"
                        + "limits: {daily: -1}"));
        assertEquals(List.of("limits must be a section, not a number (3)"), errors("config-version: 2\nlimits: 3"));
    }

    @Test
    void unknownSettingsAndOldVersionsAreWarnings() throws ConfigException {
        assertEquals(List.of("config-version is missing but this plugin expects 2; see the upgrade notes in the README",
                "limit is not a known setting and is ignored"), read("limit: {daily: 3, weekly: 4}").warnings());
    }

    @Test
    void flexibleSettingsAndTextAcceptOtherTypes() throws ConfigException {
        assertEquals(List.of(), read("config-version: 2\nwait: 10s\nmessage: 404").warnings());
        assertEquals(List.of("wait.long is not a known setting and is ignored"),
                read("config-version: 2\nwait: {long: 1}").warnings());
    }

    @Test
    void aReaderThatFailsOnGoodTypesIsNotHidden() {
        assertThrows(IllegalStateException.class, () -> ConfigFile.parse("", "a: 1", ConfigFile.Examples.NONE,
                (config, warnings) -> {
                    throw new IllegalStateException("bug");
                }));
    }

    @Test
    void aBrokenFileDisablesThePluginAndSaysWhy() {
        List<String> logged = new ArrayList<>();
        List<Object> disabled = new ArrayList<>();
        Plugin plugin = FakePlugin.create(logged, disabled);

        assertNull(ConfigFile.loadOrDisable(plugin, () -> {
            throw new ConfigException(List.of("limit is wrong", "name is missing"));
        }));
        assertEquals(List.of("config.yml: limit is wrong", "config.yml: name is missing",
                "Fix config.yml and restart. Test is disabled."), logged);
        assertEquals(List.of(plugin), disabled);
    }

    @Test
    void aGoodFileOnlyLogsItsWarnings() {
        List<String> logged = new ArrayList<>();
        List<Object> disabled = new ArrayList<>();

        assertEquals(5, ConfigFile.loadOrDisable(FakePlugin.create(logged, disabled),
                () -> new ConfigFile.Loaded<>(5, List.of("limit is high"))));
        assertEquals(List.of("config.yml: limit is high"), logged);
        assertEquals(List.of(), disabled);
    }
}
