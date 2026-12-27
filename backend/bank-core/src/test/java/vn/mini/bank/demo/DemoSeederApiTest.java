package vn.mini.bank.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.postgresql.PostgreSQLContainer;
import vn.mini.bank.BankCoreApplication;
import vn.mini.bank.support.AbstractContainerTest;

/**
 * Seed demo: đúng một khách "demo0" với một tài khoản có tiền; chạy lại không tạo thêm; cấu hình
 * sai thì dừng khởi động; log đã che. Dùng PostgreSQL <b>riêng</b> (DB dùng chung đã có số dư mở
 * của test khác), mỗi lần chạy là một lần khởi động ứng dụng thật. Dữ liệu giả.
 */
class DemoSeederApiTest extends AbstractContainerTest {

    private static final String PHONE = "0900000555";
    private static final String PASSWORD = "Demopass99"; // guard:allow-secret (giá trị giả)

    private static PostgreSQLContainer freshDatabase() {
        var db = new PostgreSQLContainer("postgres:17");
        db.start();
        return db;
    }

    private static ConfigurableApplicationContext start(
            PostgreSQLContainer db, Map<String, String> extra) {
        var args = new ArrayList<String>();
        var props = new java.util.LinkedHashMap<String, String>();
        props.put("server.port", "0");
        props.put("spring.datasource.url", db.getJdbcUrl());
        props.put("spring.datasource.username", db.getUsername());
        props.put("spring.datasource.password", db.getPassword());
        props.put("spring.data.redis.host", redisHost());
        props.put("spring.data.redis.port", Integer.toString(redisPort()));
        props.put("iam.jwt.signing-key", TEST_SIGNING_KEY);
        props.put("iam.jwt.issuer", "bank-core-test");
        props.put("iam.jwt.audience", "bank-clients-test");
        props.put("iam.bcrypt-cost", "4");
        props.put("transfer.otp-hmac-secret", TEST_SIGNING_KEY);
        props.put("transfer.seeder.enabled", "true");
        props.putAll(extra);
        props.forEach((k, v) -> args.add("--" + k + "=" + v));
        return SpringApplication.run(BankCoreApplication.class, args.toArray(String[]::new));
    }

    private static Map<String, String> demo(String phone, String password, String amount) {
        return Map.of(
                "demo.seed.phone", phone,
                "demo.seed.password", password,
                "demo.seed.amount", amount);
    }

