package dev.example.worldcore.storage;

import java.util.UUID;

/**
 * The identity of a property: the world or region it is set on, and its namespace and name.
 *
 * @param target the world id or region id
 * @param namespace the owning namespace
 * @param name the property name within the namespace
 */
public record PropertyId(UUID target, String namespace, String name) {
}
