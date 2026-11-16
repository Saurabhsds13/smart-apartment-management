import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch, type RecordedRequest } from '@/features/property/test-utils';
import { runAxe, summarizeViolations } from '@/test/axe';
import { NotificationsPage } from './NotificationsPage';
import type { Notification } from './api';

afterEach(() => {
  vi.unstubAllGlobals();
});

function seed(): Notification[] {
  return [
    {
      id: 'n1',
      type: 'COMPLAINT_UPDATED',
      title: 'Complaint resolved',
      body: 'Your leaking tap complaint was resolved.',
      data: {},
      read: false,
      createdAt: '2024-01-15T09:30:00Z',
      readAt: null,
    },
    {
      id: 'n2',
      type: 'NOTICE_PUBLISHED',
      title: 'Water shutdown notice',
      body: null,
      data: {},
      read: true,
      createdAt: '2024-01-14T09:30:00Z',
      readAt: '2024-01-14T10:00:00Z',
    },
  ];
}

/** A tiny in-memory notifications server behind the real api client. */
function serve(items: Notification[]): RecordedRequest[] {
  return stubFetch((req) => {
    const url = new URL(req.url, 'http://localhost');
    const path = url.pathname;
    if (req.method === 'GET' && path === '/api/v1/notifications/unread-count') {
      return { status: 200, body: { unread: items.filter((n) => !n.read).length } };
    }
    if (req.method === 'GET' && path === '/api/v1/notifications') {
      const content = url.searchParams.get('read') === 'false' ? items.filter((n) => !n.read) : items;
      return {
        status: 200,
        body: { content, page: 0, size: 20, totalElements: content.length, totalPages: content.length ? 1 : 0 },
      };
    }
    if (req.method === 'POST' && path === '/api/v1/notifications/read-all') {
      const unread = items.filter((n) => !n.read);
      unread.forEach((n) => Object.assign(n, { read: true, readAt: '2024-01-16T00:00:00Z' }));
      return { status: 200, body: { updated: unread.length } };
    }
    const one = /^\/api\/v1\/notifications\/([^/]+)\/read$/.exec(path);
    if (req.method === 'POST' && one) {
      const n = items.find((i) => i.id === one[1]);
      if (!n) return { status: 404, body: { title: 'Not found' } };
      Object.assign(n, { read: true, readAt: '2024-01-16T00:00:00Z' });
      return { status: 200, body: n };
    }
    return { status: 404, body: { title: 'Not found' } };
  });
}

describe('NotificationsPage', () => {
  it('lists notifications and states read/unread in text, not by colour alone (Req 15.2)', async () => {
    serve(seed());
    renderWithProviders(<NotificationsPage />);

    const list = await screen.findByRole('list', { name: 'All notifications' });
    const items = within(list).getAllByRole('listitem');
    expect(items).toHaveLength(2);
    expect(items[0]).toHaveTextContent('Complaint resolved');
    expect(items[0]).toHaveTextContent('Unread');
    expect(within(items[0]!).getByRole('button', { name: 'Mark "Complaint resolved" as read' })).toBeInTheDocument();
    expect(items[1]).toHaveTextContent('Read');
    expect(within(items[1]!).queryByRole('button')).not.toBeInTheDocument();
    expect(await screen.findByText('You have 1 unread notification.')).toBeInTheDocument();
  });

  it('filters to unread notifications', async () => {
    const calls = serve(seed());
    renderWithProviders(<NotificationsPage />);
    await screen.findByRole('list', { name: 'All notifications' });

    const unreadFilter = screen.getByRole('button', { name: 'Unread' });
    await userEvent.click(unreadFilter);

    expect(unreadFilter).toHaveAttribute('aria-pressed', 'true');
    const list = await screen.findByRole('list', { name: 'Unread notifications' });
    expect(within(list).getAllByRole('listitem')).toHaveLength(1);
    expect(calls.some((c) => c.url === '/api/v1/notifications?read=false&page=0&size=20')).toBe(true);
  });

  it('marks a single notification as read', async () => {
    const calls = serve(seed());
    renderWithProviders(<NotificationsPage />);
    await screen.findByRole('list', { name: 'All notifications' });

    await userEvent.click(screen.getByRole('button', { name: 'Mark "Complaint resolved" as read' }));

    await waitFor(() =>
      expect(screen.queryByRole('button', { name: 'Mark "Complaint resolved" as read' })).not.toBeInTheDocument(),
    );
    expect(calls.some((c) => c.method === 'POST' && c.url === '/api/v1/notifications/n1/read')).toBe(true);
    expect(await screen.findByText('You are all caught up.')).toBeInTheDocument();
  });

  it('marks all notifications as read and confirms with a toast', async () => {
    const items = seed();
    items[1]!.read = false;
    const calls = serve(items);
    renderWithProviders(<NotificationsPage />);

    const markAll = screen.getByRole('button', { name: 'Mark all as read' });
    await waitFor(() => expect(markAll).toBeEnabled());
    await userEvent.click(markAll);

    expect(await screen.findByText('Marked 2 notifications as read.')).toBeInTheDocument();
    expect(calls.some((c) => c.method === 'POST' && c.url === '/api/v1/notifications/read-all')).toBe(true);
    await waitFor(() => expect(markAll).toBeDisabled());
  });

  it('shows an empty state when there is nothing unread', async () => {
    serve(seed().map((n) => ({ ...n, read: true })));
    renderWithProviders(<NotificationsPage />);
    await screen.findByRole('list', { name: 'All notifications' });

    await userEvent.click(screen.getByRole('button', { name: 'Unread' }));
    expect(await screen.findByText('No unread notifications')).toBeInTheDocument();
  });

  it('has no detectable accessibility violations (Req 19.1)', async () => {
    serve(seed());
    const { container } = renderWithProviders(<NotificationsPage />);
    await screen.findByRole('list', { name: 'All notifications' });

    const results = await runAxe(container);
    expect(summarizeViolations(results)).toEqual([]);
  });
});

describe('NotificationsPage visitor links', () => {
  it('links visitor notifications to the visit when the data names it', async () => {
    const base = { body: null, read: false, createdAt: '2024-01-15T09:30:00Z', readAt: null };
    serve([
      { ...base, id: 'n1', type: 'VISITOR_ARRIVED', title: 'Visitor at your door', data: { visitorRecordId: 'v1' } },
      { ...base, id: 'n2', type: 'VISITOR_ARRIVED', title: 'Visitor without data', data: {} },
    ]);
    renderWithProviders(<NotificationsPage />);
    const list = await screen.findByRole('list', { name: 'All notifications' });
    const items = within(list).getAllByRole('listitem');
    expect(within(items[0]!).getByRole('link', { name: 'View visitor' })).toHaveAttribute('href', '/visitors/v1');
    expect(within(items[1]!).queryByRole('link')).not.toBeInTheDocument();
  });
});
