package dev.example.worldcore.storage;

import java.util.UUID;

/**
 * The identity of a condition: the region it applies to, and its namespace and name.
 *
 * @param region the region id
 * @param namespace the owning namespace
 * @param name the condition name within the namespace
 */
public record ConditionId(UUID region, String namespace, String name) {
}
