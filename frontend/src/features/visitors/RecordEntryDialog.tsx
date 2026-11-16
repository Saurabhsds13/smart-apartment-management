import { useEffect, useState } from 'react';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { Alert, Button, Dialog, DialogContent, DialogFooter, FormField, Input, Select, useToast } from '@/components/ui';
import { cn, describeApiError, serverFieldErrors, zodResolver } from '@/lib';
import { BuildingField, FlatField } from '@/features/announcements/PublishAnnouncementDialog';
import { type VisitorEntryInput, type VisitorRecord, useRecordVisitorEntry } from './api';

export const VISITOR_NAME_MAX = 100;
export const CONTACT_MAX = 20;

const LOCATIONS = ['FLAT', 'COMMON_AREA'] as const;

const LOCATION_OPTIONS: ReadonlyArray<{ value: (typeof LOCATIONS)[number]; label: string; hint: string }> = [
  { value: 'FLAT', label: 'A flat', hint: 'The visitor is going to a flat. Its residents are notified to approve or deny.' },
  { value: 'COMMON_AREA', label: 'Common area', hint: 'Not linked to a flat. No resident is notified.' },
];

/**
 * Mirrors the server entry rules (Req 10.1, 10.3): a trimmed name of 1-100 characters, an
 * optional contact of up to 20, and a flat or the common area. The server stays authoritative.
 */
export const entrySchema = z
  .object({
    visitorName: z.string().trim().min(1, 'Enter the visitor\u2019s name.').max(VISITOR_NAME_MAX, 'Use 100 characters or fewer.'),
    contact: z.string().trim().max(CONTACT_MAX, 'Use 20 characters or fewer.'),
    location: z.enum(LOCATIONS, { errorMap: () => ({ message: 'Choose a flat or the common area.' }) }),
    buildingId: z.string(),
    flatId: z.string(),
  })
  .superRefine((v, ctx) => {
    if (v.location === 'FLAT' && !v.buildingId) {
      ctx.addIssue({ code: z.ZodIssueCode.custom, path: ['buildingId'], message: 'Choose a building.' });
    }
    if (v.location === 'FLAT' && !v.flatId) {
      ctx.addIssue({ code: z.ZodIssueCode.custom, path: ['flatId'], message: 'Choose a flat.' });
    }
  });
export type EntryFormValues = z.infer<typeof entrySchema>;

/** Maps validated form values to the POST body: no flat for the common area, null for a blank contact. */
export function toEntryInput(v: EntryFormValues): VisitorEntryInput {
  return {
    visitorName: v.visitorName,
    contact: v.contact === '' ? null : v.contact,
    flatId: v.location === 'COMMON_AREA' ? null : v.flatId,
  };
}

const EMPTY: EntryFormValues = { visitorName: '', contact: '', location: 'FLAT', buildingId: '', flatId: '' };

export function RecordEntryDialog({
  open,
  onOpenChange,
  onRecorded,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onRecorded?: (created: VisitorRecord) => void;
}): JSX.Element {
  const { toast } = useToast();
  const record = useRecordVisitorEntry();
  const [fieldErrorShown, setFieldErrorShown] = useState(false);
  const {
    register,
    handleSubmit,
    reset,
    setError,
    setValue,
    watch,
    formState: { errors },
  } = useForm<EntryFormValues>({ resolver: zodResolver(entrySchema), defaultValues: EMPTY });

  const location = watch('location');
  const buildingId = watch('buildingId');

  useEffect(() => {
    if (open) {
      reset(EMPTY);
      record.reset();
      setFieldErrorShown(false);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  // A flat belongs to one building: changing the building clears the flat choice.
  useEffect(() => {
    setValue('flatId', '');
  }, [buildingId, setValue]);

  const onSubmit = handleSubmit(async (values) => {
    setFieldErrorShown(false);
    try {
      const created = await record.mutateAsync(toEntryInput(values));
      toast({ tone: 'success', description: `Entry recorded for ${created.visitorName}.` });
      onOpenChange(false);
      onRecorded?.(created);
    } catch (error) {
      const fields = serverFieldErrors(error);
      let shown = false;
      if (fields.visitorName) {
        setError('visitorName', { message: fields.visitorName });
        shown = true;
      }
      if (fields.contact) {
        setError('contact', { message: fields.contact });
        shown = true;
      }
      if (fields.flatId) {
        setError(values.location === 'FLAT' ? 'flatId' : 'location', { message: fields.flatId });
        shown = true;
      }
      setFieldErrorShown(shown);
    }
  });

  const otherError = record.isError && !fieldErrorShown;
  const locationErrorId = 'record-entry-location-error';

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        title="Record visitor entry"
        description="Note who is arriving and where they are going. The time is recorded automatically."
        className="max-h-[calc(100vh-2rem)] w-[min(40rem,calc(100vw-2rem))] overflow-y-auto"
      >
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
          {otherError && <Alert tone="danger">{describeApiError(record.error)}</Alert>}

          <FormField label="Visitor name" error={errors.visitorName?.message} required>
            <Input autoFocus autoComplete="off" {...register('visitorName')} />
          </FormField>
          <FormField label="Contact" description="Phone number, optional." error={errors.contact?.message}>
            <Input autoComplete="off" inputMode="tel" {...register('contact')} />
          </FormField>

          <fieldset className="flex flex-col gap-2" aria-describedby={errors.location ? locationErrorId : undefined}>
            <legend className="mb-1 text-sm font-medium text-[var(--color-text-primary)]">
              Where are they going?{' '}
              <span className="text-[var(--color-danger-500)]" aria-hidden="true">
                *
              </span>
              <span className="sr-only">(required)</span>
            </legend>
            {LOCATION_OPTIONS.map((o) => (
              <label
                key={o.value}
                className={cn(
                  'flex cursor-pointer items-start gap-3 rounded-md border px-3 py-2 text-sm',
                  location === o.value
                    ? 'border-[var(--color-accent)] bg-[var(--color-accent-subtle)]'
                    : 'border-[var(--color-border)]',
                )}
              >
                <input
                  type="radio"
                  value={o.value}
                  className="mt-0.5 h-4 w-4 shrink-0 accent-[var(--color-accent)] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
                  {...register('location')}
                />
                <span>
                  <span className="block font-medium text-[var(--color-text-primary)]">{o.label}</span>
                  <span className="block text-[var(--color-text-secondary)]">{o.hint}</span>
                </span>
              </label>
            ))}
            {errors.location?.message && (
              <p id={locationErrorId} className="text-sm font-medium text-[var(--color-danger-700)]">
                {errors.location.message}
              </p>
            )}
          </fieldset>

          {location === 'FLAT' && (
            <>
              <BuildingField
                field={register('buildingId')}
                error={errors.buildingId?.message}
                onSearch={() => setValue('buildingId', '')}
              />
              {buildingId ? (
                <FlatField
                  key={buildingId}
                  buildingId={buildingId}
                  field={register('flatId')}
                  error={errors.flatId?.message}
                  onSearch={() => setValue('flatId', '')}
                />
              ) : (
                <FormField label="Flat" required description="Choose a building first.">
                  <Select disabled>
                    <option value="">Choose a building first</option>
                  </Select>
                </FormField>
              )}
            </>
          )}

          <DialogFooter>
            <Button variant="secondary" onClick={() => onOpenChange(false)} disabled={record.isPending}>
              Cancel
            </Button>
            <Button type="submit" isLoading={record.isPending}>
              Record entry
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
