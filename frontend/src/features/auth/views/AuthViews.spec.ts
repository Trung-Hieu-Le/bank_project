import { describe, expect, it } from 'vitest'
import { mount, stubFetch } from '@/test/support'
import LoginView from './LoginView.vue'
import RegisterView from './RegisterView.vue'

describe.each([
  ['LoginView', LoginView],
  ['RegisterView', RegisterView],
])('%s: field errors', (_, view) => {
  it('are linked to the input and kept out of its label', async () => {
    const message = 'Vui lòng nhập số điện thoại'
    stubFetch(() => [400, { code: 'VALIDATION_ERROR', message: '', details: [{ field: 'phone', rule: 'REQUIRED' }] }])
    const page = await mount(view)
    const input = page.el.querySelector<HTMLInputElement>('input[type="tel"]')!
    expect(input.getAttribute('aria-invalid')).toBeNull()

    await page.submit()

    expect(input.getAttribute('aria-invalid')).toBe('true')
    const described = page.el.querySelector(`[id="${input.getAttribute('aria-describedby')}"]`)
    expect(described?.textContent).toContain(message)
    expect(input.labels![0].textContent?.trim()).toBe('Số điện thoại')
    page.unmount()
  })
})
