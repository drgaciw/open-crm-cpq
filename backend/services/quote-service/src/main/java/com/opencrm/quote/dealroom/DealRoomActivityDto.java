package com.opencrm.quote.dealroom;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record DealRoomActivityDto(Long id, Long quoteId, Long shareId, DealRoomActivityType type, String actor,
                                  String comment, Instant occurredAt) {

    static DealRoomActivityDto from(DealRoomActivity activity) {
        return new DealRoomActivityDto(activity.getId(), activity.getQuoteId(), activity.getShareId(),
                activity.getType(), activity.getActor(), activity.getComment(), activity.getOccurredAt());
    }
}
