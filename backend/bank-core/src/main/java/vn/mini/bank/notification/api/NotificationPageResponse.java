package vn.mini.bank.notification.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

record NotificationPageResponse(
        @JsonInclude(JsonInclude.Include.ALWAYS) List<NotificationResponse> items,
        int page,
        int size,
        boolean hasNext,
        long unreadCount) {}
