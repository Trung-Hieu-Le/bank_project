import { ref } from 'vue'
import type { CreateTransferBody } from './api'

/** Loại lệnh đang gửi hoặc đang xác nhận. Ở mức module nên còn khi màn hình bị đóng rồi mở lại. */
export const sending = ref<'internal' | 'interbank' | null>(null)

/**
 * Lệnh chuyển chưa có kết quả dứt khoát, giữ ở sessionStorage để tải lại trang hay gửi lại vẫn dùng
 * đúng Idempotency-Key cũ. Chỉ lưu key và nội dung lệnh (chủ dự án chấp nhận lưu số tài khoản nhận);
 * không lưu OTP hay token. Chuyển nội bộ và liên ngân hàng dùng chung cơ chế, mỗi loại một ngăn.
 */
export interface PendingTransfer<B = CreateTransferBody> {
  key: string
  body: B
  createdAt: number
}

const TTL_MS = 24 * 60 * 60 * 1000 // bằng TTL idempotency của server (ADR-0003)

export function createPendingStore<B extends { sourceAccountId: string }>(storageKey: string) {
  // Bản trong bộ nhớ, dùng khi trình duyệt chặn sessionStorage.
  let memory: PendingTransfer<B>[] = []
  let stale = false // ghi hỏng (vd hết chỗ): bản trong sessionStorage cũ hơn bộ nhớ

  function read(): PendingTransfer<B>[] {
    try {
      if (!stale) {
        const parsed: unknown = JSON.parse(sessionStorage.getItem(storageKey) ?? '[]')
        memory = Array.isArray(parsed) ? (parsed as PendingTransfer<B>[]) : []
      }
    } catch {
      // không đọc được: giữ bản trong bộ nhớ
    }
    const alive = memory.filter((p) => p?.key && p.body && Date.now() - p.createdAt < TTL_MS)
    if (alive.length !== memory.length) write(alive)
    return alive
  }

  function write(list: PendingTransfer<B>[]) {
    memory = list
    try {
      if (list.length) sessionStorage.setItem(storageKey, JSON.stringify(list))
      else sessionStorage.removeItem(storageKey)
      stale = false
    } catch {
      stale = true
      // bộ nhớ vẫn giữ được key trong phiên hiện tại
    }
  }

  return {
    /** Key cho nội dung lệnh này: dùng lại key đang treo nếu có, không thì sinh mới và lưu TRƯỚC khi gửi. */
    remember(body: B): { key: string; reused: boolean } {
      const list = read()
      const sig = JSON.stringify(body)
      const found = list.find((p) => JSON.stringify(p.body) === sig)
      if (found) return { key: found.key, reused: true }
      const key = crypto.randomUUID()
      write([...list, { key, body, createdAt: Date.now() }])
      return { key, reused: false }
    },
    has: (key: string) => read().some((p) => p.key === key),
    forget(key: string) {
      write(read().filter((p) => p.key !== key))
    },
    /** Lệnh treo mới nhất của người dùng hiện tại. Lệnh của người khác được giữ (hết hạn theo TTL) để họ
     * quay lại vẫn gửi đúng key cũ. */
    latestFor(ownedAccountIds: string[]): PendingTransfer<B> | null {
      const own = read().filter((p) => ownedAccountIds.includes(p.body.sourceAccountId))
      return own[own.length - 1] ?? null
    },
    /** Thời điểm tạo lệnh treo mới nhất của người dùng hiện tại (0 nếu không có). */
    newestAt: (ownedAccountIds: string[]) =>
      read()
        .filter((p) => ownedAccountIds.includes(p.body.sourceAccountId))
        .reduce((max, p) => Math.max(max, p.createdAt), 0),
    clear: () => write([]),
  }
}

export interface InterbankPendingBody {
  sourceAccountId: string
  bankCode: string
  accountNumber: string
  amount: string
  note?: string
}

export const internalPending = createPendingStore<CreateTransferBody>('bank.pendingTransfers')
export const interbankPending = createPendingStore<InterbankPendingBody>('bank.pendingInterbankTransfers')

export const rememberPending = internalPending.remember
export const forgetPending = internalPending.forget
export const latestPendingFor = internalPending.latestFor

/** Đăng xuất: xóa lệnh treo của cả hai loại. */
export function clearPending() {
  internalPending.clear()
  interbankPending.clear()
}
