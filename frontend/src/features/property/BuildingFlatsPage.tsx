import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { PageHeader } from '@/components/PageHeader';
import { Pagination } from '@/components/Pagination';
import {
  Button,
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
  useToast,
} from '@/components/ui';
import { usePermissions } from '@/hooks';
import { ApiError, describeApiError } from '@/lib';
import { FlatFormDialog } from './FlatFormDialog';
import { type Flat, useBuilding, useDeleteFlat, useFlats } from './api';

const areaFormatter = new Intl.NumberFormat('en-IN', { maximumFractionDigits: 2 });

export function BuildingFlatsPage(): JSX.Element {
  const { buildingId = '' } = useParams();
  const { has } = usePermissions();
  const canManage = has('PROPERTY_STRUCTURE_MANAGE');
  const canViewResidents = has('RESIDENT_MANAGE');
  const { toast } = useToast();

  const [search, setSearch] = useState('');
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const [editing, setEditing] = useState<Flat | undefined>();
  const [formOpen, setFormOpen] = useState(false);
  const [deleting, setDeleting] = useState<Flat | null>(null);

  const building = useBuilding(buildingId);
  const flats = useFlats(buildingId, q, page);
  const del = useDeleteFlat(buildingId);

  useEffect(() => {
    const t = setTimeout(() => {
      setQ(search.trim());
      setPage(0);
    }, 300);
    return () => clearTimeout(t);
  }, [search]);

  useEffect(() => {
    document.title = `${building.data?.name ?? 'Building'} · Societix`;
  }, [building.data?.name]);

  if (building.isError) {
    const notFound = building.error instanceof ApiError && building.error.status === 404;
    return (
      <section className="mx-auto max-w-5xl">
        <ErrorState
          title={notFound ? 'Building not found' : 'Something went wrong'}
          description={notFound ? 'It may have been deleted.' : 'We could not load this building.'}
          {...(notFound ? {} : { onRetry: () => void building.refetch() })}
        />
        <p className="mt-4 text-sm">
          <Link to="/buildings" className="font-medium text-[var(--color-accent)] underline">
            Back to buildings
          </Link>
        </p>
      </section>
    );
  }

  const name = building.data?.name ?? '';
  const data = flats.data;
  const openCreate = (): void => {
    setEditing(undefined);
    setFormOpen(true);
  };

  const confirmDelete = (): void => {
    if (!deleting) return;
    del.mutate(deleting.id, {
      onSuccess: () => {
        toast({ tone: 'success', description: `Flat ${deleting.identifier} deleted.` });
        setDeleting(null);
      },
      onError: (error) => {
        toast({ tone: 'danger', description: describeApiError(error) });
        setDeleting(null);
      },
    });
  };

  return (
    <section aria-labelledby="flats-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="flats-heading"
        breadcrumb={
          <nav aria-label="Breadcrumb">
            <ol className="flex items-center gap-1.5">
              <li>
                <Link to="/buildings" className="hover:underline">
                  Buildings
                </Link>
              </li>
              <li aria-hidden="true">/</li>
              <li aria-current="page" className="text-[var(--color-text-primary)]">
                {name || 'Building'}
              </li>
            </ol>
          </nav>
        }
        title={name || 'Building'}
        description={building.data?.wing ? `Wing: ${building.data.wing}` : 'Flats in this building.'}
        actions={canManage && building.data ? <Button onClick={openCreate}>Add flat</Button> : undefined}
      />

      <div className="mb-4 max-w-sm">
        <FormField label="Search flats">
          <Input type="search" value={search} onChange={(e) => setSearch(e.target.value)} placeholder="Flat number" />
        </FormField>
      </div>

      {flats.isLoading || building.isLoading ? (
        <SkeletonText lines={5} label="Loading flats…" />
      ) : flats.isError ? (
        <ErrorState description="We could not load flats." onRetry={() => void flats.refetch()} />
      ) : !data || data.content.length === 0 ? (
        q ? (
          <EmptyState title="No flats match your search" description={`Nothing found for "${q}".`} />
        ) : (
          <EmptyState
            title="No flats in this building yet"
            description={canManage ? 'Add the units in this building.' : 'No flats have been added yet.'}
            action={canManage ? <Button onClick={openCreate}>Add flat</Button> : undefined}
          />
        )
      ) : (
        <>
          <Table caption={`Flats in ${name}`}>
            <TableHead>
              <TableRow>
                <TableHeaderCell>Flat</TableHeaderCell>
                <TableHeaderCell className="text-right">Floor</TableHeaderCell>
                <TableHeaderCell className="text-right">Area (sq ft)</TableHeaderCell>
                <TableHeaderCell>
                  <span className="sr-only">Actions</span>
                </TableHeaderCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {data.content.map((f) => (
                <TableRow key={f.id}>
                  <TableCell className="font-medium">{f.identifier}</TableCell>
                  <TableCell className="text-right tabular-nums">{f.floor ?? '—'}</TableCell>
                  <TableCell className="text-right tabular-nums">
                    {f.areaSqFt != null ? areaFormatter.format(f.areaSqFt) : '—'}
                  </TableCell>
                  <TableCell className="text-right">
                    <div className="flex justify-end gap-1">
                      {canViewResidents && (
                        <Link
                          to={`/flats/${f.id}/residents`}
                          state={{ flatIdentifier: f.identifier, buildingId, buildingName: name }}
                          aria-label={`Residents of flat ${f.identifier}`}
                          className="rounded-md px-2.5 py-1.5 text-sm font-medium text-[var(--color-accent)] hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
                        >
                          Residents
                        </Link>
                      )}
                      {canManage && (
                      <>
                        <Button
                          variant="ghost"
                          size="sm"
                          aria-label={`Edit flat ${f.identifier}`}
                          onClick={() => {
                            setEditing(f);
                            setFormOpen(true);
                          }}
                        >
                          Edit
                        </Button>
                        <Button variant="ghost" size="sm" aria-label={`Delete flat ${f.identifier}`} onClick={() => setDeleting(f)}>
                          Delete
                        </Button>
                      </>
                      )}
                    </div>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          <Pagination
            label="Flats pages"
            page={data.page}
            totalPages={data.totalPages}
            totalElements={data.totalElements}
            onPageChange={setPage}
          />
        </>
      )}

      {canManage && building.data && (
        <FlatFormDialog
          open={formOpen}
          onOpenChange={setFormOpen}
          buildingId={buildingId}
          buildingName={name}
          {...(editing ? { flat: editing } : {})}
        />
      )}
      <ConfirmDialog
        open={deleting !== null}
        onOpenChange={(open) => !open && setDeleting(null)}
        title={`Delete flat ${deleting?.identifier ?? ''}?`}
        description="This permanently removes the flat. A flat with active residents cannot be deleted."
        confirmLabel="Delete flat"
        onConfirm={confirmDelete}
        isPending={del.isPending}
      />
    </section>
  );
}
