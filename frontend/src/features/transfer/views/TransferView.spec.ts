import { beforeEach, describe, expect, it } from 'vitest'
import { flush, mount, stubFetch, type Call } from '@/test/support'
import { internalPending, sending } from '../pending'
import TransferView from './TransferView.vue'

const account = { accountId: 'acc-1', accountNumberMasked: '****0001', currency: 'VND', balance: '50000000', status: 'ACTIVE' }
const done = {
  transferRef: 'ref-1',
  status: 'COMPLETED',
  amount: '1000',
  sourceAccountId: 'acc-1',
  destinationAccountMasked: '****0002',
  createdAt: '2026-12-24T01:00:00Z',
}
const UNKNOWN = 'Chưa rõ kết quả, kiểm tra lịch sử trước khi gửi lại'

function backend(post: (call: Call) => [number, unknown?]) {
  const calls = stubFetch((call) => (call.url === '/api/accounts' ? [200, [account]] : post(call)))
  const keys = () => calls.filter((c) => c.url === '/api/transfers').map((c) => c.headers.get('Idempotency-Key'))
  return { keys }
}

async function fill(view: Awaited<ReturnType<typeof mount>>) {
  await view.type('input[maxlength="12"]', '900000000002')
  await view.type('input[maxlength="15"]', '1000')
}

const lost = (): never => {
  throw new TypeError('network down')
}

describe('TransferView: unknown outcome', () => {
  beforeEach(() => sessionStorage.clear())

  it.each([
    ['network error', lost],
    ['gateway timeout', (): [number, unknown?] => [504]],
    ['server error', (): [number, unknown?] => [503, { code: 'SERVICE_UNAVAILABLE', message: '' }]],
  ])('does not report a %s as a failure', async (_, post) => {
    backend(post)
    const view = await mount(TransferView)
    await fill(view)
    await view.submit()

    expect(view.text()).toContain(UNKNOWN)
    view.unmount()
  })

  it('reuses the key after the page is reloaded, then forgets it on success', async () => {
    let online = false
    const { keys } = backend(() => (online ? [200, done] : lost()))
    const first = await mount(TransferView)
    await fill(first)
    await first.submit()
    first.unmount()

    online = true
    const second = await mount(TransferView) // form được điền lại từ sessionStorage
    expect(second.text()).toContain('Lệnh trước chưa rõ kết quả')
    await second.submit()

    expect(keys()).toHaveLength(2)
    expect(keys()[1]).toBe(keys()[0])
    expect(second.text()).toContain('không phát sinh giao dịch thứ hai')
    expect(sessionStorage.getItem('bank.pendingTransfers')).toBeNull()
    second.unmount()
  })

  it('forgets the key when the server definitively rejects', async () => {
    const { keys } = backend(() => [422, { code: 'INSUFFICIENT_FUNDS', message: '' }])
    const view = await mount(TransferView)
    await fill(view)
    await view.submit()
    expect(sessionStorage.getItem('bank.pendingTransfers')).toBeNull()
    await view.submit()

    expect(keys()[1]).not.toBe(keys()[0])
    view.unmount()
  })

  it('keeps the key while waiting for OTP and never stores the OTP', async () => {
    backend(({ url }) => (url.endsWith('/confirm') ? lost() : [202, { ...done, status: 'PENDING_OTP', otp: '123456' }]))
    const view = await mount(TransferView)
    await fill(view)
    await view.submit()
    await view.type('input[maxlength="6"]', '123456')
    await view.submit()
    await flush()

    expect(view.text()).toContain(UNKNOWN)
    const stored = sessionStorage.getItem('bank.pendingTransfers')!
    expect(stored).toContain('900000000002')
    expect(stored).not.toContain('123456')
    view.unmount()
  })

  it('offers a new order when a resent OTP order comes back without the demo OTP', async () => {
    let posts = 0
    const pendingOtp = { ...done, status: 'PENDING_OTP' }
    const { keys } = backend(() => [202, ++posts === 1 ? { ...pendingOtp, otp: '123456' } : pendingOtp])
    const first = await mount(TransferView)
    await fill(first)
    await first.submit()
    first.unmount()

    const second = await mount(TransferView)
    await second.submit()
    second.button('tạo lệnh mới').click()
    await flush()
    await second.submit()

    expect(keys()[1]).toBe(keys()[0])
    expect(keys()[2]).not.toBe(keys()[0])
    second.unmount()
  })
})

