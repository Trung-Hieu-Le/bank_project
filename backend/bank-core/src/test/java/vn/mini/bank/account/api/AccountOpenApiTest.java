package vn.mini.bank.account.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/** Tầng web của mở tài khoản (Principal giả lập; xác thực/vai trò thật nằm ở test bảo mật). */
@SpringBootTest(properties = {"iam.bcrypt-cost=4", "account.open-rate-limit-per-hour=100000"})
class AccountOpenApiTest extends AbstractContainerTest {

    @Autowired AccountController controller;
    @Autowired AccountExceptionHandler handler;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;

    private MockMvc mvc() {
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(handler).build();
    }

    private static TestingAuthenticationToken as(UUID user) {
        var t = new TestingAuthenticationToken(user.toString(), null, "ROLE_CUSTOMER");
        t.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(t);
        return t;
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void missingOrMalformedKeyIs400() throws Exception {
        var tok = as(new TransferFixtures(jdbc, seeder).user());
        mvc().perform(MockMvcRequestBuilders.post("/accounts").principal(tok))
                .andExpect(r ->
                        assertThat(r.getResponse().getContentAsString())
                                .contains("IDEMPOTENCY_KEY_INVALID"));
        var res =
                mvc().perform(
                                MockMvcRequestBuilders.post("/accounts")
                                        .principal(tok)
                                        .header("Idempotency-Key", "short"))
                        .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void opensWithMaskedNumberAndIgnoresBody() throws Exception {
        UUID user = new TransferFixtures(jdbc, seeder).user();
        var tok = as(user);
        UUID other = UUID.randomUUID();
        var res =
                mvc().perform(
                                MockMvcRequestBuilders.post("/accounts")
                                        .principal(tok)
                                        .header("Idempotency-Key", "key-" + UUID.randomUUID())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"ownerId\":\""
                                                        + other
                                                        + "\",\"balance\":\"999\"}"))
                        .andReturn();
        String body = res.getResponse().getContentAsString();
        assertThat(res.getResponse().getStatus()).isEqualTo(201);
        assertThat(body).contains("\"balance\":\"0\"").contains("\"accountNumberMasked\":\"****");
        long mine =
                jdbc.sql("SELECT count(*) FROM account WHERE owner_user_id = :u")
                        .param("u", user)
                        .query(Long.class)
                        .single();
        assertThat(mine).isEqualTo(1);
    }
}
