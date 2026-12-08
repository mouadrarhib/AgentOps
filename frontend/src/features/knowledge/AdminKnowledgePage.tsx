import { useEffect, useRef, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Navigate } from 'react-router-dom'
import { ConfirmDialog } from '../../components/ConfirmDialog'
import { DataState, PageHeader } from '../../components/Workspace'
import { Button } from '../../components/motion/button/base'
import { errorMessage, request } from '../../lib/http'
import { useAuth } from '../auth/AuthProvider'

type KnowledgeDocument = {
  id: string
  documentName: string
  source: string
  category: string
  version: number
  chunkCount: number
  updatedAt: string
}
type KnowledgePage = { documents: KnowledgeDocument[]; hasNext: boolean }
const endpoint = '/api/admin/knowledge'

export function AdminKnowledgePage() {
  const { user } = useAuth()
  return user?.role === 'ADMIN' ? <KnowledgeWorkspace/> : <Navigate to="/overview" replace/>
}

function KnowledgeWorkspace() {
  const cache = useQueryClient()
  const [page, setPage] = useState(0)
  const [replacement, setReplacement] = useState<KnowledgeDocument>()
  const [deletion, setDeletion] = useState<KnowledgeDocument>()
  const [notice, setNotice] = useState('')
  const form = useRef<HTMLFormElement>(null)
  const fileInput = useRef<HTMLInputElement>(null)
  const documents = useQuery({
    queryKey: ['knowledge-documents', page],
    queryFn: () => request<KnowledgePage>(`${endpoint}?page=${page}`),
  })

  useEffect(() => {
    if (replacement) fileInput.current?.focus()
  }, [replacement])

  const save = useMutation({
    mutationFn: (body: FormData) => request<KnowledgeDocument>(
      replacement ? `${endpoint}/${replacement.id}?version=${replacement.version}` : endpoint,
      { method: replacement ? 'PUT' : 'POST', body },
    ),
    onSuccess: async document => {
      setNotice(`${document.documentName} was indexed as version ${document.version}.`)
      form.current?.reset()
      setReplacement(undefined)
      setPage(0)
      await cache.invalidateQueries({ queryKey: ['knowledge-documents'] })
    },
  })

  const remove = useMutation({
    mutationFn: (document: KnowledgeDocument) =>
      request<void>(`${endpoint}/${document.id}?version=${document.version}`, { method: 'DELETE' }),
    onSuccess: async (_, document) => {
      setNotice(`${document.documentName} was removed from search.`)
      setDeletion(undefined)
      if (replacement?.id === document.id) setReplacement(undefined)
      if (page > 0 && documents.data?.documents.length === 1) setPage(page - 1)
      await cache.invalidateQueries({ queryKey: ['knowledge-documents'] })
    },
    onError: () => setDeletion(undefined),
  })
  const pending = save.isPending || remove.isPending

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setNotice('')
    remove.reset()
    save.mutate(new FormData(event.currentTarget))
  }

  return <div className="workspace-page knowledge-page">
    <PageHeader title="Knowledge base" description="Manage the customer-facing policies and FAQs the assistant can cite."/>
    {notice && <p className="success-message" role="status">{notice}</p>}
    {remove.error && <p className="form-error" role="alert">{errorMessage(remove.error)}</p>}
    <section className="content-panel table-panel" aria-labelledby="knowledge-documents">
      <div className="panel-heading"><h2 id="knowledge-documents">Indexed documents</h2></div>
      <DataState loading={documents.isPending} error={documents.error} onRetry={() => void documents.refetch()}
        empty={!documents.data?.documents.length}>
        {documents.data?.documents.length ? <div className="table-scroll" tabIndex={0} role="region" aria-label="Indexed documents">
          <table>
            <thead><tr><th scope="col">Document</th><th scope="col">Category</th><th scope="col">Version</th><th scope="col">Actions</th></tr></thead>
            <tbody>{documents.data.documents.map(document => <tr key={document.id}>
              <td><strong className="table-primary">{document.documentName}</strong><small className="knowledge-source">{document.source}</small></td>
              <td>{document.category}</td>
              <td>{document.version}<small className="knowledge-source">{document.chunkCount} {document.chunkCount === 1 ? 'passage' : 'passages'}</small></td>
              <td><div className="knowledge-actions">
                <Button type="button" variant="outline" size="sm" disabled={pending} aria-label={`Replace ${document.documentName}`}
                  onClick={() => { save.reset(); setReplacement(document) }}>Replace</Button>
                <Button type="button" variant="ghost" size="sm" disabled={pending} aria-label={`Delete ${document.documentName}`}
                  onClick={() => { remove.reset(); setDeletion(document) }}>Delete</Button>
              </div></td>
            </tr>)}</tbody>
          </table>
        </div> : <p>{page ? 'No documents on this page.' : 'No documents indexed yet. Upload a policy or FAQ below.'}</p>}
      </DataState>
      {(page > 0 || documents.data?.hasNext) && <div className="pager">
        <Button type="button" variant="outline" size="sm" disabled={pending || page === 0} onClick={() => setPage(page - 1)}>Previous</Button>
        <span>Page {page + 1}</span>
        <Button type="button" variant="outline" size="sm" disabled={pending || !documents.data?.hasNext} onClick={() => setPage(page + 1)}>Next</Button>
      </div>}
    </section>

    {documents.data && <section className="content-panel form-panel" aria-labelledby="knowledge-upload">
      <div className="panel-heading"><h2 id="knowledge-upload">{replacement ? `Replace ${replacement.documentName}` : 'Upload a document'}</h2></div>
      <form key={replacement?.id || 'new'} ref={form} onSubmit={submit} aria-busy={save.isPending}>
        <label htmlFor="knowledge-file">File</label>
        <input id="knowledge-file" ref={fileInput} type="file" name="file" accept=".pdf,.md,.markdown" required
          aria-describedby="knowledge-file-hint" disabled={pending}/>
        <p className="field-hint" id="knowledge-file-hint">Text-based PDF or UTF-8 Markdown, up to 5 MB. Upload only material customers may read.</p>
        <div className="form-grid">
          <div><label htmlFor="knowledge-source">Source</label>
            <input id="knowledge-source" name="source" maxLength={250} required placeholder="e.g. Customer handbook"
              defaultValue={replacement?.source} disabled={pending}/></div>
          <div><label htmlFor="knowledge-category">Category</label>
            <input id="knowledge-category" name="category" maxLength={80} required placeholder="e.g. Returns"
              defaultValue={replacement?.category} disabled={pending}/></div>
        </div>
        {save.error && <p className="form-error" role="alert">{errorMessage(save.error)}</p>}
        <div className="knowledge-actions">
          <Button type="submit" disabled={pending}>{save.isPending ? 'Indexing document…' : replacement ? 'Index replacement' : 'Upload and index'}</Button>
          {replacement && <Button type="button" variant="ghost" disabled={pending}
            onClick={() => { save.reset(); setReplacement(undefined) }}>Cancel replacement</Button>}
        </div>
      </form>
    </section>}

    <ConfirmDialog open={Boolean(deletion)} title={`Delete ${deletion?.documentName || 'document'}?`}
      description="This removes the document from future searches. Citations in existing conversations will remain."
      confirmLabel="Delete document" pending={remove.isPending} onCancel={() => setDeletion(undefined)}
      onConfirm={() => { if (deletion) { setNotice(''); remove.mutate(deletion) } }}/>
  </div>
}
