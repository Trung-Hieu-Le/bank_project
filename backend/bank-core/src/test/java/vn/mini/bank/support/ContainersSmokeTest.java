package vn.mini.bank.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** P2: các container thật khởi động và trả lời. Cần Docker socket (xem backend/README.md). */
class ContainersSmokeTest extends AbstractContainerTest {

    @Test
    void postgresAnswersQuery() throws Exception {
        var result =
                POSTGRES.execInContainer(
                        "psql",
                        "-U",
                        POSTGRES.getUsername(),
                        "-d",
                        POSTGRES.getDatabaseName(),
                        "-tAc",
                        "select 1");
        assertThat(result.getExitCode()).isZero();
        assertThat(result.getStdout().trim()).isEqualTo("1");
    }

    @Test
    void redisAnswersPing() throws Exception {
        var result = REDIS.execInContainer("redis-cli", "ping");
        assertThat(result.getStdout().trim()).isEqualTo("PONG");
    }
}
