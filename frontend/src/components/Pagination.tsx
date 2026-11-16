import { Button } from './ui';

export interface PaginationProps {
  page: number;
  totalPages: number;
  totalElements: number;
  onPageChange: (page: number) => void;
  label: string;
}

/** Previous/next pagination with a polite live summary for assistive technology. */
export function Pagination({ page, totalPages, totalElements, onPageChange, label }: PaginationProps): JSX.Element | null {
  if (totalPages <= 1) {
    return null;
  }
  return (
    <nav aria-label={label} className="mt-4 flex items-center justify-between gap-4">
      <p className="text-sm text-[var(--color-text-secondary)]" aria-live="polite">
        Page {page + 1} of {totalPages} · {totalElements} total
      </p>
      <div className="flex gap-2">
        <Button variant="secondary" size="sm" onClick={() => onPageChange(page - 1)} disabled={page <= 0}>
          Previous
        </Button>
        <Button variant="secondary" size="sm" onClick={() => onPageChange(page + 1)} disabled={page + 1 >= totalPages}>
          Next
        </Button>
      </div>
    </nav>
  );
}
