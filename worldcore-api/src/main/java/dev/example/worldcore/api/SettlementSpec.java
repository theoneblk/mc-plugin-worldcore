package dev.example.worldcore.api;

import java.util.Objects;
import java.util.UUID;

/**
 * The data of a settlement to save: stored as an overlay of type
 * {@link WorldCore#SETTLEMENT}.
 *
 * @param id the settlement id, or null to create a new settlement
 * @param world the world the settlement is in
 * @param name the display name; not blank, at most 255 characters
 * @param box the area the settlement covers; it may span at most 256 chunk columns in x and in z
 * @param type what the settlement is
 * @param landowner the player whose land it is, or null
 * @throws IllegalArgumentException if the name is blank or too long, or the box spans too many chunks
 */
public record SettlementSpec(UUID id, UUID world, String name, Box box, SettlementType type, UUID landowner) {

    /** The largest name length, in characters. */
    public static final int MAX_NAME_LENGTH = 255;

    /** The most chunk columns a box may span, in x and in z. */
    public static final long MAX_CHUNKS = 256L;

    private static final int CHUNK_SIZE = 16;

    /** A settlement of type {@link SettlementType#CUSTOM} without a landowner. */
    public SettlementSpec(UUID id, UUID world, String name, Box box) {
        this(id, world, name, box, SettlementType.CUSTOM, null);
    }

    /**
     * Checks the name and the box.
     *
     * @throws NullPointerException if the world, name, box or type is null
     * @throws IllegalArgumentException if the name is blank or too long, or the box spans too many chunks
     */
    public SettlementSpec {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(box, "box");
        Objects.requireNonNull(type, "type");
        if (name.isBlank()) {
            throw new IllegalArgumentException("Settlement name must not be blank");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("Settlement name must be at most " + MAX_NAME_LENGTH
                    + " characters: " + name.length());
        }
        long chunksX = (long) Math.floorDiv(box.maxX(), CHUNK_SIZE) - Math.floorDiv(box.minX(), CHUNK_SIZE) + 1L;
        long chunksZ = (long) Math.floorDiv(box.maxZ(), CHUNK_SIZE) - Math.floorDiv(box.minZ(), CHUNK_SIZE) + 1L;
        if (chunksX > MAX_CHUNKS || chunksZ > MAX_CHUNKS) {
            throw new IllegalArgumentException("A settlement box may span at most " + MAX_CHUNKS
                    + " chunks in x and in z: " + chunksX + " by " + chunksZ);
        }
    }
}
