import { useEffect, useState } from 'react';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { Alert, Button, Dialog, DialogContent, DialogFooter, FormField, Select, Textarea, useToast } from '@/components/ui';
import { cn, describeApiError, serverFieldErrors, zodResolver } from '@/lib';
import { FileUpload } from '@/components/FileUpload';
import type { UploadedFile } from '@/features/files/api';
import { BuildingField, FlatField } from '@/features/announcements/PublishAnnouncementDialog';
import {
  MAX_ATTACHMENTS,
  type MaintenanceRequest,
  type MaintenanceRequestInput,
  addMaintenanceAttachment,
  useRaiseMaintenanceRequest,
} from './api';

export const DESCRIPTION_MAX = 2000;

const LOCATIONS = ['FLAT', 'COMMON_AREA'] as const;
export type MaintenanceLocation = (typeof LOCATIONS)[number];

const LOCATION_OPTIONS: ReadonlyArray<{ value: MaintenanceLocation; label: string; hint: string }> = [
  { value: 'FLAT', label: 'A flat', hint: 'Something inside a flat. Residents can choose a flat they live in.' },
  { value: 'COMMON_AREA', label: 'Common area', hint: 'Lifts, corridors, parking, the garden, and other shared spaces.' },
];

/**
 * Mirrors the server submit rules (Req 7.1, 7.2): a trimmed description of 1-2,000
 * characters, and either a flat or a common area. The server stays authoritative and
 * checks the requester is associated with the flat.
 */
export const raiseRequestSchema = z
  .object({
    description: z
      .string()
      .trim()
      .min(1, 'Describe the issue.')
      .max(DESCRIPTION_MAX, 'Use 2,000 characters or fewer.'),
    location: z.enum(LOCATIONS, { errorMap: () => ({ message: 'Choose your flat or a common area.' }) }),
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
export type RaiseRequestFormValues = z.infer<typeof raiseRequestSchema>;

/** Maps validated form values to the POST body: a flat id, or common area with no flat. */
export function toMaintenanceRequestInput(v: RaiseRequestFormValues): MaintenanceRequestInput {
  return v.location === 'COMMON_AREA'
    ? { flatId: null, commonArea: true, description: v.description }
    : { flatId: v.flatId, commonArea: false, description: v.description };
}

const EMPTY: RaiseRequestFormValues = { description: '', location: 'FLAT', buildingId: '', flatId: '' };

function counter(length: number): string {
  return `${length.toLocaleString('en-IN')} of ${DESCRIPTION_MAX.toLocaleString('en-IN')} characters`;
}

export function RaiseRequestDialog({
  open,
  onOpenChange,
  onRaised,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onRaised?: (created: MaintenanceRequest) => void;
}): JSX.Element {
  const { toast } = useToast();
  const raise = useRaiseMaintenanceRequest();
  const [fieldErrorShown, setFieldErrorShown] = useState(false);
  const [files, setFiles] = useState<UploadedFile[]>([]);
  const [uploadKey, setUploadKey] = useState(0);
  const {
    register,
    handleSubmit,
    reset,
    setError,
    setValue,
    watch,
    formState: { errors },
  } = useForm<RaiseRequestFormValues>({ resolver: zodResolver(raiseRequestSchema), defaultValues: EMPTY });

  const description = watch('description') ?? '';
  const location = watch('location');
  const buildingId = watch('buildingId');

  useEffect(() => {
    if (open) {
      reset(EMPTY);
      raise.reset();
      setFieldErrorShown(false);
      setFiles([]);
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
      const created = await raise.mutateAsync(toMaintenanceRequestInput(values));
      // Attach after creating; a failure here leaves the request raised and can be retried from its page.
      let attachFailed = false;
      let latest = created;
      for (const f of files) {
        try {
          latest = await addMaintenanceAttachment(created.id, f.id);
        } catch {
          attachFailed = true;
          break;
        }
      }
      toast(
        attachFailed
          ? { tone: 'danger', description: 'Request raised, but some attachments could not be added. Open the request to add them again.' }
          : { tone: 'success', description: 'Maintenance request raised.' },
      );
      onOpenChange(false);
      onRaised?.(latest);
    } catch (error) {
      const fields = serverFieldErrors(error);
      let shown = false;
      if (fields.description) {
        setError('description', { message: fields.description });
        shown = true;
      }
      // "not-associated" belongs on the flat select; "required"/"ambiguous" on the location choice.
      if (fields.flatId) {
        setError(values.location === 'FLAT' ? 'flatId' : 'location', { message: fields.flatId });
        shown = true;
      }
      setFieldErrorShown(shown);
    }
  });

  const otherError = raise.isError && !fieldErrorShown;
  const descriptionError = errors.description?.message;
  const locationErrorId = 'raise-request-location-error';

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        title="Raise a maintenance request"
        description="Tell the facility team what needs fixing and where. You will be notified when it is resolved."
        className="max-h-[calc(100vh-2rem)] w-[min(40rem,calc(100vw-2rem))] overflow-y-auto"
      >
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
          {otherError && <Alert tone="danger">{describeApiError(raise.error)}</Alert>}

          <fieldset
            className="flex flex-col gap-2"
            aria-describedby={errors.location ? locationErrorId : undefined}
          >
            <legend className="mb-1 text-sm font-medium text-[var(--color-text-primary)]">
              Where is the issue?{' '}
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

          <FormField
            label="What needs fixing?"
            description={counter(description.length)}
            error={
              descriptionError ? (
                <>
                  {descriptionError} <span className="font-normal">({counter(description.length)})</span>
                </>
              ) : undefined
            }
            required
          >
            <Textarea rows={6} {...register('description')} />
          </FormField>

          <div className="flex flex-col gap-2">
            {files.length > 0 && (
              <ul aria-label="Files to attach" className="flex flex-col gap-1 text-sm">
                {files.map((f) => (
                  <li key={f.id} className="flex items-center gap-3">
                    <span className="min-w-0 flex-1 break-words font-medium">{f.originalName}</span>
                    <Button variant="ghost" size="sm" onClick={() => setFiles((cur) => cur.filter((x) => x.id !== f.id))}>
                      Remove
                    </Button>
                  </li>
                ))}
              </ul>
            )}
            {files.length < MAX_ATTACHMENTS ? (
              <FileUpload
                key={uploadKey}
                label={'Attach a photo or PDF (optional)'}
                disabled={raise.isPending}
                onUploaded={(file) => {
                  setFiles((cur) => [...cur, file]);
                  setUploadKey((k) => k + 1);
                }}
              />
            ) : (
              <p className="text-sm text-[var(--color-text-secondary)]">{`The limit of ${MAX_ATTACHMENTS} attachments is reached.`}</p>
            )}
          </div>

          <DialogFooter>
            <Button variant="secondary" onClick={() => onOpenChange(false)} disabled={raise.isPending}>
              Cancel
            </Button>
            <Button type="submit" isLoading={raise.isPending}>
              Raise request
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
