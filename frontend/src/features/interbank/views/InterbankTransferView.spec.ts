import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import TransferScreen from '@/features/transfer/views/TransferScreen.vue'
import { interbankPending, internalPending, sending } from '@/features/transfer/pending'
import { publishSignal, realtimeConnected } from '@/shared/realtime/signals'
import { flush, mount, stubFetch, type Call } from '@/test/support'

// Mọi số tài khoản, tên, mã ở đây là dữ liệu giả.
const account = { accountId: 'acc-1', accountNumberMasked: '****0001', currency: 'VND', balance: '50000000', status: 'ACTIVE' }
const banks = [{ code: 'DEMOB', name: 'Demo Bank' }]
const order = {
  transferRef: 'ib-1',
  status: 'PENDING',
  bankCode: 'DEMOB',
  accountNumber: '****7890',
  accountName: 'NGUYEN VAN GIA',
  amount: '1000',
  createdAt: '2026-12-25T01:00:00Z',
}
const UNKNOWN = 'Chưa rõ kết quả, kiểm tra lịch sử trước khi gửi lại'
const fail = (status: number, code: string, extra = {}): [number, unknown] => [status, { code, message: '', ...extra }]

type Handler = (call: Call) => [number, unknown?] | Promise<[number, unknown?]>

function backend(routes: { create?: Handler; confirm?: Handler; get?: Handler; inquiry?: Handler; banks?: Handler } = {}) {
  const calls = stubFetch((call) => {
    if (call.url === '/api/accounts') return [200, [account]]
    if (call.url === '/api/interbank/banks') return routes.banks?.(call) ?? [200, banks]
    if (call.url === '/api/interbank/name-inquiry')
      return routes.inquiry?.(call) ?? [200, { ...call.body, accountName: 'NGUYEN VAN GIA' }]
    if (call.url === '/api/interbank/transfers') return routes.create!(call)
    if (call.url.endsWith('/confirm')) return routes.confirm!(call)
    return routes.get?.(call) ?? [200, order]
  })
  const to = (suffix: string) => calls.filter((c) => c.url === `/api/interbank/${suffix}`)
  return {
    to,
    keys: () => to('transfers').map((c) => c.headers.get('Idempotency-Key')),
    reads: () => to('transfers/ib-1').length,
  }
}

type View = Awaited<ReturnType<typeof mount>>
let view: View

async function open() {
  view = await mount(TransferScreen)
  return view
}

async function fill(number = '1234567890') {
  if (!view.el.querySelector('[data-testid="bank"]')) view.button('Liên ngân hàng').click()
  await flush()
  const bank = view.el.querySelector<HTMLSelectElement>('[data-testid="bank"]')!
  bank.value = 'DEMOB'
  bank.dispatchEvent(new Event('change'))
  await view.type('input[maxlength="19"]', number)
  view.el.querySelector('input[maxlength="19"]')!.dispatchEvent(new Event('blur'))
  await view.type('input[maxlength="15"]', '1000')
  await flush()
}

/** Form → xem lại → xác nhận gửi. */
async function send() {
  await view.submit()
  await view.submit()
}

async function enterOtp() {
  await view.type('input[maxlength="6"]', '123456')
  await view.submit()
}

beforeEach(() => {
  sessionStorage.clear()
  sending.value = null
})
afterEach(() => {
  realtimeConnected.value = false
  view.unmount()
  vi.useRealTimers()
})

describe('interbank: choosing and name inquiry', () => {
  it('hides the option when the feature is off', async () => {
    backend({ banks: () => [404] })
    await open()

    expect(view.text()).toContain('Chuyển tiền nội bộ')
    expect(view.text()).not.toContain('Liên ngân hàng')
  })

  it('shows the recipient name, then a review step before anything is sent', async () => {
    const api = backend()
    await open()
    await fill()
    expect(view.text()).toContain('Người nhận: NGUYEN VAN GIA')
    await view.submit()

    expect(view.text()).toContain('Kiểm tra lại lệnh chuyển')
    expect(view.text()).toContain('Demo Bank')
    expect(api.to('transfers')).toHaveLength(0)
    expect(api.to('name-inquiry')).toHaveLength(1)
  })

  it.each([
    [404, 'BENEFICIARY_NOT_FOUND', 'Không tìm thấy tài khoản người nhận'],
    [422, 'BANK_NOT_SUPPORTED', 'Ngân hàng không được hỗ trợ'],
    [503, 'PARTNER_UNAVAILABLE', 'Ngân hàng nhận tạm thời không phản hồi'],
    [429, 'RATE_LIMITED', 'Thao tác quá nhanh'],
  ])('blocks the order when inquiry answers %i %s', async (status, code, message) => {
    backend({ inquiry: () => fail(status, code) })
    await open()
    await fill()

    expect(view.text()).toContain(message)
    expect(view.button('Tiếp tục').disabled).toBe(true)
  })

  it('drops the name when the account number changes', async () => {
    backend()
    await open()
    await fill()
    await view.type('input[maxlength="19"]', '1234567891')

    expect(view.text()).not.toContain('NGUYEN VAN GIA')
    expect(view.button('Tiếp tục').disabled).toBe(true)
  })
})

