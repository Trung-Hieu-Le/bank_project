package vn.mini.bank.transfer.infra;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mini.bank.transfer.application.TransferSettings;
import vn.mini.bank.transfer.domain.TransactionGuards;

/** {@code set_config(..., true)} = {@code SET LOCAL}: chỉ sống đến hết transaction hiện tại. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class JdbcTransactionGuards implements TransactionGuards {

    private final JdbcClient jdbc;
    private final TransferSettings settings;

    JdbcTransactionGuards(JdbcClient jdbc, TransferSettings settings) {
        this.jdbc = jdbc;
        this.settings = settings;
    }

    @Override
    public void applyTimeouts() {
        jdbc.sql(
                        "SELECT set_config('lock_timeout', :lock, true),"
                                + " set_config('statement_timeout', :stmt, true),"
                                + " set_config('idle_in_transaction_session_timeout', :idle, true)")
                .param("lock", settings.lockTimeout().toMillis() + "ms")
                .param("stmt", settings.txTimeout().toMillis() + "ms")
                .param("idle", settings.txTimeout().toMillis() + "ms")
                .query()
                .singleRow();
    }
}
