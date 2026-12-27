package vn.mini.bank.account.application;

import io.micrometer.core.instrument.MeterRegistry;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mini.bank.account.AccountOpening;
import vn.mini.bank.account.domain.AccountErrorCode;
import vn.mini.bank.account.domain.AccountException;
import vn.mini.bank.account.domain.AccountOpenRepository;
import vn.mini.bank.account.domain.AccountRow;
import vn.mini.bank.account.domain.OpenRateLimiter;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.audit.AuditWriter.Event;
import vn.mini.bank.common.logging.Masking;

/**
 * Mở tài khoản (DD open-account). Thứ tự: tra key → rate limit → một transaction (khóa người dùng →
 * tra key lần 2 → đếm → tạo → ghi key → audit). Vùng nhạy cảm: giới hạn đồng thời, khóa.
 */
@Service
public class OpenAccountService implements AccountOpening {

    private static final Logger log = LoggerFactory.getLogger(OpenAccountService.class);

    /** Giá trị tối đa/thời gian lấy từ cấu hình (không hằng số rải rác). */
    public record Settings(
            int maxPerUser, int numberRetries, Duration idempotencyTtl, int lockTimeoutMs) {}

    private final AccountOpenRepository repo;
    private final OpenRateLimiter limiter;
    private final AccountNumberGenerator generator;
    private final AuditWriter audit;
    private final TransactionTemplate tx;
    private final Settings settings;
    private final Clock clock;
    private final MeterRegistry metrics;
    private final DenialAuditThrottle rateLimitAudit;

    OpenAccountService(
            AccountOpenRepository repo,
            OpenRateLimiter limiter,
            AccountNumberGenerator generator,
            AuditWriter audit,
            PlatformTransactionManager txManager,
            Settings settings,
            Clock clock,
            MeterRegistry metrics) {
        this.repo = repo;
        this.limiter = limiter;
        this.generator = generator;
        this.audit = audit;
        this.tx = new TransactionTemplate(txManager);
        this.settings = settings;
        this.clock = clock;
        this.metrics = metrics;
        this.rateLimitAudit = new DenialAuditThrottle(clock);
    }

    @Override
    public UUID openFor(UUID ownerId, String idempotencyKey) {
        return open(ownerId, idempotencyKey, null).id();
    }

    public AccountRow open(UUID userId, String key, String clientIp) {
        try {
            // Bước 3 (DD §3): replay không đếm rate limit, không kiểm giới hạn.
            var replay = tx.execute(s -> repo.findRequest(userId, key, clock.instant()));
            if (replay.isPresent()) {
                return repo.findAccount(replay.get()).orElseThrow(this::internal);
            }
            limiter.acquire(userId);
            AccountRow row = tx.execute(s -> openInTx(userId, key, clientIp));
            count("success");
            return row;
        } catch (AccountException e) {
            switch (e.code()) {
                case ACCOUNT_LIMIT_REACHED -> {
                    audit.recordIndependent(
                            new Event(
                                    "ACCOUNT_OPEN_DENIED",
                                    "DENIED",
                                    userId,
                                    null,
                                    clientIp,
                                    "LIMIT"));
                    count("limit");
                }
                case RATE_LIMITED -> {
                    // Tối đa 1 bản/phút/người dùng để việc spam không làm phình audit_log.
                    if (rateLimitAudit.tryAcquire(userId)) {
                        audit.recordIndependent(
                                new Event(
                                        "ACCOUNT_OPEN_DENIED",
                                        "DENIED",
                                        userId,
                                        null,
                                        clientIp,
                                        "RATE_LIMIT"));
                    }
                    count("rate_limited");
                }
                default -> count("error");
            }
            throw e;
        } catch (DataAccessException e) {
            if (isLockFailure(e)) {
                count("error");
                throw new AccountException(AccountErrorCode.SERVICE_UNAVAILABLE);
            }
            // Không log message/cause: có thể chứa key idempotency hoặc số tài khoản (DD §9).
            log.error("open account failed: {}", e.getClass().getSimpleName());
            count("error");
            throw internal();
        }
    }

    private AccountRow openInTx(UUID userId, String key, String clientIp) {
        repo.setLockTimeoutMs(settings.lockTimeoutMs());
        if (!repo.lockUser(userId)) {
            throw new AccountException(AccountErrorCode.UNAUTHENTICATED);
        }
        var existing = repo.findRequest(userId, key, clock.instant());
        if (existing.isPresent()) {
            return repo.findAccount(existing.get()).orElseThrow(this::internal);
        }
        if (repo.countActive(userId) >= settings.maxPerUser()) {
            throw new AccountException(AccountErrorCode.ACCOUNT_LIMIT_REACHED);
        }
        UUID id = UUID.randomUUID();
        String number = null;
        for (int i = 0; i < settings.numberRetries() && number == null; i++) {
            String candidate = generator.next();
            if (repo.insertAccount(id, userId, candidate)) {
                number = candidate;
            }
        }
        if (number == null) {
            throw internal();
        }
        repo.saveRequest(userId, key, id, clock.instant().plus(settings.idempotencyTtl()));
        audit.record(
                new Event(
                        "ACCOUNT_OPENED",
                        "SUCCESS",
                        userId,
                        null,
                        clientIp,
                        "account=" + Masking.accountNumber(number)));
        return repo.findAccount(id).orElseThrow(this::internal);
    }

    /**
     * Hết thời gian chờ khóa (55P03), deadlock (40P01), lỗi tuần tự hóa (40001). Postgres
     * lock_timeout được Spring dịch thành {@code UncategorizedSQLException} nên phải xét SQLState
     * (đã kiểm bằng test).
     */
    private static boolean isLockFailure(DataAccessException e) {
        if (e instanceof PessimisticLockingFailureException) {
            return true;
        }
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql) {
                String st = sql.getSQLState();
                return "55P03".equals(st) || "40P01".equals(st) || "40001".equals(st);
            }
        }
        return false;
    }

    private AccountException internal() {
        return new AccountException(AccountErrorCode.INTERNAL_ERROR);
    }

    private void count(String result) {
        metrics.counter("account.open", "result", result).increment();
    }
}