describe('interbank: sending', () => {
  it('reuses the key after 503 and reports an unknown outcome', async () => {
    let up = false
    const api = backend({ create: () => (up ? [202, order] : fail(503, 'SERVICE_UNAVAILABLE')) })
    await open()
    await fill()
    await send()
    expect(view.text()).toContain(UNKNOWN)

    up = true
    await view.submit()

    expect(api.keys()[1]).toBe(api.keys()[0])
    expect(view.text()).toContain('Đang xử lý')
    expect(sessionStorage.getItem('bank.pendingInterbankTransfers')).toBeNull()
  })

  it('restores an unresolved order after reload, even if inquiry is down', async () => {
    let up = false
    const api = backend({
      create: () => {
        if (!up) throw new TypeError('network down')
        return [202, order]
      },
      inquiry: (c) => (up ? fail(503, 'PARTNER_UNAVAILABLE') : [200, { ...c.body, accountName: 'NGUYEN VAN GIA' }]),
    })
    await open()
    await fill()
    await send()
    view.unmount()

    up = true
    await open()
    expect(view.text()).toContain('Lệnh trước chưa rõ kết quả')
    await send()

    expect(api.keys()[1]).toBe(api.keys()[0])
    expect(view.text()).toContain('không phát sinh giao dịch thứ hai')
  })

  it.each([
    [422, 'INSUFFICIENT_FUNDS', 'Số dư không đủ'],
    [422, 'PER_TRANSFER_LIMIT_EXCEEDED', 'Vượt hạn mức mỗi lệnh'],
    [422, 'DAILY_LIMIT_EXCEEDED', 'Vượt hạn mức trong ngày'],
    [422, 'SOURCE_ACCOUNT_INACTIVE', 'Tài khoản nguồn không hoạt động'],
    [422, 'IDEMPOTENCY_KEY_REUSED', 'Nội dung lệnh đã thay đổi'],
    [404, 'ACCOUNT_NOT_FOUND', 'Không tìm thấy tài khoản'],
    [400, 'VALIDATION_ERROR', 'Dữ liệu chưa hợp lệ'],
  ])('returns to the form and uses a new key after %i %s', async (status, code, message) => {
    const api = backend({ create: () => fail(status, code) })
    await open()
    await fill()
    await send()
    expect(view.text()).toContain(message)
    await send()

    expect(api.keys()[1]).not.toBe(api.keys()[0])
  })

  it.each([
    [423, 'TRANSFER_LOCKED', 'Chuyển tiền đang bị khóa'],
    [429, 'RATE_LIMITED', 'Thao tác quá nhanh'],
  ])('waits on the review step after %i %s', async (status, code, message) => {
    backend({ create: () => fail(status, code, { retryAfterSeconds: 30 }) })
    await open()
    await fill()
    await send()

    expect(view.text()).toContain(message)
    expect(view.button('Chờ 30s').disabled).toBe(true)
  })
})

describe('interbank: OTP', () => {
  const otpOrder = { ...order, status: 'PENDING_OTP' }

  async function toOtp(routes: { confirm: Handler; get?: Handler }) {
    backend({ create: () => [202, { ...otpOrder, otp: '123456' }], ...routes })
    await open()
    await fill()
    await send()
    expect(view.text()).toContain('OTP demo: 123456')
  }

  it('confirms and shows the pending result', async () => {
    await toOtp({ confirm: () => [202, order] })
    await enterOtp()

    expect(view.text()).toContain('Đang xử lý')
    expect(view.text()).toContain('ib-1')
  })

  it.each([
    [400, 'OTP_INVALID', 'OTP không đúng', true],
    [423, 'TRANSFER_LOCKED', 'Chuyển tiền đang bị khóa', true],
    [422, 'OTP_EXPIRED', 'OTP đã hết hạn', false],
    [422, 'INSUFFICIENT_FUNDS', 'Số dư không đủ', false],
    [404, 'TRANSFER_NOT_FOUND', 'Không tìm thấy lệnh chuyển', false],
  ])('handles %i %s', async (status, code, message, staysOnOtp) => {
    await toOtp({ confirm: () => fail(status, code) })
    await enterOtp()

    expect(view.text()).toContain(message)
    expect(!!view.el.querySelector('input[maxlength="6"]')).toBe(staysOnOtp)
  })

  it('reads the order back when the confirm response is lost', async () => {
    await toOtp({
      confirm: () => {
        throw new TypeError('network down')
      },
    })
    await enterOtp()

    expect(view.text()).toContain('Đang xử lý')
  })

  it('stays on OTP when the outcome is unknown and the order is still waiting', async () => {
    await toOtp({ confirm: () => fail(503, 'SERVICE_UNAVAILABLE'), get: () => [200, otpOrder] })
    await enterOtp()

    expect(view.text()).toContain(UNKNOWN)
    expect(view.el.querySelector('input[maxlength="6"]')).not.toBeNull()
  })
})

