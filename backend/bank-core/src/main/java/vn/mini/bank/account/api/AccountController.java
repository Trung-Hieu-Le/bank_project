package vn.mini.bank.account.api;

import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import vn.mini.bank.account.AccountQueries;
import vn.mini.bank.account.application.AccountNumberViewService;
import vn.mini.bank.account.application.OpenAccountService;
import vn.mini.bank.account.domain.AccountErrorCode;
import vn.mini.bank.account.domain.AccountException;
import vn.mini.bank.common.logging.Masking;

/**
 * Tài khoản của chính người gọi. Danh tính lấy từ {@code Principal}. Số tài khoản được che, trừ
 * endpoint xem số đầy đủ dành cho chủ (DD open-account API-03, có audit).
 */
@RestController
class AccountController {

    record AccountResponse(
            UUID accountId,
            String accountNumberMasked,
            String currency,
            String balance,
            String status) {}

    record AccountNumberResponse(UUID accountId, String accountNumber) {

        @Override
        public String toString() {
            return "AccountNumberResponse[accountId=" + accountId + "]";
        }
    }

    private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9_-]{16,64}$");

    private final AccountQueries accounts;
    private final OpenAccountService opener;

    private final AccountNumberViewService numbers;

    AccountController(
            AccountQueries accounts, OpenAccountService opener, AccountNumberViewService numbers) {
        this.accounts = accounts;
        this.opener = opener;
        this.numbers = numbers;
    }

    /** API-01 (DD open-account): chủ = {@code sub} của token; body bị bỏ qua hoàn toàn. */
    @PostMapping("/accounts")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public ResponseEntity<AccountResponse> open(
            Principal principal,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            HttpServletRequest http) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new AccountException(AccountErrorCode.IDEMPOTENCY_KEY_INVALID);
        }
        var a = opener.open(UUID.fromString(principal.getName()), key, http.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.CREATED)
                .header("Cache-Control", "no-store")
                .body(
                        new AccountResponse(
                                a.id(),
                                Masking.accountNumber(a.accountNumber()),
                                a.currency(),
                                vn.mini.bank.common.money.Money.of(
                                                a.balance().toPlainString(), a.currency())
                                        .toApiString(),
                                a.status()));
    }

    /** API-03 (DD open-account): chỉ chủ; người khác và id lạ đều 404. */
    @GetMapping("/accounts/{accountId}/number")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public ResponseEntity<AccountNumberResponse> number(
            Principal principal, @PathVariable UUID accountId, HttpServletRequest http) {
        String number =
                numbers.view(accountId, UUID.fromString(principal.getName()), http.getRemoteAddr());
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .body(new AccountNumberResponse(accountId, number));
    }

    @GetMapping("/accounts")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public ResponseEntity<List<AccountResponse>> list(Principal principal) {
        var body =
                accounts.listOwned(UUID.fromString(principal.getName())).stream()
                        .map(a ->
                                new AccountResponse(
                                        a.id(),
                                        Masking.accountNumber(a.accountNumber()),
                                        a.currency(),
                                        a.balance().toApiString(),
                                        a.status()))
                        .toList();
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(body);
    }
}
