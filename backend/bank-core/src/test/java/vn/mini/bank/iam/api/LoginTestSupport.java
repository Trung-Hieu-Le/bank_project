package vn.mini.bank.iam.api;

import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import vn.mini.bank.iam.application.AuthService;

/** Tiện ích chung cho test đăng nhập: MockMvc dựng tay với validator và handler thật. */
final class LoginTestSupport {

    static final String PASSWORD = "Abcdef12";
    private static final AtomicInteger SEQ = new AtomicInteger(5_000);

    private LoginTestSupport() {}

    /** SĐT giả duy nhất mỗi lần gọi (09 + 8 số), khác dải của các test khác. */
    static String freshPhone() {
        return "09" + String.format("%08d", 50_000_000 + SEQ.incrementAndGet());
    }

    static MockMvc mvc(AuthService auth, IamExceptionHandler handler) {
        var validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        return MockMvcBuilders.standaloneSetup(new AuthController(auth))
                .setControllerAdvice(handler)
                .setValidator(validator)
                .build();
    }

    /** Như {@link #mvc} nhưng thêm các controller khác (ví dụ {@code ProfileController}). */
    static MockMvc mvc(IamExceptionHandler handler, Object... controllers) {
        var validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        return MockMvcBuilders.standaloneSetup(controllers)
                .setControllerAdvice(handler)
                .setValidator(validator)
                .build();
    }

    static MvcResult login(MockMvc mvc, String phone, String password) throws Exception {
        return mvc.perform(
                        MockMvcRequestBuilders.post("/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"phone\":\""
                                                + phone
                                                + "\",\"password\":\""
                                                + password
                                                + "\"}"))
                .andReturn();
    }
}
