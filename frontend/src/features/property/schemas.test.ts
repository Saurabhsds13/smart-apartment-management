import { describe, expect, it } from 'vitest';
import { buildingSchema } from './BuildingFormDialog';
import { flatSchema } from './FlatFormDialog';

/** Client rules must mirror the server (Req 4.2, 4.3); the server stays authoritative. */
describe('buildingSchema', () => {
  it('accepts a 1..100 character name and an optional wing', () => {
    expect(buildingSchema.safeParse({ name: 'A', wing: '' }).success).toBe(true);
    expect(buildingSchema.safeParse({ name: 'x'.repeat(100), wing: 'w'.repeat(50) }).success).toBe(true);
  });

  it('rejects blank, whitespace-only, and over-long names', () => {
    expect(buildingSchema.safeParse({ name: '', wing: '' }).success).toBe(false);
    expect(buildingSchema.safeParse({ name: '   ', wing: '' }).success).toBe(false);
    expect(buildingSchema.safeParse({ name: 'x'.repeat(101), wing: '' }).success).toBe(false);
  });

  it('rejects a wing longer than 50 characters', () => {
    expect(buildingSchema.safeParse({ name: 'A', wing: 'w'.repeat(51) }).success).toBe(false);
  });

  it('trims the submitted values', () => {
    expect(buildingSchema.parse({ name: '  Tower A ', wing: ' North ' })).toEqual({ name: 'Tower A', wing: 'North' });
  });
});

describe('flatSchema', () => {
  const ok = (v: Partial<{ identifier: string; floor: string; areaSqFt: string }>) =>
    flatSchema.safeParse({ identifier: 'A-101', floor: '', areaSqFt: '', ...v }).success;

  it('enforces a 1..50 character identifier', () => {
    expect(ok({ identifier: 'x'.repeat(50) })).toBe(true);
    expect(ok({ identifier: '' })).toBe(false);
    expect(ok({ identifier: 'x'.repeat(51) })).toBe(false);
  });

  it('accepts an empty floor or an integer within -5..300', () => {
    for (const floor of ['', '-5', '0', '12', '300']) expect(ok({ floor })).toBe(true);
    for (const floor of ['-6', '301', '1.5', 'abc']) expect(ok({ floor })).toBe(false);
  });

  it('accepts an empty area or a positive area with up to 2 decimals', () => {
    for (const areaSqFt of ['', '0.01', '1250', '99999999.99']) expect(ok({ areaSqFt })).toBe(true);
    for (const areaSqFt of ['0', '-10', '1.234', '123456789', 'big']) expect(ok({ areaSqFt })).toBe(false);
  });
});
