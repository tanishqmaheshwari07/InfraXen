import { create } from 'zustand';
import { queryClient } from '@/lib/queryClient';
import { useUiStore } from '@/stores/uiStore';

export interface AuthUser {
  id: string;
  name: string;
  email: string;
}

interface PersistedSession {
  refreshToken: string;
  user: AuthUser;
  activeOrganizationId: string | null;
  rememberSession: boolean;
}

const SESSION_STORAGE_KEY = 'infraxen_auth_session';

function readPersistedSession(): PersistedSession | null {
  try {
    const localRaw = localStorage.getItem(SESSION_STORAGE_KEY);
    if (localRaw) {
      return JSON.parse(localRaw) as PersistedSession;
    }
    const sessionRaw = sessionStorage.getItem(SESSION_STORAGE_KEY);
    if (sessionRaw) {
      return JSON.parse(sessionRaw) as PersistedSession;
    }
  } catch {
    return null;
  }
  return null;
}

function writePersistedSession(session: PersistedSession | null) {
  try {
    localStorage.removeItem(SESSION_STORAGE_KEY);
    sessionStorage.removeItem(SESSION_STORAGE_KEY);
    if (!session) return;
    const serialized = JSON.stringify(session);
    if (session.rememberSession) {
      localStorage.setItem(SESSION_STORAGE_KEY, serialized);
    } else {
      sessionStorage.setItem(SESSION_STORAGE_KEY, serialized);
    }
  } catch {
    // Ignore storage quota errors
  }
}

const initialPersisted = readPersistedSession();

interface AuthState {
  accessToken: string | null;
  refreshToken: string | null;
  user: AuthUser | null;
  activeOrganizationId: string | null;
  rememberSession: boolean;
  isHydrating: boolean;
  setSession: (payload: {
    accessToken: string;
    refreshToken: string;
    user: AuthUser;
    rememberSession?: boolean;
    organizationId?: string | null;
  }) => void;
  updateTokens: (payload: { accessToken: string; refreshToken: string }) => void;
  setActiveOrganizationId: (organizationId: string | null) => void;
  setHydrating: (hydrating: boolean) => void;
  clearSession: () => void;
}

export const useAuthStore = create<AuthState>((set, get) => ({
  accessToken: null,
  refreshToken: initialPersisted?.refreshToken ?? null,
  user: initialPersisted?.user ?? null,
  activeOrganizationId: initialPersisted?.activeOrganizationId ?? null,
  rememberSession: initialPersisted?.rememberSession ?? true,
  isHydrating: Boolean(initialPersisted?.refreshToken),

  setSession: ({ accessToken, refreshToken, user, rememberSession, organizationId }) => {
    const nextRemember = rememberSession ?? get().rememberSession;
    const nextOrgId =
      organizationId !== undefined ? organizationId : get().activeOrganizationId;

    writePersistedSession({
      refreshToken,
      user,
      activeOrganizationId: nextOrgId,
      rememberSession: nextRemember,
    });

    set({
      accessToken,
      refreshToken,
      user,
      rememberSession: nextRemember,
      activeOrganizationId: nextOrgId,
      isHydrating: false,
    });
  },

  updateTokens: ({ accessToken, refreshToken }) => {
    const { user, activeOrganizationId, rememberSession } = get();
    if (!user) return;
    writePersistedSession({
      refreshToken,
      user,
      activeOrganizationId,
      rememberSession,
    });
    set({ accessToken, refreshToken, isHydrating: false });
  },

  setActiveOrganizationId: (activeOrganizationId) => {
    const { refreshToken, user, rememberSession } = get();
    if (refreshToken && user) {
      writePersistedSession({
        refreshToken,
        user,
        activeOrganizationId,
        rememberSession,
      });
    }
    set({ activeOrganizationId });
  },

  setHydrating: (isHydrating) => set({ isHydrating }),

  clearSession: () => {
    writePersistedSession(null);
    queryClient.clear();
    useUiStore.getState().resetUiState();
    set({
      accessToken: null,
      refreshToken: null,
      user: null,
      activeOrganizationId: null,
      isHydrating: false,
    });
  },
}));
