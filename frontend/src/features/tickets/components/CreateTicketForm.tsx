import { useState, type FormEvent } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { Button } from '../../../components/motion/button/base'
import { ConfirmDialog } from '../../../components/ConfirmDialog'
import { dateLabel, humanize, ticketCategories } from '../../../lib/api'
import { ApiError, errorMessage } from '../../../lib/http'
import { useOrder, useOrderOptions } from '../../orders/hooks/use-orders'
import { useCreateTicket } from '../hooks/use-tickets'
import type { TicketCategory } from '../types'

export function CreateTicketForm() {
  const [search] = useSearchParams()
  const navigate = useNavigate()
  const linkedOrderId = Number(search.get('orderId'))
  const [orderId, setOrderId] = useState(linkedOrderId > 0 ? String(linkedOrderId) : '')
  const [category, setCategory] = useState<TicketCategory>('ORDER')
  const [validation, setValidation] = useState('')
  const [confirmOpen, setConfirmOpen] = useState(false)
  const mutation = useCreateTicket()
  const orders = useOrderOptions()
  const available = new Map(orders.data?.pages.flatMap(page => page.content).map(order => [order.id, order]))
  const linkedOrder = useOrder(linkedOrderId, Number.isSafeInteger(linkedOrderId) && !available.has(linkedOrderId))
  if (linkedOrder.data) available.set(linkedOrder.data.id, linkedOrder.data)
  const selected = available.get(Number(orderId))
  const orderError = orders.error ?? (orderId === String(linkedOrderId) && !selected ? linkedOrder.error : null)
  const fieldErrors = mutation.error instanceof ApiError ? mutation.error.fields : []

  function submit(event: FormEvent) {
    event.preventDefault()
    setValidation('')
    if (!selected) {
      setValidation('Select an order.')
      return
    }
    mutation.reset()
    setConfirmOpen(true)
  }

  function createTicket() {
    if (!selected) return
    mutation.mutate({ orderId: selected.id, category }, {
      onSuccess: ticket => navigate(`/tickets/${ticket.id}`, { replace: true, state: { created: true } }),
      onError: () => setConfirmOpen(false),
    })
  }

  return <section className="content-panel form-panel">
    <form onSubmit={submit} noValidate>
      <label htmlFor="ticket-order">Order</label>
      <select id="ticket-order" required aria-describedby="ticket-order-hint" value={selected ? orderId : ''}
        disabled={available.size === 0} onChange={event => { setOrderId(event.target.value); setValidation('') }}>
        <option value="">{orders.isPending && !available.size ? 'Loading orders…' : 'Select an order'}</option>
        {[...available.values()].map(order => <option key={order.id} value={order.id}>
          {order.reference} · {dateLabel(order.createdAt)} · {humanize(order.status)}
        </option>)}
      </select>
      <p id="ticket-order-hint" className="field-hint">
        {orders.isSuccess && available.size === 0 ? 'No orders are available for your account.' : 'Choose an order by its reference.'}
        {' '}<Link to="/orders">View orders</Link>
      </p>
      {orderError && <div className="form-error" role="alert">{errorMessage(orderError)}</div>}
      {(orders.hasNextPage || orders.isLoadingError) && <Button type="button" variant="outline" disabled={orders.isFetching}
        onClick={() => void (orders.isLoadingError ? orders.refetch() : orders.fetchNextPage())}>
        {orders.isLoadingError ? 'Retry loading orders' : orders.isFetchingNextPage ? 'Loading orders…' : 'Load more orders'}
      </Button>}
      {fieldErrors.filter(field => field.field === 'orderId').map((field, index) => <span className="field-error" key={index}>{field.message}</span>)}
      <label htmlFor="ticket-category">Category</label>
      <select id="ticket-category" required value={category} onChange={event => setCategory(event.target.value as TicketCategory)}>{ticketCategories.map(value => <option key={value} value={value}>{humanize(value)}</option>)}</select>
      {fieldErrors.filter(field => field.field === 'category').map((field, index) => <span className="field-error" key={index}>{field.message}</span>)}
      {(validation || mutation.error) && <div className="form-error" role="alert">{validation || errorMessage(mutation.error)}{fieldErrors.length > 0 && <ul>{fieldErrors.map((field, index) => <li key={index}>{field.field}: {field.message}</li>)}</ul>}</div>}
      <Button type="submit" disabled={!selected || mutation.isPending}>{mutation.isPending ? 'Creating ticket…' : 'Create ticket'}</Button>
    </form>
    <ConfirmDialog open={confirmOpen && !!selected} title="Create support ticket?" description={`Order ${selected?.reference} · Category: ${humanize(category)}`} confirmLabel="Create ticket" pending={mutation.isPending} onCancel={() => setConfirmOpen(false)} onConfirm={createTicket}/>
  </section>
}
