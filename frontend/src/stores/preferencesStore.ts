import { create } from 'zustand';
import type { LifecycleStatus } from '@/services/inventoryService';

export interface UiPreferencesState {
  defaultPageSize: 10 | 20 | 50;
  defaultLifecycleFilter: LifecycleStatus;
  showTopologyMinimap: boolean;
  setDefaultPageSize: (size: 10 | 20 | 50) => void;
  setDefaultLifecycleFilter: (status: LifecycleStatus) => void;
  setShowTopologyMinimap: (show: boolean) => void;
  resetPreferences: () => void;
}

const PREFS_KEY = 'infraxen_workspace_prefs';

interface StoredPrefs {
  defaultPageSize?: 10 | 20 | 50;
  defaultLifecycleFilter?: LifecycleStatus;
  showTopologyMinimap?: boolean;
}

function loadPrefs(): StoredPrefs {
  try {
    const raw = localStorage.getItem(PREFS_KEY);
    return raw ? (JSON.parse(raw) as StoredPrefs) : {};
  } catch {
    return {};
  }
}

function savePrefs(prefs: StoredPrefs) {
  try {
    localStorage.setItem(PREFS_KEY, JSON.stringify(prefs));
  } catch {
    // Ignore storage quota errors
  }
}

const initial = loadPrefs();

export const usePreferencesStore = create<UiPreferencesState>((set, get) => ({
  defaultPageSize:
    initial.defaultPageSize === 10 ||
    initial.defaultPageSize === 20 ||
    initial.defaultPageSize === 50
      ? initial.defaultPageSize
      : 20,
  defaultLifecycleFilter:
    initial.defaultLifecycleFilter === 'ACTIVE' ||
    initial.defaultLifecycleFilter === 'STALE' ||
    initial.defaultLifecycleFilter === 'DELETED'
      ? initial.defaultLifecycleFilter
      : 'ACTIVE',
  showTopologyMinimap:
    typeof initial.showTopologyMinimap === 'boolean' ? initial.showTopologyMinimap : true,

  setDefaultPageSize: (defaultPageSize) => {
    const state = get();
    savePrefs({
      defaultPageSize,
      defaultLifecycleFilter: state.defaultLifecycleFilter,
      showTopologyMinimap: state.showTopologyMinimap,
    });
    set({ defaultPageSize });
  },

  setDefaultLifecycleFilter: (defaultLifecycleFilter) => {
    const state = get();
    savePrefs({
      defaultPageSize: state.defaultPageSize,
      defaultLifecycleFilter,
      showTopologyMinimap: state.showTopologyMinimap,
    });
    set({ defaultLifecycleFilter });
  },

  setShowTopologyMinimap: (showTopologyMinimap) => {
    const state = get();
    savePrefs({
      defaultPageSize: state.defaultPageSize,
      defaultLifecycleFilter: state.defaultLifecycleFilter,
      showTopologyMinimap,
    });
    set({ showTopologyMinimap });
  },

  resetPreferences: () => {
    savePrefs({
      defaultPageSize: 20,
      defaultLifecycleFilter: 'ACTIVE',
      showTopologyMinimap: true,
    });
    set({
      defaultPageSize: 20,
      defaultLifecycleFilter: 'ACTIVE',
      showTopologyMinimap: true,
    });
  },
}));
