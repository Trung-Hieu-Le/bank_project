import { describe, expect, it } from 'vitest'
import HistoryView from '@/features/account/views/HistoryView.vue'
import { mount, stubFetch } from '@/test/support'
import InterbankOrderView from './InterbankOrderView.vue'

const base = { transferRef: 'ib-1', amount: '1000', completedAt: '2026-12-25T01:00:00Z', type: 'INTERBANK', bankCode: 'DEMOB' }
const sent = { ...base, direction: 'DEBIT', counterpartyMasked: '****7890', status: 'PENDING', postingKind: 'ORIGINAL' }
const refund = { ...base, direction: 'CREDIT', counterpartyMasked: '****7890', status: 'FAILED', postingKind: 'REVERSAL' }
const received = { ...base, transferRef: 'ib-2', direction: 'CREDIT', counterpartyMasked: 'DEMOB', status: 'COMPLETED', postingKind: 'ORIGINAL' }

describe('account history: interbank rows', () => {
  it('labels sent, refund and received rows and links only own orders', async () => {
    stubFetch(() => [200, { items: [sent, refund, received], page: 0, size: 20, hasNext: false }])
    const view = await mount(HistoryView)
    const rows = [...view.el.querySelectorAll('li')].map((li) => li.textContent!.replace(/\s+/g, ' '))

    expect(rows[0]).toContain('Chuyển liên ngân hàng tới DEMOB ****7890')
    expect(rows[0]).toContain('Đang xử lý')
    expect(rows[0]).toContain('Xem lệnh')
    expect(rows[1]).toContain('Hoàn tiền')
    expect(rows[1]).toContain('Xem lệnh')
    expect(rows[1]).not.toContain('Không thành công')
    expect(rows[2]).toContain('Nhận liên ngân hàng từ DEMOB')
    expect(rows[2]).not.toContain('DEMOB DEMOB')
    expect(rows[2]).not.toContain('Xem lệnh')
    view.unmount()
  })
})

describe('order detail', () => {
  const route = { pattern: '/interbank/:ref', path: '/interbank/ib-1' }

  it('shows the order with the bank name', async () => {
    stubFetch(({ url }) =>
      url === '/api/interbank/banks'
        ? [200, [{ code: 'DEMOB', name: 'Demo Bank' }]]
        : [200, { ...sent, status: 'COMPLETED', accountNumber: '****7890', createdAt: base.completedAt }],
    )
    const view = await mount(InterbankOrderView, route)

    expect(view.text()).toContain('Chuyển tiền thành công')
    expect(view.text()).toContain('Demo Bank')
    view.unmount()
  })

  it('reports an unknown order', async () => {
    stubFetch(() => [404, { code: 'TRANSFER_NOT_FOUND', message: '' }])
    const view = await mount(InterbankOrderView, route)

    expect(view.text()).toContain('Không tìm thấy lệnh chuyển')
    view.unmount()
  })
})
