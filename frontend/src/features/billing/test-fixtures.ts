import type { ChargeRule, ChargeRuleVersion, CollectionStatus, FlatCollection, Invoice, InvoiceSummary } from './api';

export const society = { id: 's1', name: 'Green Acres' };

export function aVersion(overrides: Partial<ChargeRuleVersion> = {}): ChargeRuleVersion {
  return {
    id: 'v1',
    chargeRuleId: 'r1',
    computationType: 'FIXED_PER_UNIT',
    amount: 1500,
    params: {},
    effectiveFrom: '2024-04-01',
    discountType: null,
    discountValue: null,
    adjustmentAmount: null,
    adjustmentReason: null,
    createdAt: '2024-03-20T04:30:00Z',
    ...overrides,
  };
}

export function aRule(overrides: Partial<ChargeRule> = {}): ChargeRule {
  const v1 = aVersion();
  return {
    id: 'r1',
    name: 'Monthly maintenance',
    active: true,
    currentVersion: v1,
    versions: [v1],
    createdAt: '2024-03-20T04:30:00Z',
    ...overrides,
  };
}

export function anInvoiceSummary(overrides: Partial<InvoiceSummary> = {}): InvoiceSummary {
  return {
    id: 'i1',
    flatId: 'f1',
    flatIdentifier: 'A-101',
    buildingName: 'Tower A',
    billingPeriod: '2024-05',
    total: 1500,
    status: 'ISSUED',
    createdAt: '2024-05-01T04:30:00Z',
    ...overrides,
  };
}

export function anInvoice(overrides: Partial<Invoice> = {}): Invoice {
  return {
    ...anInvoiceSummary(),
    version: 0,
    lines: [
      { id: 'l1', lineNo: 1, lineType: 'CHARGE', description: 'Monthly maintenance', amount: 2000, ruleVersionId: 'v1' },
      { id: 'l2', lineNo: 2, lineType: 'DISCOUNT', description: 'Early bird', amount: 500, ruleVersionId: 'v1' },
    ],
    ...overrides,
  };
}

export function aFlatCollection(overrides: Partial<FlatCollection> = {}): FlatCollection {
  return {
    flatId: 'f1',
    flatIdentifier: 'A-101',
    buildingName: 'Tower A',
    invoiced: 2500000,
    paid: 1000000.5,
    outstanding: 1499999.5,
    invoiceCount: 1,
    status: 'PARTIALLY_PAID',
    ...overrides,
  };
}

export function aCollectionStatus(flats: FlatCollection[], overrides: Partial<CollectionStatus> = {}): CollectionStatus {
  return {
    billingPeriod: '2024-05',
    flatCount: flats.length,
    totalInvoiced: 2500000,
    totalPaid: 1000000.5,
    totalOutstanding: 1499999.5,
    flats: { content: flats, page: 0, size: 20, totalElements: flats.length, totalPages: flats.length ? 1 : 0 },
    ...overrides,
  };
}

export function pageOf<T>(content: T[]) {
  return { content, page: 0, size: 20, totalElements: content.length, totalPages: content.length ? 1 : 0 };
}
