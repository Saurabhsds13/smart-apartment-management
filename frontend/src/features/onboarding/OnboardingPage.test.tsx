import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch } from '@/features/property/test-utils';
import { OnboardingPage } from './OnboardingPage';

const progress = {
  steps: [
    { key: 'buildings', done: true, count: 2 },
    { key: 'flats', done: false, count: 0 },
    { key: 'residents', done: false, count: 0 },
  ],
  complete: false,
};

const okReport = {
  kind: 'FLATS',
  totalRows: 2,
  validRows: 2,
  errors: [],
  errorsTruncated: false,
  willCreateBuildings: 1,
  willCreateRecords: 2,
};

const badReport = {
  ...okReport,
  validRows: 1,
  errors: [{ row: 3, column: 'floor', code: 'range', message: 'Floor must be a whole number from -5 to 300.' }],
};

function csvFile(): File {
  return new File(['building,flat\nTower A,101\n'], 'flats.csv', { type: 'text/csv' });
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('OnboardingPage', () => {
  it('shows the checklist and only the import panels the user may use', async () => {
    stubFetch(() => ({ status: 200, body: progress }));
    renderWithProviders(<OnboardingPage />, { permissions: ['PROPERTY_STRUCTURE_MANAGE'] });
    const steps = await screen.findByRole('list', { name: 'Onboarding steps' });
    expect(within(steps).getByText('Done (2)')).toBeInTheDocument();
    expect(within(steps).getAllByText('Not started')).toHaveLength(2);
    expect(screen.getByRole('heading', { name: 'Import buildings and flats' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Import residents' })).not.toBeInTheDocument();
  });

  it('lists row problems from the preview and offers no import', async () => {
    const calls = stubFetch((req) =>
      req.url.endsWith('/preview') ? { status: 200, body: badReport } : { status: 200, body: progress },
    );
    const user = userEvent.setup();
    renderWithProviders(<OnboardingPage />, { permissions: ['PROPERTY_STRUCTURE_MANAGE'] });
    await screen.findByRole('list', { name: 'Onboarding steps' });
    await user.upload(screen.getByLabelText('CSV file'), csvFile());
    await user.click(screen.getByRole('button', { name: 'Check file' }));
    const table = await screen.findByRole('table', { name: 'Problems found in the file' });
    expect(within(table).getByText('Floor must be a whole number from -5 to 300.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Import \d+ row/ })).not.toBeInTheDocument();
    const preview = calls.find((c) => c.url.endsWith('/preview'));
    expect(preview?.method).toBe('POST');
    expect(preview?.url).toBe('/api/v1/onboarding/imports/FLATS/preview');
  });

  it('imports a valid file after the preview', async () => {
    const calls = stubFetch((req) => {
      if (req.url.endsWith('/preview')) return { status: 200, body: okReport };
      if (req.method === 'POST') {
        return {
          status: 201,
          body: { batchId: 'b1', kind: 'FLATS', totalRows: 2, createdBuildings: 1, createdRecords: 2 },
        };
      }
      return { status: 200, body: progress };
    });
    const user = userEvent.setup();
    renderWithProviders(<OnboardingPage />, { permissions: ['PROPERTY_STRUCTURE_MANAGE'] });
    await screen.findByRole('list', { name: 'Onboarding steps' });
    await user.upload(screen.getByLabelText('CSV file'), csvFile());
    await user.click(screen.getByRole('button', { name: 'Check file' }));
    expect(await screen.findByText('Ready to import')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Import 2 row(s)' }));
    expect(await screen.findByText('Imported 2 flat(s) and 1 new building(s).')).toBeInTheDocument();
    expect(calls.some((c) => c.method === 'POST' && c.url === '/api/v1/onboarding/imports/FLATS')).toBe(true);
  });

  it('rejects an oversized file before uploading it', async () => {
    const calls = stubFetch(() => ({ status: 200, body: progress }));
    const user = userEvent.setup();
    renderWithProviders(<OnboardingPage />, { permissions: ['PROPERTY_STRUCTURE_MANAGE'] });
    await screen.findByRole('list', { name: 'Onboarding steps' });
    const big = new File([new Uint8Array(1024 * 1024 + 1)], 'big.csv', { type: 'text/csv' });
    await user.upload(screen.getByLabelText('CSV file'), big);
    expect(await screen.findByText('The file must be at most 1 MB.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Check file' }));
    expect(calls.some((c) => c.url.endsWith('/preview'))).toBe(false);
  });
});
