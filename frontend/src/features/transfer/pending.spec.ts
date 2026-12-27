import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createPendingStore, forgetPending, latestPendingFor, rememberPending } from './pending'

const body = { sourceAccountId: 'acc-1', destinationAccountNumber: '900000000001', amount: '1000' }
const other = { ...body, amount: '2000' }

describe('pending transfers', () => {
  beforeEach(() => sessionStorage.clear())

  it('reuses the key for the same body and keeps it while another one is added', () => {
    const first = rememberPending(body)
    const second = rememberPending(other)

    expect(first.reused).toBe(false)
    expect(second.key).not.toBe(first.key)
    expect(rememberPending(body)).toEqual({ key: first.key, reused: true })
  })

  it('issues a new key once the transfer is settled', () => {
    const { key } = rememberPending(body)
    forgetPending(key)

    expect(rememberPending(body).key).not.toBe(key)
    expect(latestPendingFor(['acc-1'])?.key).not.toBe(key)
  })

  it('expires entries after 24 hours', () => {
    const now = Date.now()
    const clock = vi.spyOn(Date, 'now').mockReturnValue(now)
    const { key } = rememberPending(body)

    clock.mockReturnValue(now + 24 * 3600_000 - 1)
    expect(rememberPending(body).key).toBe(key)
    clock.mockReturnValue(now + 24 * 3600_000)
    expect(latestPendingFor(['acc-1'])).toBeNull()
    expect(sessionStorage.length).toBe(0)
  })

  it('hides another account owner entry but keeps it for when they come back', () => {
    const { key } = rememberPending(body)

    expect(latestPendingFor(['acc-of-someone-else'])).toBeNull()
    expect(latestPendingFor(['acc-1'])?.key).toBe(key)
  })

  it('keeps the same key when sessionStorage can be read but not written', () => {
    const full = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('full', 'QuotaExceededError')
    })
    const store = createPendingStore<{ sourceAccountId: string }>('test.pending')

    const first = store.remember({ sourceAccountId: 'a' })
    const again = store.remember({ sourceAccountId: 'a' })

    full.mockRestore()
    expect(again).toEqual({ key: first.key, reused: true })
  })

  it('ignores corrupted storage', () => {
    sessionStorage.setItem('bank.pendingTransfers', '{not json')

    expect(() => rememberPending(body)).not.toThrow()
  })
})
