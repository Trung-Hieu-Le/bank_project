package vn.mini.bank.iam.domain;

/** Lỗi nghiệp vụ của {@code iam}; không mang dữ liệu nhạy cảm. */
public class IamException extends RuntimeException {

    private final IamErrorCode code;

    public IamException(IamErrorCode code) {
        super(code.name());
        this.code = code;
    }

    public IamErrorCode code() {
        return code;
    }
}
