package vn.mini.bank.iam.api;

import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/** TC-45 trên kho phiên in-memory (chỉ chạy được ở profile test). */
@ActiveProfiles("test")
@TestPropertySource(properties = "iam.session-store=memory")
class LoginConcurrencyMemoryTest extends LoginConcurrencyContract {}
