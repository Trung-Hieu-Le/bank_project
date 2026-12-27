package vn.mini.bank.transfer.api;

import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import vn.mini.bank.transfer.application.TransferQueryService;

/** API-05: tra cứu lệnh theo mã tham chiếu, chỉ {@code ADMIN}; mỗi lần gọi có audit. */
@RestController
class AdminTransferController {

    private final TransferQueryService queries;

    AdminTransferController(TransferQueryService queries) {
        this.queries = queries;
    }

    @GetMapping("/admin/transfers/{ref}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<TransferResponse> get(
            Principal principal, @PathVariable UUID ref, HttpServletRequest http) {
        var view =
                queries.adminGet(ref, UUID.fromString(principal.getName()), http.getRemoteAddr());
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .body(TransferResponse.from(view));
    }
}
