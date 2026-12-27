package vn.mini.bank.interbank;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.support.TestTokens;

/** DD §7: tính năng tắt (mặc định) thì API trả 404, giao diện dựa vào đó để ẩn lựa chọn. */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
@ActiveProfiles("test")
@AutoConfigureMockMvc
class InterbankDisabledApiTest extends AbstractContainerTest {

    @Autowired MockMvc mvc;

    private int status(HttpMethod method, String path) throws Exception {
        return mvc.perform(
                        MockMvcRequestBuilders.request(method, path)
                                .header(
                                        "Authorization",
                                        TestTokens.bearer(UUID.randomUUID(), "CUSTOMER")))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    @Test
    void interbankApisDoNotExist() throws Exception {
        assertThat(status(HttpMethod.GET, "/interbank/banks")).isEqualTo(404);
        assertThat(status(HttpMethod.POST, "/interbank/name-inquiry")).isEqualTo(404);
        assertThat(status(HttpMethod.POST, "/interbank/transfers")).isEqualTo(404);
    }
}