    private static long count(JdbcClient jdbc, String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    @Test
    void seedsExactlyOneFundedDemoCustomerAndIsIdempotentAcrossRestarts() {
        var root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        try (var db = freshDatabase()) {
            var config = demo(PHONE, PASSWORD, "100000000");
            var appender = new ListAppender<ILoggingEvent>();
            List<String> lines;
            String number;
            try (var app = start(db, config)) {
                number =
                        app.getBean(JdbcClient.class)
                                .sql("SELECT account_number FROM account WHERE NOT is_system")
                                .query(String.class)
                                .single();
            }
            try (var app = start(db, config)) {
                // Gắn sau khi Boot cấu hình lại logging; lần khởi động thứ ba để bắt log.
                appender.start();
                root.addAppender(appender);
                app.getBeansOfType(
                                org.springframework.beans.factory.SmartInitializingSingleton.class)
                        .values()
                        .forEach(
                                org.springframework.beans.factory.SmartInitializingSingleton
                                        ::afterSingletonsInstantiated);
                root.detachAppender(appender);
                lines = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();

                var jdbc = app.getBean(JdbcClient.class);
                assertThat(count(jdbc, "SELECT count(*) FROM app_user")).isEqualTo(1);
                var user =
                        jdbc.sql("SELECT phone, role, display_name FROM app_user")
                                .query()
                                .singleRow();
                assertThat(user.get("phone")).isEqualTo("+84900000555");
                assertThat(user.get("role")).isEqualTo("CUSTOMER");
                assertThat(user.get("display_name")).isEqualTo("demo0");
                assertThat(count(jdbc, "SELECT count(*) FROM account WHERE NOT is_system"))
                        .isEqualTo(1);
                assertThat(
                                jdbc.sql("SELECT balance FROM account WHERE NOT is_system")
                                        .query(BigDecimal.class)
                                        .single())
                        .isEqualByComparingTo("100000000");
                assertThat(count(jdbc, "SELECT count(*) FROM transfer")).isEqualTo(1);
            }
            assertThat(lines).isNotEmpty();
            assertThat(lines)
                    .allSatisfy(l ->
                            assertThat(l).doesNotContain(PASSWORD, PHONE, "+84900000555", number));

            // Đổi SĐT sau khi đã seed: không tạo khách thứ hai, dừng khởi động.
            assertThatThrownBy(() -> start(db, demo("0900000556", PASSWORD, "100000000")))
                    .hasStackTraceContaining("DEMO_SEED_PHONE")
                    .hasStackTraceContaining("already seeded");
        }
    }

    @Test
    void misconfigurationStopsStartupAndLeavesNoData() {
        try (var db = freshDatabase()) {
            for (var bad :
                    List.of(
                            demo(PHONE, "", "1000"),
                            demo("", PASSWORD, "1000"),
                            demo("12345", PASSWORD, "1000"),
                            demo(PHONE, "short", "1000"),
                            demo(PHONE, PASSWORD, "0"),
                            demo(PHONE, PASSWORD, "-5"),
                            demo(PHONE, PASSWORD, "1.5"),
                            demo(PHONE, PASSWORD, "abc"))) {
                assertThatThrownBy(() -> start(db, bad))
                        .as("config %s", bad.get("demo.seed.amount"))
                        .hasStackTraceContaining("DEMO_SEED_");
            }
            try (var app = start(db, demo("", "", "1000"))) {
                var jdbc = app.getBean(JdbcClient.class);
                assertThat(count(jdbc, "SELECT count(*) FROM app_user")).isZero();
                assertThat(count(jdbc, "SELECT count(*) FROM account WHERE NOT is_system"))
                        .isZero();
            }
        }
    }

    @Test
    void theAdminPhoneIsRejectedBeforeAnythingIsWritten() {
        try (var db = freshDatabase()) {
            var config = new java.util.HashMap<>(demo(PHONE, PASSWORD, "1000"));
            config.put("iam.admin-seed.phone", "+84900000555"); // cùng số, khác cách viết
            config.put("iam.admin-seed.password", PASSWORD);

            assertThatThrownBy(() -> start(db, config))
                    .hasStackTraceContaining("must differ from ADMIN_SEED_PHONE");

            try (var app = start(db, demo("", "", "1000"))) {
                var jdbc = app.getBean(JdbcClient.class);
                assertThat(count(jdbc, "SELECT count(*) FROM transfer")).isZero();
                assertThat(count(jdbc, "SELECT count(*) FROM app_user WHERE role = 'CUSTOMER'"))
                        .isZero();
            }
        }
    }

    @Test
    void aSelfRegisteredDemo0WithAnotherPasswordIsNeverFunded() {
        try (var db = freshDatabase()) {
            try (var app = start(db, demo("", "", "1000"))) {
                app.getBean(vn.mini.bank.iam.CustomerAccounts.class)
                        .register(PHONE, "Someoneelse77", "demo0"); // guard:allow-secret
            }

            assertThatThrownBy(() -> start(db, demo(PHONE, PASSWORD, "1000")))
                    .hasStackTraceContaining("DEMO_SEED_PASSWORD does not match");
        }
    }

    @Test
    void anExistingAccountThatIsNotTheDemoCustomerIsNeverFunded() {
        try (var db = freshDatabase()) {
            var admin = Map.of("iam.admin-seed.phone", PHONE, "iam.admin-seed.password", PASSWORD);
            start(db, admin).close(); // SĐT này đã là ADMIN

            assertThatThrownBy(() -> start(db, demo(PHONE, PASSWORD, "1000")))
                    .hasStackTraceContaining("DEMO_SEED_PHONE");
        }
    }
}
