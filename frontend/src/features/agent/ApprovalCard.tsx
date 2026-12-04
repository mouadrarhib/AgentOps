import { useEffect, useId, useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { Button } from '../../components/motion/button/base'
import { api, type AgentApproval } from '../../lib/api'
import { errorMessage } from '../../lib/http'

const fieldLabels: Record<string, string> = {
  orderId: 'Order ID',
  ticketId: 'Ticket ID',
  category: 'Category',
  status: 'New status',
  priority: 'New priority',
  assignedToId: 'Assign to user ID',
  unassign: 'Clear assignment',
}

const statusLabels = {
  PENDING: 'Pending your decision',
  APPROVED: 'Executed',
  REJECTED: 'Rejected',
  EXPIRED: 'Expired',
}

export function ApprovalCard({ approval, conversationId }: { approval: AgentApproval; conversationId: number }) {
  const titleId = useId()
  const client = useQueryClient()
  const decision = useMutation({
    mutationFn: (choice: 'confirm' | 'reject') => api.decideApproval(approval.id, choice),
    onSuccess: result => {
      void client.invalidateQueries({ queryKey: ['conversation', conversationId] })
      if (result.status === 'APPROVED') {
        void client.invalidateQueries({ queryKey: ['tickets'] })
        void client.invalidateQueries({ queryKey: ['ticket'] })
      }
    },
  })
  const current = decision.data ?? approval
  const expiresAt = Date.parse(current.expiresAt)
  const [now, setNow] = useState(Date.now)
  useEffect(() => {
    if (current.status !== 'PENDING') return
    const timer = window.setTimeout(() => setNow(Date.now()), Math.max(0, expiresAt - Date.now()))
    return () => window.clearTimeout(timer)
  }, [current.status, expiresAt])
  const status = current.status === 'PENDING' && now >= expiresAt ? 'EXPIRED' : current.status

  return <section className="approval-card" aria-labelledby={titleId}>
    <strong id={titleId}>{current.actionType === 'CREATE_TICKET' ? 'Proposed: Create ticket' : 'Proposed: Update ticket'}</strong>
    <dl>
      {Object.entries(current.arguments).map(([field, value]) => <div key={field}>
        <dt>{fieldLabels[field] ?? field}</dt>
        <dd>{typeof value === 'boolean' ? (value ? 'Yes' : 'No') : value}</dd>
      </div>)}
    </dl>
    <small role="status">{statusLabels[status]}{current.resultTicketId && ` · Ticket #${current.resultTicketId}`}</small>
    {status === 'PENDING' && <>
      <small>Expires <time dateTime={current.expiresAt}>{new Date(expiresAt).toLocaleString()}</time></small>
      <div className="approval-actions">
        <Button size="sm" type="button" disabled={decision.isPending} onClick={() => decision.mutate('confirm')}>Confirm</Button>
        <Button size="sm" type="button" variant="outline" disabled={decision.isPending} onClick={() => decision.mutate('reject')}>Reject</Button>
      </div>
    </>}
    {decision.isError && status === 'PENDING' && <small role="alert">{errorMessage(decision.error)}</small>}
  </section>
}
