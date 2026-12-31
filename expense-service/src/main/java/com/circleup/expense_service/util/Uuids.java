package com.circleup.expense_service.util;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Group and user IDs are UUIDs in the canonical 8-4-4-4-12 form. Records whose group ID is not
 * a UUID (e.g. "group101") predate the group-service integration; they are "legacy" records.
 */
public final class Uuids {

    /** Canonical UUID, either case. For use in {@code @Pattern}. */
    public static final String PATTERN =
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$";

    public static final String MESSAGE = "must be a valid UUID";

    private Uuids() {
    }

    public static boolean isUuid(String value) {
        return value != null && value.matches(PATTERN);
    }

    /** The UUID, if the value is one in canonical form. */
    public static Optional<UUID> parse(String value) {
        return isUuid(value) ? Optional.of(UUID.fromString(value)) : Optional.empty();
    }

    /**
     * The canonical lower-case form, which is what this service stores, so the same ID always
     * compares equal however the client cased it.
     *
     * @throws IllegalArgumentException if the value is not a UUID
     */
    public static String normalize(String value) {
        if (!isUuid(value)) {
            throw new IllegalArgumentException("Invalid UUID");
        }
        return value.toLowerCase(Locale.ROOT);
    }

    /** A record is legacy when its group ID is not a UUID. */
    public static boolean isLegacyGroupId(String groupId) {
        return !isUuid(groupId);
    }
}
