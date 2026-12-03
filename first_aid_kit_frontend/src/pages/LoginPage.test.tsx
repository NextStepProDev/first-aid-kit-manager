import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { AxiosError, AxiosHeaders, type AxiosResponse } from 'axios'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import toast from 'react-hot-toast'
import i18n from '../i18n'
import { LoginPage } from './LoginPage'

const login = vi.fn()

vi.mock('../contexts/AuthContext', () => ({
  useAuth: () => ({ login }),
}))
vi.mock('react-hot-toast', () => ({ default: { error: vi.fn(), success: vi.fn() } }))

function failure(response?: { status: number; data: unknown }): AxiosError {
  const config = { headers: new AxiosHeaders() }
  return new AxiosError('failed', undefined, config, undefined, response && {
    ...response, statusText: '', headers: {}, config,
  } as AxiosResponse)
}

/** The toast text for a key — failing if the key is missing, when i18n would hand the key itself back. */
function message(key: string): string {
  expect(i18n.exists(key), key).toBe(true)
  return i18n.t(key)
}

async function submit() {
  const user = userEvent.setup()
  render(<MemoryRouter><LoginPage /></MemoryRouter>)
  await user.type(screen.getByLabelText(i18n.t('auth:login.email')), 'anna@example.test')
  await user.type(screen.getByLabelText(i18n.t('auth:login.password')), 'secret')
  await user.click(screen.getByRole('button', { name: i18n.t('auth:login.loginButton') }))
}

/**
 * A login that fails for a reason other than the account must not be blamed on it. Found in Mocny
 * Grzbiet's manual testing (02.12.2026): a phone on the dev server was refused by CORS, and the login
 * screen pointed at the password. Here every 403 read as "account inactive, resend the e-mail".
 */
describe('LoginPage failure messages', () => {
  beforeEach(() => vi.clearAllMocks())

  it('treats a 403 with the application message as an inactive account', async () => {
    login.mockRejectedValue(failure({ status: 403, data: { status: 403, message: 'Account inactive' } }))

    await submit()

    expect(toast.error).toHaveBeenCalledWith(message('auth:errors.accountInactive'))
    expect(await screen.findByRole('button', { name: i18n.t('auth:login.resendVerification') })).toBeInTheDocument()
  })

  it('does not call a bare 403 an inactive account', async () => {
    login.mockRejectedValue(failure({ status: 403, data: 'Invalid CORS request' }))

    await submit()

    expect(toast.error).toHaveBeenCalledWith(message('auth:errors.connectionRejected'))
    expect(screen.queryByRole('button', { name: i18n.t('auth:login.resendVerification') })).not.toBeInTheDocument()
  })

  it('does not blame the password when the server never answered', async () => {
    login.mockRejectedValue(failure())

    await submit()

    expect(toast.error).toHaveBeenCalledWith(message('auth:errors.networkError'))
  })

  it('does not blame the password when the rate limiter refused the login', async () => {
    login.mockRejectedValue(failure({ status: 429, data: { status: 429, message: 'Too many requests. Please try again later.' } }))

    await submit()

    expect(toast.error).toHaveBeenCalledWith(message('auth:errors.tooManyAttempts'))
  })

  it('does not blame the password when the server failed', async () => {
    login.mockRejectedValue(failure({ status: 502, data: '<html>Bad Gateway</html>' }))

    await submit()

    expect(toast.error).toHaveBeenCalledWith(message('auth:errors.serverError'))
  })

  it('still reports wrong credentials on a 401', async () => {
    login.mockRejectedValue(failure({ status: 401, data: { status: 401, message: 'Invalid email or password' } }))

    await submit()

    expect(toast.error).toHaveBeenCalledWith(message('auth:errors.invalidCredentials'))
  })
})
