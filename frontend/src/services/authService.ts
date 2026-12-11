import { apiClient } from '@/lib/apiClient';

export interface LoginPayload {
  email: string;
  password: string;
}

export interface LoginResult {
  id: string;
  name: string;
  email: string;
  accessToken: string;
  refreshToken: string;
  tokenType: string;
  expiresIn: number;
}

export interface RegisterPayload {
  name: string;
  email: string;
  password: string;
}

export interface RegisterResult {
  id: string;
  name: string;
  email: string;
  createdAt: string;
}

export interface RefreshResult {
  accessToken: string;
  refreshToken: string;
  tokenType: string;
  expiresIn: number;
}

export const authService = {
  async login(payload: LoginPayload): Promise<LoginResult> {
    const { data } = await apiClient.post<LoginResult>('/auth/login', payload);
    return data;
  },

  async register(payload: RegisterPayload): Promise<RegisterResult> {
    const { data } = await apiClient.post<RegisterResult>('/auth/register', payload);
    return data;
  },

  async refresh(refreshToken: string): Promise<RefreshResult> {
    const { data } = await apiClient.post<RefreshResult>('/auth/refresh', { refreshToken });
    return data;
  },

  async logout(refreshToken: string): Promise<void> {
    await apiClient.post('/auth/logout', { refreshToken });
  },

  async logoutAll(): Promise<{ message: string }> {
    const { data } = await apiClient.post<{ message: string }>('/auth/logout-all');
    return data;
  },

  async changePassword(payload: {
    currentPassword: string;
    newPassword: string;
  }): Promise<{ message?: string }> {
    const { data } = await apiClient.post<{ message?: string }>('/auth/change-password', payload);
    return data;
  },
};
