import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, type RenderResult } from '@testing-library/react';
import type { ReactElement } from 'react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { vi } from 'vitest';
import { AuthContext, type AuthContextValue } from '@/app/auth-context';
import { ToastProvider } from '@/components/ui';
import type { Permission, Role, SessionSociety } from '@/lib/session';

/** A recorded request made through the real api client (via global fetch). */
export interface RecordedRequest {
  method: string;
  url: string;
  body: unknown;
}

type Handler = (req: RecordedRequest) => { status: number; body?: unknown };

/**
 * Replaces global fetch with an in-memory responder at the network boundary, so
 * the real api client, query hooks, and components are all exercised.
 */
export function stubFetch(handler: Handler): RecordedRequest[] {
  const calls: RecordedRequest[] = [];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string, init?: RequestInit) => {
      const req: RecordedRequest = {
        method: init?.method ?? 'GET',
        url,
        body: typeof init?.body === 'string' ? JSON.parse(init.body) : undefined,
      };
      calls.push(req);
      const { status, body } = handler(req);
      return new Response(body === undefined ? null : JSON.stringify(body), {
        status,
        headers: body === undefined ? {} : { 'content-type': 'application/json' },
      });
    }),
  );
  return calls;
}

function authValue(
  permissions: ReadonlyArray<Permission>,
  society?: SessionSociety,
  roles: ReadonlyArray<Role> = [],
  userId = 'u1',
  platformAdmin = false,
): AuthContextValue {
  const granted = new Set(permissions);
  const has = (p: Permission): boolean => granted.has(p);
  return {
    session: {
      user: { id: userId, displayName: 'Test User' },
      roles,
      permissions,
      platformAdmin,
      mfaEnrollmentRequired: false,
      ...(society ? { society } : {}),
    },
    isLoading: false,
    isError: false,
    isAuthenticated: true,
    refresh: () => undefined,
    hasPermission: has,
    hasAllPermissions: (ps) => ps.every(has),
    hasAnyPermission: (ps) => ps.some(has),
  };
}

/** Renders `ui` with the providers the property screens need. */
export function renderWithProviders(
  ui: ReactElement,
  {
    permissions = [],
    path = '/',
    route = '/',
    society,
    roles = [],
    userId = 'u1',
    platformAdmin = false,
  }: {
    permissions?: ReadonlyArray<Permission>;
    path?: string;
    route?: string;
    society?: SessionSociety;
    roles?: ReadonlyArray<Role>;
    userId?: string;
    /** Marks the session as a platform-scope admin (session.platformAdmin). */
    platformAdmin?: boolean;
  } = {},
): RenderResult {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[route]}>
        <ToastProvider>
          <AuthContext.Provider value={authValue(permissions, society, roles, userId, platformAdmin)}>
            <Routes>
              <Route path={path} element={ui} />
            </Routes>
          </AuthContext.Provider>
        </ToastProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}
