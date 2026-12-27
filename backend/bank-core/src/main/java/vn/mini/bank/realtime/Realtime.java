package vn.mini.bank.realtime;

import java.util.UUID;

/**
 * API công khai. Gọi trong transaction thì tín hiệu chỉ đi sau khi commit. Không bao giờ ném lỗi:
 * realtime hỏng không được làm hỏng nghiệp vụ.
 */
public interface Realtime {

    void notificationsChanged(UUID userId);

    void interbankChanged(UUID userId, UUID ref);

    /** Đóng mọi kết nối của người dùng (đổi mật khẩu, thu hồi phiên). */
    void disconnect(UUID userId);
}