describe('TransferView: OTP step', () => {
  beforeEach(() => sessionStorage.clear())

  async function toOtpStep(confirm: () => [number, unknown]) {
    backend(({ url }) => (url.endsWith('/confirm') ? confirm() : [202, { ...done, status: 'PENDING_OTP' }]))
    const view = await mount(TransferView)
    await fill(view)
    await view.submit()
    const otp = () => view.el.querySelector<HTMLInputElement>('input[maxlength="6"]')!
    const enter = async () => {
      await view.type('input[maxlength="6"]', '123456')
      await view.submit()
    }
    return { view, otp, enter }
  }

  it('clears a wrong OTP and stays on the step', async () => {
    const { view, otp, enter } = await toOtpStep(() => [400, { code: 'OTP_INVALID', message: '' }])
    await enter()

    expect(view.text()).toContain('OTP không đúng')
    expect(otp().value).toBe('')
    expect(otp().disabled).toBe(false)
    view.unmount()
  })

  it('locks the input when transfers are temporarily blocked', async () => {
    const { view, otp, enter } = await toOtpStep(() => [423, { code: 'TRANSFER_LOCKED', message: '', retryAfterSeconds: 900 }])
    await enter()

    expect(otp().disabled).toBe(true)
    expect(view.text()).toContain('thử lại sau 900s')
    view.unmount()
  })

  it('shows the result on success and resets the form', async () => {
    const { view, enter } = await toOtpStep(() => [200, done])
    await enter()
    expect(view.text()).toContain('Chuyển tiền thành công')
    expect(view.text()).toContain('ref-1')

    view.button('Chuyển tiếp').click()
    await flush()

    expect(view.el.querySelector<HTMLInputElement>('input[maxlength="12"]')!.value).toBe('')
    expect(view.el.querySelector<HTMLInputElement>('input[maxlength="15"]')!.value).toBe('')
    view.unmount()
  })
})

describe('TransferView: leaving the page while a request is in flight', () => {
  beforeEach(() => {
    sessionStorage.clear()
    sending.value = null
  })

  it('never sends a second order from the restored form', async () => {
    let answer!: (r: [number, unknown]) => void
    const calls = stubFetch((call) =>
      call.url === '/api/accounts' ? [200, [account]] : new Promise<[number, unknown]>((r) => (answer = r)),
    )
    const posts = () => calls.filter((c) => c.url === '/api/transfers')
    const first = await mount(TransferView)
    await fill(first)
    await first.submit()
    first.unmount()

    const second = await mount(TransferView)
    expect(second.el.querySelector<HTMLButtonElement>('form button')!.disabled).toBe(true)
    await second.submit()
    expect(posts()).toHaveLength(1)

    answer([200, done])
    await flush()
    await second.submit()

    expect(posts()).toHaveLength(1)
    expect(second.text()).toContain('kiểm tra lịch sử')
    expect(second.el.querySelector<HTMLInputElement>('input[maxlength="12"]')!.value).toBe('')
    second.unmount()
  })

  it('does not create a new key when the restored one is gone at submit time', async () => {
    const body = { sourceAccountId: 'acc-1', destinationAccountNumber: '900000000002', amount: '1000' }
    const { key } = internalPending.remember(body)
    const { keys } = backend(() => [200, done])
    const view = await mount(TransferView)
    internalPending.forget(key)

    await view.submit()

    expect(keys()).toHaveLength(0)
    expect(view.text()).toContain('kiểm tra lịch sử')
    view.unmount()
  })

  it('reloads the balances when starting the next transfer', async () => {
    let balance = '50000000'
    stubFetch((call) => {
      if (call.url === '/api/accounts') return [200, [{ ...account, balance }]]
      balance = '49999000'
      return [200, done]
    })
    const view = await mount(TransferView)
    await fill(view)
    await view.submit()
    view.button('Chuyển tiếp').click()
    await flush()

    expect(view.el.querySelector('option')!.textContent).toContain('49.999.000')
    view.unmount()
  })
})
