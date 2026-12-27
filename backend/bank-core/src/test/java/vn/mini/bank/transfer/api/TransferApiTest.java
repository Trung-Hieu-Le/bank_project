package vn.mini.bank.transfer.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/** T9: tầng web của chuyển khoản (Principal giả lập, xác thực thật ở P11). Dữ liệu giả. */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
class TransferApiTest extends AbstractContainerTest {

    @Autowired TransferController controller;
    @Autowired TransferExceptionHandler handler;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

    MockMvc mvc;
    TransferFixtures fx;
    UUID user;
    Acct src;
    Acct dst;

    @BeforeEach
    void setUp() {
        var validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc =
                MockMvcBuilders.standaloneSetup(controller)
                        .setControllerAdvice(handler)
                        .setValidator(validator)
                        .build();
        fx = new TransferFixtures(jdbc, seeder);
        user = fx.user();
        src = fx.account(user, 5_000_000);
        dst = fx.account(fx.user(), 0);
    }

    /** Đặt SecurityContext cho request kế tiếp (MockMvc standalone chạy cùng thread). */
    static TestingAuthenticationToken as(UUID user) {
        var t = new TestingAuthenticationToken(user.toString(), null, "ROLE_CUSTOMER");
        t.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(t);
        return t;
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    static String key() {
        return "key-" + UUID.randomUUID();
    }

    String body(Acct from, String to, String amount) {
        return "{\"sourceAccountId\":\""
                + from.id()
                + "\",\"destinationAccountNumber\":\""
                + to
                + "\",\"amount\":\""
                + amount
                + "\",\"note\":\"test\"}";
    }

    MvcResult post(UUID as, String key, String body) throws Exception {
        var req =
                MockMvcRequestBuilders.post("/transfers")
                        .principal(as(as))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body);
        if (key != null) {
            req = req.header("Idempotency-Key", key);
        }
        return mvc.perform(req).andReturn();
    }

    JsonNode json(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    @Test
    void emptyHistoryStillReturnsItemsArray() throws Exception {
        // Dùng đúng JsonMapper của ứng dụng (standalone mặc định không áp cấu hình Jackson).
        var appJson =
                MockMvcBuilders.standaloneSetup(controller)
                        .setControllerAdvice(handler)
                        .setMessageConverters(new JacksonJsonHttpMessageConverter(json))
                        .build();
        Acct empty = fx.account(user, 0);
        MvcResult r =
                appJson.perform(
                                MockMvcRequestBuilders.get(
                                                "/accounts/" + empty.id() + "/transactions")
                                        .principal(as(user)))
                        .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(r).has("items")).as("items phải luôn có").isTrue();
        assertThat(json(r).get("items").isEmpty()).isTrue();
    }

