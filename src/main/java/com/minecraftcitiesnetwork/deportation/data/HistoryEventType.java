package com.minecraftcitiesnetwork.deportation.data;

/**
 * The kind of transition an audit row records.
 *
 * <p>Persisted by {@code name()} into {@code deportation_history.event_type VARCHAR(16)}, so the
 * constant names are part of the on-disk format: renaming one silently orphans every existing row
 * and makes reads of it fail. Add new constants, never rename or reorder the meaning of these.
 */
public enum HistoryEventType {

    /** A player who was not deported became deported. */
    DEPORT,

    /** An already-deported player's record changed (new reason, new release time, re-deport). */
    AMEND,

    /** A staff member or the console ended the deportation early. */
    UNDEPORT,

    /** The release time passed and the deportation ended by itself. */
    EXPIRE
}
