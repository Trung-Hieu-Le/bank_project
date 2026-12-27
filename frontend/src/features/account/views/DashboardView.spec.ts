import { describe, expect, it } from 'vitest'
import { flush, mount, stubFetch } from '@/test/support'
import DashboardView from './DashboardView.vue'

const account = { accountId: 'acc-1', accountNumberMasked: '****0001', currency: 'VND', balance: '0', status: 'ACTIVE' }
const FULL = '900000000001'

function backend(number: () => [number, unknown]) {
  return stubFetch(({ url }) => {
    if (url === '/api/me') return [200, { displayName: 'Demo' }]
    if (url === '/api/accounts') return [200, [account]]
    return number()
  })
}

describe('DashboardView: full account number', () => {
  it('is masked by default, shown on demand, hidden again and never persisted', async () => {
    const calls = backend(() => [200, { accountId: 'acc-1', accountNumber: FULL }])
    const view = await mount(DashboardView)
    expect(view.text()).toContain('****0001')
    expect(view.text()).not.toContain(FULL)

    view.button('Hiện đầy đủ').click()
    await flush()
    expect(view.text()).toContain(FULL)
    expect(calls.at(-1)!.url).toBe('/api/accounts/acc-1/number')
    expect(JSON.stringify({ ...sessionStorage, ...localStorage })).not.toContain(FULL)

    view.button('Ẩn số tài khoản').click()
    await flush()
    expect(view.text()).not.toContain(FULL)
    view.unmount()
  })

  it('stays masked and shows an error when the request fails', async () => {
    backend(() => [404, { code: 'ACCOUNT_NOT_FOUND', message: '' }])
    const view = await mount(DashboardView)

    view.button('Hiện đầy đủ').click()
    await flush()

    expect(view.text()).toContain('Không tìm thấy tài khoản')
    expect(view.text()).toContain('****0001')
    view.unmount()
  })
})

describe('DashboardView: total balance', () => {
  it('adds up the balances of all accounts', async () => {
    const accounts = [
      { ...account, balance: '48750000' },
      { ...account, accountId: 'acc-2', balance: '12400000' },
    ]
    stubFetch(({ url }) => (url === '/api/me' ? [200, { displayName: 'Demo' }] : [200, accounts]))
    const view = await mount(DashboardView)

    expect(view.text()).toContain('61.150.000 ₫')
    expect(view.text()).toContain('(2 tài khoản đang hoạt động)')
    view.unmount()
  })

  it('leaves closed accounts out of the total and the count', async () => {
    const accounts = [
      { ...account, balance: '1000' },
      { ...account, accountId: 'acc-2', balance: '5000', status: 'CLOSED' },
    ]
    stubFetch(({ url }) => (url === '/api/me' ? [200, { displayName: 'Demo' }] : [200, accounts]))
    const view = await mount(DashboardView)

    expect(view.text()).toContain('1.000 ₫')
    expect(view.text()).not.toContain('6.000 ₫')
    expect(view.text()).toContain('(1 tài khoản đang hoạt động)')
    view.unmount()
  })

  it('shows no total when loading fails', async () => {
    stubFetch(() => [503, { code: 'SERVICE_UNAVAILABLE', message: '' }])
    const view = await mount(DashboardView)

    expect(view.text()).toContain('Không tải được thông tin tài khoản')
    expect(view.text()).toContain('—')
    expect(view.text()).not.toContain('₫')
    view.unmount()
  })
})
