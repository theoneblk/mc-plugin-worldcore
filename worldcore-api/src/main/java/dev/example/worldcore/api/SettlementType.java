package dev.example.worldcore.api;

/**
 * What a settlement is, whichever plugin made it. Read it with {@link WorldCore#settlementType}. A later
 * version may add types, so give a {@code switch} a default.
 */
public enum SettlementType {

    /** A place where villagers live, such as a generated village. */
    VILLAGE,

    /** A place nobody lives in, such as a generated shipwreck or outpost. */
    LANDMARK,

    /** Land that a player claimed. */
    PLAYER_CLAIM,

    /** Anything else a plugin made. */
    CUSTOM
}
