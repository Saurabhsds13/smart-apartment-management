import { type ReactNode } from 'react';

/**
 * Minimal layout for signed-out screens (sign-in, MFA enrollment): a banner
 * with the brand, a skip link, and a centered main region. Keeps the same
 * landmark structure as the signed-in shell (Req 19.1).
 */
export function AuthLayout({ children }: { children: ReactNode }): JSX.Element {
  return (
    <div className="flex min-h-screen flex-col bg-[var(--color-surface-muted)]">
      <a href="#main-content" className="sr-only skip-link">
        Skip to main content
      </a>
      <header
        role="banner"
        className="flex h-14 items-center border-b border-[var(--color-navy-700)] bg-[var(--color-foundation)] px-4 text-[var(--color-on-foundation)]"
      >
        <span className="text-lg font-semibold tracking-tight">Societix</span>
        <span className="ml-3 hidden text-sm text-[var(--color-navy-200)] sm:inline">
          Smarter Societies. Better Living.
        </span>
      </header>
      <main id="main-content" tabIndex={-1} className="flex flex-1 items-start justify-center px-4 py-10 outline-none sm:py-16">
        <div className="w-full max-w-md">{children}</div>
      </main>
    </div>
  );
}
