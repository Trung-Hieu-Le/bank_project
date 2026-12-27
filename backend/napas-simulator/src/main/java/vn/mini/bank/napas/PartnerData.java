package vn.mini.bank.napas;

import java.util.List;
import java.util.Optional;

/** Dữ liệu giả của đối tác. */
final class PartnerData {

    record Bank(String code, String name) {}

    static final List<Bank> BANKS =
            List.of(new Bank("DEMOB", "Ngan hang Demo B"), new Bank("DEMOC", "Ngan hang Demo C"));

    private PartnerData() {}

    static boolean supports(String bankCode) {
        return BANKS.stream().anyMatch(bank -> bank.code().equals(bankCode));
    }

    /** Số bắt đầu bằng {@code 000} giả lập tài khoản không tồn tại. */
    static Optional<String> accountName(String accountNumber) {
        if (accountNumber.startsWith("000")) {
            return Optional.empty();
        }
        return Optional.of("NGUOI NHAN THU " + accountNumber.substring(accountNumber.length() - 4));
    }
}
