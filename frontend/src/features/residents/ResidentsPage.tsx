import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { PageHeader } from '@/components/PageHeader';
import { Pagination } from '@/components/Pagination';
import {
  EmptyState,
  ErrorState,
  FormField,
  Input,
  SkeletonText,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeaderCell,
  TableRow,
} from '@/components/ui';
import { usePermissions } from '@/hooks';
import { formatDateIst } from '@/lib';
import type { FlatResidentsLinkState } from './FlatResidentsPage';
import { RELATION_LABELS, residentName, useResidentDirectory } from './api';

/** Society-wide resident directory for managers (RESIDENT_MANAGE). */
export function ResidentsPage(): JSX.Element {
  const { has } = usePermissions();
  const canView = has('RESIDENT_MANAGE');

  useEffect(() => {
    document.title = 'Residents · Societix';
  }, []);

  if (!canView) {
    return (
      <section className="mx-auto max-w-5xl">
        <ErrorState title="No access to the resident directory" description="Ask your society administrator if you need it." />
      </section>
    );
  }
  return <ResidentDirectory />;
}

function ResidentDirectory(): JSX.Element {
  const [search, setSearch] = useState('');
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);

  // Debounce the search box so typing does not fire a request per keystroke.
  useEffect(() => {
    const t = setTimeout(() => {
      setQ(search.trim());
      setPage(0);
    }, 300);
    return () => clearTimeout(t);
  }, [search]);

  const residents = useResidentDirectory(q, page);
  const data = residents.data;

  return (
    <section aria-labelledby="residents-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="residents-heading"
        title="Residents"
        description="Owners, tenants, and family members across your society. Open a flat to add or end occupancies."
      />

      <div className="mb-4 max-w-sm">
        <FormField label="Search residents">
          <Input type="search" value={search} onChange={(e) => setSearch(e.target.value)} placeholder="Name, email, or flat" />
        </FormField>
      </div>

      {residents.isLoading ? (
        <SkeletonText lines={5} label="Loading residents…" />
      ) : residents.isError ? (
        <ErrorState description="We could not load residents." onRetry={() => void residents.refetch()} />
      ) : !data || data.content.length === 0 ? (
        q ? (
          <EmptyState title="No residents match your search" description={`Nothing found for "${q}".`} />
        ) : (
          <EmptyState
            title="No residents yet"
            description="Add residents from a flat in Buildings & flats."
            action={
              <Link to="/buildings" className="font-medium text-[var(--color-accent)] underline">
                Go to buildings
              </Link>
            }
          />
        )
      ) : (
        <>
          <Table caption="Residents in your society">
            <TableHead>
              <TableRow>
                <TableHeaderCell>Name</TableHeaderCell>
                <TableHeaderCell>Email</TableHeaderCell>
                <TableHeaderCell>Flat</TableHeaderCell>
                <TableHeaderCell>Relation</TableHeaderCell>
                <TableHeaderCell>Status</TableHeaderCell>
                <TableHeaderCell>Since</TableHeaderCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {data.content.map((r) => {
                const flatName = [r.buildingName, r.flatIdentifier].filter(Boolean).join(' · ') || 'Flat';
                const linkState: FlatResidentsLinkState = {
                  ...(r.flatIdentifier ? { flatIdentifier: r.flatIdentifier } : {}),
                  ...(r.buildingName ? { buildingName: r.buildingName } : {}),
                };
                return (
                  <TableRow key={r.id}>
                    <TableCell className="font-medium">{residentName(r)}</TableCell>
                    <TableCell className="text-[var(--color-text-secondary)]">{r.email ?? '—'}</TableCell>
                    <TableCell>
                      <Link
                        to={`/flats/${r.flatId}/residents`}
                        state={linkState}
                        className="font-medium text-[var(--color-accent)] hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
                      >
                        {flatName}
                      </Link>
                    </TableCell>
                    <TableCell>{RELATION_LABELS[r.relation]}</TableCell>
                    <TableCell>{r.active ? 'Active' : 'Ended'}</TableCell>
                    <TableCell className="tabular-nums">{formatDateIst(r.startAt)}</TableCell>
                  </TableRow>
                );
              })}
            </TableBody>
          </Table>
          <Pagination
            label="Residents pages"
            page={data.page}
            totalPages={data.totalPages}
            totalElements={data.totalElements}
            onPageChange={setPage}
          />
        </>
      )}
    </section>
  );
}
