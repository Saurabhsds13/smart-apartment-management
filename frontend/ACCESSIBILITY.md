# Accessibility conformance (WCAG 2.2 AA, Req 19.1)

## Automated checks

| Layer | Where | Covers |
| --- | --- | --- |
| Component axe (jsdom) | `src/components/ui/*.test.tsx`, `src/features/notifications/NotificationsPage.test.tsx` | UI primitives, notifications |
| Screen sweep (jsdom) | `src/test/accessibility-sweep.test.tsx` | Overview, Buildings, Residents, Announcements, Maintenance, Charge rules, Invoicing, Collection status, Payments, Credits, Visitor log, Facilities, Bookings, Reports, Login (empty-data state, broad permissions) |
| Browser axe (Playwright) | `e2e/accessibility.spec.ts` | App shell incl. colour contrast (`npm run test:e2e`) |

Rule tags: `wcag2a`, `wcag2aa`, `wcag21a`, `wcag21aa`, `wcag22aa`. jsdom cannot evaluate
colour contrast, so `color-contrast` is disabled in `src/test/axe.ts` and checked only in the browser scan.

## Manual review notes

Reviewed from source; confirm with a keyboard and screen reader before release.

- **Bypass blocks (2.4.1):** skip link in `AppShell` and `AuthLayout`, visible on focus (`global.css`).
- **Landmarks / headings (1.3.1, 2.4.6):** banner, nav and main regions; every screen has a heading (the sweep asserts one).
- **Focus visible (2.4.7, 2.4.11):** global `:focus-visible` outline in `global.css`; components add their own rings.
- **Route changes (4.1.3):** focus moves to main and a polite live region announces the new route.
- **Status messages (4.1.3):** toasts and `Alert` use ARIA live regions; `Pagination` summary is `aria-live="polite"`.
- **Motion (2.3.3):** `prefers-reduced-motion` is honoured in `global.css`.
- **Keyboard (2.1.1):** dialogs use Radix Dialog (focus trap, Escape, focus return). Interactive controls are native buttons and links.
- **Target size (2.5.8):** not machine-checked in jsdom. Verify icon-only and inline link controls reach 24x24 CSS px.
- **Not covered by automation, to check manually:** screens with detail routes (`/:id`) and error/loading states, zoom to 200% and 400% reflow, high-contrast mode, screen reader pass (NVDA/VoiceOver) on invoice, payment and booking flows.
