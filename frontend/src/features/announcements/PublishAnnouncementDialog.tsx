import { useEffect, useState } from 'react';
import { useForm, type UseFormRegisterReturn } from 'react-hook-form';
import { z } from 'zod';
import { Alert, Button, Dialog, DialogContent, DialogFooter, FormField, Input, Select, Textarea, useToast } from '@/components/ui';
import { cn, describeApiError, serverFieldErrors, zodResolver } from '@/lib';
import { type Building, type Flat, useBuildings, useFlats } from '@/features/property/api';
import { type AnnouncementInput, type AnnouncementTargetType, usePublishAnnouncement } from './api';

export const TITLE_MAX = 200;
export const BODY_MAX = 5000;

const AUDIENCES = ['SOCIETY', 'BUILDING', 'FLAT'] as const;

const AUDIENCE_OPTIONS: ReadonlyArray<{ value: AnnouncementTargetType; label: string; hint: string }> = [
  { value: 'SOCIETY', label: 'Whole society', hint: 'Every resident of your society.' },
  { value: 'BUILDING', label: 'One building', hint: 'Residents of the flats in one building.' },
  { value: 'FLAT', label: 'One flat', hint: 'Residents of a single flat.' },
];

/**
 * Mirrors the server publish rules (Req 6.1, 6.2, 6.4-6.6): a trimmed title of 1-200
 * characters, a body of at most 5,000 characters, and a building or flat when the
 * announcement is not society-wide. The server stays authoritative (it also checks
 * the target exists in the society).
 */
export const announcementSchema = z
  .object({
    title: z
      .string()
      .trim()
      .min(1, 'Enter a title.')
      .max(TITLE_MAX, `Use ${TITLE_MAX} characters or fewer.`),
    body: z.string().trim().max(BODY_MAX, 'Use 5,000 characters or fewer.'),
    audience: z.enum(AUDIENCES, { errorMap: () => ({ message: 'Choose who should receive this announcement.' }) }),
    buildingId: z.string(),
    flatId: z.string(),
  })
  .superRefine((v, ctx) => {
    if ((v.audience === 'BUILDING' || v.audience === 'FLAT') && !v.buildingId) {
      ctx.addIssue({ code: z.ZodIssueCode.custom, path: ['buildingId'], message: 'Choose a building.' });
    }
    if (v.audience === 'FLAT' && !v.flatId) {
      ctx.addIssue({ code: z.ZodIssueCode.custom, path: ['flatId'], message: 'Choose a flat.' });
    }
  });
export type AnnouncementFormValues = z.infer<typeof announcementSchema>;

/** Maps validated form values to the POST body: only the chosen audience's target is sent. */
export function toAnnouncementInput(v: AnnouncementFormValues): AnnouncementInput {
  const targetId = v.audience === 'BUILDING' ? v.buildingId : v.audience === 'FLAT' ? v.flatId : null;
  return { title: v.title, body: v.body, targetType: v.audience, targetId };
}

const EMPTY: AnnouncementFormValues = { title: '', body: '', audience: 'SOCIETY', buildingId: '', flatId: '' };

function counter(length: number, max: number): string {
  return `${length.toLocaleString('en-IN')} of ${max.toLocaleString('en-IN')} characters`;
}

/** Delays a fast-changing value (a search box) so typing does not fire a request per keystroke. */
function useDebounced(value: string, ms = 300): string {
  const [debounced, setDebounced] = useState(value);
  useEffect(() => {
    const t = setTimeout(() => setDebounced(value), ms);
    return () => clearTimeout(t);
  }, [value, ms]);
  return debounced;
}

