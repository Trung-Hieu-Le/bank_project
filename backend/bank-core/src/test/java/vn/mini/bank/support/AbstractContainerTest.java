package vn.mini.bank.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Cơ sở cho integration test: một PostgreSQL và một Redis dùng chung cả lần chạy test (khởi động
 * một lần). Mật khẩu do Testcontainers sinh cho container tạm.
 */
public abstract class AbstractContainerTest {

    protected static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:17")
                    // Mỗi Spring context được cache giữ một pool riêng; mặc định 100 kết nối không
                    // đủ.
                    .withCommand("postgres", "-c", "max_connections=400");

    protected static final GenericContainer<?> REDIS =
            new GenericContainer<>("redis:7").withExposedPorts(6379);

    protected static final String TEST_SIGNING_KEY = randomKey();

    private static String randomKey() {
        byte[] b = new byte[48];
        new java.security.SecureRandom().nextBytes(b);
        return java.util.Base64.getEncoder().encodeToString(b);
    }

    static {
        POSTGRES.start();
        REDIS.start();
    }

    public static String redisHost() {
        return REDIS.getHost();
    }

    public static int redisPort() {
        return REDIS.getMappedPort(6379);
    }

    @DynamicPropertySource
    static void containerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        // Cấu hình bắt buộc của iam (DD §8). Khóa sinh ngẫu nhiên mỗi lần chạy, không có giá trị
        // thật.
        registry.add("iam.jwt.signing-key", () -> TEST_SIGNING_KEY);
        registry.add("iam.jwt.issuer", () -> "bank-core-test");
        registry.add("iam.jwt.audience", () -> "bank-clients-test");
        registry.add("transfer.otp-hmac-secret", () -> TEST_SIGNING_KEY);
    }
}
