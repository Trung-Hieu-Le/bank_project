const vnd = new Intl.NumberFormat('vi-VN')

/**
 * Định dạng số tiền VND. Chuỗi từ API chỉ nhận tối đa 15 chữ số (ngoài ra trả nguyên văn);
 * BigInt (tổng cộng ở client) định dạng chính xác ở mọi độ lớn.
 */
export function formatVnd(amount: string | bigint): string {
  if (typeof amount === 'string' && !/^\d{1,15}$/.test(amount)) return amount
  return vnd.format(BigInt(amount)) + ' ₫'
}
