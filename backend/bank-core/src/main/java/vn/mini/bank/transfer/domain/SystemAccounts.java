package vn.mini.bank.transfer.domain;

import java.util.UUID;

/** Tài khoản hệ thống tạo bằng migration V4 (D10). */
public final class SystemAccounts {

    public static final UUID EQUITY_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    public static final String EQUITY_NUMBER = "000000000000";

    private SystemAccounts() {}
}
