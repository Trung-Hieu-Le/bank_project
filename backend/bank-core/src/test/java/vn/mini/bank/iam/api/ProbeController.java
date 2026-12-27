package vn.mini.bank.iam.api;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoint chỉ có trong test để kiểm phân quyền theo vai trò (TC-71) và lỗi không lường trước
 * (TC-102), vì {@code iam} chưa có endpoint ADMIN thật. Không nằm trong code chạy thật.
 */
@RestController
class ProbeController {

    @GetMapping("/test/admin")
    @PreAuthorize("hasRole('ADMIN')")
    public String adminOnly() {
        return "ok";
    }

    @GetMapping("/test/boom")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public String boom() {
        throw new IllegalStateException("secret-internal-detail jdbc:postgresql://db/prod");
    }
}
