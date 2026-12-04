import Markdown from 'react-markdown'
import remarkGfm from 'remark-gfm'

export function AssistantMessage({ content }: { content: string }) {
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
  </div>
}
