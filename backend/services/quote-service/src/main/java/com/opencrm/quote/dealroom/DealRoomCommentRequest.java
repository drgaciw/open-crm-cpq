package com.opencrm.quote.dealroom;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record DealRoomCommentRequest(@NotBlank @Size(max = 2000) String comment) {
}
