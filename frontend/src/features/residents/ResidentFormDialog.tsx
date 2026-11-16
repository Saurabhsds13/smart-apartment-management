import { useEffect } from 'react';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { Alert, Button, Dialog, DialogContent, DialogFooter, FormField, Input, Select, useToast } from '@/components/ui';
import { describeApiError, serverFieldErrors, zodResolver } from '@/lib';
import { RELATION_LABELS, type Resident, type ResidentRelation, residentName, useAddResident } from './api';

const RELATIONS = ['OWNER', 'TENANT', 'FAMILY'] as const;

/**
 * Mirrors the server ResidentRequest rules (Req 5.1-5.3): a member's user id (UUID),
 * a relation, and for family members the active owner/tenant association they belong to.
 * The server stays authoritative (membership, active-tenant, authorization checks).
 */
export const residentSchema = z
  .object({
    userId: z.string().trim().min(1, "Enter the person's user ID.").uuid('Enter a valid user ID (a UUID).'),
    relation: z.enum(RELATIONS, { errorMap: () => ({ message: 'Choose owner, tenant, or family member.' }) }),
    parentAssociationId: z.string(),
  })
  .superRefine((v, ctx) => {
    if (v.relation === 'FAMILY' && !v.parentAssociationId) {
      ctx.addIssue({
        code: z.ZodIssueCode.custom,
        path: ['parentAssociationId'],
        message: 'Choose the owner or tenant this family member belongs to.',
      });
    }
  });
type FormValues = z.infer<typeof residentSchema>;

const FIELDS = ['userId', 'relation', 'parentAssociationId'] as const;

export function ResidentFormDialog({
  open,
  onOpenChange,
  flatId,
  flatLabel,
  relations,
  households,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  flatId: string;
  flatLabel: string;
  /** Relations the actor may add (UX only; the server authorizes). */
  relations: ReadonlyArray<ResidentRelation>;
  /** Active owner/tenant associations a family member may belong to. */
  households: ReadonlyArray<Resident>;
}): JSX.Element {
  const { toast } = useToast();
  const add = useAddResident(flatId);
  const defaultRelation = relations[0] ?? 'FAMILY';
  const defaultParent = households.length === 1 ? (households[0]?.id ?? '') : '';
  const {
    register,
    handleSubmit,
    reset,
    setError,
    watch,
    formState: { errors },
  } = useForm<FormValues>({
    resolver: zodResolver(residentSchema),
    defaultValues: { userId: '', relation: defaultRelation, parentAssociationId: defaultParent },
  });
  const relation = watch('relation');

  useEffect(() => {
    if (open) {
      reset({ userId: '', relation: defaultRelation, parentAssociationId: defaultParent });
      add.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const onSubmit = handleSubmit(async (values) => {
    try {
      const created = await add.mutateAsync({
        userId: values.userId,
        relation: values.relation,
        parentAssociationId: values.relation === 'FAMILY' ? values.parentAssociationId : null,
      });
      toast({ tone: 'success', description: `${residentName(created)} added to ${flatLabel}.` });
      onOpenChange(false);
    } catch (error) {
      const fields = serverFieldErrors(error);
      FIELDS.forEach((f) => {
        if (fields[f]) setError(f, { message: fields[f] });
      });
    }
  });

  const otherError =
    add.isError && !FIELDS.some((f) => Boolean(serverFieldErrors(add.error)[f]));

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        title={`Add a resident to ${flatLabel}`}
        description={
          relations.length === 1 && relations[0] === 'FAMILY'
            ? 'Add a family member to your household.'
            : 'Add an owner, tenant, or family member to this flat.'
        }
      >
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
          {otherError && <Alert tone="danger">{describeApiError(add.error)}</Alert>}
          <FormField
            label="User ID"
            description="The person's Societix user ID. They must already be a member of this society."
            error={errors.userId?.message}
            required
          >
            <Input autoFocus autoComplete="off" spellCheck={false} {...register('userId')} />
          </FormField>
          <FormField label="Relation" error={errors.relation?.message} required>
            <Select {...register('relation')}>
              {relations.map((r) => (
                <option key={r} value={r}>
                  {RELATION_LABELS[r]}
                </option>
              ))}
            </Select>
          </FormField>
          {relation === 'FAMILY' && (
            <FormField
              label="Belongs to household"
              {...(households.length === 0 ? { description: 'This flat has no active owner or tenant yet.' } : {})}
              error={errors.parentAssociationId?.message}
              required
            >
              <Select {...register('parentAssociationId')}>
                <option value="">Choose an owner or tenant</option>
                {households.map((h) => (
                  <option key={h.id} value={h.id}>
                    {`${residentName(h)} (${RELATION_LABELS[h.relation]})`}
                  </option>
                ))}
              </Select>
            </FormField>
          )}
          <DialogFooter>
            <Button variant="secondary" onClick={() => onOpenChange(false)} disabled={add.isPending}>
              Cancel
            </Button>
            <Button type="submit" isLoading={add.isPending}>
              Add resident
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
