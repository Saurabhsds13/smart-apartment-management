import { useEffect, useState } from 'react';
import { useForm } from 'react-hook-form';
import {
  Alert,
  Button,
  Dialog,
  DialogContent,
  DialogFooter,
  FormField,
  Input,
  Select,
  useToast,
} from '@/components/ui';
import { ApiError, describeApiError, formatDateTimeIst, serverFieldErrors, zodResolver } from '@/lib';
import { BuildingField, FlatField } from '@/features/announcements/PublishAnnouncementDialog';
import {
  type Facility,
  APPROVAL_POLICY_LABELS,
  dailyHoursText,
  useAvailability,
  useRequestBooking,
} from './api';
import { type BookingFormValues, EMPTY_BOOKING, bookingSchema } from './schemas';
import { addMinutesToTime, istDateTimeToIso, istEndDateTimeToIso } from './ist';

/** Duration options the facility allows: every slot multiple from min to max duration. */
function durationOptions(f: Facility): ReadonlyArray<{ value: number; label: string }> {
  const { slotMinutes, minDurationMinutes, maxDurationMinutes } = f.bookableWindow;
  const out: Array<{ value: number; label: string }> = [];
  for (let d = minDurationMinutes; d <= maxDurationMinutes; d += slotMinutes) {
    out.push({ value: d, label: durationLabel(d) });
  }
  return out;
}

function durationLabel(minutes: number): string {
  if (minutes < 60) return `${minutes} min`;
  const h = Math.floor(minutes / 60);
  const m = minutes % 60;
  const hours = `${h} hr${h === 1 ? '' : 's'}`;
  return m === 0 ? hours : `${hours} ${m} min`;
}

/**
 * Request a booking for a facility (Req 12.2, 12.6). The resident picks a flat (building + flat
 * selects; there is no "my flats" endpoint, so the server validates the association), an IST
 * date, a start time, and a duration in slot multiples. Local IST date+time is converted to an
 * ISO offset string with +05:30 (business zone, no DST) — never the browser's local zone. The
 * server is authoritative; its field errors are mapped back and a 409 overlap is shown inline.
 */
