package dev.example.worldcore.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import dev.example.worldcore.api.Commands;
import dev.example.worldcore.api.ConfigException;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;

class CommandsTest {

    private static List<String> reload(Commands.Reload reload) {
        List<String> lines = new ArrayList<>();
        CommandSender sender = mock(CommandSender.class);
        doAnswer(call -> lines.add(((TextComponent) call.getArgument(0)).content()))
                .when(sender).sendMessage(any(Component.class));
        Commands.reload(sender, reload);
        return lines;
    }

    @Test
    void aReloadSaysHowItWent() {
        assertEquals(List.of("Configuration reloaded."), reload(List::of));
        assertEquals(List.of("Configuration reloaded, with warnings:", " - typo is not a known setting"),
                reload(() -> List.of("typo is not a known setting")));
        assertEquals(List.of("Reload failed; keeping the previous configuration:", " - limit must be a number"),
                reload(() -> {
                    throw new ConfigException(List.of("limit must be a number"));
                }));
    }

    @Test
    void completionIgnoresCaseAndKeepsTheOrder() {
        assertEquals(List.of("Reload", "region"), Commands.complete(List.of("Reload", "list", "region"), "RE"));
    }
}
