import { useEffect } from 'react';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { Alert, Button, Dialog, DialogContent, DialogFooter, FormField, Input, useToast } from '@/components/ui';
import { describeApiError, serverFieldErrors, zodResolver } from '@/lib';
import { type Building, useSaveBuilding } from './api';

/** Mirrors the server rules (Req 4.2): name 1–100 chars, optional wing up to 50. */
export const buildingSchema = z.object({
  name: z.string().trim().min(1, 'Enter a building name.').max(100, 'Use 100 characters or fewer.'),
  wing: z.string().trim().max(50, 'Use 50 characters or fewer.'),
});
type FormValues = z.infer<typeof buildingSchema>;

export function BuildingFormDialog({
  open,
  onOpenChange,
  building,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  building?: Building;
}): JSX.Element {
  const { toast } = useToast();
  const save = useSaveBuilding();
  const {
    register,
    handleSubmit,
    reset,
    setError,
    formState: { errors },
  } = useForm<FormValues>({ resolver: zodResolver(buildingSchema), defaultValues: { name: '', wing: '' } });

  useEffect(() => {
    if (open) {
      reset({ name: building?.name ?? '', wing: building?.wing ?? '' });
      save.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, building]);

  const onSubmit = handleSubmit(async (values) => {
    try {
      await save.mutateAsync({
        ...(building ? { id: building.id } : {}),
        input: { name: values.name, wing: values.wing || null },
      });
      toast({ tone: 'success', description: building ? 'Building updated.' : 'Building added.' });
      onOpenChange(false);
    } catch (error) {
      const fields = serverFieldErrors(error);
      if (fields.name) setError('name', { message: fields.name });
      if (fields.wing) setError('wing', { message: fields.wing });
    }
  });

  const otherError = save.isError && Object.keys(serverFieldErrors(save.error)).length === 0;

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        title={building ? 'Edit building' : 'Add a building'}
        description="A building is a wing, block, or tower in your society."
      >
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
          {otherError && <Alert tone="danger">{describeApiError(save.error)}</Alert>}
          <FormField label="Building name" error={errors.name?.message} required>
            <Input autoFocus placeholder="e.g. Tower A" {...register('name')} />
          </FormField>
          <FormField label="Wing" description="Optional, e.g. North or Phase 2." error={errors.wing?.message}>
            <Input {...register('wing')} />
          </FormField>
          <DialogFooter>
            <Button variant="secondary" onClick={() => onOpenChange(false)} disabled={save.isPending}>
              Cancel
            </Button>
            <Button type="submit" isLoading={save.isPending}>
              {building ? 'Save changes' : 'Add building'}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