export function RequestBookingDialog({
  open,
  onOpenChange,
  facility,
  onBooked,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  facility: Facility;
  onBooked?: () => void;
}): JSX.Element {
  const { toast } = useToast();
  const request = useRequestBooking();
  const [fieldErrorShown, setFieldErrorShown] = useState(false);
  const [overlap, setOverlap] = useState(false);
  const {
    register,
    handleSubmit,
    reset,
    setError,
    setValue,
    watch,
    formState: { errors },
  } = useForm<BookingFormValues>({ resolver: zodResolver(bookingSchema), defaultValues: EMPTY_BOOKING });

  const buildingId = watch('buildingId');
  const date = watch('date');
  const w = facility.bookableWindow;
  const durations = durationOptions(facility);

  useEffect(() => {
    if (open) {
      reset({ ...EMPTY_BOOKING, durationMinutes: String(w.minDurationMinutes) });
      request.reset();
      setFieldErrorShown(false);
      setOverlap(false);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, facility.id]);

  // A flat belongs to one building: changing the building clears the flat choice.
  useEffect(() => {
    setValue('flatId', '');
  }, [buildingId, setValue]);

  const availability = useAvailability(facility.id, date, open && /^\d{4}-\d{2}-\d{2}$/.test(date));

  const onSubmit = handleSubmit(async (values) => {
    setFieldErrorShown(false);
    setOverlap(false);
    const startAt = istDateTimeToIso(values.date, values.startTime);
    const endTime = addMinutesToTime(values.startTime, Number(values.durationMinutes));
    const endAt = endTime ? istEndDateTimeToIso(values.date, endTime) : null;
    if (!startAt) {
      setError('startTime', { message: 'Choose a valid start time.' });
      setFieldErrorShown(true);
      return;
    }
    if (!endAt) {
      // The chosen duration would run past midnight; the window forbids overnight bookings.
      setError('durationMinutes', { message: 'This duration runs past midnight. Choose a shorter one.' });
      setFieldErrorShown(true);
      return;
    }
    try {
      const booking = await request.mutateAsync({
        facilityId: facility.id,
        flatId: values.flatId,
        startAt,
        endAt,
        attendees: Number(values.attendees),
      });
      toast({
        tone: 'success',
        description:
          booking.status === 'CONFIRMED'
            ? 'Booking confirmed.'
            : 'Booking requested. It is pending staff approval.',
      });
      onOpenChange(false);
      onBooked?.();
    } catch (error) {
      if (error instanceof ApiError && error.status === 409) {
        setOverlap(true);
        void availability.refetch();
        return;
      }
      const fields = serverFieldErrors(error);
      let shown = false;
      // The server reports time violations on startAt/endAt; show the first on the matching control.
      if (fields.startAt) {
        setError('startTime', { message: fields.startAt });
        shown = true;
      }
      if (fields.endAt) {
        setError('durationMinutes', { message: fields.endAt });
        shown = true;
      }
      if (fields.flatId) {
        setError('flatId', { message: fields.flatId });
        shown = true;
      }
      if (fields.attendees) {
        setError('attendees', { message: fields.attendees });
        shown = true;
      }
      setFieldErrorShown(shown);
    }
  });

  const otherError = request.isError && !overlap && !fieldErrorShown;
  const closeLabel = w.closeTime === '00:00' || w.closeTime === '24:00' ? '24:00' : w.closeTime;

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        title={`Book ${facility.name}`}
        description={`${APPROVAL_POLICY_LABELS[facility.approvalPolicy]} · up to ${facility.capacity} attendees · ${dailyHoursText(w)}`}
        className="max-h-[calc(100vh-2rem)] w-[min(44rem,calc(100vw-2rem))] overflow-y-auto"
      >
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
          {overlap && (
            <Alert tone="danger">
              That time overlaps an existing booking. Pick another slot — the taken times below have been refreshed.
            </Alert>
          )}
          {otherError && <Alert tone="danger">{describeApiError(request.error)}</Alert>}

          <p className="rounded-md bg-[var(--color-surface-sunken)] px-3 py-2 text-sm text-[var(--color-text-secondary)]">
            Open {w.openTime}&ndash;{closeLabel} IST. Bookings run {w.minDurationMinutes}&ndash;{w.maxDurationMinutes} minutes in{' '}
            {w.slotMinutes}-minute slots, up to {w.maxAdvanceDays} day{w.maxAdvanceDays === 1 ? '' : 's'} ahead.
          </p>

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

          <div className="grid gap-4 sm:grid-cols-3">
            <FormField label="Date (IST)" error={errors.date?.message} required>
              <Input type="date" {...register('date')} />
            </FormField>
            <FormField label="Start time (IST)" error={errors.startTime?.message} required>
              <Input type="time" step={w.slotMinutes * 60} {...register('startTime')} />
            </FormField>
            <FormField label="Duration" error={errors.durationMinutes?.message} required>
              <Select {...register('durationMinutes')}>
                {durations.map((d) => (
                  <option key={d.value} value={d.value}>
                    {d.label}
                  </option>
                ))}
              </Select>
            </FormField>
          </div>

          <FormField label="Attendees" error={errors.attendees?.message} required>
            <Input type="number" inputMode="numeric" min={1} max={facility.capacity} {...register('attendees')} />
          </FormField>

          <AvailabilityList
            date={date}
            isLoading={availability.isLoading}
            isError={availability.isError}
            taken={availability.data}
          />

          <DialogFooter>
            <Button variant="secondary" onClick={() => onOpenChange(false)} disabled={request.isPending}>
              Cancel
            </Button>
            <Button type="submit" isLoading={request.isPending}>
              Request booking
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}

/** An accessible list of the taken windows for the chosen date, so users avoid clashes. */
function AvailabilityList({
  date,
  isLoading,
  isError,
  taken,
}: {
  date: string;
  isLoading: boolean;
  isError: boolean;
  taken: ReadonlyArray<{ startAt: string; endAt: string; pending: boolean }> | undefined;
}): JSX.Element | null {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(date)) {
    return null;
  }
  const timeOnly = { intl: { hour: 'numeric', minute: '2-digit' } as Intl.DateTimeFormatOptions };
  return (
    <section aria-labelledby="availability-heading" className="rounded-md border border-[var(--color-border)] p-3">
      <h3 id="availability-heading" className="text-sm font-semibold text-[var(--color-text-primary)]">
        Already booked on this date
      </h3>
      {isLoading ? (
        <p className="mt-1 text-sm text-[var(--color-text-secondary)]">Loading taken times&hellip;</p>
      ) : isError ? (
        <p className="mt-1 text-sm text-[var(--color-danger-700)]">We could not load taken times. You can still request; the server will check for clashes.</p>
      ) : !taken || taken.length === 0 ? (
        <p className="mt-1 text-sm text-[var(--color-text-secondary)]">Nothing booked yet on this date.</p>
      ) : (
        <ul aria-label="Taken times on the chosen date" className="mt-2 flex flex-col gap-1 text-sm text-[var(--color-text-primary)]">
          {taken.map((t) => (
            <li key={`${t.startAt}-${t.endAt}`}>
              <time dateTime={t.startAt}>{formatDateTimeIst(t.startAt, timeOnly)}</time>
              {' \u2013 '}
              <time dateTime={t.endAt}>{formatDateTimeIst(t.endAt, timeOnly)}</time>
              {t.pending ? ' (pending approval)' : ''}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
