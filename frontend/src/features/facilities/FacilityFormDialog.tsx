import { useEffect, useState } from 'react';
import { useForm } from 'react-hook-form';
import { Alert, Button, Dialog, DialogContent, DialogFooter, FormField, Input, Select, useToast } from '@/components/ui';
import { describeApiError, serverFieldErrors, zodResolver } from '@/lib';
import { type ApprovalPolicy, type Facility, APPROVAL_POLICY_LABELS, useSaveFacility } from './api';
import {
  type FacilityFormValues,
  EMPTY_FACILITY,
  facilitySchema,
  facilityToForm,
  toFacilityInput,
} from './schemas';

const APPROVAL_OPTIONS: ReadonlyArray<{ value: ApprovalPolicy; label: string }> = [
  { value: 'AUTO', label: APPROVAL_POLICY_LABELS.AUTO },
  { value: 'STAFF_APPROVAL', label: APPROVAL_POLICY_LABELS.STAFF_APPROVAL },
];

/**
 * The server names window field errors "bookableWindow.<field>" (e.g. "bookableWindow.slotMinutes").
 * Map them onto the matching flat form field so they show on the right control.
 */
const WINDOW_FIELDS = [
  'openTime',
  'closeTime',
  'maxAdvanceDays',
  'minDurationMinutes',
  'maxDurationMinutes',
  'slotMinutes',
] as const;

/**
 * Create or edit a facility and its bookable window (Req 12.1, RD7). Client validation mirrors
 * the server BookableWindow rules; the server stays authoritative and its field errors are
 * mapped back onto the form. Only shown to FACILITY_CONFIGURE holders (UX only; Req 17.1).
 */
export function FacilityFormDialog({
  open,
  onOpenChange,
  facility,
  onSaved,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** When present, the dialog edits that facility; otherwise it creates one. */
  facility?: Facility | undefined;
  onSaved?: ((saved: Facility) => void) | undefined;
}): JSX.Element {
  const { toast } = useToast();
  const save = useSaveFacility();
  const isEdit = Boolean(facility);
  const [fieldErrorShown, setFieldErrorShown] = useState(false);
  const {
    register,
    handleSubmit,
    reset,
    setError,
    formState: { errors },
  } = useForm<FacilityFormValues>({ resolver: zodResolver(facilitySchema), defaultValues: EMPTY_FACILITY });

  useEffect(() => {
    if (open) {
      reset(facility ? facilityToForm(facility) : EMPTY_FACILITY);
      save.reset();
      setFieldErrorShown(false);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, facility]);

  const onSubmit = handleSubmit(async (values) => {
    setFieldErrorShown(false);
    try {
      const saved = await save.mutateAsync({
        id: facility?.id,
        input: toFacilityInput(values),
        active: values.active,
      });
      toast({ tone: 'success', description: isEdit ? `Facility "${saved.name}" updated.` : `Facility "${saved.name}" added.` });
      onOpenChange(false);
      onSaved?.(saved);
    } catch (error) {
      const fields = serverFieldErrors(error);
      let shown = false;
      if (fields.name) {
        setError('name', { message: fields.name });
        shown = true;
      }
      if (fields.capacity) {
        setError('capacity', { message: fields.capacity });
        shown = true;
      }
      for (const field of WINDOW_FIELDS) {
        const message = fields[`bookableWindow.${field}`] ?? fields[field];
        if (message) {
          setError(field, { message });
          shown = true;
        }
      }
      setFieldErrorShown(shown);
    }
  });

  const otherError = save.isError && !fieldErrorShown;

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        title={isEdit ? 'Edit facility' : 'Add facility'}
        description="Set the booking rules. Times are in IST. Durations must be whole multiples of the slot length."
        className="max-h-[calc(100vh-2rem)] w-[min(44rem,calc(100vw-2rem))] overflow-y-auto"
      >
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
          {otherError && <Alert tone="danger">{describeApiError(save.error)}</Alert>}

          <FormField label="Name" error={errors.name?.message} required>
            <Input autoFocus autoComplete="off" {...register('name')} />
          </FormField>

          <div className="grid gap-4 sm:grid-cols-2">
            <FormField label="Approval" error={errors.approvalPolicy?.message} required>
              <Select {...register('approvalPolicy')}>
                {APPROVAL_OPTIONS.map((o) => (
                  <option key={o.value} value={o.value}>
                    {o.label}
                  </option>
                ))}
              </Select>
            </FormField>
            <FormField label="Capacity" description="Most attendees in one booking." error={errors.capacity?.message} required>
              <Input type="number" inputMode="numeric" min={1} {...register('capacity')} />
            </FormField>
          </div>

          <fieldset className="grid gap-4 rounded-md border border-[var(--color-border)] p-4 sm:grid-cols-2">
            <legend className="px-1 text-sm font-medium text-[var(--color-text-primary)]">Daily hours (IST)</legend>
            <FormField
              label="Opens"
              error={errors.openTime?.message}
              required
            >
              <Input type="time" step={60} {...register('openTime')} />
            </FormField>
            <FormField
              label="Closes"
              description={'Use 24:00 for midnight.'}
              error={errors.closeTime?.message}
              required
            >
              <Input type="time" step={60} {...register('closeTime')} />
            </FormField>
          </fieldset>

          <div className="grid gap-4 sm:grid-cols-2">
            <FormField
              label="Advance booking (days)"
              description="How far ahead a booking may start. 0 means same day only."
              error={errors.maxAdvanceDays?.message}
              required
            >
              <Input type="number" inputMode="numeric" min={0} max={365} {...register('maxAdvanceDays')} />
            </FormField>
            <FormField
              label="Slot length (minutes)"
              description="Start times and durations align to this."
              error={errors.slotMinutes?.message}
              required
            >
              <Input type="number" inputMode="numeric" min={5} {...register('slotMinutes')} />
            </FormField>
            <FormField
              label="Shortest booking (minutes)"
              error={errors.minDurationMinutes?.message}
              required
            >
              <Input type="number" inputMode="numeric" min={1} {...register('minDurationMinutes')} />
            </FormField>
            <FormField
              label="Longest booking (minutes)"
              error={errors.maxDurationMinutes?.message}
              required
            >
              <Input type="number" inputMode="numeric" min={1} {...register('maxDurationMinutes')} />
            </FormField>
          </div>

          <DialogFooter>
            <Button variant="secondary" onClick={() => onOpenChange(false)} disabled={save.isPending}>
              Cancel
            </Button>
            <Button type="submit" isLoading={save.isPending}>
              {isEdit ? 'Save changes' : 'Add facility'}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
