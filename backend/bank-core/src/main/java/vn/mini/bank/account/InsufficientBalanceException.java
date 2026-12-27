package vn.mini.bank.account;

/** Số dư không đủ khi ghi nợ; người gọi đổi thành mã lỗi nghiệp vụ của feature. */
public class InsufficientBalanceException extends RuntimeException {
    public InsufficientBalanceException() {
        super("insufficient balance");
    }
}
