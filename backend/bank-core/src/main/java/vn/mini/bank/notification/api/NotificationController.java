package vn.mini.bank.notification.api;

import java.security.Principal;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mini.bank.common.error.ErrorResponse;
import vn.mini.bank.notification.application.NotificationQueryService;

/** API-01..03. Danh tính lấy từ {@code Principal} (= {@code sub}); không nhận userId từ client. */
@RestController
class NotificationController {

    static final int MAX_PAGE_SIZE = 100;
    static final int MAX_PAGE = 100_000;

    private static final Pattern UUID_FORMAT =
            Pattern.compile(
                    "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private final NotificationQueryService notifications;

    NotificationController(NotificationQueryService notifications) {
        this.notifications = notifications;
    }

    @GetMapping("/notifications")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public ResponseEntity<?> list(
            Principal principal,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || page > MAX_PAGE || size < 1 || size > MAX_PAGE_SIZE) {
            return validationError(page < 0 || page > MAX_PAGE ? "page" : "size", "OUT_OF_RANGE");
        }
        var p = notifications.list(userId(principal), page, size);
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .body(
                        new NotificationPageResponse(
                                p.items().stream().map(NotificationResponse::from).toList(),
                                p.page(),
                                p.size(),
                                p.hasNext(),
                                p.unreadCount()));
    }

    @PostMapping("/notifications/{id}/read")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public ResponseEntity<?> read(Principal principal, @PathVariable String id) {
        if (!UUID_FORMAT.matcher(id).matches()) {
            return validationError("id", "PATTERN");
        }
        notifications.markRead(userId(principal), UUID.fromString(id));
        return noContent();
    }

    @PostMapping("/notifications/read-all")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public ResponseEntity<?> readAll(Principal principal) {
        notifications.markAllRead(userId(principal));
        return noContent();
    }

    private static UUID userId(Principal principal) {
        return UUID.fromString(principal.getName());
    }

    private static ResponseEntity<Void> noContent() {
        return ResponseEntity.noContent().header("Cache-Control", "no-store").build();
    }

    private static ResponseEntity<ErrorResponse> validationError(String field, String rule) {
        return ResponseEntity.badRequest()
                .body(
                        ErrorResponse.withDetails(
                                "VALIDATION_ERROR",
                                "Dữ liệu không hợp lệ",
                                List.of(new ErrorResponse.Detail(field, rule))));
    }
}
