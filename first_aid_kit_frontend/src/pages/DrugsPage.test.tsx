import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { describe, expect, it, vi } from 'vitest'
import '../i18n'
import type { Drug, Page } from '../types'
import { DrugsPage } from './DrugsPage'

vi.mock('../api/drugs', () => ({
  drugsApi: {
    getForms: vi.fn().mockResolvedValue([]),
    search: vi.fn(),
  },
}))

function page(number: number): Page<Drug> {
  return {
    content: [{
      drugId: number + 1, drugName: `Lek ${number + 1}`, drugForm: 'PILLS',
      expirationDate: '2099-12-31T12:00:00+01:00', drugDescription: null,
    }],
    totalElements: 45, totalPages: 3, size: 15, number, first: number === 0, last: number === 2, empty: false,
  }
}

describe('DrugsPage', () => {
  /**
   * Every page change swapped the whole table for a spinner: the pagination unmounted under the
   * click, focus dropped to <body> and the page jumped. The previous page now stays until the
   * next one arrives.
   */
  it('keeps the table and the pagination while the next page loads', async () => {
    const { drugsApi } = await import('../api/drugs')
    vi.mocked(drugsApi.search)
      .mockResolvedValueOnce(page(0))
      .mockReturnValueOnce(new Promise(() => {}))
    const user = userEvent.setup()
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <MemoryRouter><DrugsPage /></MemoryRouter>
      </QueryClientProvider>,
    )

    await screen.findAllByText('Lek 1')
    const second = screen.getByRole('button', { name: '2' })
    await user.click(second)

    await waitFor(() => expect(drugsApi.search).toHaveBeenCalledTimes(2))
    expect(screen.queryAllByText('Lek 1').length).toBeGreaterThan(0)
    expect(second).toBeInTheDocument()
    expect(second).toHaveFocus()
  })
})
