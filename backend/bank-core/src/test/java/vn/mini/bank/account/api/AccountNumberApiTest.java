package vn.mini.bank.account.api;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mini.bank.support.TestTokens.bearer;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/**
 * Review ACC-M1 (C-01): chủ tài khoản xem số đầy đủ qua endpoint riêng, có kiểm chủ, {@code
 * no-store} và audit. Qua filter chain thật. Dữ liệu giả.
 */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
@org.springframework.test.context.ActiveProfiles("test")
@AutoConfigureMockMvc
class AccountNumberApiTest extends AbstractContainerTest {

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;

    TransferFixtures fx;
    UUID owner;
    Acct account;

    @BeforeEach
    void setUp() {
        fx = new TransferFixtures(jdbc, seeder);
        owner = fx.user();
        account = fx.account(owner, 0);
    }

    private MvcResult view(String accountId, String auth) throws Exception {
        var b = MockMvcRequestBuilders.get("/accounts/{id}/number", accountId);
        if (auth != null) {
            b.header("Authorization", auth);
        }
        return mvc.perform(b).andReturn();
    }

    private long views(UUID user) {
        return fx.count(
                "SELECT count(*) FROM audit_log WHERE user_id = ? AND event_type ="
                        + " 'ACCOUNT_NUMBER_VIEW' AND result = 'SUCCESS'",
                user);
    }

    @Test
    void ownerSeesTheFullNumberWithNoStoreAndEveryViewIsAudited() throws Exception {
        var logger = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            for (String role : List.of("CUSTOMER", "ADMIN")) {
                MvcResult r = view(account.id().toString(), bearer(owner, role));
                assertThat(r.getResponse().getStatus()).isEqualTo(200);
                assertThat(r.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
                var body = json.readTree(r.getResponse().getContentAsString());
                assertThat(body.size()).isEqualTo(2);
                assertThat(body.get("accountId").asString()).isEqualTo(account.id().toString());
                assertThat(body.get("accountNumber").asString()).isEqualTo(account.number());
            }
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(views(owner)).isEqualTo(2);
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM audit_log WHERE detail LIKE ?",
                                "%" + account.number() + "%"))
                .isZero();
        assertThat(List.copyOf(appender.list))
                .noneMatch(e -> e.getFormattedMessage().contains(account.number()));
    }

    @Test
    void someoneElsesAccountAndAnUnknownIdAreTheSame404() throws Exception {
        UUID other = fx.user();
        MvcResult foreign = view(account.id().toString(), bearer(other, "CUSTOMER"));
        MvcResult unknown = view(UUID.randomUUID().toString(), bearer(other, "CUSTOMER"));
        MvcResult adminForeign = view(account.id().toString(), bearer(other, "ADMIN"));

        for (MvcResult r : List.of(foreign, unknown, adminForeign)) {
            assertThat(r.getResponse().getStatus()).isEqualTo(404);
            assertThat(r.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
            assertThat(r.getResponse().getContentAsString()).doesNotContain(account.number());
        }
        assertThat(comparable(foreign)).isEqualTo(comparable(unknown));
        assertThat(comparable(foreign)).contains("ACCOUNT_NOT_FOUND");
        assertThat(views(other)).isZero();
        // chỉ truy cập chéo chủ (tài khoản có thật) mới là sự kiện bảo mật
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM audit_log WHERE user_id = ? AND event_type ="
                                        + " 'ACCOUNT_ACCESS_DENIED' AND result = 'DENIED'",
                                other))
                .isEqualTo(2);
    }

    /** Body trừ correlationId (khác nhau theo request). */
    private String comparable(MvcResult r) throws Exception {
        var body = (ObjectNode) json.readTree(r.getResponse().getContentAsString());
        body.remove("correlationId");
        return body.toString();
    }

    @Test
    void systemAccountIsNotViewable() throws Exception {
        UUID system =
                jdbc.sql("SELECT id FROM account WHERE is_system LIMIT 1")
                        .query(UUID.class)
                        .single();
        assertThat(view(system.toString(), bearer(owner, "ADMIN")).getResponse().getStatus())
                .isEqualTo(404);
    }

    @Test
    void withoutTokenIs401() throws Exception {
        assertThat(view(account.id().toString(), null).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void malformedIdIs400AndEchoesNothing() throws Exception {
        for (String id : List.of("abc", "1' OR '1'='1", "%3Cscript%3E")) {
            MvcResult r = view(id, bearer(owner, "CUSTOMER"));
            assertThat(r.getResponse().getStatus()).isEqualTo(400);
            assertThat(r.getResponse().getContentAsString())
                    .doesNotContain("script", "OR '1'", "Exception", account.number());
        }
        assertThat(views(owner)).isZero();
    }
}
