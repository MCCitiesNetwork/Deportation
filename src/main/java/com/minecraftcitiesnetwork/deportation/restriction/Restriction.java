package com.minecraftcitiesnetwork.deportation.restriction;

import com.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** What a deported player can be kept from doing: one switch under {@code restrictions:} in {@code config.yml}. */
public enum Restriction {

    /** Not told to the player, because being hurt is nothing they did. */
    DAMAGE_IMMUNITY("damage-immunity", null),
    BLOCK_BREAK("block-break", MessageKeys.CANNOT_BREAK_BLOCKS),
    BLOCK_PLACE("block-place", MessageKeys.CANNOT_PLACE_BLOCKS),
    INTERACT("interact", MessageKeys.CANNOT_INTERACT),
    INVENTORY("inventory", MessageKeys.CANNOT_USE_INVENTORY),
    ITEM_PICKUP("item-pickup", MessageKeys.CANNOT_PICKUP_ITEMS),
    ITEM_DROP("item-drop", MessageKeys.CANNOT_DROP_ITEMS),
    CHAT("chat", MessageKeys.CANNOT_CHAT),
    COMMANDS("commands", MessageKeys.CANNOT_USE_COMMANDS),
    SIGN_EDITING("sign-editing", MessageKeys.CANNOT_EDIT_SIGNS),
    BOOK_EDITING("book-editing", MessageKeys.CANNOT_EDIT_BOOKS);

    private final String key;
    private final @Nullable String denialMessageKey;

    Restriction(@NotNull String key, @Nullable String denialMessageKey) {
        this.key = key;
        this.denialMessageKey = denialMessageKey;
    }

    /** The switch's name in {@code config.yml}. */
    public @NotNull String key() {
        return this.key;
    }

    /** What the player is told, or {@code null} for nothing. */
    public @Nullable String denialMessageKey() {
        return this.denialMessageKey;
    }
}
