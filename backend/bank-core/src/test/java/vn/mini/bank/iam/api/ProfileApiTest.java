package vn.mini.bank.iam.api;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mini.bank.iam.api.LoginTestSupport.PASSWORD;
import static vn.mini.bank.iam.api.LoginTestSupport.freshPhone;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.iam.application.AuthService;
import vn.mini.bank.iam.application.ProfileService;
import vn.mini.bank.iam.application.RegisterCommand;
import vn.mini.bank.support.AbstractContainerTest;

/**
 * P10: {@code GET /me} (TC-62, TC-115 phần me, S01). Danh tính giả lập bằng {@code Principal}; xác
 * thực thật và TC-123 (e2e có token) ở P11. Dữ liệu là giả.
 */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
class ProfileApiTest extends AbstractContainerTest {

    @Autowired AuthService auth;
    @Autowired ProfileService profile;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;
    @Autowired IamExceptionHandler handler;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = LoginTestSupport.mvc(handler, new ProfileController(profile));
    }

    private UUID register(String phone, String name) {
        auth.register(new RegisterCommand(phone, PASSWORD, name));
        return jdbc.sql("SELECT id FROM app_user WHERE phone = :p")
                .param("p", "+84" + phone.substring(1))
                .query(UUID.class)
                .single();
    }

    private MvcResult me(UUID id, String query) throws Exception {
        return mvc.perform(
                        MockMvcRequestBuilders.get("/me" + query)
                                .principal(new TestingAuthenticationToken(id.toString(), null)))
                .andReturn();
    }

    // ---- TC-62 ----

    @Test
    void returnsOnlyTheNeededFieldsAndNoHash() throws Exception {
        String phone = freshPhone();
        UUID id = register(phone, "Nguyen Van A");

        MvcResult r = me(id, "");

        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        JsonNode b = json.readTree(r.getResponse().getContentAsString());
        assertThat(b.get("id").asString()).isEqualTo(id.toString());
        assertThat(b.get("phone").asString()).isEqualTo("+84" + phone.substring(1));
        assertThat(b.get("displayName").asString()).isEqualTo("Nguyen Van A");
        assertThat(b.get("role").asString()).isEqualTo("CUSTOMER");
        assertThat(b.propertyNames())
                .containsExactlyInAnyOrder("id", "phone", "displayName", "role", "createdAt");
        assertThat(r.getResponse().getContentAsString()).doesNotContain("$2");
    }

    // ---- S01: không đọc được hồ sơ người khác ----

    @Test
    void alwaysReturnsTheCallersOwnProfileEvenWhenAnotherIdIsSent() throws Exception {
        UUID a = register(freshPhone(), "A");
        UUID b = register(freshPhone(), "B");

        MvcResult r = me(a, "?userId=" + b + "&id=" + b);

        JsonNode body = json.readTree(r.getResponse().getContentAsString());
        assertThat(body.get("id").asString()).isEqualTo(a.toString());
        assertThat(body.get("displayName").asString()).isEqualTo("A");
    }

    // ---- TC-115 (phần me) ----

    @Test
    void disabledOrMissingUserIs401() throws Exception {
        UUID id = register(freshPhone(), null);
        jdbc.sql("UPDATE app_user SET status = 'DISABLED' WHERE id = :id").param("id", id).update();

        MvcResult disabled = me(id, "");
        MvcResult missing = me(UUID.randomUUID(), "");

        assertThat(disabled.getResponse().getStatus()).isEqualTo(401);
        assertThat(missing.getResponse().getStatus()).isEqualTo(401);
        assertThat(disabled.getResponse().getContentAsString()).contains("UNAUTHENTICATED");
    }
}
