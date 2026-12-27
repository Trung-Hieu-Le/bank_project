/**
 * Thông báo biến động số dư trong app (DD notification): tạo thông báo ghi nợ/ghi có từ {@code
 * TransferCompleted} (qua Kafka, hoặc listener trong process khi tắt Kafka) và API xem, đánh dấu đã
 * đọc. Phụ thuộc API công khai của {@code account} và sự kiện của {@code transfer}, {@code
 * interbank} ({@code InterbankNotice}, chạy trong process); không chiều ngược lại.
 */
package vn.mini.bank.notification;
