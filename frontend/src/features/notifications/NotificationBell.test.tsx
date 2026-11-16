import { screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { AppShell } from '@/app/AppShell';
import { renderWithProviders, stubFetch } from '@/features/property/test-utils';
import { NotificationBell } from './NotificationBell';
import { describeUnread } from './api';

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('describeUnread', () => {
  it('names the badge with the unread count', () => {
    expect(describeUnread(3)).toBe('Notifications, 3 unread');
    expect(describeUnread(0)).toBe('Notifications, none unread');
    expect(describeUnread(undefined)).toBe('Notifications');
  });
});

describe('NotificationBell', () => {
  it('exposes the unread count in the link name and hides the visual badge from AT', async () => {
    stubFetch(() => ({ status: 200, body: { unread: 3 } }));
    renderWithProviders(<NotificationBell />);

    const link = await screen.findByRole('link', { name: 'Notifications, 3 unread' });
    expect(link).toHaveAttribute('href', '/notifications');
    const badge = screen.getByTestId('notification-badge');
    expect(badge).toHaveTextContent('3');
    expect(badge).toHaveAttribute('aria-hidden', 'true');
  });

  it('shows no badge when nothing is unread', async () => {
    stubFetch(() => ({ status: 200, body: { unread: 0 } }));
    renderWithProviders(<NotificationBell />);

    await screen.findByRole('link', { name: 'Notifications, none unread' });
    expect(screen.queryByTestId('notification-badge')).not.toBeInTheDocument();
  });

  it('polls the count and announces changes through a polite live region (Req 19.6)', async () => {
    let unread = 1;
    const calls = stubFetch(() => ({ status: 200, body: { unread } }));
    renderWithProviders(<NotificationBell refetchInterval={50} />);

    await screen.findByRole('link', { name: 'Notifications, 1 unread' });
    const status = screen.getByTestId('notification-announcer');
    expect(status).toHaveAttribute('role', 'status');
    expect(status).toHaveAttribute('aria-live', 'polite');
    // The first load is conveyed by the link name, not announced.
    expect(status).toBeEmptyDOMElement();

    unread = 4;
    await screen.findByRole('link', { name: 'Notifications, 4 unread' });
    await waitFor(() => expect(status).toHaveTextContent('You have 4 unread notifications.'));
    expect(calls.every((c) => c.url === '/api/v1/notifications/unread-count')).toBe(true);
  });
});

describe('AppShell notification entry points', () => {
  it('shows the bell and nav item to society members', async () => {
    stubFetch(() => ({ status: 200, body: { unread: 2 } }));
    renderWithProviders(<AppShell>content</AppShell>, { society: { id: 's1', name: 'Green Acres' } });

    expect(await screen.findByRole('link', { name: 'Notifications, 2 unread' })).toBeInTheDocument();
    expect(screen.getByRole('navigation', { name: 'Primary' })).toHaveTextContent('Notifications');
  });

  it('hides notifications from platform-scope actors with no society', () => {
    const calls = stubFetch(() => ({ status: 200, body: { unread: 2 } }));
    renderWithProviders(<AppShell>content</AppShell>);

    expect(screen.queryByRole('link', { name: /Notifications/ })).not.toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });
});
