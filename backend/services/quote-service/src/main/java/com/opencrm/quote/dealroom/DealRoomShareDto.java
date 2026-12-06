package com.opencrm.quote.dealroom;

import java.time.Instant;

/** ShareToDealRoom result. {@code acceptanceToken} is returned this once and cannot be read back. */
public record DealRoomShareDto(Long shareId, Long quoteId, long quoteVersion, String acceptanceToken,
                               Instant expiresAt) {

    @Override
    public String toString() {
        return "DealRoomShareDto[shareId=" + shareId + ", quoteId=" + quoteId + ", quoteVersion=" + quoteVersion
                + ", acceptanceToken=<redacted>, expiresAt=" + expiresAt + "]";
    }
}
