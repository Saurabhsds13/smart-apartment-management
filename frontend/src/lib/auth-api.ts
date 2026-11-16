/**
 * Authentication calls against the same-origin API (ADR-3).
 *
 *   GET  /auth/csrf                    -> materializes the XSRF-TOKEN cookie
 *   POST /auth/login                   -> AUTHENTICATED (+ session) | MFA_REQUIRED
 *   GET  /auth/session                 -> Session | 401 when signed out
 *   POST /auth/logout                  -> 204, session invalidated server-side
 *   POST /auth/mfa/enrollment          -> secret, otpauth URI, recovery codes (shown once)
 *   POST /auth/mfa/enrollment/confirm  -> Session
 *   POST /auth/password-reset/request  -> 202 (always; no account enumeration)
 */

import { apiClient, ApiError } from './api-client';
import { readCsrfToken } from './csrf';
import type { Session } from './session';

export const SESSION_PATH = '/auth/session';

export interface LoginInput {
  email: string;
  password: string;
  mfaCode?: string;
  societyId?: string;
}

export type LoginResult =
  | { status: 'AUTHENTICATED'; session: Session }
  | { status: 'MFA_REQUIRED' };

export interface MfaEnrollment {
  secret: string;
  otpauthUri: string;
  recoveryCodes: string[];
}

/** Resolves to the Session, or null when the server reports no active session (401). */
export async function fetchSession(signal?: AbortSignal): Promise<Session | null> {
  try {
    return await apiClient.get<Session>(SESSION_PATH, signal ? { signal } : undefined);
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      return null;
    }
    throw error;
  }
}

/** Ensures the CSRF cookie exists before an unsafe request (login, logout, ...). */
export async function ensureCsrf(): Promise<void> {
  if (!readCsrfToken()) {
    await apiClient.get('/auth/csrf');
  }
}

export async function login(input: LoginInput): Promise<LoginResult> {
  await ensureCsrf();
  return apiClient.post<LoginResult>('/auth/login', input);
}

export async function logout(): Promise<void> {
  await ensureCsrf();
  await apiClient.post<void>('/auth/logout');
}

export async function beginMfaEnrollment(): Promise<MfaEnrollment> {
  await ensureCsrf();
  return apiClient.post<MfaEnrollment>('/auth/mfa/enrollment');
}

export async function confirmMfaEnrollment(code: string): Promise<Session> {
  await ensureCsrf();
  return apiClient.post<Session>('/auth/mfa/enrollment/confirm', { code });
}

export async function requestPasswordReset(email: string): Promise<void> {
  await ensureCsrf();
  await apiClient.post<void>('/auth/password-reset/request', { email });
}
