import { ArrowUpRight, Ticket as TicketIcon } from '@phosphor-icons/react'
import { Link } from 'react-router-dom'
import { humanize, type Ticket } from '../../../lib/api'
import { Pager, StatusBadge } from '../../../components/Workspace'

export function TicketList({ tickets, page, totalPages, onPageChange, filtered }: {
  tickets: Ticket[]; page: number; totalPages: number; onPageChange: (page: number) => void; filtered: boolean
}) {
  if (!tickets.length) return <div className="data-state">
    <TicketIcon size={30} className="empty-icon" aria-hidden="true"/>
    <h3>{filtered ? 'No tickets match these filters' : 'No tickets yet'}</h3>
    <p>{filtered ? 'Change or clear the filters to see more tickets.' : 'Create a ticket for an order when you need help.'}</p>
    {!filtered && <Link to="/tickets/new" className="secondary-link">Create a ticket</Link>}
  </div>
  return <>
    <div className="table-scroll">
      <table aria-labelledby="ticket-results-heading">
        <thead><tr>{['Ticket', 'Status', 'Priority', 'Category', 'Order'].map(label => <th key={label} scope="col">{label}</th>)}</tr></thead>
        <tbody>{tickets.map(ticket => <tr key={ticket.id}>
          <td data-label="Ticket"><Link className="table-primary ticket-row-link" to={`/tickets/${ticket.id}`}>
            Ticket #{ticket.id}<ArrowUpRight size={15} aria-hidden="true"/>
          </Link></td>
          <td data-label="Status"><StatusBadge value={ticket.status}/></td>
          <td data-label="Priority"><StatusBadge value={ticket.priority}/></td>
          <td data-label="Category">{humanize(ticket.category)}</td>
          <td data-label="Order"><Link className="ticket-order-link" to={`/orders/${ticket.orderId}`}>Order #{ticket.orderId}</Link></td>
        </tr>)}</tbody>
      </table>
    </div>
    <Pager page={page} totalPages={totalPages} onChange={onPageChange}/>
  </>
}
