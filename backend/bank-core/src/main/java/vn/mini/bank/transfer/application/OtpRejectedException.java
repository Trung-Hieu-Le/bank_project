package vn.mini.bank.transfer.application;

/** OTP sai: ném trong transaction xác nhận để rollback; người gọi ghi audit sau rollback. */
final class OtpRejectedException extends RuntimeException {

    private final boolean locked;

    OtpRejectedException(boolean locked) {
        super("otp rejected", null, false, false);
        this.locked = locked;
    }

    boolean locked() {
        return locked;
    }
}
