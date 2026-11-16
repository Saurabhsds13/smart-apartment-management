import { cn } from '@/lib';
import { type MaintenanceStatus, STATUS_LABELS } from './api';

const STATUS_STYLES: Readonly<Record<MaintenanceStatus, string>> = {
  OPEN: 'border border-[var(--color-warning-500)] text-[var(--color-warning-700)]',
  ASSIGNED: 'border border-[var(--color-info-500)] text-[var(--color-info-700)]',
  IN_PROGRESS: 'bg-[var(--color-accent-subtle)] text-[var(--color-accent-active)]',
  RESOLVED: 'bg-[var(--color-success-50)] text-[var(--color-success-700)]',
};

/** The status in words; colour is only a secondary cue (Req 19.1). */
export function StatusBadge({ status }: { status: MaintenanceStatus }): JSX.Element {
  return (
    <span className={cn('inline-block rounded-full px-2 py-0.5 text-xs font-medium', STATUS_STYLES[status])}>
      <span className="sr-only">Status: </span>
      {STATUS_LABELS[status]}
    </span>
  );
}

const PREVIEW_MAX = 160;

/** A one-paragraph preview of a long description. */
export function previewDescription(text: string): string {
  const flat = text.replace(/\s+/g, ' ').trim();
  return flat.length <= PREVIEW_MAX ? flat : `${flat.slice(0, PREVIEW_MAX).trimEnd()}…`;
}
