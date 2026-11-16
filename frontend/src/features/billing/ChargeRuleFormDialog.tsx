import { useEffect } from 'react';
import { useForm, type FieldErrors, type UseFormRegister, type UseFormSetError } from 'react-hook-form';
import { Alert, Button, Dialog, DialogContent, DialogFooter, FormField, Input, useToast } from '@/components/ui';
import { ApiError, describeApiError, serverFieldErrors, zodResolver } from '@/lib';
import { type ChargeRule, toVersionRequest, useAddChargeRuleVersion, useCreateChargeRule } from './api';
import {
  EMPTY_VERSION,
  createRuleSchema,
  versionSchema,
  type CreateRuleFormValues,
  type VersionFormValues,
} from './schemas';
import { VersionFields } from './VersionFields';

const FIELD_KEYS = [
  'name',
  'computationType',
  'amount',
  'effectiveFrom',
  'discountType',
  'discountValue',
  'adjustmentAmount',
  'adjustmentReason',
] as const;

/** Applies server field errors (strip any "version." prefix) and reports whether any was shown. */
function applyFieldErrors(error: unknown, setError: UseFormSetError<CreateRuleFormValues>): boolean {
  const fields = serverFieldErrors(error);
  let shown = false;
  for (const [field, message] of Object.entries(fields)) {
    const key = field.replace(/^version\./, '') as (typeof FIELD_KEYS)[number];
    if ((FIELD_KEYS as readonly string[]).includes(key)) {
      setError(key, { message });
      shown = true;
    }
  }
  return shown;
}

/** Create a charge rule together with its first version (Req 8.1). */
export function ChargeRuleFormDialog({
  open,
  onOpenChange,
  onCreated,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onCreated?: (rule: ChargeRule) => void;
}): JSX.Element {
  const { toast } = useToast();
  const create = useCreateChargeRule();
  const {
    register,
    handleSubmit,
    reset,
    setError,
    watch,
    formState: { errors },
  } = useForm<CreateRuleFormValues>({
    resolver: zodResolver(createRuleSchema),
    defaultValues: { name: '', ...EMPTY_VERSION },
  });

  useEffect(() => {
    if (open) {
      reset({ name: '', ...EMPTY_VERSION });
      create.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const onSubmit = handleSubmit(async (values) => {
    const { name, ...version } = values;
    try {
      const created = await create.mutateAsync({ name, version: toVersionRequest(version) });
      toast({ tone: 'success', description: `Charge rule "${created.name}" created.` });
      onOpenChange(false);
      onCreated?.(created);
    } catch (error) {
      applyFieldErrors(error, setError);
    }
  });

  const showAlert = create.isError && Object.keys(serverFieldErrors(create.error)).length === 0;

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        title="Create a charge rule"
        description="A rule holds dated versions. Changing the amount later adds a new version; earlier ones are kept."
        className="max-h-[calc(100vh-2rem)] w-[min(40rem,calc(100vw-2rem))] overflow-y-auto"
      >
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
          {showAlert && <Alert tone="danger">{describeApiError(create.error)}</Alert>}
          <FormField label="Rule name" error={errors.name?.message} required>
            <Input autoFocus placeholder="e.g. Monthly maintenance" {...register('name')} />
          </FormField>
          <VersionFields
            register={register as unknown as UseFormRegister<VersionFormValues>}
            errors={errors as unknown as FieldErrors<VersionFormValues>}
            computationType={watch('computationType')}
            hasDiscount={watch('discountType') !== ''}
            hasAdjustment={(watch('adjustmentAmount') ?? '').trim() !== ''}
            reasonLength={(watch('adjustmentReason') ?? '').length}
          />
          <DialogFooter>
            <Button variant="secondary" onClick={() => onOpenChange(false)} disabled={create.isPending}>
              Cancel
            </Button>
            <Button type="submit" isLoading={create.isPending}>
              Create rule
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}

/** Append a new dated version to a rule (Req 8.4); earlier versions are never edited. */
export function AddVersionDialog({
  open,
  onOpenChange,
  rule,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  rule: ChargeRule;
}): JSX.Element {
  const { toast } = useToast();
  const add = useAddChargeRuleVersion(rule.id);
  const {
    register,
    handleSubmit,
    reset,
    setError,
    watch,
    formState: { errors },
  } = useForm<VersionFormValues>({ resolver: zodResolver(versionSchema), defaultValues: EMPTY_VERSION });

  useEffect(() => {
    if (open) {
      const latest = rule.versions[rule.versions.length - 1];
      reset({ ...EMPTY_VERSION, ...(latest ? { computationType: latest.computationType } : {}) });
      add.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const onSubmit = handleSubmit(async (values) => {
    try {
      await add.mutateAsync(toVersionRequest(values));
      toast({ tone: 'success', description: 'New version added. Earlier versions are kept.' });
      onOpenChange(false);
    } catch (error) {
      const fields = serverFieldErrors(error);
      for (const [field, message] of Object.entries(fields)) {
        const key = field.replace(/^version\./, '') as (typeof FIELD_KEYS)[number];
        if (key !== 'name' && (FIELD_KEYS as readonly string[]).includes(key)) {
          setError(key as keyof VersionFormValues, { message });
        }
      }
    }
  });

  const duplicate = add.error instanceof ApiError && add.error.status === 409;
  const showAlert = add.isError && (duplicate || Object.keys(serverFieldErrors(add.error)).length === 0);

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        title={`Add a version to ${rule.name}`}
        description="The new version applies from its effective date. Each date can have only one version."
        className="max-h-[calc(100vh-2rem)] w-[min(40rem,calc(100vw-2rem))] overflow-y-auto"
      >
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
          {showAlert && <Alert tone="danger">{describeApiError(add.error)}</Alert>}
          <VersionFields
            register={register}
            errors={errors}
            computationType={watch('computationType')}
            hasDiscount={watch('discountType') !== ''}
            hasAdjustment={(watch('adjustmentAmount') ?? '').trim() !== ''}
            reasonLength={(watch('adjustmentReason') ?? '').length}
          />
          <DialogFooter>
            <Button variant="secondary" onClick={() => onOpenChange(false)} disabled={add.isPending}>
              Cancel
            </Button>
            <Button type="submit" isLoading={add.isPending}>
              Add version
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
