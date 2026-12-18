package com.packmaster.questgen.layout;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Deterministic FTB-compatible ID allocator.
 *
 * <p>QuestGen2 derives IDs from MD5(seed + "#" + collisionCounter), then
 * clears the sign bit because FTB parses IDs as signed Java longs. This
 * preserves that behavior while making collision handling explicit.</p>
 */
public final class QuestIdAllocator {
    private final Set<String> taken;

    public QuestIdAllocator(Set<String> takenIds) {
        this.taken = Objects.requireNonNull(takenIds, "takenIds");
    }

    public String allocate(String seed) {
        Objects.requireNonNull(seed, "seed");
        for (long counter = 0; ; counter++) {
            String candidate = candidate(seed, counter);
            if (taken.add(candidate)) return candidate;
            if (counter == Long.MAX_VALUE) {
                throw new IllegalStateException("Exhausted deterministic quest ID collision counter");
            }
        }
    }

    static String candidate(String seed, long counter) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5")
                    .digest((seed + "#" + counter).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            long signedSafe = ByteBuffer.wrap(digest).getLong() & Long.MAX_VALUE;
            return String.format(Locale.ROOT, "%016X", signedSafe);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("Java runtime does not provide MD5", impossible);
        }
    }
}
