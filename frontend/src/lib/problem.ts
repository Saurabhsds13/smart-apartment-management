import { ApiError } from './api-client';

/** Field -> message map from a server validation error (RFC 7807 `errors[]`). */
export function serverFieldErrors(error: unknown): Record<string, string> {
  const out: Record<string, string> = {};
  if (error instanceof ApiError && error.problem?.errors) {
    for (const e of error.problem.errors) {
      if (e.field && e.message && !out[e.field]) {
        out[e.field] = e.message;
      }
    }
  }
  return out;
}

/** A short, user-facing message for an API failure. Never shows internal detail. */
export function describeApiError(error: unknown, fallback = 'Something went wrong. Please try again.'): string {
  if (error instanceof ApiError) {
    if (error.status === 403) {
      return 'You do not have permission to do that.';
    }
    if (error.status === 404) {
      return 'That item no longer exists.';
    }
    if (error.status === 409 || error.status === 400) {
      return error.problem?.errors?.[0]?.message ?? error.problem?.detail ?? fallback;
    }
  }
  return fallback;
}
