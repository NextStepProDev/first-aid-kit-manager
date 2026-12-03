import apiClient, { tokenStorage } from './client';
import type {
  LoginRequest,
  RegisterRequest,
  JwtResponse,
  ForgotPasswordRequest,
  ResetPasswordRequest,
  ChangePasswordRequest,
  DeleteAccountRequest,
  UpdateProfileRequest,
  MessageResponse,
  User,
} from '../types';

export const authApi = {
  login: async (data: LoginRequest): Promise<JwtResponse> => {
    const response = await apiClient.post<JwtResponse>('/auth/login', data);
    const { accessToken, refreshToken } = response.data;
    tokenStorage.setTokens(accessToken, refreshToken);
    return response.data;
  },

  register: async (data: RegisterRequest): Promise<MessageResponse> => {
    const response = await apiClient.post<MessageResponse>('/auth/register', data);
    return response.data;
  },

  verifyEmail: async (token: string): Promise<MessageResponse> => {
    const response = await apiClient.get<MessageResponse>('/auth/verify-email', {
      params: { token },
    });
    return response.data;
  },

  resendVerification: async (email: string): Promise<MessageResponse> => {
    const response = await apiClient.post<MessageResponse>('/auth/resend-verification', {
      email,
    });
    return response.data;
  },

  logout: async (): Promise<void> => {
    // End the session on the server first: refresh tokens are server-side state now, and a token
    // left behind in a copied localStorage would otherwise keep working until it expires.
    const refreshToken = tokenStorage.getRefreshToken();
    if (refreshToken) {
      try {
        await apiClient.post('/auth/logout', { refreshToken });
      } catch {
        // Logging out must never fail on the device: the local tokens go regardless.
      }
    }
    tokenStorage.clearTokens();
    window.location.href = '/login';
  },

  getProfile: async (): Promise<User> => {
    const response = await apiClient.get<User>('/auth/me');
    return response.data;
  },

  forgotPassword: async (data: ForgotPasswordRequest): Promise<MessageResponse> => {
    const response = await apiClient.post<MessageResponse>('/auth/forgot-password', data);
    return response.data;
  },

  resetPassword: async (data: ResetPasswordRequest): Promise<MessageResponse> => {
    const response = await apiClient.post<MessageResponse>('/auth/reset-password', data);
    return response.data;
  },

  changePassword: async (data: ChangePasswordRequest): Promise<JwtResponse> => {
    // The server ends every session of the account, this one included, and hands this device a
    // fresh pair — keep it, or the next refresh logs the user out.
    const response = await apiClient.post<JwtResponse>('/auth/change-password', data);
    const { accessToken, refreshToken } = response.data;
    tokenStorage.setTokens(accessToken, refreshToken);
    return response.data;
  },

  deleteAccount: async (data: DeleteAccountRequest): Promise<void> => {
    await apiClient.delete('/auth/account', { data });
    tokenStorage.clearTokens();
  },

  updateProfile: async (data: UpdateProfileRequest): Promise<User> => {
    const response = await apiClient.put<User>('/auth/profile', data);
    return response.data;
  },

  updateAlerts: async (data: { alertsEnabled: boolean }): Promise<User> => {
    const response = await apiClient.put<User>('/auth/alerts', data);
    return response.data;
  },

  updateLanguage: async (data: { language: string }): Promise<User> => {
    const response = await apiClient.put<User>('/auth/language', data);
    return response.data;
  },
};
