/**
 * Đẩy tín hiệu "có thay đổi" tới trình duyệt qua WebSocket (ADR-0020). Không gửi dữ liệu nghiệp vụ:
 * client đọc lại bằng API REST. Không phụ thuộc module nghiệp vụ nào.
 */
package vn.mini.bank.realtime;
