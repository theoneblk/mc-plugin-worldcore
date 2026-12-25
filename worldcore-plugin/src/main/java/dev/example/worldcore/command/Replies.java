package dev.example.worldcore.command;

import dev.example.worldcore.api.Commands;
import dev.example.worldcore.service.WorldCoreService;
import org.bukkit.command.CommandSender;

import java.util.concurrent.Executor;

/** Sends the replies of the administrator commands, and only after a change is saved. */
final class Replies {

    /** What a sender is told when a change is active but its save failed. */
    static final String NOT_SAVED = "The change is active but not saved yet. See /wc status.";

    private Replies() {
    }

    /**
     * Waits for the save of every change made so far, then tells the sender on the main thread whether it worked.
     *
     * @param service the service that saves
     * @param mainThread runs the reply on the main thread
     * @param sender the sender
     * @param done the message if the save worked
     */
    static void afterSave(WorldCoreService service, Executor mainThread, CommandSender sender, String done) {
        service.save().whenComplete((ignored, failure) -> mainThread.execute(() -> {
            if (failure == null) {
                Commands.success(sender, done);
            } else {
                Commands.error(sender, NOT_SAVED);
            }
        }));
    }
}
