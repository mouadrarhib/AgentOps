import { useEffect, useRef, useState, type FormEvent, type KeyboardEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ArrowDown, ArrowRight, ArrowUp, Books, ChatCircleDots, Package, Plus, Sparkle, Ticket } from '@phosphor-icons/react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { Button } from '../../components/motion/button/base'
import { DataState, PageHeader, Pager } from '../../components/Workspace'
import { ApprovalCard } from './ApprovalCard'
import { AssistantMessage } from './AssistantMessage'
import { CopyMessageButton } from './CopyMessageButton'
import { TypingBubble } from './TypingBubble'
import { api, dateLabel, timeLabel } from '../../lib/api'
import { errorMessage } from '../../lib/http'

const suggestions = [
  { prompt: 'Show my recent orders', detail: 'Find order references and check their status.', icon: Package },
  { prompt: 'List my support tickets', detail: 'See requests you already have open or resolved.', icon: Ticket },
  { prompt: 'Help me create a ticket for an order', detail: 'Review a ticket proposal before it’s submitted.', icon: Plus },
  { prompt: 'What is the return policy?', detail: 'Find an answer with sources you can check.', icon: Books },
]
const BOTTOM_THRESHOLD = 32
type SendAction = { text: string; draft?: string } | { conversationId: number; offerId: number }

