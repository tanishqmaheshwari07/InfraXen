import { create } from 'zustand';

interface UiState {
  sidebarCollapsed: boolean;
  mobileNavOpen: boolean;
  explorerOpen: boolean;
  inspectorOpen: boolean;
  mobileInspectorOpen: boolean;
  selectedInspectorResourceId: string | null;
  toggleSidebar: () => void;
  setMobileNavOpen: (open: boolean) => void;
  toggleExplorer: () => void;
  setExplorerOpen: (open: boolean) => void;
  toggleInspector: () => void;
  setInspectorOpen: (open: boolean) => void;
  setMobileInspectorOpen: (open: boolean) => void;
  setSelectedInspectorResourceId: (id: string | null) => void;
  selectResource: (id: string, isDesktopLg: boolean) => void;
  resetUiState: () => void;
}

export const useUiStore = create<UiState>((set) => ({
  sidebarCollapsed: false,
  mobileNavOpen: false,
  explorerOpen: true,
  inspectorOpen: true,
  mobileInspectorOpen: false,
  selectedInspectorResourceId: null,
  toggleSidebar: () => set((state) => ({ sidebarCollapsed: !state.sidebarCollapsed })),
  setMobileNavOpen: (mobileNavOpen) => set({ mobileNavOpen }),
  toggleExplorer: () => set((state) => ({ explorerOpen: !state.explorerOpen })),
  setExplorerOpen: (explorerOpen) => set({ explorerOpen }),
  toggleInspector: () => set((state) => ({ inspectorOpen: !state.inspectorOpen })),
  setInspectorOpen: (inspectorOpen) => set({ inspectorOpen }),
  setMobileInspectorOpen: (mobileInspectorOpen) => set({ mobileInspectorOpen }),
  setSelectedInspectorResourceId: (selectedInspectorResourceId) =>
    set({ selectedInspectorResourceId }),
  selectResource: (id, isDesktopLg) =>
    set((state) => ({
      selectedInspectorResourceId: id,
      inspectorOpen: isDesktopLg ? true : state.inspectorOpen,
      mobileInspectorOpen: isDesktopLg ? false : true,
    })),
  resetUiState: () =>
    set({
      selectedInspectorResourceId: null,
      mobileInspectorOpen: false,
      mobileNavOpen: false,
    }),
}));
