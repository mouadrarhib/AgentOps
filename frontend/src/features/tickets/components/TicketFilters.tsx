import { useState, type FormEvent } from 'react'
import { CaretDown, SlidersHorizontal } from '@phosphor-icons/react'
import { Button } from '../../../components/motion/button/base'
import { humanize, ticketCategories, ticketPriorities, ticketStatuses } from '../../../lib/api'
import type { TicketFilters } from '../types'

export function TicketFiltersBar({ filters, onChange, staff, filtered }: {
  filters: TicketFilters
  onChange: (filters: TicketFilters) => void
  staff: boolean
  filtered: boolean
}) {
  const [orderId, setOrderId] = useState('')
  const [customerId, setCustomerId] = useState('')
  const [assignedToId, setAssignedToId] = useState('')
  const [error, setError] = useState('')
  const lookupCount = [filters.orderId, filters.customerId, filters.assignedToId, filters.unassigned].filter(Boolean).length

  function clearFilters() {
    setOrderId('')
    setCustomerId('')
    setAssignedToId('')
    setError('')
    onChange({})
  }

  function applyIds(event: FormEvent) {
    event.preventDefault()
    const values = [orderId, customerId, assignedToId]
    if (values.some(value => value.trim() && (!Number.isSafeInteger(Number(value)) || Number(value) <= 0))) {
      setError('IDs must be positive whole numbers.')
      return
    }
    setError('')
    onChange({
      ...filters,
      orderId: orderId.trim() ? Number(orderId) : undefined,
      customerId: customerId.trim() ? Number(customerId) : undefined,
      assignedToId: assignedToId.trim() ? Number(assignedToId) : undefined,
    })
  }

  return <div className="ticket-filter-toolbar" role="group" aria-label="Ticket filters">
    <div className="filter-bar">
      <label>Status<select value={filters.status || ''} onChange={event => onChange({ ...filters, status: (event.target.value || undefined) as TicketFilters['status'] })}><option value="">All statuses</option>{ticketStatuses.map(value => <option key={value} value={value}>{humanize(value)}</option>)}</select></label>
      <label>Category<select value={filters.category || ''} onChange={event => onChange({ ...filters, category: (event.target.value || undefined) as TicketFilters['category'] })}><option value="">All categories</option>{ticketCategories.map(value => <option key={value} value={value}>{humanize(value)}</option>)}</select></label>
      <label>Priority<select value={filters.priority || ''} onChange={event => onChange({ ...filters, priority: (event.target.value || undefined) as TicketFilters['priority'] })}><option value="">All priorities</option>{ticketPriorities.map(value => <option key={value} value={value}>{humanize(value)}</option>)}</select></label>
      {(filtered || orderId || customerId || assignedToId) && <Button type="button" variant="ghost" size="sm" onClick={clearFilters}>Clear filters</Button>}
    </div>
    {staff && <details className="ticket-lookup">
      <summary><SlidersHorizontal size={16} aria-hidden="true" /> Advanced filters
        {lookupCount > 0 && <span className="ticket-lookup-count">{lookupCount} active</span>}
        <CaretDown className="ticket-lookup-caret" size={14} aria-hidden="true" />
      </summary>
      <form className="filter-bar filter-id-form" onSubmit={applyIds} noValidate>
      <label>Order ID<input inputMode="numeric" value={orderId} onChange={event => setOrderId(event.target.value)} placeholder="Any order"/></label>
      <label>Customer ID<input inputMode="numeric" value={customerId} onChange={event => setCustomerId(event.target.value)} placeholder="Any customer"/></label>
      <label>Assignee ID<input inputMode="numeric" value={assignedToId} disabled={filters.unassigned} onChange={event => setAssignedToId(event.target.value)} placeholder="Any assignee"/></label>
      <label className="filter-check"><input type="checkbox" checked={filters.unassigned || false} onChange={event => { setAssignedToId(''); setError(''); onChange({ ...filters, assignedToId: undefined, unassigned: event.target.checked || undefined }) }}/> Unassigned only</label>
      <Button type="submit" variant="outline" size="sm">Apply ID filters</Button>
      {error && <span className="filter-error" role="alert">{error}</span>}
      </form>
    </details>}
  </div>
}
