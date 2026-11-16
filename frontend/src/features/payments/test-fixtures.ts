import type { Credit, CreditAllocationResult, Receipt, ReceiptSummary } from './api';

export const society = { id: 's1', name: 'Green Acres' };

export const building = { id: 'b1', name: 'Tower A', wing: null, flatCount: 1, createdAt: '2024-01-01T00:00:00Z' };
export const flat = {
  id: 'f1',
  buildingId: 'b1',
  buildingName: 'Tower A',
  identifier: 'A-101',
  floor: 1,
  areaSqFt: null,
};

export function aReceiptSummary(overrides: Partial<ReceiptSummary> = {}): ReceiptSummary {
  return {
    id: 'p1',
    flatId: 'f1',
    flatIdentifier: 'A-101',
    buildingName: 'Tower A',
    externalReference: 'UPI-12345',
    amount: 1500,
    receivedOn: '2024-05-10',
    method: 'UPI',
    verification: 'MANUAL',
    createdAt: '2024-05-10T06:30:00Z',
    ...overrides,
  };
}

export function aReceipt(overrides: Partial<Receipt> = {}): Receipt {
  return {
    id: 'p1',
    flatId: 'f1',
    flatIdentifier: 'A-101',
    buildingName: 'Tower A',
    externalReference: 'UPI-12345',
    amount: 1500,
    receivedOn: '2024-05-10',
    method: 'UPI',
    verification: 'MANUAL',
    notes: 'May maintenance',
    allocations: [
      { invoiceId: 'i1', billingPeriod: '2024-04', amount: 1000 },
      { invoiceId: 'i2', billingPeriod: '2024-05', amount: 400 },
    ],
    allocatedAmount: 1400,
    unallocatedAmount: 100,
    creditedAmount: 100,
    recordedByUserId: 'u1',
    createdAt: '2024-05-10T06:30:00Z',
    ...overrides,
  };
}

export function aCredit(overrides: Partial<Credit> = {}): Credit {
  return {
    creditId: 'c1',
    flatId: 'f1',
    flatIdentifier: 'A-101',
    buildingName: 'Tower A',
    balance: 100,
    updatedAt: '2024-05-10T06:30:00Z',
    ...overrides,
  };
}

export function aCreditAllocationResult(overrides: Partial<CreditAllocationResult> = {}): CreditAllocationResult {
  return {
    creditId: 'c1',
    flatId: 'f1',
    allocations: [{ invoiceId: 'i3', billingPeriod: '2024-06', amount: 80 }],
    allocatedAmount: 80,
    remainingBalance: 20,
    ...overrides,
  };
}

export function pageOf<T>(content: T[]) {
  return { content, page: 0, size: 20, totalElements: content.length, totalPages: content.length ? 1 : 0 };
}
