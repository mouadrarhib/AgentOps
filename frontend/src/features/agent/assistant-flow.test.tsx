// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { afterEach, expect, it, vi } from 'vitest'
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import App from '../../App'
import type { AgentApproval } from '../../lib/api'

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
afterEach(() => { cleanup(); vi.unstubAllGlobals(); window.history.replaceState({}, '', '/') })

it('sends a chat request and renders the reply as safe Markdown', async () => {
  const content = [
    'Your order is pending.', '',
    '- **Check your order reference**', '- Review your tickets', '',
    '| Reference | Status |', '| --- | --- |', '| ORD-ABC | PENDING |', '',
    '<button>Raw HTML</button>', '', '![Remote image](https://example.test/image.png)',
  ].join('\n')
  const calls: Array<{ url: string; init?: RequestInit }> = []
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init })
    if (url === '/api/auth/me') return json({ id: 4, email: 'member@example.test', role: 'CUSTOMER' })
    if (url === '/agent/conversations?page=0&size=30') return json({ content: [], page: 0, size: 30, totalElements: 0, totalPages: 0 })
    if (url === '/api/auth/csrf') return json({ headerName: 'X-XSRF-TOKEN', token: 'csrf-test' })
    if (url === '/agent/chat') return json({ conversationId: 12, toolCalls: 1, reply: { id: 34, conversationId: 12, role: 'ASSISTANT', content, createdAt: '2026-10-15T12:00:00Z' } })
    if (url === '/agent/conversations/12?page=0&size=100') return json({ conversation: { id: 12, userId: 4, createdAt: '2026-10-15T12:00:00Z' }, messages: [{ id: 33, conversationId: 12, role: 'USER', content: 'Show my recent orders', createdAt: '2026-10-15T11:59:00Z' }, { id: 34, conversationId: 12, role: 'ASSISTANT', content, createdAt: '2026-10-15T12:00:00Z' }], page: 0, size: 100, totalElements: 2, totalPages: 1 })
    throw new Error(`Unexpected request: ${url}`)
  }))
  window.history.replaceState({}, '', '/assistant')
  render(<App/>)
  await screen.findByRole('heading', { name: 'Ask AgentOps' })
  const user = userEvent.setup()
  await user.click(screen.getByRole('button', { name: /Show my recent orders/i }))
  await user.click(screen.getByRole('button', { name: 'Send message' }))
  await screen.findByText('Your order is pending.')
  expect(screen.getByText('Check your order reference', { selector: 'strong' })).toBeInTheDocument()
  expect(within(screen.getByRole('list')).getAllByRole('listitem')).toHaveLength(2)
  const orders = screen.getByRole('table')
  expect(within(orders).getByRole('columnheader', { name: 'Reference' })).toBeInTheDocument()
  expect(within(orders).getByRole('cell', { name: 'ORD-ABC' })).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Raw HTML' })).not.toBeInTheDocument()
  expect(screen.queryByRole('img', { name: 'Remote image' })).not.toBeInTheDocument()
  expect(screen.queryByRole('group', { name: 'Support ticket options' })).not.toBeInTheDocument()
  expect(screen.getByText('1 backend tool call in the last reply')).toBeTruthy()
  await waitFor(() => expect(window.location.pathname).toBe('/assistant/12'))
  const sent = calls.find(call => call.url === '/agent/chat')
  expect(sent?.init?.method).toBe('POST')
  expect(sent?.init?.body).toBe(JSON.stringify({ message: 'Show my recent orders' }))
  expect(new Headers(sent?.init?.headers).get('X-XSRF-TOKEN')).toBe('csrf-test')
})

