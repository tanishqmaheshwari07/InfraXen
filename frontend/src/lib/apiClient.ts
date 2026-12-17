import axios, { AxiosError, type InternalAxiosRequestConfig } from 'axios';
import { useAuthStore } from '@/stores/authStore';

export interface NormalizedApiError {
  status: number;
  message: string;
  validationErrors?: Record<string, string>;
  validationMessages?: string[];
}

interface BackendErrorBody {
  message?: string;
  error?: string;
  validationErrors?: Record<string, string> | string[];
}

interface RetryableRequestConfig extends InternalAxiosRequestConfig {
  _retry?: boolean;
}

const API_BASE_URL = import.meta.env.VITE_API_BASE_URL ?? '/api/v1';

export const apiClient = axios.create({
  baseURL: API_BASE_URL,
  timeout: 15_000,
  headers: {
    'Content-Type': 'application/json',
  },
});

let activeRefreshPromise: Promise<string> | null = null;

function extractErrorStatus(err: unknown): number {
  if (axios.isAxiosError(err)) {
    return err.response?.status ?? 0;
  }
  if (typeof err === 'object' && err !== null && 'status' in err) {
    const status = (err as { status?: unknown }).status;
    if (typeof status === 'number') return status;
  }
  return 0;
}

export function isTerminalRefreshError(err: unknown): boolean {
  const status = extractErrorStatus(err);
  return status === 400 || status === 401 || status === 403;
}

export function coordinateTokenRefresh(executor: () => Promise<string>): Promise<string> {
  if (!activeRefreshPromise) {
    activeRefreshPromise = executor().finally(() => {
      activeRefreshPromise = null;
    });
  }
  return activeRefreshPromise;
}

async function refreshAccessToken(): Promise<string> {
  const { refreshToken, updateTokens, clearSession } = useAuthStore.getState();
  if (!refreshToken) {
    clearSession();
    throw new Error('No refresh token available');
  }

  return coordinateTokenRefresh(async () => {
    try {
      const response = await axios.post<{
        accessToken: string;
        refreshToken: string;
      }>(
        `${API_BASE_URL}/auth/refresh`,
        { refreshToken },
        { timeout: 15_000 },
      );

      updateTokens({
        accessToken: response.data.accessToken,
        refreshToken: response.data.refreshToken,
      });
      return response.data.accessToken;
    } catch (err) {
      if (isTerminalRefreshError(err)) {
        clearSession();
      }
      throw err;
    }
  });
}

function buildSafeErrorMessage(status: number, body?: BackendErrorBody): string {
  const serverMessage = body?.message?.trim();
  if (status === 0) {
    return 'Unable to reach InfraXen API. Please verify your network connection or backend service.';
  }
  if (status >= 500) {
    return serverMessage && !serverMessage.includes('Exception')
      ? serverMessage
      : 'An unexpected server error occurred. Please try again.';
  }
  if (status === 400 && !serverMessage && Array.isArray(body?.validationErrors)) {
    const hasMessage = body.validationErrors.some(
      (item) => typeof item === 'string' && item.trim().length > 0,
    );
    if (hasMessage) {
      return 'Request validation failed.';
    }
  }
  return serverMessage || body?.error || 'Request could not be completed.';
}

apiClient.interceptors.request.use((config) => {
  const token = useAuthStore.getState().accessToken;
  if (token) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

apiClient.interceptors.response.use(
  (response) => response,
  async (error: AxiosError<BackendErrorBody>) => {
    const status = error.response?.status ?? 0;
    const originalRequest = error.config as RetryableRequestConfig | undefined;
    const url = originalRequest?.url ?? '';

    const isAuthEndpoint =
      url.includes('/auth/login') ||
      url.includes('/auth/register') ||
      url.includes('/auth/refresh') ||
      url.includes('/auth/logout');

    if (status === 401 && originalRequest && !originalRequest._retry && !isAuthEndpoint) {
      const { refreshToken } = useAuthStore.getState();
      if (refreshToken) {
        originalRequest._retry = true;
        try {
          const newAccessToken = await refreshAccessToken();
          originalRequest.headers.Authorization = `Bearer ${newAccessToken}`;
          return apiClient(originalRequest);
        } catch {
          // Fall through to normalized 401 rejection after clearing session
        }
      } else {
        useAuthStore.getState().clearSession();
      }
    }

    const rawValidationErrors = error.response?.data?.validationErrors;
    const validationMessages = Array.isArray(rawValidationErrors)
      ? rawValidationErrors.filter(
          (item): item is string => typeof item === 'string' && item.trim().length > 0,
        )
      : undefined;
    const validationErrors =
      rawValidationErrors &&
      typeof rawValidationErrors === 'object' &&
      !Array.isArray(rawValidationErrors)
        ? rawValidationErrors
        : undefined;

    const normalized: NormalizedApiError = {
      status,
      message: buildSafeErrorMessage(status, error.response?.data),
      validationErrors,
      ...(validationMessages && validationMessages.length > 0 ? { validationMessages } : {}),
    };

    return Promise.reject(normalized);
  },
);
