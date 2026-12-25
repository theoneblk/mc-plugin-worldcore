package dev.example.worldcore.storage;

import java.util.UUID;

/** @param since when the player was first seen with this name, in epoch milliseconds */
public record PlayerRow(UUID id, String name, long since) {
}