export function PublishAnnouncementDialog({
  open,
  onOpenChange,
  onPublished,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onPublished?: () => void;
}): JSX.Element {
  const { toast } = useToast();
  const publish = usePublishAnnouncement();
  const [fieldErrorShown, setFieldErrorShown] = useState(false);
  const {
    register,
    handleSubmit,
    reset,
    setError,
    setValue,
    watch,
    formState: { errors },
  } = useForm<AnnouncementFormValues>({ resolver: zodResolver(announcementSchema), defaultValues: EMPTY });

  const title = watch('title') ?? '';
  const body = watch('body') ?? '';
  const audience = watch('audience');
  const buildingId = watch('buildingId');

  useEffect(() => {
    if (open) {
      reset(EMPTY);
      publish.reset();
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
      await publish.mutateAsync(toAnnouncementInput(values));
      toast({ tone: 'success', description: `Announcement "${values.title}" published.` });
      onOpenChange(false);
      onPublished?.();
    } catch (error) {
      const fields = serverFieldErrors(error);
      let shown = false;
      if (fields.title) {
        setError('title', { message: fields.title });
        shown = true;
      }
      if (fields.body) {
        setError('body', { message: fields.body });
        shown = true;
      }
      // The server names the target "targetId"; show it on the select the user chose from.
      if (fields.targetId && values.audience !== 'SOCIETY') {
        setError(values.audience === 'FLAT' ? 'flatId' : 'buildingId', { message: fields.targetId });
        shown = true;
      }
      setFieldErrorShown(shown);
    }
  });

  const otherError = publish.isError && !fieldErrorShown;
  const withCount = (message: string | undefined, length: number, max: number): JSX.Element | undefined =>
    message ? (
      <>
        {message} <span className="font-normal">({counter(length, max)})</span>
      </>
    ) : undefined;

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        title="Publish an announcement"
        description="Residents in the audience you choose see it in their announcements and get a notification."
        className="max-h-[calc(100vh-2rem)] w-[min(40rem,calc(100vw-2rem))] overflow-y-auto"
      >
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
          {otherError && <Alert tone="danger">{describeApiError(publish.error)}</Alert>}
          <FormField
            label="Title"
            description={counter(title.length, TITLE_MAX)}
            error={withCount(errors.title?.message, title.length, TITLE_MAX)}
            required
          >
            <Input autoFocus autoComplete="off" {...register('title')} />
          </FormField>
          <FormField
            label="Message"
            description={`Optional. ${counter(body.length, BODY_MAX)}`}
            error={withCount(errors.body?.message, body.length, BODY_MAX)}
          >
            <Textarea rows={6} {...register('body')} />
          </FormField>

          <fieldset className="flex flex-col gap-2">
            <legend className="mb-1 text-sm font-medium text-[var(--color-text-primary)]">
              Audience{' '}
              <span className="text-[var(--color-danger-500)]" aria-hidden="true">
                *
              </span>
              <span className="sr-only">(required)</span>
            </legend>
            {AUDIENCE_OPTIONS.map((o) => (
              <label
                key={o.value}
                className={cn(
                  'flex cursor-pointer items-start gap-3 rounded-md border px-3 py-2 text-sm',
                  audience === o.value
                    ? 'border-[var(--color-accent)] bg-[var(--color-accent-subtle)]'
                    : 'border-[var(--color-border)]',
                )}
              >
                <input
                  type="radio"
                  value={o.value}
                  className="mt-0.5 h-4 w-4 shrink-0 accent-[var(--color-accent)] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
                  {...register('audience')}
                />
                <span>
                  <span className="block font-medium text-[var(--color-text-primary)]">{o.label}</span>
                  <span className="block text-[var(--color-text-secondary)]">{o.hint}</span>
                </span>
              </label>
            ))}
          </fieldset>

          {(audience === 'BUILDING' || audience === 'FLAT') && (
            <BuildingField
              field={register('buildingId')}
              error={errors.buildingId?.message}
              onSearch={() => setValue('buildingId', '')}
            />
          )}
          {audience === 'FLAT' &&
            (buildingId ? (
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
            ))}

          <DialogFooter>
            <Button variant="secondary" onClick={() => onOpenChange(false)} disabled={publish.isPending}>
              Cancel
            </Button>
            <Button type="submit" isLoading={publish.isPending}>
              Publish
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}

