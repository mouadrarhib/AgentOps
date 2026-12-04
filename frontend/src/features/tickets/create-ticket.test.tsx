// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, expect, it, vi } from 'vitest'
import App from '../../App'
import type { Order } from '../../lib/api'

const recent: Order = {
  id: 42, reference: 'ORD-6F938287D42F712B', customerId: 2, status: 'PENDING',
  createdAt: '2026-11-25T12:00:00Z', updatedAt: '2026-11-25T12:00:00Z',
}
const earlier: Order = { ...recent, id: 16, reference: 'ORD-9B987D2AD4362BA2', status: 'DELIVERED' }
const json = (body: unknown) => new Response(JSON.stringify(body), { headers: { 'Content-Type': 'application/json' } })

afterEach(() => { cleanup(); vi.unstubAllGlobals(); window.history.replaceState({}, '', '/') })

function openTicketForm(path: string) {
  const create = vi.fn()
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url === '/api/auth/me') return json({ id: 2, email: 'customer@example.test', role: 'CUSTOMER' })
    if (url === '/orders?page=0&size=20') return json({ content: [recent], page: 0, totalPages: 2 })
    if (url === '/orders?page=1&size=20') return json({ content: [earlier], page: 1, totalPages: 2 })
    if (url === '/orders/16') return json(earlier)
    if (url === '/api/auth/csrf') return json({ headerName: 'X-XSRF-TOKEN', token: 'csrf-test' })
    const ticket = { id: 9, orderId: 16, customerId: 2, category: 'ORDER', priority: 'NORMAL', status: 'OPEN' }
    if (url === '/tickets' && init?.method === 'POST') { create(JSON.parse(init.body as string)); return json(ticket) }
    if (url === '/tickets/9') return json(ticket)
    throw new Error(`Unexpected request: ${url}`)
  }))
  window.history.replaceState({}, '', path)
  render(<App/>)
  return create
}

it('lists orders by reference across pages and submits the selected order ID', async () => {
  const create = openTicketForm('/tickets/new')
  const user = userEvent.setup()
  const picker = await screen.findByRole('combobox', { name: 'Order' })
  await within(picker).findByRole('option', { name: new RegExp(recent.reference) })
  expect(screen.getByRole('button', { name: 'Create ticket' })).toBeDisabled()
  await user.click(screen.getByRole('button', { name: 'Load more orders' }))
  const option = await within(picker).findByRole('option', { name: new RegExp(earlier.reference) })
  await user.selectOptions(picker, option)
  await user.click(screen.getByRole('button', { name: 'Create ticket' }))
  const dialog = await screen.findByRole('dialog', { name: 'Create support ticket?' })
  expect(within(dialog).getByText(`Order ${earlier.reference} · Category: Order`)).toBeInTheDocument()
  await user.click(within(dialog).getByRole('button', { name: 'Create ticket' }))
  await screen.findByText('Ticket created successfully.')
  expect(create).toHaveBeenCalledWith({ orderId: 16, category: 'ORDER' })
})

it('preselects a linked order by reference even if it is outside the first page', async () => {
  openTicketForm('/tickets/new?orderId=16')
  const option = await screen.findByRole('option', { name: new RegExp(earlier.reference), selected: true })
  expect(option).toHaveValue('16')
})
