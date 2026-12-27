package vn.mini.bank.transfer.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import vn.mini.bank.support.AbstractContainerTest;

/** Seeder tạo tiền từ EQUITY: chỉ tồn tại khi transfer.seeder.enabled=true (test bật sẵn). */
@SpringBootTest(properties = {"iam.bcrypt-cost=4", "transfer.seeder.enabled=false"})
class OpeningBalanceSeederDisabledTest extends AbstractContainerTest {

    @Autowired ApplicationContext ctx;

    @Test
    void beanAbsentWhenDisabled() {
        assertThat(ctx.getBeanNamesForType(OpeningBalanceSeeder.class)).isEmpty();
    }
}
