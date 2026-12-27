package vn.mini.bank.demo.application;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import vn.mini.bank.account.AccountOpening;
import vn.mini.bank.account.AccountQueries;
import vn.mini.bank.common.logging.Masking;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.iam.CustomerAccounts;
import vn.mini.bank.transfer.OpeningBalances;

/**
 * Seed khách demo (DD internal-transfer, mục seeder). Chạy lúc khởi động khi {@code
 * transfer.seeder.enabled=true}. Trống cả SĐT và mật khẩu = không seed; cấu hình sai là lỗi khởi
 * động; không có mật khẩu mặc định. Idempotent: đã seed thì không làm gì thêm, và không bao giờ có
 * khách demo thứ hai. Thông báo lỗi và log chỉ nêu SĐT/số tài khoản đã che.
 */
@Component
@ConditionalOnProperty(name = "transfer.seeder.enabled", havingValue = "true")
class DemoCustomerSeeder implements SmartInitializingSingleton {

    static final String DISPLAY_NAME = "demo0";
    private static final String OPEN_KEY = "demo-seed-opening-account";

    private static final Logger log = LoggerFactory.getLogger(DemoCustomerSeeder.class);

    private final CustomerAccounts customers;
    private final AccountQueries accounts;
    private final AccountOpening opening;
    private final OpeningBalances balances;
    private final String phone;
    private final String password;
    private final String amount;
    private final String adminPhone;

    DemoCustomerSeeder(
            CustomerAccounts customers,
            AccountQueries accounts,
            AccountOpening opening,
            OpeningBalances balances,
            @Value("${demo.seed.phone:}") String phone,
            @Value("${demo.seed.password:}") String password,
            @Value("${demo.seed.amount:100000000}") String amount,
            @Value("${iam.admin-seed.phone:}") String adminPhone) {
        this.adminPhone = adminPhone;
        this.customers = customers;
        this.accounts = accounts;
        this.opening = opening;
        this.balances = balances;
        this.phone = phone;
        this.password = password;
        this.amount = amount;
    }

    @Override
    public void afterSingletonsInstantiated() {
        boolean hasPhone = !phone.isBlank();
        boolean hasPassword = !password.isBlank();
        if (!hasPhone && !hasPassword) {
            log.warn(
                    "seeder enabled but DEMO_SEED_PHONE and DEMO_SEED_PASSWORD are empty: no demo"
                            + " customer seeded");
            return;
        }
        if (hasPhone != hasPassword) {
            throw new IllegalStateException(
                    "DEMO_SEED_PHONE and DEMO_SEED_PASSWORD must be set together or both empty");
        }
        // Kiểm trước khi ghi gì: seeder ADMIN sẽ không khởi động được nếu SĐT đã thành CUSTOMER.
        if (!adminPhone.isBlank() && customers.samePhone(phone, adminPhone)) {
            throw new IllegalStateException("DEMO_SEED_PHONE must differ from ADMIN_SEED_PHONE");
        }
        Money money = parseAmount();
        var existing = findExisting();
        var seeded = balances.firstSeededAccount();
        if (seeded.isPresent()) {
            if (existing.isEmpty()
                    || accounts.findOwned(seeded.get(), existing.get().id()).isEmpty()) {
                throw new IllegalStateException(
                        "DEMO_SEED_PHONE does not own the account that was already seeded; restore"
                                + " the original value or turn TRANSFER_SEEDER_ENABLED off");
            }
            log.info("demo customer already seeded");
            return;
        }
        // Trùng tên hiển thị chưa đủ: ai cũng tự đăng ký được "demo0" bằng SĐT này.
        if (existing.isPresent() && !customers.passwordMatches(phone, password)) {
            throw new IllegalStateException(
                    "DEMO_SEED_PASSWORD does not match the existing account at DEMO_SEED_PHONE;"
                            + " refusing to fund it");
        }
        UUID userId =
                existing.map(CustomerAccounts.Summary::id).orElseGet(this::registerDemoCustomer);
        var owned = accounts.listOwned(userId);
        if (owned.isEmpty()) {
            opening.openFor(userId, OPEN_KEY);
            owned = accounts.listOwned(userId);
        }
        String number = owned.get(0).accountNumber();
        balances.seed(number, money);
        log.info(
                "demo customer seeded: phone={} account={}",
                Masking.phone(phone),
                Masking.accountNumber(number));
    }

    private Money parseAmount() {
        try {
            return Money.parseApiVnd(amount);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("DEMO_SEED_AMOUNT must be a positive integer (VND)");
        }
    }

    /** Tài khoản sẵn có ở SĐT này chỉ được dùng nếu đúng là khách demo đang hoạt động. */
    private java.util.Optional<CustomerAccounts.Summary> findExisting() {
        java.util.Optional<CustomerAccounts.Summary> found;
        try {
            found = customers.findByPhone(phone);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("DEMO_SEED_PHONE is not valid");
        }
        found.ifPresent(u -> {
            if (!u.customer() || !u.active() || !DISPLAY_NAME.equals(u.displayName())) {
                throw new IllegalStateException(
                        "DEMO_SEED_PHONE belongs to an existing account that is not the demo"
                                + " customer; refusing to fund it");
            }
        });
        return found;
    }

    private UUID registerDemoCustomer() {
        try {
            return customers.register(phone, password, DISPLAY_NAME);
        } catch (IllegalArgumentException e) {
            // Thông điệp chỉ nêu quy tắc bị vi phạm, không chứa giá trị.
            throw new IllegalStateException("DEMO_SEED_PASSWORD: " + e.getMessage());
        }
    }
}
