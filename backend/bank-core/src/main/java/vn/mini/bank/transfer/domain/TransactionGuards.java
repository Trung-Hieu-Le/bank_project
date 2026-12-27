package vn.mini.bank.transfer.domain;

/** Đặt timeout cho transaction hiện tại ({@code SET LOCAL}); gọi đầu mỗi transaction transfer. */
public interface TransactionGuards {

    void applyTimeouts();
}
