package vn.mini.bank.interbank.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Sao kê của đối tác theo ngày, lấy qua gateway (INT-04, FR-10). */
public interface PartnerStatement {

    /**
     * Một dòng sao kê. Lệnh đi nhận ra bằng {@code ref}; lệnh đến bằng ({@code bankCode}, {@code
     * partnerTxnId}). Dữ liệu do đối tác cung cấp: không tin độ dài và định dạng.
     */
    record Item(
            String ref,
            String direction,
            String bankCode,
            String amount,
            String result,
            String partnerTxnId,
            Instant at) {}

    /**
     * @param date ngày theo {@code Asia/Ho_Chi_Minh}
     * @throws InterbankException {@code PARTNER_UNAVAILABLE} khi không lấy được sao kê đáng tin
     */
    List<Item> forDate(LocalDate date);
}
