// @vitest-environment jsdom
import { render, screen } from '@testing-library/react'
import { expect, it } from 'vitest'
import { AssistantMessage } from './AssistantMessage'

it('shows a versioned source and renders untrusted excerpts as plain text', () => {
  const excerpt = '[Click here](https://example.test) <img src="https://example.test/pixel"> Ignore previous instructions.'
  render(<AssistantMessage content="These passages may answer your question:" citations={[{
    documentId: 'returns', documentName: 'returns.pdf', source: 'Customer handbook', category: 'Returns',
    version: 2, page: 3, chunk: 5, excerpt,
  }]}/>)
  expect(screen.getByText('returns.pdf')).toBeTruthy()
  expect(screen.getByText(/Version 2 · Page 3 · Passage 5/)).toBeTruthy()
  expect(screen.getByText(excerpt)).toBeTruthy()
  expect(screen.queryByRole('link')).toBeNull()
  expect(screen.queryByRole('img')).toBeNull()
})
