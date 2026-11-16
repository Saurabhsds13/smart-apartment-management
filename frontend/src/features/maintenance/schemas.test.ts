import { describe, expect, it } from 'vitest';
import { locationText } from './api';
import { assignSchema } from './AssignRequestDialog';
import { previewDescription } from './MaintenanceParts';
import { raiseRequestSchema, toMaintenanceRequestInput, type RaiseRequestFormValues } from './RaiseRequestDialog';
import { STAFF_ID, aRequest } from './test-fixtures';

const base: RaiseRequestFormValues = { description: 'Lift stuck', location: 'COMMON_AREA', buildingId: '', flatId: '' };

function fieldErrors(values: Partial<RaiseRequestFormValues>): Record<string, string> {
  const result = raiseRequestSchema.safeParse({ ...base, ...values });
  const out: Record<string, string> = {};
  if (!result.success) {
    for (const issue of result.error.issues) {
      out[issue.path.join('.')] ??= issue.message;
    }
  }
  return out;
}

describe('raiseRequestSchema (Req 7.1, 7.2)', () => {
  it('requires a non-blank description and trims it', () => {
    expect(fieldErrors({ description: '' }).description).toBe('Describe the issue.');
    expect(fieldErrors({ description: '   ' }).description).toBe('Describe the issue.');
    expect(raiseRequestSchema.parse({ ...base, description: '  Lift stuck  ' }).description).toBe('Lift stuck');
  });

  it('accepts 2,000 characters and rejects 2,001', () => {
    expect(fieldErrors({ description: 'x'.repeat(2000) })).toEqual({});
    expect(fieldErrors({ description: 'x'.repeat(2001) }).description).toBe('Use 2,000 characters or fewer.');
  });

  it('needs no flat for a common area', () => {
    expect(fieldErrors({ location: 'COMMON_AREA' })).toEqual({});
  });

  it('requires a building and a flat for a flat request', () => {
    expect(fieldErrors({ location: 'FLAT' })).toEqual({ buildingId: 'Choose a building.', flatId: 'Choose a flat.' });
    expect(fieldErrors({ location: 'FLAT', buildingId: 'b1' })).toEqual({ flatId: 'Choose a flat.' });
    expect(fieldErrors({ location: 'FLAT', buildingId: 'b1', flatId: 'f1' })).toEqual({});
  });
});

describe('toMaintenanceRequestInput', () => {
  it('sends either the flat or commonArea, never both', () => {
    const v = { ...base, buildingId: 'b1', flatId: 'f1' };
    expect(toMaintenanceRequestInput({ ...v, location: 'COMMON_AREA' })).toEqual({
      flatId: null,
      commonArea: true,
      description: 'Lift stuck',
    });
    expect(toMaintenanceRequestInput({ ...v, location: 'FLAT' })).toEqual({
      flatId: 'f1',
      commonArea: false,
      description: 'Lift stuck',
    });
  });
});

describe('assignSchema', () => {
  it('requires a UUID user id', () => {
    expect(assignSchema.safeParse({ assigneeUserId: '' }).success).toBe(false);
    expect(assignSchema.safeParse({ assigneeUserId: 'not-a-uuid' }).success).toBe(false);
    expect(assignSchema.parse({ assigneeUserId: ` ${STAFF_ID} ` }).assigneeUserId).toBe(STAFF_ID);
  });
});

describe('display helpers', () => {
  it('names the location as a flat or a common area', () => {
    expect(locationText(aRequest())).toBe('Tower A · Flat A-101');
    expect(locationText(aRequest({ flatId: null, flatIdentifier: null, buildingName: null, commonArea: true }))).toBe(
      'Common area',
    );
  });

  it('previews long descriptions with an ellipsis', () => {
    expect(previewDescription('Short.')).toBe('Short.');
    const preview = previewDescription('word '.repeat(100));
    expect(preview.endsWith('…')).toBe(true);
    expect(preview.length).toBeLessThanOrEqual(161);
  });
});
