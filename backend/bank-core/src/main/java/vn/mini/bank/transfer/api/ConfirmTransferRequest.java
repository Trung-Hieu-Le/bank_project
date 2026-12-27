package vn.mini.bank.transfer.api;

/** Body của {@code POST /transfers/{ref}/confirm} (DD API-02). Định dạng kiểm ở controller. */
record ConfirmTransferRequest(String otp) {

    @Override
    public String toString() {
        return "ConfirmTransferRequest[redacted]";
    }
}
