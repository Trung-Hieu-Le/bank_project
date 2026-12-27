package vn.mini.bank.common.error;

/**
 * Lỗi mà thử lại không thể thành công. Listener Kafka bọc lỗi DB vĩnh viễn vào đây để tin chỉ được
 * thử số lần có hạn rồi vào {@code .DLT}, thay vì chặn partition.
 */
public class PermanentFailureException extends RuntimeException {

    public PermanentFailureException(Throwable cause) {
        super("permanent failure", cause);
    }
}