    @Test
    void transfersBetweenOwnAccounts() throws Exception {
        Acct mine = fx.account(user, 0);
        MvcResult r = post(user, key(), body(src, mine.number(), "700000"));
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(r).get("status").asString()).isEqualTo("COMPLETED");
        assertThat(fx.balance(src.id())).isEqualByComparingTo("4300000");
        assertThat(fx.balance(mine.id())).isEqualByComparingTo("700000");
    }

    @Test
    void createsThenReplays() throws Exception {
        String k = key();
        String b = body(src, dst.number(), "1500000");
        MvcResult first = post(user, k, b);
        assertThat(first.getResponse().getStatus()).isEqualTo(200);
        assertThat(first.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        JsonNode j = json(first);
        assertThat(j.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(j.get("amount").asString()).isEqualTo("1500000");
        assertThat(j.get("destinationAccountMasked").asString()).doesNotContain(dst.number());

        MvcResult again = post(user, k, b);
        assertThat(again.getResponse().getStatus()).isEqualTo(200);
        assertThat(again.getResponse().getHeader("Idempotent-Replay")).isEqualTo("true");
        assertThat(json(again).get("transferRef").asString())
                .isEqualTo(j.get("transferRef").asString());
        assertThat(fx.balance(src.id())).isEqualByComparingTo("3500000");
    }

    @Test
    void insufficientFundsReturns422WithOrderRef() throws Exception {
        MvcResult r = post(user, key(), body(src, dst.number(), "9000000"));
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        JsonNode j = json(r);
        assertThat(j.get("code").asString()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(j.get("status").asString()).isEqualTo("FAILED");
        assertThat(j.get("transferRef").asString()).isNotBlank();
    }

    @Test
    void missingOrBadKeyIs400() throws Exception {
        String b = body(src, dst.number(), "1000");
        assertThat(post(user, null, b).getResponse().getStatus()).isEqualTo(400);
        assertThat(post(user, "short", b).getResponse().getStatus()).isEqualTo(400);
        assertThat(post(user, "bad key with spaces!!", b).getResponse().getStatus()).isEqualTo(400);
        assertThat(fx.balance(src.id())).isEqualByComparingTo("5000000");
    }

    @Test
    void invalidAmountsAre400() throws Exception {
        for (String a :
                new String[] {"1500000.0", "1e6", "+1", "01", "0", "-5", "1234567890123456", ""}) {
            MvcResult r = post(user, key(), body(src, dst.number(), a));
            assertThat(r.getResponse().getStatus()).as("amount=%s", a).isEqualTo(400);
            assertThat(json(r).get("code").asString()).isEqualTo("VALIDATION_ERROR");
        }
        assertThat(fx.balance(src.id())).isEqualByComparingTo("5000000");
    }

    @Test
    void invalidDestinationFormatIs400() throws Exception {
        MvcResult r = post(user, key(), body(src, "12345", "1000"));
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void foreignSourceIs404AndMovesNothing() throws Exception {
        UUID other = fx.user();
        MvcResult r = post(other, key(), body(src, dst.number(), "1000"));
        assertThat(r.getResponse().getStatus()).isEqualTo(404);
        assertThat(fx.balance(src.id())).isEqualByComparingTo("5000000");
    }

    @Test
    void getOrderOnlyForInitiator() throws Exception {
        JsonNode j = json(post(user, key(), body(src, dst.number(), "1000")));
        String ref = j.get("transferRef").asString();
        var ok =
                mvc.perform(MockMvcRequestBuilders.get("/transfers/" + ref).principal(as(user)))
                        .andReturn();
        assertThat(ok.getResponse().getStatus()).isEqualTo(200);
        var denied =
                mvc.perform(
                                MockMvcRequestBuilders.get("/transfers/" + ref)
                                        .principal(as(fx.user())))
                        .andReturn();
        assertThat(denied.getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void historyPagesAndMasksCounterparty() throws Exception {
        for (int i = 0; i < 3; i++) {
            post(user, key(), body(src, dst.number(), "1000"));
        }
        var req =
                MockMvcRequestBuilders.get("/accounts/" + src.id() + "/transactions")
                        .param("size", "2")
                        .principal(as(user));
        MvcResult r = mvc.perform(req).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        JsonNode j = json(r);
        // 1 dòng seed (nhận từ EQUITY) + 3 lệnh = 4; trang 0 size 2 còn trang sau
        assertThat(j.get("items").size()).isEqualTo(2);
        assertThat(j.get("hasNext").asBoolean()).isTrue();
        assertThat(r.getResponse().getContentAsString()).doesNotContain(dst.number());

        var bad =
                mvc.perform(
                                MockMvcRequestBuilders.get(
                                                "/accounts/" + src.id() + "/transactions")
                                        .param("size", "101")
                                        .principal(as(user)))
                        .andReturn();
        assertThat(bad.getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void historyOfForeignAccountIs404() throws Exception {
        var r =
                mvc.perform(
                                MockMvcRequestBuilders.get(
                                                "/accounts/" + src.id() + "/transactions")
                                        .principal(as(fx.user())))
                        .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(404);
    }
}
