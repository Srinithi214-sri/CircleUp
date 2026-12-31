package com.example.chat.receipt;

import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.example.chat.security.CurrentUserProvider;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

@RestController
public class ReadReceiptController {
    private final ReadReceiptService readReceiptService;
    private final CurrentUserProvider currentUserProvider;

    public record ReadReceiptRequest(@NotNull @Positive Long lastReadMessageId) {
    }

    public record DeliveredReceiptRequest(@NotNull @Positive Long lastDeliveredMessageId) {
    }

    public ReadReceiptController(ReadReceiptService readReceiptService,
                                 CurrentUserProvider currentUserProvider) {
        this.readReceiptService = readReceiptService;
        this.currentUserProvider = currentUserProvider;
    }

    @PutMapping("/groups/{groupId}/read")
    public ReadStateResponse markRead(@PathVariable UUID groupId,
                                      @Valid @RequestBody ReadReceiptRequest request) {
        return readReceiptService.markRead(groupId, request.lastReadMessageId(), currentUserProvider.currentUser());
    }

    @PutMapping("/groups/{groupId}/delivered")
    public ReadStateResponse markDelivered(@PathVariable UUID groupId,
                                           @Valid @RequestBody DeliveredReceiptRequest request) {
        return readReceiptService.markDelivered(
                groupId, request.lastDeliveredMessageId(), currentUserProvider.currentUser());
    }

    @GetMapping("/groups/{groupId}/read")
    public List<ReadStateResponse> getReceipts(@PathVariable UUID groupId) {
        return readReceiptService.getGroupReceipts(groupId, currentUserProvider.currentUser());
    }
}
