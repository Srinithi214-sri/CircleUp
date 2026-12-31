package com.example.dto;

import java.util.List;
import java.util.UUID;

public record RSVPListResponse(UUID eventId, List<RSVPResponse> yes, List<RSVPResponse> no,
                               List<RSVPResponse> maybe, RSVPSummaryResponse summary) {
}
