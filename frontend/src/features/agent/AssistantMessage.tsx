import Markdown from 'react-markdown'
import remarkGfm from 'remark-gfm'
import type { KnowledgeCitation } from '../../lib/api'

export function AssistantMessage({ content, citations }: { content: string; citations?: KnowledgeCitation[] }) {
  return <div className="assistant-message">
    <Markdown
      remarkPlugins={[remarkGfm]}
      skipHtml
      disallowedElements={['img']}
      components={{
        table: ({ children }) => <div className="assistant-table" role="region" aria-label="Table in assistant reply" tabIndex={0}>
          <table>{children}</table>
        </div>,
      }}
    >
      {content}
    </Markdown>
    {!!citations?.length && <div className="knowledge-citations" aria-label="Knowledge sources">
      <ol>
        {citations.map(citation => <li key={`${citation.documentId}:${citation.version}:${citation.chunk}`}>
          <figure>
            <figcaption>
              <strong>{citation.documentName}</strong>
              <small>{citation.source} · {citation.category} · Version {citation.version} · {citation.page != null ? `Page ${citation.page} · ` : ''}Passage {citation.chunk}</small>
            </figcaption>
            <blockquote>{citation.excerpt}</blockquote>
          </figure>
        </li>)}
      </ol>
    </div>}
  </div>
}
