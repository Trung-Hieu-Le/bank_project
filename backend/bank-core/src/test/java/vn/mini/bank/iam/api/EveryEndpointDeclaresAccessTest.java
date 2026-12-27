package vn.mini.bank.iam.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import vn.mini.bank.support.AbstractContainerTest;

/**
 * TC-72 (DD §9.1, FR-10): mặc định từ chối nằm ở build. Mọi handler của {@code vn.mini.bank} ngoài
 * danh sách công khai phải khai báo quyền bằng {@code @PreAuthorize}; thêm endpoint mà quên là test
 * đỏ. Danh sách công khai cũng phải khớp đúng handler có thật (đổi tên đường dẫn mà quên cập nhật
 * danh sách thì test đỏ).
 */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
class EveryEndpointDeclaresAccessTest extends AbstractContainerTest {

    static final Set<String> PUBLIC =
            Set.of(
                    "POST /auth/register",
                    "POST /auth/login",
                    "POST /auth/refresh",
                    "POST /auth/logout");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;

    /** Có {@code @PreAuthorize} trên method hoặc trên lớp chứa nó. */
    static boolean declaresAccess(Method method, Class<?> type) {
        return AnnotatedElementUtils.findMergedAnnotation(method, PreAuthorize.class) != null
                || AnnotatedElementUtils.findMergedAnnotation(type, PreAuthorize.class) != null;
    }

    @Test
    void everyNonPublicHandlerDeclaresAccess() {
        List<String> missing = new ArrayList<>();
        Set<String> publicSeen = new TreeSet<>();
        int checked = 0;

        for (var e : mapping.getHandlerMethods().entrySet()) {
            HandlerMethod hm = e.getValue();
            if (!hm.getBeanType().getName().startsWith("vn.mini.bank")) {
                continue; // /error của Spring Boot... không thuộc project
            }
            checked++;
            var patterns = e.getKey().getPathPatternsCondition().getPatternValues();
            var methods = e.getKey().getMethodsCondition().getMethods();
            for (String p : patterns) {
                for (var m : methods) {
                    String key = m + " " + p;
                    if (PUBLIC.contains(key)) {
                        publicSeen.add(key);
                    } else if (!declaresAccess(hm.getMethod(), hm.getBeanType())) {
                        missing.add(key + " -> " + hm.getBeanType().getSimpleName());
                    }
                }
                if (methods.isEmpty() && !declaresAccess(hm.getMethod(), hm.getBeanType())) {
                    missing.add("ANY " + p + " -> " + hm.getBeanType().getSimpleName());
                }
            }
        }

        assertThat(checked)
                .as("số handler của project (kiểm không rỗng)")
                .isGreaterThanOrEqualTo(8);
        assertThat(missing).as("handler thiếu @PreAuthorize").isEmpty();
        assertThat(publicSeen)
                .as("danh sách công khai phải khớp handler có thật")
                .isEqualTo(PUBLIC);
    }

    // ---- Kiểm chính bộ kiểm tra: phát hiện đúng ca có và không có khai báo ----

    static class Annotated {
        @PreAuthorize("hasRole('ADMIN')")
        public void secured() {}

        public void naked() {}
    }

    @PreAuthorize("hasRole('ADMIN')")
    static class ClassLevel {
        public void inherits() {}
    }

    @Test
    void checkerDistinguishesDeclaredFromNaked() throws Exception {
        assertThat(declaresAccess(Annotated.class.getMethod("secured"), Annotated.class)).isTrue();
        assertThat(declaresAccess(Annotated.class.getMethod("naked"), Annotated.class)).isFalse();
        assertThat(declaresAccess(ClassLevel.class.getMethod("inherits"), ClassLevel.class))
                .isTrue();
    }
}