function buildingLabel(b: Building): string {
  return b.wing ? `${b.name} (${b.wing})` : b.name;
}

function flatLabel(f: Flat): string {
  return f.floor === null ? f.identifier : `${f.identifier} · Floor ${f.floor}`;
}

interface TargetFieldProps<N extends string> {
  field: UseFormRegisterReturn<N>;
  error: string | undefined;
  /** Called when the search text changes, so a choice hidden by the new results is cleared. */
  onSearch: () => void;
}

/** Building select (with server-side search when there are many); reused by maintenance. */
export function BuildingField({ field, error, onSearch }: TargetFieldProps<'buildingId'>): JSX.Element {
  const [search, setSearch] = useState('');
  const q = useDebounced(search.trim());
  const buildings = useBuildings(q, 0);
  return (
    <TargetOptions
      noun="building"
      label="Building"
      field={field}
      error={error}
      search={search}
      q={q}
      onSearchChange={(value) => {
        setSearch(value);
        onSearch();
      }}
      isLoading={buildings.isLoading}
      isError={buildings.isError}
      options={buildings.data?.content.map((b) => ({ id: b.id, label: buildingLabel(b) }))}
      totalElements={buildings.data?.totalElements ?? 0}
      totalPages={buildings.data?.totalPages ?? 0}
    />
  );
}

/** Flat select for one building (with search when there are many); reused by maintenance. */
export function FlatField({ buildingId, field, error, onSearch }: TargetFieldProps<'flatId'> & { buildingId: string }): JSX.Element {
  const [search, setSearch] = useState('');
  const q = useDebounced(search.trim());
  const flats = useFlats(buildingId, q, 0);
  return (
    <TargetOptions
      noun="flat"
      label="Flat"
      field={field}
      error={error}
      search={search}
      q={q}
      onSearchChange={(value) => {
        setSearch(value);
        onSearch();
      }}
      isLoading={flats.isLoading}
      isError={flats.isError}
      options={flats.data?.content.map((f) => ({ id: f.id, label: flatLabel(f) }))}
      totalElements={flats.data?.totalElements ?? 0}
      totalPages={flats.data?.totalPages ?? 0}
    />
  );
}

/**
 * A required select of buildings or flats. Only the first page is listed; when there
 * are more, a search box narrows the list (server-side) instead of loading everything.
 */
function TargetOptions({
  noun,
  label,
  field,
  error,
  search,
  q,
  onSearchChange,
  isLoading,
  isError,
  options,
  totalElements,
  totalPages,
}: {
  noun: string;
  label: string;
  field: UseFormRegisterReturn;
  error: string | undefined;
  search: string;
  q: string;
  onSearchChange: (value: string) => void;
  isLoading: boolean;
  isError: boolean;
  options: ReadonlyArray<{ id: string; label: string }> | undefined;
  totalElements: number;
  totalPages: number;
}): JSX.Element {
  const showSearch = search !== '' || q !== '' || totalPages > 1;
  const description = isError
    ? `We could not load ${noun}s. Close the dialog and try again.`
    : isLoading
      ? undefined
      : options && options.length === 0
        ? q
          ? `No ${noun}s match "${q}".`
          : `There are no ${noun}s yet.`
        : totalPages > 1
          ? `Showing ${options?.length ?? 0} of ${totalElements} ${noun}s. Search to narrow the list.`
          : undefined;
  return (
    <div className="flex flex-col gap-3">
      {showSearch && (
        <FormField label={`Find a ${noun}`}>
          <Input type="search" value={search} onChange={(e) => onSearchChange(e.target.value)} />
        </FormField>
      )}
      <FormField label={label} required error={error} {...(description ? { description } : {})}>
        <Select disabled={isLoading} {...field}>
          <option value="">{isLoading ? `Loading ${noun}s…` : `Choose a ${noun}`}</option>
          {options?.map((o) => (
            <option key={o.id} value={o.id}>
              {o.label}
            </option>
          ))}
        </Select>
      </FormField>
    </div>
  );
}
