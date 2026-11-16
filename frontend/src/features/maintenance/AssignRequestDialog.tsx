import { useEffect, useState } from 'react';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { Alert, Button, Dialog, DialogContent, DialogFooter, FormField, Input, useToast } from '@/components/ui';
import { ApiError, describeApiError, serverFieldErrors, zodResolver } from '@/lib';
import { type MaintenanceRequest, useAssignMaintenanceRequest } from './api';

/**
 * There is no staff directory endpoint yet, so the manager enters the staff member's
 * user id. The server checks they are active maintenance staff of the society (Req 7.3, 7.4).
 */
export const assignSchema = z.object({
  assigneeUserId: z
    .string()
    .trim()
    .min(1, "Enter the staff member's user ID.")
    .uuid('Enter a valid user ID, like 3f2b8c1e-9a4d-4e57-b6a1-0c2d3e4f5a6b.'),
});
export type AssignFormValues = z.infer<typeof assignSchema>;

/** A user-facing message for an assign failure that is not about the field. */
export function describeAssignError(error: unknown): string {
  if (error instanceof ApiError && error.status === 403) {
    return 'That person is not a member of your society, or you cannot assign requests.';
  }
  if (error instanceof ApiError && error.status === 409) {
    return error.problem?.detail ?? 'This request can no longer be assigned. Reload and try again.';
  }
  return describeApiError(error);
}

export function AssignRequestDialog({
  open,
  onOpenChange,
  request,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  request: MaintenanceRequest;
}): JSX.Element {
  const { toast } = useToast();
  const assign = useAssignMaintenanceRequest(request.id);
  const [fieldErrorShown, setFieldErrorShown] = useState(false);
  const reassign = request.assigneeUserId !== null;
  const {
    register,
    handleSubmit,
    reset,
    setError,
    formState: { errors },
  } = useForm<AssignFormValues>({ resolver: zodResolver(assignSchema), defaultValues: { assigneeUserId: '' } });

  useEffect(() => {
    if (open) {
      reset({ assigneeUserId: '' });
      assign.reset();
      setFieldErrorShown(false);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const onSubmit = handleSubmit(async ({ assigneeUserId }) => {
    setFieldErrorShown(false);
    try {
      const updated = await assign.mutateAsync(assigneeUserId);
      toast({
        tone: 'success',
        description: updated.assigneeName ? `Assigned to ${updated.assigneeName}.` : 'Request assigned.',
      });
      onOpenChange(false);
    } catch (error) {
      const fields = serverFieldErrors(error);
      if (fields.assigneeUserId) {
        setError('assigneeUserId', { message: fields.assigneeUserId });
        setFieldErrorShown(true);
      }
    }
  });

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        title={reassign ? 'Reassign request' : 'Assign request'}
        description={
          reassign && request.assigneeName
            ? `Currently assigned to ${request.assigneeName}. The new assignee gets the request in their list.`
            : 'Choose the maintenance staff member who will work on this request.'
        }
      >
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
          {assign.isError && !fieldErrorShown && <Alert tone="danger">{describeAssignError(assign.error)}</Alert>}
          <FormField
            label="Staff member's user ID"
            description="Ask your society administrator for the ID of the maintenance staff member."
            error={errors.assigneeUserId?.message}
            required
          >
            <Input autoFocus autoComplete="off" spellCheck={false} {...register('assigneeUserId')} />
          </FormField>
          <DialogFooter>
            <Button variant="secondary" onClick={() => onOpenChange(false)} disabled={assign.isPending}>
              Cancel
            </Button>
            <Button type="submit" isLoading={assign.isPending}>
              {reassign ? 'Reassign' : 'Assign'}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
