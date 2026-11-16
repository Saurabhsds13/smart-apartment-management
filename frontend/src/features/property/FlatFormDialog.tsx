import { useEffect } from 'react';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { Alert, Button, Dialog, DialogContent, DialogFooter, FormField, Input, useToast } from '@/components/ui';
import { describeApiError, serverFieldErrors, zodResolver } from '@/lib';
import { type Flat, useSaveFlat } from './api';

/**
 * Mirrors the server FlatRequest rules (Req 4.3): identifier 1–50 chars; optional
 * integer floor in -5..300; optional area > 0 with up to 8 integer and 2 decimal digits.
 */
export const flatSchema = z.object({
  identifier: z.string().trim().min(1, 'Enter a flat number.').max(50, 'Use 50 characters or fewer.'),
  floor: z
    .string()
    .trim()
    .refine((v) => v === '' || (/^-?\d+$/.test(v) && Number(v) >= -5 && Number(v) <= 300), 'Enter a floor between -5 and 300.'),
  areaSqFt: z
    .string()
    .trim()
    .refine((v) => v === '' || (/^\d{1,8}(\.\d{1,2})?$/.test(v) && Number(v) > 0), 'Enter an area greater than 0, up to 2 decimals.'),
});
type FormValues = z.infer<typeof flatSchema>;

export function FlatFormDialog({
  open,
  onOpenChange,
  buildingId,
  buildingName,
  flat,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  buildingId: string;
  buildingName: string;
  flat?: Flat;
}): JSX.Element {
  const { toast } = useToast();
  const save = useSaveFlat(buildingId);
  const {
    register,
    handleSubmit,
    reset,
    setError,
    formState: { errors },
  } = useForm<FormValues>({
    resolver: zodResolver(flatSchema),
    defaultValues: { identifier: '', floor: '', areaSqFt: '' },
  });

  useEffect(() => {
    if (open) {
      reset({
        identifier: flat?.identifier ?? '',
        floor: flat?.floor != null ? String(flat.floor) : '',
        areaSqFt: flat?.areaSqFt != null ? String(flat.areaSqFt) : '',
      });
      save.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, flat]);

  const onSubmit = handleSubmit(async (values) => {
    try {
      await save.mutateAsync({
        ...(flat ? { id: flat.id } : {}),
        input: {
          identifier: values.identifier,
          floor: values.floor === '' ? null : Number(values.floor),
          areaSqFt: values.areaSqFt === '' ? null : Number(values.areaSqFt),
        },
      });
      toast({ tone: 'success', description: flat ? 'Flat updated.' : `Flat added to ${buildingName}.` });
      onOpenChange(false);
    } catch (error) {
      const fields = serverFieldErrors(error);
      (['identifier', 'floor', 'areaSqFt'] as const).forEach((f) => {
        if (fields[f]) setError(f, { message: fields[f] });
      });
    }
  });

  const otherError = save.isError && Object.keys(serverFieldErrors(save.error)).length === 0;

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent title={flat ? 'Edit flat' : `Add a flat to ${buildingName}`}>
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
          {otherError && <Alert tone="danger">{describeApiError(save.error)}</Alert>}
          <FormField label="Flat number" error={errors.identifier?.message} required>
            <Input autoFocus placeholder="e.g. A-101" {...register('identifier')} />
          </FormField>
          <div className="grid gap-4 sm:grid-cols-2">
            <FormField label="Floor" description="Optional." error={errors.floor?.message}>
              <Input inputMode="numeric" {...register('floor')} />
            </FormField>
            <FormField label="Area (sq ft)" description="Optional; used for area-based charges." error={errors.areaSqFt?.message}>
              <Input inputMode="decimal" {...register('areaSqFt')} />
            </FormField>
          </div>
          <DialogFooter>
            <Button variant="secondary" onClick={() => onOpenChange(false)} disabled={save.isPending}>
              Cancel
            </Button>
            <Button type="submit" isLoading={save.isPending}>
              {flat ? 'Save changes' : 'Add flat'}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
