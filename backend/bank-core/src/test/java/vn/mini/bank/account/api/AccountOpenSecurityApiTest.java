package vn.mini.bank.account.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import vn.mini.bank.account.domain.AccountErrorCode;
import vn.mini.bank.account.domain.AccountException;
import vn.mini.bank.account.domain.OpenRateLimiter;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/**
 * Review M2: qua {@code SecurityFilterChain} thật (401/403), Redis lỗi → 503, và log không chứa số
 * tài khoản đầy đủ. Token do test tự ký bằng khóa ngẫu nhiên của test.
 */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
@org.springframework.test.context.ActiveProfiles("test")
@AutoConfigureMockMvc
class AccountOpenSecurityApiTest extends AbstractContainerTest {

    @Autowired MockMvc mvc;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;
    @MockitoBean OpenRateLimiter limiter;

    private static String bearer(UUID sub, String role) {
        Instant now = Instant.now();
        Map<String, Object> c = new HashMap<>();
        c.put("iss", "bank-core-test");
        c.put("aud", List.of("bank-clients-test"));
        c.put("sub", sub.toString());
        c.put("role", role);
        c.put("jti", UUID.randomUUID().toString());
        c.put("iat", now);
        c.put("exp", now.plus(Duration.ofMinutes(15)));
        var set = JwtClaimsSet.builder().claims(m -> m.putAll(c)).build();
        var key = new SecretKeySpec(Base64.getDecoder().decode(TEST_SIGNING_KEY), "HmacSHA256");
        return "Bearer "
                + new NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableSecret<>(key))
                        .encode(
                                JwtEncoderParameters.from(
                                        JwsHeader.with(MacAlgorithm.HS256).build(), set))
                        .getTokenValue();
    }

    private MvcResult post(String auth) throws Exception {
        var b =
                MockMvcRequestBuilders.post("/accounts")
                        .header("Idempotency-Key", "key-" + UUID.randomUUID());
        if (auth != null) {
            b.header("Authorization", auth);
        }
        return mvc.perform(b).andReturn();
    }

    @Test
    void withoutTokenIs401() throws Exception {
        assertThat(post(null).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void adminGets201AndOwnsTheAccount() throws Exception {
        UUID admin = new TransferFixtures(jdbc, seeder).user();
        assertThat(post(bearer(admin, "ADMIN")).getResponse().getStatus()).isEqualTo(201);
        long n =
                jdbc.sql("SELECT count(*) FROM account WHERE owner_user_id = :u")
                        .param("u", admin)
                        .query(Long.class)
                        .single();
        assertThat(n).isEqualTo(1);
        long audited =
                jdbc.sql(
                                "SELECT count(*) FROM audit_log WHERE user_id = :u AND event_type ="
                                        + " 'ACCOUNT_OPENED'")
                        .param("u", admin)
                        .query(Long.class)
                        .single();
        assertThat(audited).isEqualTo(1);
    }

    @Test
    void customerGets201AndLogsNeverContainFullNumber() throws Exception {
        UUID user = new TransferFixtures(jdbc, seeder).user();
        var logger = (Logger) LoggerFactory.getLogger("vn.mini.bank");
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            MvcResult r = post(bearer(user, "CUSTOMER"));
            assertThat(r.getResponse().getStatus()).isEqualTo(201);
            String number =
                    jdbc.sql("SELECT account_number FROM account WHERE owner_user_id = :u")
                            .param("u", user)
                            .query(String.class)
                            .single();
            assertThat(r.getResponse().getContentAsString()).doesNotContain(number);
            assertThat(appender.list).noneMatch(e -> e.getFormattedMessage().contains(number));
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void redisDownIs503() throws Exception {
        UUID user = new TransferFixtures(jdbc, seeder).user();
        doThrow(new AccountException(AccountErrorCode.SERVICE_UNAVAILABLE))
                .when(limiter)
                .acquire(user);
        try {
            MvcResult r = post(bearer(user, "CUSTOMER"));
            assertThat(r.getResponse().getStatus()).isEqualTo(503);
            assertThat(r.getResponse().getContentAsString()).contains("SERVICE_UNAVAILABLE");
        } finally {
            reset(limiter);
        }
    }
}
