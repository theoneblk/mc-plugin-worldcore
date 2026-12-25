package dev.example.worldcore.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.example.worldcore.storage.PlayerRow;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.testsupport.TestServices;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlayerNamesTest {

    private final UUID alex = UUID.randomUUID();
    private final UUID steve = UUID.randomUUID();
    private final WriteBehind writer = TestServices.writer();

    @Test
    void namesAreFoundInAnyCaseAndSavedOnlyWhenNew() {
        PlayerNames names = new PlayerNames(List.of(), writer);
        names.seen(alex, "Alex", 1);
        assertEquals(1, writer.depth());
        assertEquals(Optional.of(alex), names.id("aLEX"));
        assertEquals(Optional.of("Alex"), names.name(alex));

        PlayerNames restarted = new PlayerNames(List.of(new PlayerRow(alex, "Alex", 1)), TestServices.writer());
        assertEquals(Optional.of(alex), restarted.id("alex"));
        assertEquals(Optional.empty(), restarted.id("steve"));
    }

    @Test
    void aNameBelongsToWhoeverHadItLast() {
        PlayerNames names = new PlayerNames(List.of(new PlayerRow(alex, "Alex", 1),
                new PlayerRow(steve, "alex", 2)), writer);
        assertEquals(Optional.of(steve), names.id("Alex"));
        assertEquals(Optional.of("Alex"), names.name(alex), "still their last known name");

        names.seen(alex, "Alexa", 3);
        assertEquals(Optional.of(steve), names.id("alex"));
        assertEquals(Optional.of(alex), names.id("alexa"));

        names.seen(steve, "Steve", 4);
        assertEquals(Optional.empty(), names.id("alex"), "nobody has it now");
    }
}
