// Tiện ích cho test. Mọi số tài khoản, token, mật khẩu ở đây và trong test đều là dữ liệu giả.
import { createPinia, setActivePinia } from 'pinia'
import { createApp, nextTick, type Component } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { vi } from 'vitest'

export interface Call {
  url: string
  method: string
  headers: Headers
  body: any
}

/** Thay fetch bằng handler; handler trả [status, body] hoặc ném lỗi để giả rớt mạng. */
export function stubFetch(handler: (call: Call) => [number, unknown?] | Promise<[number, unknown?]>) {
  const calls: Call[] = []
  vi.stubGlobal('fetch', async (url: string, init: RequestInit = {}) => {
    const call = {
      url,
      method: init.method ?? 'GET',
      headers: new Headers(init.headers),
      body: init.body ? JSON.parse(String(init.body)) : undefined,
    }
    calls.push(call)
    const [status, body] = await handler(call)
    return new Response(body === undefined ? null : JSON.stringify(body), { status })
  })
  return calls
}

export async function flush() {
  for (let i = 0; i < 5; i++) await new Promise((r) => setTimeout(r, 0))
  await nextTick()
}

/** `route` chỉ cần khi view đọc tham số đường dẫn. */
export async function mount(view: Component, route = { pattern: '/:any(.*)*', path: '/' }) {
  const pinia = createPinia()
  setActivePinia(pinia)
  const empty = { render: () => null }
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: route.pattern, component: empty }] })
  await router.push(route.path)
  const el = document.createElement('div')
  document.body.appendChild(el)
  const app = createApp(view)
  app.use(pinia).use(router).mount(el)
  await flush()

  return {
    el,
    text: () => el.textContent ?? '',
    button(label: string) {
      const found = [...el.querySelectorAll('button')].find((b) => b.textContent?.includes(label))
      if (!found) throw new Error(`Không thấy nút "${label}"`)
      return found
    },
    async type(selector: string, value: string) {
      const input = el.querySelector<HTMLInputElement>(selector)!
      input.value = value
      input.dispatchEvent(new Event('input'))
      await nextTick()
    },
    async submit() {
      el.querySelector('form')!.dispatchEvent(new Event('submit', { cancelable: true }))
      await flush()
    },
    unmount() {
      app.unmount()
      el.remove()
    },
  }
}
