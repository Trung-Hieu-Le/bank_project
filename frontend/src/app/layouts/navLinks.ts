/** Mục điều hướng chính, dùng cho cả thanh trên (desktop) và thanh đáy (mobile). */
export const navLinks = [
  { to: '/', label: 'Tổng quan', icon: 'home' },
  { to: '/transfer', label: 'Chuyển tiền', icon: 'send' },
  { to: '/accounts/open', label: 'Mở tài khoản', icon: 'addCard' },
] as const
