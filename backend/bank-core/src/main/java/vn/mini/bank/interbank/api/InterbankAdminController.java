package vn.mini.bank.interbank.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mini.bank.common.error.ErrorResponse;
import vn.mini.bank.common.logging.Masking;
import vn.mini.bank.interbank.application.AdminInterbankQueries;
import vn.mini.bank.interbank.application.AdminReconciliationQueries;
import vn.mini.bank.interbank.domain.AdminTransferView;
import vn.mini.bank.interbank.domain.ReconciliationItem;
import vn.mini.bank.interbank.infra.InterbankEnabled;

/** Tra cứu lệnh liên ngân hàng, chỉ {@code ADMIN}, chỉ đọc (DD §2). */
@RestController
@InterbankEnabled
class InterbankAdminController {

    /** Số tài khoản luôn che. */
    record AdminTransferResponse(
            UUID transferRef,
            String direction,
            String status,
            String errorCode,
            String bankCode,
            String accountNumber,
            String accountName,
            String amount,
            String note,
            String partnerTxnId,
            boolean manualReview,
            int queryAttempts,
            Instant createdAt,
            Instant completedAt) {

        static AdminTransferResponse from(AdminTransferView t) {
            return new AdminTransferResponse(
                    t.id(),
                    t.direction(),
                    t.status(),
                    t.errorCode(),
                    t.bankCode(),
                    Masking.accountNumber(t.externalAccount()),
                    t.externalName(),
                    t.amount().toApiString(),
                    t.note(),
                    t.partnerTxnId(),
                    t.manualReview(),
                    t.queryAttempts(),
                    t.createdAt(),
                    t.completedAt());
        }
    }

    record ItemResponse(String type, UUID transferRef, String detail, Instant foundAt) {

        static ItemResponse from(ReconciliationItem i) {
            return new ItemResponse(i.type().name(), i.transferRef(), i.detail(), i.foundAt());
        }
    }

    record ReconciliationResponse(
            @JsonInclude(JsonInclude.Include.ALWAYS) List<ItemResponse> items,
            int page,
            int size,
            boolean hasNext) {}

    static final int MAX_PAGE_SIZE = 100;
    static final int MAX_PAGE = 100_000;

    private final AdminInterbankQueries queries;
    private final AdminReconciliationQueries reconciliation;

    InterbankAdminController(
            AdminInterbankQueries queries, AdminReconciliationQueries reconciliation) {
        this.queries = queries;
        this.reconciliation = reconciliation;
    }

    /** Chỉ các điểm lệch còn mở, mới nhất trước. */
    @GetMapping("/admin/interbank/reconciliation")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> reconciliation(
            Principal principal,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletRequest http) {
        if (page < 0 || page > MAX_PAGE || size < 1 || size > MAX_PAGE_SIZE) {
            String field = page < 0 || page > MAX_PAGE ? "page" : "size";
            return ResponseEntity.badRequest()
                    .body(
                            ErrorResponse.withDetails(
                                    "VALIDATION_ERROR",
                                    "Dữ liệu không hợp lệ",
                                    List.of(new ErrorResponse.Detail(field, "OUT_OF_RANGE"))));
        }
        var found =
                reconciliation.list(
                        page, size, UUID.fromString(principal.getName()), http.getRemoteAddr());
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .body(
                        new ReconciliationResponse(
                                found.items().stream().map(ItemResponse::from).toList(),
                                page,
                                size,
                                found.hasNext()));
    }

    @GetMapping("/admin/interbank/transfers/{ref}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<AdminTransferResponse> get(
            Principal principal, @PathVariable UUID ref, HttpServletRequest http) {
        var view = queries.get(ref, UUID.fromString(principal.getName()), http.getRemoteAddr());
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .body(AdminTransferResponse.from(view));
    }
}
