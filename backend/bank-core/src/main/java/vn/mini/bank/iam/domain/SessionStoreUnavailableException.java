package vn.mini.bank.iam.domain;

/** Kho phiên lỗi hoặc quá hạn: người gọi phải từ chối yêu cầu (503), không cho qua. */
public class SessionStoreUnavailableException extends RuntimeException {

    public SessionStoreUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
