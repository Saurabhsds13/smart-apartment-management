import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch } from '@/features/property/test-utils';
import { ChargeRuleDetailPage } from './ChargeRuleDetailPage';
import { ChargeRulesPage } from './ChargeRulesPage';
import { aRule, aVersion, pageOf, society } from './test-fixtures';

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('ChargeRulesPage', () => {
  it('lists rules with current type and amount, and denies access without CHARGE_RULE_CONFIGURE', async () => {
    const calls = stubFetch((req) =>
      req.url.startsWith('/api/v1/charge-rules') ? { status: 200, body: pageOf([aRule()]) } : { status: 404 },
    );
    const { unmount } = renderWithProviders(<ChargeRulesPage />, { permissions: ['CHARGE_RULE_CONFIGURE'], society });

    const table = await screen.findByRole('table', { name: 'Charge rules in your society' });
    expect(within(table).getByRole('link', { name: 'Monthly maintenance' })).toHaveAttribute(
      'href',
      '/billing/charge-rules/r1',
    );
    expect(table).toHaveTextContent('Fixed per flat');
    expect(table).toHaveTextContent('\u20B91,500.00');
    unmount();

    renderWithProviders(<ChargeRulesPage />, { permissions: ['DUES_VIEW'], society });
    expect(screen.getByText('No access to charge rules')).toBeInTheDocument();
    await waitFor(() => expect(calls.filter((c) => c.method === 'GET' && c.url.includes('charge-rules'))).toHaveLength(1));
  });

  it('creates a rule with its first version and navigates to the detail page', async () => {
    const calls = stubFetch((req) => {
      if (req.method === 'POST' && req.url === '/api/v1/charge-rules') {
        return { status: 201, body: aRule({ id: 'r2', name: 'Parking' }) };
      }
      if (req.url.startsWith('/api/v1/charge-rules/r2')) return { status: 200, body: aRule({ id: 'r2', name: 'Parking' }) };
      if (req.url.startsWith('/api/v1/charge-rules')) return { status: 200, body: pageOf([]) };
      return { status: 404 };
    });
    const user = userEvent.setup();
    renderWithProviders(<ChargeRulesPage />, { permissions: ['CHARGE_RULE_CONFIGURE'], society });

    await screen.findByText('No charge rules yet');
    const createButtons = screen.getAllByRole('button', { name: 'Create charge rule' });
    await user.click(createButtons[0]!);
    const dialog = await screen.findByRole('dialog', { name: 'Create a charge rule' });

    await user.type(within(dialog).getByLabelText(/Rule name/), 'Parking');
    await user.type(within(dialog).getByLabelText(/Amount per flat/), '500');
    fireEvent.change(within(dialog).getByLabelText(/Effective from/), { target: { value: '2024-06-01' } });
    await user.click(within(dialog).getByRole('button', { name: 'Create rule' }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    const post = calls.find((c) => c.method === 'POST');
    expect(post?.body).toMatchObject({
      name: 'Parking',
      version: { computationType: 'FIXED_PER_UNIT', amount: '500.00', effectiveFrom: '2024-06-01' },
    });
  });
});

describe('ChargeRuleDetailPage', () => {
  it('shows version history newest first with discount and adjustment in text (Req 8.4, 19.1)', async () => {
    const v1 = aVersion({ id: 'v1', effectiveFrom: '2024-01-01', amount: 1000 });
    const v2 = aVersion({
      id: 'v2',
      effectiveFrom: '2024-06-01',
      amount: 1500,
      discountType: 'PERCENT',
      discountValue: 10,
      adjustmentAmount: -50,
      adjustmentReason: 'Goodwill gesture',
    });
    const rule = aRule({ versions: [v1, v2], currentVersion: v2 });
    stubFetch((req) => (req.url.startsWith('/api/v1/charge-rules/r1') ? { status: 200, body: rule } : { status: 404 }));

    renderWithProviders(<ChargeRuleDetailPage />, {
      permissions: ['CHARGE_RULE_CONFIGURE'],
      society,
      path: '/billing/charge-rules/:ruleId',
      route: '/billing/charge-rules/r1',
    });

    const table = await screen.findByRole('table', { name: 'Charge rule versions, newest first' });
    const rows = within(table).getAllByRole('row');
    expect(rows[1]).toHaveTextContent('01 Jun 2024');
    expect(rows[1]).toHaveTextContent('(Current)');
    expect(rows[1]).toHaveTextContent('10% discount');
    expect(rows[1]).toHaveTextContent('\u2212\u20B950.00 deducted');
    expect(rows[1]).toHaveTextContent('Goodwill gesture');
    expect(rows[2]).toHaveTextContent('01 Jan 2024');
    expect(rows[2]).not.toHaveTextContent('(Current)');
  });

  it('adds a version and deactivates the rule through a confirmation', async () => {
    const rule = aRule();
    const calls = stubFetch((req) => {
      if (req.method === 'POST' && req.url === '/api/v1/charge-rules/r1/versions') {
        return { status: 201, body: aVersion({ id: 'v2', effectiveFrom: '2024-07-01' }) };
      }
      if (req.method === 'PUT' && req.url === '/api/v1/charge-rules/r1') {
        return { status: 200, body: { ...rule, active: false } };
      }
      if (req.url.startsWith('/api/v1/charge-rules/r1')) return { status: 200, body: rule };
      return { status: 404 };
    });
    const user = userEvent.setup();
    renderWithProviders(<ChargeRuleDetailPage />, {
      permissions: ['CHARGE_RULE_CONFIGURE'],
      society,
      path: '/billing/charge-rules/:ruleId',
      route: '/billing/charge-rules/r1',
    });

    await screen.findByRole('table', { name: 'Charge rule versions, newest first' });
    await user.click(screen.getByRole('button', { name: 'Add version' }));
    const dialog = await screen.findByRole('dialog', { name: /Add a version to/ });
    await user.type(within(dialog).getByLabelText(/Amount per flat/), '1600');
    fireEvent.change(within(dialog).getByLabelText(/Effective from/), { target: { value: '2024-07-01' } });
    await user.click(within(dialog).getByRole('button', { name: 'Add version' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(calls.some((c) => c.method === 'POST' && c.url === '/api/v1/charge-rules/r1/versions')).toBe(true);

    await user.click(screen.getByRole('button', { name: 'Deactivate' }));
    const confirm = await screen.findByRole('dialog', { name: /Deactivate Monthly maintenance/ });
    await user.click(within(confirm).getByRole('button', { name: 'Deactivate' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT' && c.body && (c.body as { active: boolean }).active === false)).toBe(true));
  });
});
