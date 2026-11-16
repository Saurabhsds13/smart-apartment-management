import { type ReactNode } from 'react';

/** Consistent page title, description, optional breadcrumb, and primary actions. */
export function PageHeader({
  title,
  description,
  breadcrumb,
  actions,
  headingId,
}: {
  title: ReactNode;
  description?: ReactNode;
  breadcrumb?: ReactNode;
  actions?: ReactNode;
  headingId: string;
}): JSX.Element {
  return (
    <div className="mb-6 flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
      <div>
        {breadcrumb && <div className="mb-2 text-sm text-[var(--color-text-secondary)]">{breadcrumb}</div>}
        <h1 id={headingId} className="text-2xl font-semibold text-[var(--color-text-primary)]">
          {title}
        </h1>
        {description && <p className="mt-1 text-sm text-[var(--color-text-secondary)]">{description}</p>}
      </div>
      {actions && <div className="flex shrink-0 gap-2">{actions}</div>}
    </div>
  );
}
