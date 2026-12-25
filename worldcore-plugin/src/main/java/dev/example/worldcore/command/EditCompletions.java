package dev.example.worldcore.command;

import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.service.WorldCoreService;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/** Tab completion for the administrator edits. A name with spaces is offered in quotes, one word at a time. */
final class EditCompletions {

    /** The words that are complete before the one being typed, and the words of the one being typed. */
    private record Typed(List<String> done, List<String> open) {
    }

    private final WorldCoreService service;

    EditCompletions(WorldCoreService service) {
        this.service = service;
    }

    /** Completes the words after {@code region}, of which the first is rename, retype, tag or merge. */
    List<String> region(String[] words, Collection<World> worlds) {
        Typed typed = split(Arrays.copyOfRange(words, 1, words.length));
        String edit = words[0].toLowerCase(Locale.ROOT);
        int position = typed.done().size();
        if (position == 0 || position == 1 && edit.equals("merge")) {
            // Overlays can be renamed and tagged; retype and merge are for base regions only.
            boolean overlays = edit.equals("rename") || edit.equals("tag");
            return names(typed.open(), worlds, true, overlays, overlay -> true);
        }
        return position == 1 && edit.equals("tag") ? next(List.of("add", "remove"), typed.open()) : List.of();
    }

    /** Completes the words after {@code overlay}. */
    List<String> overlay(String[] words, Collection<World> worlds) {
        if (words.length == 1) {
            return next(List.of("create", "delete"), List.of(words[0]));
        }
        Typed typed = split(Arrays.copyOfRange(words, 1, words.length));
        return words[0].equalsIgnoreCase("delete") && typed.done().isEmpty()
                ? names(typed.open(), worlds, false, true, overlay -> !isSettlement(overlay)) : List.of();
    }

    /** Completes the words after {@code settlement}. */
    List<String> settlement(String[] words, Collection<World> worlds) {
        if (words.length == 1) {
            return next(List.of("create", "delete", "list", "rename", "resize"), List.of(words[0]));
        }
        Typed typed = split(Arrays.copyOfRange(words, 1, words.length));
        return List.of("delete", "rename", "resize").contains(words[0].toLowerCase(Locale.ROOT))
                && typed.done().isEmpty()
                ? names(typed.open(), worlds, false, true, EditCompletions::isSettlement) : List.of();
    }

    private static boolean isSettlement(Region overlay) {
        return WorldCore.SETTLEMENT.equals(overlay.type());
    }

    private List<String> names(List<String> open, Collection<World> worlds, boolean bases, boolean overlays,
                               Predicate<Region> overlayFilter) {
        List<String> names = new ArrayList<>();
        for (World world : worlds) {
            if (bases) {
                service.baseRegions(world.getUID()).forEach(region -> names.add(quoted(region.name())));
            }
            if (overlays) {
                service.overlaysOf(world.getUID()).stream().filter(overlayFilter)
                        .forEach(region -> names.add(quoted(region.name())));
            }
        }
        return next(names, open);
    }

    private static String quoted(String name) {
        return name.contains(" ") ? '"' + name + '"' : name;
    }

    /** Offers the next word of every option that starts with the words already typed. */
    private static List<String> next(Collection<String> options, List<String> open) {
        int prior = open.size() - 1;
        String current = open.get(prior);
        Set<String> found = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String option : options) {
            String[] words = option.split(" ");
            if (words.length <= prior) {
                continue;
            }
            boolean matches = true;
            for (int i = 0; i < prior; i++) {
                matches &= words[i].equalsIgnoreCase(open.get(i));
            }
            String word = words[prior];
            // The opening quote is optional while typing the first word.
            String wanted = prior == 0 && word.startsWith("\"") && !current.startsWith("\"")
                    ? '"' + current : current;
            if (matches && word.regionMatches(true, 0, wanted, 0, wanted.length())) {
                found.add(word);
            }
        }
        return new ArrayList<>(found);
    }

    private static Typed split(String[] words) {
        List<String> done = new ArrayList<>();
        List<String> open = new ArrayList<>();
        for (int i = 0; i < words.length; i++) {
            open.add(words[i]);
            boolean last = i == words.length - 1;
            boolean inQuotes = open.get(0).startsWith("\"")
                    && !(words[i].endsWith("\"") && (open.size() > 1 || words[i].length() > 1));
            if (!last && !inQuotes) {
                done.add(String.join(" ", open));
                open.clear();
            }
        }
        return new Typed(done, open);
    }
}