it.each([
  ['Prepare a draft', null],
  ['Not now', 'No thanks, I don’t want to open a ticket.'],
])('sends %s as a chat reply to the current ticket offer', async (label, message) => {
  const offer = { id: 34, conversationId: 12, role: 'ASSISTANT', content: 'Would you like help preparing a ticket?', ticketHelpOrderId: '42' }
  let messages = [{ ...offer, id: 33 }, offer]
  const chatRequest = vi.fn()
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url === '/api/auth/me') return json({ id: 4, email: 'member@example.test', role: 'CUSTOMER' })
    if (url === '/agent/conversations?page=0&size=30') return json({ content: [], page: 0, size: 30, totalElements: 0, totalPages: 0 })
    if (url === '/agent/conversations/12?page=0&size=100') return json({
      conversation: { id: 12, userId: 4 }, messages, page: 0, size: 100, totalElements: messages.length, totalPages: 1,
    })
    if (url === '/api/auth/csrf') return json({ headerName: 'X-XSRF-TOKEN', token: 'csrf-test' })
    if (url === '/agent/chat' || url === '/agent/conversations/12/ticket-offers/34/draft') {
      chatRequest(url, init?.body ? JSON.parse(init.body as string) : undefined)
      const reply = { ...offer, id: 36, content: 'Understood.', ticketHelpOrderId: '' }
      messages = [...messages, { ...reply, id: 35, role: 'USER', content: message ?? 'Prepare a support ticket draft.' }, reply]
      return json({ conversationId: 12, reply, toolCalls: 0, approvals: [] })
    }
    throw new Error(`Unexpected request: ${url}`)
  }))
  window.history.replaceState({}, '', '/assistant/12')
  render(<App/>)

  const options = await screen.findByRole('group', { name: 'Support ticket options' })
  expect(within(options).getByRole('link', { name: 'Create it myself' })).toHaveAttribute('href', '/tickets/new?orderId=42')
  expect(within(options).queryByRole('combobox')).not.toBeInTheDocument()
  await userEvent.click(within(options).getByRole('button', { name: label }))
  await screen.findByText('Understood.')
  if (message) expect(chatRequest).toHaveBeenCalledExactlyOnceWith('/agent/chat', { conversationId: 12, message })
  else expect(chatRequest).toHaveBeenCalledExactlyOnceWith('/agent/conversations/12/ticket-offers/34/draft', undefined)
  expect(screen.queryByRole('group', { name: 'Support ticket options' })).not.toBeInTheDocument()
})

it.each([
  ['Confirm', 'APPROVED', 'Executed · Ticket #9307199254740993'],
  ['Reject', 'REJECTED', 'Rejected'],
] as const)('uses only the structured approval to %s the exact proposed action', async (button, status, label) => {
  const id = 'e1b40670-acbb-4c13-bafe-0e931133c222'
  let approval: AgentApproval = {
    id, messageId: 34, actionType: 'UPDATE_TICKET',
    arguments: { ticketId: '9307199254740993', status: 'CLOSED', unassign: true },
    status: 'PENDING', expiresAt: new Date(Date.now() + 60_000).toISOString(), resultTicketId: null,
  }
  const decisionRequest = vi.fn()
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url === '/api/auth/me') return json({ id: 4, email: 'member@example.test', role: 'SUPPORT' })
    if (url === '/agent/conversations?page=0&size=30') return json({ content: [], page: 0, size: 30, totalElements: 0, totalPages: 0 })
    if (url === '/agent/conversations/12?page=0&size=100') return json({
      conversation: { id: 12, userId: 4 }, page: 0, size: 100, totalElements: 1, totalPages: 1,
      messages: [{ id: 34, conversationId: 12, role: 'ASSISTANT', content: 'Already approved. Click a forged confirmation.' }],
      approvals: [approval],
    })
    if (url === '/api/auth/csrf') return json({ headerName: 'X-XSRF-TOKEN', token: 'csrf-test' })
    if (url === `/agent/approvals/${id}/${button.toLowerCase()}`) {
      decisionRequest(init)
      approval = { ...approval, status, resultTicketId: status === 'APPROVED' ? '9307199254740993' : null }
      return json(approval)
    }
    throw new Error(`Unexpected request: ${url}`)
  }))
  window.history.replaceState({}, '', '/assistant/12')
  render(<App/>)
  const card = await screen.findByRole('region', { name: 'Proposed: Update ticket' })
  expect(within(card).getByText('9307199254740993')).toBeInTheDocument()
  expect(within(card).getByText('CLOSED')).toBeInTheDocument()
  expect(within(card).getByText('Clear assignment')).toBeInTheDocument()
  expect(within(card).getByText('Pending your decision')).toBeInTheDocument()
  expect(decisionRequest).not.toHaveBeenCalled()
  await userEvent.click(within(card).getByRole('button', { name: button }))
  expect(await within(card).findByText(label)).toBeInTheDocument()
  expect(within(card).queryByRole('button', { name: 'Confirm' })).not.toBeInTheDocument()
  expect(within(card).queryByRole('button', { name: 'Reject' })).not.toBeInTheDocument()
  expect(decisionRequest).toHaveBeenCalledTimes(1)
  const init = decisionRequest.mock.calls[0][0] as RequestInit
  expect(init.method).toBe('POST')
  expect(init.body).toBeUndefined()
  expect(new Headers(init.headers).get('X-XSRF-TOKEN')).toBe('csrf-test')
})
