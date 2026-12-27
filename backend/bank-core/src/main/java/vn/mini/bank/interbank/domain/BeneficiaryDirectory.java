package vn.mini.bank.interbank.domain;

/** Tra tên người nhận qua gateway (INT-03). */
public interface BeneficiaryDirectory {

    /**
     * @throws InterbankException {@code BENEFICIARY_NOT_FOUND}, {@code BANK_NOT_SUPPORTED} hoặc
     *     {@code PARTNER_UNAVAILABLE}
     */
    String accountName(String bankCode, String accountNumber);
}