describe('interbank: following a PENDING order', () => {
  const refunded = { ...order, status: 'FAILED', errorCode: 'PARTNER_REJECTED' }

  async function pending(get: Handler) {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'], shouldAdvanceTime: true })
    const api = backend({ create: () => [202, order], get })
    await open()
    await fill()
    await send()
    return api
  }

  it('updates on the realtime signal for this order only', async () => {
    const api = await pending(() => [200, refunded])
    publishSignal({ type: 'interbank', ref: 'another' })
    await flush()
    expect(api.reads()).toBe(0)

    publishSignal({ type: 'interbank', ref: 'ib-1' })
    await flush()

    expect(view.text()).toContain('tiền đã được hoàn về')
  })

  it('polls slowly when signals are lost, and stops once final', async () => {
    let done = false
    const api = await pending(() => [200, done ? { ...order, status: 'COMPLETED' } : order])
    await vi.advanceTimersByTimeAsync(3000)
    expect(api.reads()).toBe(1)
    done = true
    await vi.advanceTimersByTimeAsync(3000)
    await flush()
    expect(view.text()).toContain('Chuyển tiền thành công')

    await vi.advanceTimersByTimeAsync(120_000)
    expect(api.reads()).toBe(2)
  })

  it('does not poll while connected: one catch-up read, then signals only', async () => {
    realtimeConnected.value = true
    const api = await pending(() => [200, order])
    await flush()
    expect(api.reads()).toBe(1)

    await vi.advanceTimersByTimeAsync(120_000)
    expect(api.reads()).toBe(1)

    realtimeConnected.value = false
    await flush()
    await vi.advanceTimersByTimeAsync(3000)
    expect(api.reads()).toBe(2)

    realtimeConnected.value = true
    await flush()
    await vi.advanceTimersByTimeAsync(120_000)
    expect(api.reads()).toBe(2)
  })

  it('retries a failed read even while connected', async () => {
    realtimeConnected.value = true
    let broken = true
    const api = await pending(() => (broken ? [500, {}] : [200, refunded]))
    await flush()
    broken = false
    await vi.advanceTimersByTimeAsync(3000)
    await flush()

    expect(api.reads()).toBe(2)
    expect(view.text()).toContain('tiền đã được hoàn về')
  })

  it('stops polling after leaving the page', async () => {
    const api = await pending(() => [200, order])
    view.unmount()
    await vi.advanceTimersByTimeAsync(120_000)
    publishSignal({ type: 'interbank', ref: 'ib-1' })

    expect(api.reads()).toBe(0)
  })
})

describe('interbank: leaving or switching while a request is in flight', () => {
  function deferred() {
    let answer!: (r: [number, unknown]) => void
    const handler = () => new Promise<[number, unknown]>((r) => (answer = r))
    return { handler, answer: (r: [number, unknown]) => answer(r) }
  }

  it('blocks the mode switch and never sends a second order after returning', async () => {
    const create = deferred()
    const api = backend({ create: create.handler })
    await open()
    await fill()
    await send()
    expect(view.button('Nội bộ').disabled).toBe(true)
    view.unmount()

    await open()
    expect(view.text()).toContain('Chuyển tiền liên ngân hàng')
    await send()
    expect(api.to('transfers')).toHaveLength(1)

    create.answer([202, order])
    await flush()
    expect(view.button('Nội bộ').disabled).toBe(false)
    await view.submit()

    expect(api.to('transfers')).toHaveLength(1)
    expect(view.text()).toContain('kiểm tra lịch sử')
    expect(view.el.querySelector<HTMLInputElement>('input[maxlength="19"]')!.value).toBe('')
  })

  it('blocks the mode switch while an OTP confirmation is in flight', async () => {
    const confirm = deferred()
    backend({ create: () => [202, { ...order, status: 'PENDING_OTP' }], confirm: confirm.handler })
    await open()
    await fill()
    await send()
    await enterOtp()
    expect(view.button('Nội bộ').disabled).toBe(true)

    confirm.answer([202, order])
    await flush()
    expect(view.button('Nội bộ').disabled).toBe(false)
  })
})

describe('transfer screen: reopening the interbank tab', () => {
  const saved = { sourceAccountId: 'acc-1', bankCode: 'DEMOB', accountNumber: '1234567890', amount: '1000' }

  it('opens the tab of the current user pending order', async () => {
    interbankPending.remember(saved)
    backend()
    await open()

    expect(view.text()).toContain('Chuyển tiền liên ngân hàng')
  })

  it('ignores a pending order of another user', async () => {
    interbankPending.remember({ ...saved, sourceAccountId: 'acc-of-someone-else' })
    backend()
    await open()

    expect(view.text()).toContain('Chuyển tiền nội bộ')
  })

  it('does not swap the form under a user who has started typing', async () => {
    internalPending.clear()
    interbankPending.remember(saved)
    let release!: (r: [number, unknown]) => void
    backend({ banks: () => new Promise<[number, unknown]>((r) => (release = r)) })
    await open()
    await view.type('input[maxlength="12"]', '9000')
    release([200, banks])
    await flush()

    expect(view.text()).toContain('Chuyển tiền nội bộ')
    expect(view.el.querySelector<HTMLInputElement>('input[maxlength="12"]')!.value).toBe('9000')
  })
})
