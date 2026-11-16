import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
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
import { describeApiError } from '@/lib';
import { BuildingFormDialog } from './BuildingFormDialog';
import { type Building, useBuildings, useDeleteBuilding } from './api';

export function BuildingsPage(): JSX.Element {
  const { has } = usePermissions();
  const canManage = has('PROPERTY_STRUCTURE_MANAGE');
  const { toast } = useToast();

  const [search, setSearch] = useState('');
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const [editing, setEditing] = useState<Building | undefined>();
  const [formOpen, setFormOpen] = useState(false);
  const [deleting, setDeleting] = useState<Building | null>(null);

  useEffect(() => {
    document.title = 'Buildings & flats · Societix';
  }, []);

  // Debounce the search box so typing does not fire a request per keystroke.
  useEffect(() => {
    const t = setTimeout(() => {
      setQ(search.trim());
      setPage(0);
    }, 300);
    return () => clearTimeout(t);
  }, [search]);

  const buildings = useBuildings(q, page);
  const del = useDeleteBuilding();

  const openCreate = (): void => {
    setEditing(undefined);
    setFormOpen(true);
  };

  const confirmDelete = (): void => {
    if (!deleting) return;
    del.mutate(deleting.id, {
      onSuccess: () => {
        toast({ tone: 'success', description: `${deleting.name} deleted.` });
        setDeleting(null);
      },
      onError: (error) => {
        toast({ tone: 'danger', description: describeApiError(error) });
        setDeleting(null);
      },
    });
  };

  const data = buildings.data;

  return (
    <section aria-labelledby="buildings-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="buildings-heading"
        title="Buildings & flats"
        description="The wings, blocks, and units that make up your society."
        actions={canManage ? <Button onClick={openCreate}>Add building</Button> : undefined}
      />

      <div className="mb-4 max-w-sm">
        <FormField label="Search buildings">
          <Input type="search" value={search} onChange={(e) => setSearch(e.target.value)} placeholder="Building name" />
        </FormField>
      </div>

      {buildings.isLoading ? (
        <SkeletonText lines={5} label="Loading buildings…" />
      ) : buildings.isError ? (
        <ErrorState description="We could not load buildings." onRetry={() => void buildings.refetch()} />
      ) : !data || data.content.length === 0 ? (
        q ? (
          <EmptyState title="No buildings match your search" description={`Nothing found for "${q}".`} />
        ) : (
          <EmptyState
            title="No buildings yet"
            description={
              canManage
                ? 'Add your first building, then add its flats.'
                : 'Your society administrator has not added any buildings yet.'
            }
            action={canManage ? <Button onClick={openCreate}>Add building</Button> : undefined}
          />
        )
      ) : (
        <>
          <Table caption="Buildings in your society">
            <TableHead>
              <TableRow>
                <TableHeaderCell>Building</TableHeaderCell>
                <TableHeaderCell>Wing</TableHeaderCell>
                <TableHeaderCell className="text-right">Flats</TableHeaderCell>
                <TableHeaderCell>
                  <span className="sr-only">Actions</span>
                </TableHeaderCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {data.content.map((b) => (
                <TableRow key={b.id}>
                  <TableCell>
                    <Link
                      to={`/buildings/${b.id}`}
                      className="font-medium text-[var(--color-accent)] hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
                    >
                      {b.name}
                    </Link>
                  </TableCell>
                  <TableCell className="text-[var(--color-text-secondary)]">{b.wing ?? '—'}</TableCell>
                  <TableCell className="text-right tabular-nums">{b.flatCount}</TableCell>
                  <TableCell className="text-right">
                    {canManage && (
                      <div className="flex justify-end gap-1">
                        <Button
                          variant="ghost"
                          size="sm"
                          aria-label={`Edit ${b.name}`}
                          onClick={() => {
                            setEditing(b);
                            setFormOpen(true);
                          }}
                        >
                          Edit
                        </Button>
                        <Button variant="ghost" size="sm" aria-label={`Delete ${b.name}`} onClick={() => setDeleting(b)}>
                          Delete
                        </Button>
                      </div>
                    )}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          <Pagination
            label="Buildings pages"
            page={data.page}
            totalPages={data.totalPages}
            totalElements={data.totalElements}
            onPageChange={setPage}
          />
        </>
      )}

      {canManage && <BuildingFormDialog open={formOpen} onOpenChange={setFormOpen} {...(editing ? { building: editing } : {})} />}
      <ConfirmDialog
        open={deleting !== null}
        onOpenChange={(open) => !open && setDeleting(null)}
        title={`Delete ${deleting?.name ?? 'building'}?`}
        description={
          deleting && deleting.flatCount > 0
            ? `This building still has ${deleting.flatCount} flat(s). Remove them first; the delete will be refused otherwise.`
            : 'This permanently removes the building. This cannot be undone.'
        }
        confirmLabel="Delete building"
        onConfirm={confirmDelete}
        isPending={del.isPending}
      />
    </section>
  );
}
