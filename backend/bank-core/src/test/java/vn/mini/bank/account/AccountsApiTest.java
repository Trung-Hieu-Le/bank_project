package vn.mini.bank.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/** API-06 qua SecurityFilterChain thật: chỉ tài khoản của mình, số che, 401 khi thiếu/sai token. */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
@org.springframework.test.context.ActiveProfiles("test")
@AutoConfigureMockMvc
class AccountsApiTest extends AbstractContainerTest {

    @Autowired MockMvc mvc;
    @Autowired AccountQueries queries;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

    TransferFixtures fx;

    @BeforeEach
    void setUp() {
        fx = new TransferFixtures(jdbc, seeder);
    }

    private String bearer(UUID sub, String role) {
        Instant now = Instant.now();
        var set =
                JwtClaimsSet.builder()
                        .claims(m -> {
                            m.put("iss", "bank-core-test");
                            m.put("aud", List.of("bank-clients-test"));
                            m.put("sub", sub.toString());
                            m.put("role", role);
                            m.put("jti", UUID.randomUUID().toString());
                            m.put("iat", now);
                            m.put("exp", now.plus(Duration.ofMinutes(15)));
                        })
                        .build();
        var key = new SecretKeySpec(Base64.getDecoder().decode(TEST_SIGNING_KEY), "HmacSHA256");
        return "Bearer "
                + new NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableSecret<>(key))
                        .encode(
                                JwtEncoderParameters.from(
                                        JwsHeader.with(MacAlgorithm.HS256).build(), set))
                        .getTokenValue();
    }

    private MvcResult call(String auth) throws Exception {
        var b = MockMvcRequestBuilders.get("/accounts");
        if (auth != null) {
            b.header("Authorization", auth);
        }
        return mvc.perform(b).andReturn();
    }

    private JsonNode get(UUID user) throws Exception {
        var res = call(bearer(user, "CUSTOMER")).getResponse();
        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(res.getHeader("Cache-Control")).contains("no-store");
        return json.readTree(res.getContentAsString());
    }

    @Test
    void rejectsMissingOrInvalidToken() throws Exception {
        assertThat(call(null).getResponse().getStatus()).isEqualTo(401);
        assertThat(call("Bearer garbage").getResponse().getStatus()).isEqualTo(401);
        assertThat(call(bearer(UUID.randomUUID(), "HACKER")).getResponse().getStatus())
                .isEqualTo(401);
    }

    @Test
    void returnsOnlyOwnAccountsMaskedWithBalance() throws Exception {
        UUID me = fx.user();
        var mine = fx.account(me, 2_000_000);
        fx.account(fx.user(), 9_000_000); // của người khác

        JsonNode body = get(me);

        assertThat(body.size()).isEqualTo(1);
        JsonNode a = body.get(0);
        assertThat(a.get("accountId").asString()).isEqualTo(mine.id().toString());
        assertThat(a.get("balance").asString()).isEqualTo("2000000");
        assertThat(a.get("currency").asString()).isEqualTo("VND");
        assertThat(a.get("accountNumberMasked").asString())
                .endsWith(mine.number().substring(8))
                .doesNotContain(mine.number());
        assertThat(body.toString()).doesNotContain(mine.number());
    }

    @Test
    void emptyWhenNoAccountAndNeverSystemAccount() throws Exception {
        UUID me = fx.user();
        assertThat(get(me).size()).isZero();
        assertThat(queries.listOwned(null)).isEmpty();
        // EQUITY không có chủ nên không bao giờ xuất hiện trong danh sách của ai
        assertThat(
                        queries.listOwned(me).stream()
                                .anyMatch(x -> "000000000000".equals(x.accountNumber())))
                .isFalse();
    }
}
