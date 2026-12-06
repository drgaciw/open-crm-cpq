package com.opencrm.quote.dealroom;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CaptureAcceptanceRequest(@NotBlank @Size(max = 128) String token) {

    @Override
    public String toString() {
        return "CaptureAcceptanceRequest[token=<redacted>]";
    }
}
