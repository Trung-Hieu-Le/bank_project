import { describe, expect, it } from 'vitest'
import { flush, mount, stubFetch } from '@/test/support'
import { useNotificationStore } from '../store'
import NotificationsView from './NotificationsView.vue'

const debit = {
  id: 'n-1',
  transferRef: 't-1',
  direction: 'DEBIT',
  amount: '500000',
  currency: 'VND',
  balanceAfter: '1500000',
  note: '<img src=x onerror="alert(1)">',
  accountMasked: '********0002',
  counterpartyMasked: '********0017',
  occurredAt: '2026-12-24T03:00:00Z',
  read: false,
}
const credit = { ...debit, id: 'n-2', direction: 'CREDIT', balanceAfter: null, note: null, read: true }

function backend() {
  return stubFetch(({ url, method }) => {
    if (method === 'POST') return [204]
    const page = url.includes('page=1') ? 1 : 0
    const size = url.includes('size=1&') || url.endsWith('size=1') ? 1 : 20
    return [200, { items: page === 0 ? [debit] : [debit, credit], page, size, hasNext: page === 0, unreadCount: 1 }]
  })
}

const rows = (el: HTMLElement) => [...el.querySelectorAll<HTMLButtonElement>('li button')]

describe('NotificationsView', () => {
  it('shows sign, balance and note as text, and hides missing balance and note', async () => {
    backend()
    const view = await mount(NotificationsView)

    expect(rows(view.el)[0].textContent).toContain('-500.000 ₫')
    expect(view.text()).toContain('Số dư: 1.500.000 ₫')
    expect(view.text()).toContain('Nội dung: <img src=x onerror="alert(1)">')
    expect(view.el.querySelector('img')).toBeNull()

    view.button('Tải thêm').click()
    await flush()
    expect(rows(view.el)).toHaveLength(2) // dòng lặp giữa hai trang bị bỏ
    expect(rows(view.el)[1].textContent).toContain('+500.000 ₫')
    expect(rows(view.el)[1].textContent).not.toContain('Số dư')
    expect(rows(view.el)[1].textContent).not.toContain('Nội dung')
    view.unmount()
  })

  it('renders interbank kinds with their own wording and sign', async () => {
    const external = { ...debit, note: null, counterpartyMasked: 'DEMOB ******7890' }
    const items = [
      { ...external, id: 'i-1', kind: 'SENT', balanceAfter: null },
      { ...external, id: 'i-2', kind: 'REFUNDED', direction: 'CREDIT' },
      { ...external, id: 'i-3', kind: 'RECEIVED', direction: 'CREDIT', counterpartyMasked: 'DEMOC' },
    ]
    stubFetch(() => [200, { items, page: 0, size: 20, hasNext: false, unreadCount: 3 }])
    const view = await mount(NotificationsView)

    const texts = rows(view.el).map((r) => r.textContent!.replace(/\s+/g, ' '))
    expect(texts[0]).toContain('-500.000 ₫')
    expect(texts[0]).toContain('chuyển liên ngân hàng đến DEMOB ******7890')
    expect(texts[1]).toContain('+500.000 ₫')
    expect(texts[1]).toContain('được hoàn tiền từ lệnh chuyển đến DEMOB ******7890')
    expect(texts[2]).toContain('+500.000 ₫')
    expect(texts[2]).toContain('nhận liên ngân hàng từ DEMOC')
    view.unmount()
  })

  it('marks one as read on click, only once', async () => {
    const calls = backend()
    const view = await mount(NotificationsView)

    rows(view.el)[0].click()
    await flush()
    rows(view.el)[0].click()
    await flush()

    expect(calls.filter((c) => c.method === 'POST').map((c) => c.url)).toEqual(['/api/notifications/n-1/read'])
    expect(rows(view.el)[0].dataset.unread).toBe('false')
    view.unmount()
  })

  it('marks all as read', async () => {
    const calls = backend()
    const view = await mount(NotificationsView)

    view.button('Đọc tất cả').click()
    await flush()

    expect(calls.at(-1)!.url).toBe('/api/notifications/read-all')
    expect(view.el.querySelector('[data-unread="true"]')).toBeNull()
    expect(view.button('Đọc tất cả').disabled).toBe(true)
    view.unmount()
  })

  it('shows a new notification on top when the unread count grows while the page is open', async () => {
    let items = [debit]
    stubFetch(() => [200, { items, page: 0, size: 20, hasNext: false, unreadCount: items.length }])
    const view = await mount(NotificationsView)
    expect(rows(view.el)).toHaveLength(1)

    items = [{ ...debit, id: 'n-3', amount: '900000' }, debit]
    useNotificationStore().setUnread(2)
    await flush()

    expect(rows(view.el)).toHaveLength(2)
    expect(rows(view.el)[0].textContent).toContain('-900.000 ₫')
    view.unmount()
  })
})
