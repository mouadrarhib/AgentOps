import Markdown from 'react-markdown'
import remarkGfm from 'remark-gfm'
import type { KnowledgeCitation } from '../../lib/api'

function citationTitle(name: string) {
  const title = name.replace(/\.(?:markdown|md|pdf)$/i, '').replace(/[-_]+/g, ' ').trim()
  return title ? title.charAt(0).toUpperCase() + title.slice(1) : name
}

function SourcePassage({ excerpt, documentName }: Pick<KnowledgeCitation, 'excerpt' | 'documentName'>) {
  // Previously indexed Markdown has flattened whitespace. Recover section breaks
  // without interpreting the evidence as HTML, links, or instructions.
  const sections = /\.(?:md|markdown)$/i.test(documentName)
    ? excerpt.split(/\r?\n[ \t]*\r?\n|[ \t\r\n]+(?=#{1,6}[ \t]+)/)
        .map(section => section.replace(/^#{1,6}[ \t]+/, '').trim()).filter(Boolean)
    : [excerpt]
  return <blockquote>{sections.map((section, index) => <p key={index}>{section}</p>)}</blockquote>
}

export function AssistantMessage({ content, citations }: { content: string; citations?: KnowledgeCitation[] }) {
  const hasCitations = Boolean(citations?.length)
  return <div className="assistant-message">
    <Markdown
      remarkPlugins={[remarkGfm]}
      skipHtml
      disallowedElements={['img']}
      components={{
        ...(hasCitations ? { a: ({ children }) => <span>{children}</span> } : {}),
        table: ({ children }) => <div className="assistant-table" role="region" aria-label="Table in assistant reply" tabIndex={0}>
          <table>{children}</table>
        </div>,
      }}
    >
      {content}
    </Markdown>
    {hasCitations && <section className="knowledge-citations" aria-label="Sources">
      <h3>Sources</h3>
      <ol>
        {citations?.map(citation => <li key={`${citation.documentId}:${citation.version}:${citation.chunk}`}>
          <details>
            <summary>
              <strong>{citationTitle(citation.documentName)}</strong>
              <small>{citation.source} · {citation.category} · Version {citation.version} · {citation.page != null ? `Page ${citation.page} · ` : ''}Passage {citation.chunk}</small>
            </summary>
            {citation.supportingQuotes?.length ? <>
              {!(citation.supportingQuotes.length === 1 && citation.supportingQuotes[0] === citation.excerpt) &&
                <details className="full-source-passage">
                  <summary>
                    <span>View full passage</span>
                    <span>Back to supporting quotes</span>
                  </summary>
                  <SourcePassage excerpt={citation.excerpt} documentName={citation.documentName}/>
                </details>}
              <div className="supporting-quotes">
                {citation.supportingQuotes.map(quote => <blockquote key={quote}>{quote}</blockquote>)}
              </div>
            </> : <SourcePassage excerpt={citation.excerpt} documentName={citation.documentName}/>}
          </details>
        </li>)}
      </ol>
    </section>}
  </div>
}
