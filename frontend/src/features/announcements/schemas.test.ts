import { describe, expect, it } from 'vitest';
import { previewBody } from './AnnouncementParts';
import { announcementSchema, toAnnouncementInput, type AnnouncementFormValues } from './PublishAnnouncementDialog';

const base: AnnouncementFormValues = { title: 'Water cut', body: '', audience: 'SOCIETY', buildingId: '', flatId: '' };

function fieldErrors(values: Partial<AnnouncementFormValues>): Record<string, string> {
  const result = announcementSchema.safeParse({ ...base, ...values });
  const out: Record<string, string> = {};
  if (!result.success) {
    for (const issue of result.error.issues) {
      out[issue.path.join('.')] ??= issue.message;
    }
  }
  return out;
}

describe('announcementSchema (Req 6.1, 6.2)', () => {
  it('requires a non-blank title and trims it', () => {
    expect(fieldErrors({ title: '' }).title).toBe('Enter a title.');
    expect(fieldErrors({ title: '   ' }).title).toBe('Enter a title.');
    const parsed = announcementSchema.parse({ ...base, title: '  Lift maintenance  ' });
    expect(parsed.title).toBe('Lift maintenance');
  });

  it('accepts a 200-character title and rejects 201', () => {
    expect(fieldErrors({ title: 'x'.repeat(200) })).toEqual({});
    expect(fieldErrors({ title: 'x'.repeat(201) }).title).toBe('Use 200 characters or fewer.');
  });

  it('allows an empty body, accepts 5,000 characters, rejects 5,001', () => {
    expect(fieldErrors({ body: '' })).toEqual({});
    expect(fieldErrors({ body: 'y'.repeat(5000) })).toEqual({});
    expect(fieldErrors({ body: 'y'.repeat(5001) }).body).toBe('Use 5,000 characters or fewer.');
  });

  it('requires a building for building and flat audiences, and a flat for flat audiences (Req 6.5)', () => {
    expect(fieldErrors({ audience: 'BUILDING' }).buildingId).toBe('Choose a building.');
    expect(fieldErrors({ audience: 'BUILDING', buildingId: 'b1' })).toEqual({});
    expect(fieldErrors({ audience: 'FLAT' })).toEqual({ buildingId: 'Choose a building.', flatId: 'Choose a flat.' });
    expect(fieldErrors({ audience: 'FLAT', buildingId: 'b1' }).flatId).toBe('Choose a flat.');
    expect(fieldErrors({ audience: 'FLAT', buildingId: 'b1', flatId: 'f1' })).toEqual({});
  });

  it('needs no target for a society-wide announcement (Req 6.4)', () => {
    expect(fieldErrors({ audience: 'SOCIETY' })).toEqual({});
  });
});

describe('toAnnouncementInput', () => {
  it('sends only the chosen audience target', () => {
    const v = { ...base, buildingId: 'b1', flatId: 'f1' };
    expect(toAnnouncementInput({ ...v, audience: 'SOCIETY' })).toEqual({
      title: 'Water cut',
      body: '',
      targetType: 'SOCIETY',
      targetId: null,
    });
    expect(toAnnouncementInput({ ...v, audience: 'BUILDING' }).targetId).toBe('b1');
    expect(toAnnouncementInput({ ...v, audience: 'FLAT' }).targetId).toBe('f1');
  });
});

describe('previewBody', () => {
  it('keeps short bodies whole and truncates long ones with an ellipsis', () => {
    expect(previewBody('Short note.')).toBe('Short note.');
    const long = 'word '.repeat(100);
    const preview = previewBody(long);
    expect(preview.endsWith('…')).toBe(true);
    expect(preview.length).toBeLessThanOrEqual(281);
    expect(previewBody('1\n2\n3\n4\n5')).toBe('1\n2\n3\n4…');
  });
});
