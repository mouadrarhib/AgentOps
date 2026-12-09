// @vitest-environment jsdom
import { afterEach, expect, it, vi } from 'vitest'
import { act, cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import App from '../../App'

const identity = { id: 4, email: 'member@example.test', role: 'CUSTOMER' }
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
afterEach(() => { cleanup(); vi.unstubAllGlobals(); window.history.replaceState({}, '', '/') })

it('protects routes, signs in, restores a cookie session after remount, and signs out', async () => {
  let signedIn = false
  const calls: string[] = []
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push(`${init?.method || 'GET'} ${url}`)
    if (url === '/api/auth/csrf') return json({ headerName: 'X-XSRF-TOKEN', token: 'csrf-test' })
    if (url === '/api/auth/me') return signedIn ? json(identity) : json({ detail: 'Unauthorized' }, 401)
    if (url === '/api/auth/refresh') return json({ detail: 'Invalid refresh token' }, 401)
    if (url === '/orders?page=0&size=10') return json({ content: [{ id: 7, reference: 'ORD-34567890ABCDEF12', customerId: 4, status: 'PENDING', createdAt: '2026-10-15T12:00:00Z', updatedAt: '2026-10-15T12:00:00Z' }], page: 0, size: 10, totalElements: 1, totalPages: 1 })
    if (url === '/api/auth/login') { signedIn = true; return json({ user: identity }) }
    if (url === '/api/auth/logout') { signedIn = false; return new Response(null, { status: 204 }) }
    throw new Error(`Unexpected request: ${url}`)
  }))
  window.history.replaceState({}, '', '/orders')
  const first = render(<App />)
  await screen.findByRole('heading', { name: 'Welcome back' })
  expect(window.location.pathname).toBe('/login')
  const user = userEvent.setup()
  await user.type(screen.getByLabelText('Email address'), identity.email)
  await user.type(screen.getByLabelText('Password'), 'password123')
  await user.click(screen.getByRole('button', { name: 'Open my workspace' }))
  await screen.findByRole('heading', { name: 'Orders' })
  await screen.findByRole('link', { name: 'ORD-34567890ABCDEF12' })
  expect(window.location.pathname).toBe('/orders')
  first.unmount()

  render(<App />)
  await screen.findByRole('heading', { name: 'Orders' })
  await screen.findByRole('link', { name: 'ORD-34567890ABCDEF12' })
  expect(calls.filter(call => call === 'GET /api/auth/me')).toHaveLength(2)
  await user.click(screen.getByRole('button', { name: 'Sign out' }))
  const dialog = await screen.findByRole('dialog')
  await user.click(within(dialog).getByRole('button', { name: 'Sign out' }))
  await screen.findByRole('heading', { name: 'Welcome back' })
  await waitFor(() => expect(window.location.pathname).toBe('/login'))
  expect(calls).toContain('POST /api/auth/logout')
})

it('isolates cached conversations and late chat replies when switching accounts in the same tab', async () => {
  const other = { id: 5, email: 'other@example.test', role: 'CUSTOMER' }
  let signedIn: typeof identity | null = identity
  const createdAt = '2026-10-15T12:00:00Z'
  const first = { id: 41, userId: identity.id, createdAt }
  const second = { id: 82, userId: other.id, createdAt }
  const firstMessage = { id: 1, conversationId: first.id, role: 'ASSISTANT', content: 'First account private reply', createdAt }
  let finishChat!: (response: Response) => void
  const pendingChat = new Promise<Response>(resolve => { finishChat = resolve })
  const fetchMock = vi.fn(async (url: string) => {
    if (url === '/api/auth/csrf') return json({ headerName: 'X-XSRF-TOKEN', token: 'csrf-test' })
    if (url === '/api/auth/me') return json(signedIn)
    if (url === '/api/auth/login') { signedIn = other; return json({ user: other }) }
    if (url === '/api/auth/logout') { signedIn = null; return new Response(null, { status: 204 }) }
    if (url === '/agent/conversations?page=0&size=30') {
      return json({ content: [signedIn?.id === identity.id ? first : second], page: 0, size: 30, totalElements: 1, totalPages: 1 })
    }
    if (url === `/agent/conversations/${first.id}?page=0&size=100`) {
      if (signedIn?.id !== identity.id) return json({ detail: 'Conversation not found.' }, 404)
      return json({ conversation: first, messages: [firstMessage], approvals: [], page: 0, size: 100, totalElements: 1, totalPages: 1 })
    }
    if (url === '/agent/chat') return pendingChat
    throw new Error(`Unexpected request: ${url}`)
  })
  vi.stubGlobal('fetch', fetchMock)
  window.history.replaceState({}, '', `/assistant/${first.id}`)
  render(<App />)
  await screen.findByText(firstMessage.content)
  await screen.findByRole('button', { name: /Conversation #41/ })

  const user = userEvent.setup()
  await user.click(screen.getByRole('button', { name: /New chat/ }))
  await user.type(screen.getByLabelText('Message AgentOps'), 'Show my orders')
  await user.click(screen.getByRole('button', { name: 'Send message' }))
  await waitFor(() => expect(fetchMock).toHaveBeenCalledWith('/agent/chat', expect.anything()))

  await user.click(screen.getByRole('button', { name: 'Sign out' }))
  await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Sign out' }))
  await user.type(await screen.findByLabelText('Email address'), other.email)
  await user.type(screen.getByLabelText('Password'), 'password123')
  await user.click(screen.getByRole('button', { name: 'Open my workspace' }))
  await screen.findByRole('button', { name: /Conversation #82/ })
  expect(screen.queryByRole('button', { name: /Conversation #41/ })).toBeNull()
  expect(screen.queryByText(firstMessage.content)).toBeNull()

  await act(async () => finishChat(json({ conversationId: 90, toolCalls: 1, approvals: [] })))
  expect(window.location.pathname).toBe('/assistant')

  act(() => {
    window.history.pushState({}, '', `/assistant/${first.id}`)
    window.dispatchEvent(new PopStateEvent('popstate'))
  })
  await screen.findByText('Conversation not found.')
  expect(screen.queryByText(firstMessage.content)).toBeNull()
})
