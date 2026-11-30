import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { describe, expect, it, vi } from 'vitest'
import '../i18n'
import type { Page } from '../types'
import type { UserResponse } from '../api/admin'
import { AdminUsersPage } from './AdminUsersPage'

vi.mock('../api/admin', () => ({
  adminApi: { getUsers: vi.fn() },
}))

vi.mock('../contexts/AuthContext', () => ({
  useAuth: () => ({ user: { userId: 999, roles: ['ROLE_ADMIN'] } }),
}))

function page(number: number): Page<UserResponse> {
  return {
    content: [{
      userId: number + 1, username: `user${number + 1}`, email: `user${number + 1}@example.test`,
      name: `Osoba ${number + 1}`, roles: ['ROLE_USER'], active: true,
      createdAt: '2026-01-01T12:00:00Z', lastLogin: null,
    }],
    totalElements: 45, totalPages: 3, size: 20, number, first: number === 0, last: number === 2, empty: false,
  }
}

describe('AdminUsersPage', () => {
  /** Same as the drug list: a page change must not unmount the pagination under the click. */
  it('keeps the table and the pagination while the next page loads', async () => {
    const { adminApi } = await import('../api/admin')
    vi.mocked(adminApi.getUsers)
      .mockResolvedValueOnce(page(0))
      .mockReturnValueOnce(new Promise(() => {}))
    const user = userEvent.setup()
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <MemoryRouter><AdminUsersPage /></MemoryRouter>
      </QueryClientProvider>,
    )

    await screen.findAllByText('Osoba 1')
    const second = screen.getByRole('button', { name: '2' })
    await user.click(second)

    await waitFor(() => expect(adminApi.getUsers).toHaveBeenCalledTimes(2))
    expect(screen.queryAllByText('Osoba 1').length).toBeGreaterThan(0)
    expect(second).toHaveFocus()
  })
})