export function AssistantPage() {
  const navigate = useNavigate()
  const client = useQueryClient()
  const param = useParams().conversationId
  const conversationId = param ? Number(param) : undefined
  const invalidId = param !== undefined && (!Number.isInteger(conversationId) || !conversationId || conversationId <= 0)
  const [conversationPage, setConversationPage] = useState(0)
  const [messagePage, setMessagePage] = useState(0)
  const threadRef = useRef<HTMLDivElement>(null)
  const composerRef = useRef<HTMLTextAreaElement>(null)
  const scrollResetFrame = useRef(0)
  const [showScrollDown, setShowScrollDown] = useState(false)
  const [message, setMessage] = useState('')
  const [pendingMessage, setPendingMessage] = useState('')
  const [lastToolActivity, setLastToolActivity] = useState<{ conversationId: number; count: number } | null>(null)
  const conversations = useQuery({ queryKey: ['conversations', conversationPage], queryFn: () => api.conversations(conversationPage) })
  const detail = useQuery({ queryKey: ['conversation', conversationId, messagePage], queryFn: () => api.conversation(conversationId!, messagePage), enabled: !!conversationId && !invalidId })
  const messages = detail.data?.messages ?? []
  const lastMessageId = messages.length ? messages[messages.length - 1].id : undefined
  const latestReplyId = messages.filter(item => item.role === 'ASSISTANT').at(-1)?.id
  useEffect(() => {
    const thread = threadRef.current
    if (thread) thread.scrollTop = thread.scrollHeight
    const frame = window.requestAnimationFrame(() => setShowScrollDown(false))
    scrollResetFrame.current = frame
    return () => window.cancelAnimationFrame(frame)
  }, [conversationId, lastMessageId, pendingMessage, detail.isPending])
  function handleThreadScroll() {
    const thread = threadRef.current
    if (!thread) return
    window.cancelAnimationFrame(scrollResetFrame.current)
    const distanceFromBottom = thread.scrollHeight - thread.scrollTop - thread.clientHeight
    setShowScrollDown(distanceFromBottom > BOTTOM_THRESHOLD)
  }
  function scrollToLatest() {
    const thread = threadRef.current
    if (!thread) return
    if (typeof thread.scrollTo === 'function') thread.scrollTo({ top: thread.scrollHeight, behavior: 'smooth' })
    else thread.scrollTop = thread.scrollHeight
    setShowScrollDown(false)
  }
  const send = useMutation({
    mutationFn: (action: SendAction) =>
      'text' in action ? api.chat(action.text, conversationId) : api.prepareTicketDraft(action.conversationId, action.offerId),
    onSuccess: response => {
      void client.invalidateQueries({ queryKey: ['conversations'] })
      void client.invalidateQueries({ queryKey: ['conversation', response.conversationId] })
    },
  })
  function sendTurn(action: SendAction) {
    // Navigation and draft changes belong to the mounted conversation, even if the request outlives it.
    send.mutate(action, {
      onSuccess: response => {
        setPendingMessage('')
        setLastToolActivity({ conversationId: response.conversationId, count: response.toolCalls })
        if (!conversationId) navigate(`/assistant/${response.conversationId}`, { replace: true })
        else {
          const nextLastPage = Math.floor(((detail.data?.totalElements ?? 0) + 1) / 100)
          setMessagePage(nextLastPage)
        }
      },
      onError: () => {
        setPendingMessage('')
        if ('draft' in action && action.draft !== undefined) setMessage(action.draft)
      },
    })
  }
  function sendMessage(text: string, draft?: string) {
    if (!text || send.isPending) return
    if (draft !== undefined) setMessage('')
    setPendingMessage(text)
    sendTurn({ text, draft })
  }
  function submit(event?: FormEvent) {
    event?.preventDefault()
    sendMessage(message.trim(), message)
  }
  function handleKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) { event.preventDefault(); submit() }
  }
  function chooseConversation(id?: number) {
    setMessagePage(0)
    setLastToolActivity(null)
    setMessage('')
    setPendingMessage('')
    send.reset()
    navigate(id ? `/assistant/${id}` : '/assistant')
  }

  return <div className="workspace-page assistant-page">
    <PageHeader title="AI assistant" description="Get help with orders, support tickets, and policies." />
    <div className="assistant-layout">
      <aside className="conversation-panel" aria-labelledby="conversation-heading">
        <div className="conversation-heading">
          <h2 id="conversation-heading">Conversations</h2>
          <Button type="button" size="sm" variant="ghost" className="conversation-new" onClick={() => chooseConversation()}>
            <Plus size={16} aria-hidden="true"/> New chat
          </Button>
        </div>
        <DataState loading={conversations.isPending} error={conversations.error} onRetry={() => void conversations.refetch()} empty={conversations.data?.content.length === 0}>
          {conversations.data?.content.length === 0 ? <div className="conversation-empty">
            <strong>No conversations yet</strong>
            <p>Your chats will appear here after you send a message.</p>
          </div> : <ul className="conversation-list">
            {conversations.data?.content.map(item => <li key={item.id}>
              <button type="button" className="conversation-item" aria-current={conversationId === item.id ? 'true' : undefined}
                onClick={() => chooseConversation(item.id)}>
                <ChatCircleDots size={18} aria-hidden="true"/>
                <span><strong>Conversation #{item.id}</strong><time dateTime={item.createdAt}>{dateLabel(item.createdAt)}</time></span>
              </button>
            </li>)}
          </ul>}
        </DataState>
        <Pager page={conversationPage} totalPages={conversations.data?.totalPages ?? 0} onChange={setConversationPage}/>
      </aside>
      <section className="chat-panel" aria-label="Assistant chat">
        <div className="chat-panel-top">
          <Sparkle size={20} weight="fill" aria-hidden="true"/>
          <strong>{conversationId && !invalidId ? `Conversation #${conversationId}` : 'New conversation'}</strong>
        </div>
        <div className="chat-viewport">
        <div className="chat-thread" ref={threadRef} aria-live="polite" onScroll={handleThreadScroll}>
          {invalidId ? <div className="data-state data-error" role="alert">Invalid conversation ID.</div> : conversationId ? <DataState loading={detail.isPending} error={detail.error} onRetry={() => void detail.refetch()} empty={messages.length === 0}>
            {messages.length === 0 ? <p>No messages in this conversation yet.</p> : <>
              <div className="message-page-control"><Pager page={messagePage} totalPages={detail.data?.totalPages ?? 0} onChange={setMessagePage}/></div>
              {messages.map(item => <div key={item.id} className={`chat-message ${item.role === 'USER' ? 'from-user' : 'from-agent'}`}>
                <span className="message-author">{item.role === 'USER' ? 'You' : 'AgentOps'}<time>{timeLabel(item.createdAt)}</time></span>
                {item.role === 'USER' ? <p>{item.content}</p> : <>
                  <AssistantMessage content={item.content} citations={item.citations}/>
                  {item.ticketHelpOrderId && item.id === latestReplyId && messagePage + 1 === detail.data?.totalPages && !send.isPending &&
                    <div className="ticket-help-choices" role="group" aria-label="Support ticket options">
                      <div className="ticket-help-heading">
                        <strong>Support ticket</strong>
                        <small>You can review the draft before submitting.</small>
                      </div>
                      <div className="ticket-help-actions">
                        <Button type="button" size="sm" onClick={() => sendTurn({ conversationId, offerId: item.id })}>Prepare a draft</Button>
                        <Link to={`/tickets/new?orderId=${encodeURIComponent(item.ticketHelpOrderId)}`}>Create it myself</Link>
                        <Button type="button" size="sm" variant="ghost"
                          onClick={() => sendMessage('No thanks, I don’t want to open a ticket.')}>Not now</Button>
                      </div>
                    </div>}
                  <div className="message-actions"><CopyMessageButton text={[item.content, ...(item.citations ?? []).map((citation, index) =>
                    `${index + 1}. ${citation.documentName} (version ${citation.version}${citation.page != null ? `, page ${citation.page}` : ''}, passage ${citation.chunk})\n${citation.excerpt}`
                  )].join('\n\n')}/></div>
                  {detail.data?.approvals?.filter(approval => approval.messageId === item.id).map(approval =>
                    <ApprovalCard key={approval.id} approval={approval} conversationId={conversationId}/>)}
                </>}
              </div>)}
              {lastToolActivity?.conversationId === conversationId && lastToolActivity.count > 0 && <span className="tool-count">{lastToolActivity.count} backend tool {lastToolActivity.count === 1 ? 'call' : 'calls'} in the last reply</span>}
            </>}
          </DataState> : !send.isPending && <div className="chat-empty">
            <h2>Ask AgentOps</h2>
            <p>Choose a starting point or write your own question below.</p>
            <ul className="suggestions">
              {suggestions.map(({ prompt, detail, icon: Icon }) => <li key={prompt}>
                <button type="button" onClick={() => { setMessage(prompt); composerRef.current?.focus() }}>
                  <Icon size={20} aria-hidden="true"/>
                  <span><strong>{prompt}</strong><small>{detail}</small></span>
                  <ArrowRight size={16} aria-hidden="true"/>
                </button>
              </li>)}
            </ul>
          </div>}
          {send.isPending && <div className="chat-message from-user pending"><span className="message-author">You</span><p>{pendingMessage}</p></div>}
          {send.isPending && (send.variables && 'offerId' in send.variables
            ? <div role="status" className="tool-count">Preparing your ticket draft…</div> : <TypingBubble/>)}
          {send.error && <div className="chat-error" role="alert"><strong>Could not complete that reply.</strong><p>{errorMessage(send.error)}</p></div>}
        </div>
        {showScrollDown && <button type="button" className="scroll-to-bottom" aria-label="Scroll to latest message" onClick={scrollToLatest}><ArrowDown size={18} weight="bold"/></button>}
        </div>
        <form className="chat-composer" onSubmit={submit}>
          <label htmlFor="agent-message" className="sr-only">Message AgentOps</label>
          <textarea ref={composerRef} id="agent-message" rows={2} maxLength={4000} value={message}
            onChange={event => setMessage(event.target.value)} onKeyDown={handleKeyDown}
            placeholder="Ask about an order, a support ticket, or a policy…" disabled={send.isPending || invalidId}/>
          <Button type="submit" aria-label="Send message" disabled={!message.trim() || send.isPending || invalidId}>
            Send <ArrowUp size={17} weight="bold" aria-hidden="true"/>
          </Button>
          <div className="chat-composer-notes">
            <small>Ticket changes require your confirmation.</small>
            <small className="chat-shortcuts">Enter to send · Shift+Enter for a new line</small>
          </div>
        </form>
      </section>
    </div>
  </div>
}
