package vn.mini.bank.interbank.domain;

public class InterbankException extends RuntimeException {

    private final InterbankErrorCode code;

    public InterbankException(InterbankErrorCode code) {
        super(code.name());
        this.code = code;
    }

    public InterbankErrorCode code() {
        return code;
    }
}
