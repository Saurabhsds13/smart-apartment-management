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
  Textarea,
  useToast,
} from '@/components/ui';
import { ApiError, describeApiError, formatMoney, serverFieldErrors, zodResolver } from '@/lib';
import { BuildingField, FlatField } from '@/features/announcements/PublishAnnouncementDialog';
import {
  PAYMENT_METHODS,
  PAYMENT_METHOD_LABELS,
  todayIst,
  useRecordPayment,
  type Receipt,
} from './api';
import { EMPTY_PAYMENT, NOTES_MAX, paymentSchema, toPaymentRequest, type PaymentFormValues } from './schemas';

const FIELD_KEYS = ['flatId', 'externalReference', 'amount', 'receivedOn', 'method', 'notes'] as const;

/**
 * Record a manual payment and show its receipt (task 25.7; Req 9.1, 19.4). The user picks the
 * paying flat (building + flat selects), enters a required external reference, an amount (a
 * decimal string, positive, at most two decimals), a non-future received date (today IST by
 * default), a method, and optional notes. invoiceIds is left empty so the server allocates
 * oldest-first and credits any excess (Req 9.5, BR4). This is bookkeeping only: nothing here
 * claims a payment was verified by a bank or gateway (Req 9.4, BR7). The server is authoritative;
 * its field errors are mapped back, and a 409 duplicate reference is shown inline (Req 9.9, BR3).
 */
export function RecordPaymentDialog({
  open,
  onOpenChange,
  onRecorded,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onRecorded?: (receipt: Receipt) => void;
}): JSX.Element {
  const { toast } = useToast();
  const record = useRecordPayment();
  const [fieldErrorShown, setFieldErrorShown] = useState(false);
  const {
    register,
    handleSubmit,
    reset,
    setError,
    setValue,
    watch,
    formState: { errors },
  } = useForm<PaymentFormValues>({ resolver: zodResolver(paymentSchema), defaultValues: EMPTY_PAYMENT });

  const buildingId = watch('buildingId');
  const notesLength = (watch('notes') ?? '').length;

  useEffect(() => {
    if (open) {
      reset({ ...EMPTY_PAYMENT, receivedOn: todayIst() });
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
      const receipt = await record.mutateAsync(toPaymentRequest(values));
      toast({
        tone: 'success',
        description: `Payment recorded. Receipt ${receipt.externalReference} for ${formatMoney(receipt.amount)}.`,
      });
      onOpenChange(false);
      onRecorded?.(receipt);
    } catch (error) {
      if (error instanceof ApiError && error.status === 409) {
        // Duplicate external reference (Req 9.9, BR3): show it on the reference field.
        setError('externalReference', {
          message: error.problem?.detail ?? 'A payment with this reference has already been recorded.',
        });
        setFieldErrorShown(true);
        return;
      }
      const fields = serverFieldErrors(error);
      let shown = false;
      for (const [field, message] of Object.entries(fields)) {
        // The server reports invoice-targeting problems on invoiceIds; surface them on the flat.
        const key = field === 'invoiceIds' ? 'flatId' : field;
        if ((FIELD_KEYS as readonly string[]).includes(key)) {
          setError(key as (typeof FIELD_KEYS)[number], { message });
          shown = true;
        }
      }
      setFieldErrorShown(shown);
    }
  });

  const otherError = record.isError && !fieldErrorShown;

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        title="Record a payment"
        description="Enter a payment received outside the app. This is a manual record; it does not collect money or verify it with a bank."
        className="max-h-[calc(100vh-2rem)] w-[min(40rem,calc(100vw-2rem))] overflow-y-auto"
      >
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
          {otherError && <Alert tone="danger">{describeApiError(record.error)}</Alert>}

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

          <FormField
            label="Payment reference"
            error={errors.externalReference?.message}
            description="The cheque number, UPI id, or bank reference. Must be unique."
            required
          >
            <Input autoComplete="off" maxLength={100} {...register('externalReference')} />
          </FormField>

          <div className="grid gap-4 sm:grid-cols-2">
            <FormField label={'Amount (\u20B9)'} error={errors.amount?.message} required>
              <Input inputMode="decimal" placeholder="1500.00" {...register('amount')} />
            </FormField>
            <FormField label="Date received (IST)" error={errors.receivedOn?.message} required>
              <Input type="date" max={todayIst()} {...register('receivedOn')} />
            </FormField>
          </div>

          <FormField label="Method" error={errors.method?.message} required>
            <Select {...register('method')}>
              {PAYMENT_METHODS.map((m) => (
                <option key={m} value={m}>
                  {PAYMENT_METHOD_LABELS[m]}
                </option>
              ))}
            </Select>
          </FormField>

          <FormField
            label="Notes"
            error={errors.notes?.message}
            description={`Optional. ${notesLength}/${NOTES_MAX} characters.`}
          >
            <Textarea rows={3} maxLength={NOTES_MAX} {...register('notes')} />
          </FormField>

          <DialogFooter>
            <Button variant="secondary" onClick={() => onOpenChange(false)} disabled={record.isPending}>
              Cancel
            </Button>
            <Button type="submit" isLoading={record.isPending}>
              Record payment
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
