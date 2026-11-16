import { useEffect, useState } from 'react';
import { Link, useLocation, useParams } from 'react-router-dom';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { PageHeader } from '@/components/PageHeader';
import {
  Button,
  EmptyState,
  ErrorState,
  SkeletonText,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeaderCell,
  TableRow,
  useToast,
} from '@/components/ui';
import { useAuth, usePermissions } from '@/hooks';
import { ApiError, describeApiError, formatDateIst } from '@/lib';
import { ResidentFormDialog } from './ResidentFormDialog';
import { RELATION_LABELS, type Resident, type ResidentRelation, residentName, useEndResident, useFlatResidents } from './api';

/** Optional context passed by links from the flats table or the directory. */
export interface FlatResidentsLinkState {
  flatIdentifier?: string;
  buildingId?: string;
  buildingName?: string;
}

const ALL_RELATIONS: ReadonlyArray<ResidentRelation> = ['OWNER', 'TENANT', 'FAMILY'];
const isHousehold = (r: Resident): boolean => r.active && (r.relation === 'OWNER' || r.relation === 'TENANT');

/**
 * Residents of one flat: active by default, ended history on request (Req 5.5).
 * Managers (RESIDENT_MANAGE) add owners/tenants/family and end any occupancy; an
 * active owner/tenant with FAMILY_MEMBER_MANAGE adds and ends their own household's
 * family members (Req 5.3). Hiding controls is UX only; the server authorizes (Req 17.1).
 */
export function FlatResidentsPage(): JSX.Element {
  const { flatId = '' } = useParams();
  const state = (useLocation().state ?? {}) as FlatResidentsLinkState;
  const { session } = useAuth();
  const { has } = usePermissions();
  const { toast } = useToast();
  const canManage = has('RESIDENT_MANAGE');

  const [includeEnded, setIncludeEnded] = useState(false);
  const [formOpen, setFormOpen] = useState(false);
  const [ending, setEnding] = useState<Resident | null>(null);

  const residents = useFlatResidents(flatId, includeEnded);
  const end = useEndResident(flatId);
  const list = residents.data ?? [];

  const flatLabel = `Flat ${state.flatIdentifier ?? list[0]?.flatIdentifier ?? ''}`.trim();
  const buildingName = state.buildingName ?? list[0]?.buildingName ?? null;

  useEffect(() => {
    document.title = `${flatLabel} residents · Societix`;
  }, [flatLabel]);

  const households = list.filter(isHousehold);
  const ownHouseholds = households.filter((r) => r.userId === session?.user.id);
  const isHouseholdManager = !canManage && has('FAMILY_MEMBER_MANAGE') && ownHouseholds.length > 0;
  const canAdd = canManage || isHouseholdManager;
  const canEnd = (r: Resident): boolean =>
    r.active &&
    (canManage ||
      (isHouseholdManager && r.relation === 'FAMILY' && ownHouseholds.some((h) => h.id === r.parentAssociationId)));

  const confirmEnd = (): void => {
    if (!ending) return;
    end.mutate(ending.id, {
      onSuccess: () => {
        toast({ tone: 'success', description: `Occupancy ended for ${residentName(ending)}.` });
        setEnding(null);
      },
      onError: (error) => {
        toast({ tone: 'danger', description: describeApiError(error) });
        setEnding(null);
      },
    });
  };

  if (residents.isError) {
    const status = residents.error instanceof ApiError ? residents.error.status : 0;
    return (
      <section className="mx-auto max-w-5xl">
        <ErrorState
          title={status === 404 ? 'Flat not found' : status === 403 ? 'No access to this flat' : 'Something went wrong'}
          description={
            status === 404
              ? 'It may have been deleted.'
              : status === 403
                ? 'You can only view residents of flats you manage or live in.'
                : 'We could not load residents.'
          }
          {...(status === 404 || status === 403 ? {} : { onRetry: () => void residents.refetch() })}
        />
      </section>
    );
  }

  const addButton = canAdd ? (
    <Button onClick={() => setFormOpen(true)}>{canManage ? 'Add resident' : 'Add family member'}</Button>
  ) : undefined;

  return (
    <section aria-labelledby="flat-residents-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="flat-residents-heading"
        breadcrumb={
          <nav aria-label="Breadcrumb">
            <ol className="flex items-center gap-1.5">
              {state.buildingId ? (
                <li>
                  <Link to={`/buildings/${state.buildingId}`} className="hover:underline">
                    {buildingName ?? 'Building'}
                  </Link>
                </li>
              ) : canManage ? (
                <li>
                  <Link to="/residents" className="hover:underline">
                    Residents
                  </Link>
                </li>
              ) : null}
              {(state.buildingId || canManage) && <li aria-hidden="true">/</li>}
              <li aria-current="page" className="text-[var(--color-text-primary)]">
                {flatLabel}
              </li>
            </ol>
          </nav>
        }
        title={`${flatLabel} residents`}
        description={buildingName ? `Owners, tenants, and family members in ${buildingName}.` : 'Owners, tenants, and family members.'}
        actions={addButton}
      />

      <div className="mb-4 flex items-center gap-2">
        <input
          id="include-ended"
          type="checkbox"
          checked={includeEnded}
          onChange={(e) => setIncludeEnded(e.target.checked)}
          className="h-4 w-4 rounded border-[var(--color-border-strong)] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
        />
        <label htmlFor="include-ended" className="text-sm text-[var(--color-text-primary)]">
          Show ended occupancies
        </label>
      </div>

      {residents.isLoading ? (
        <SkeletonText lines={4} label="Loading residents…" />
      ) : list.length === 0 ? (
        <EmptyState
          title={includeEnded ? 'No residents on record' : 'No active residents'}
          description={canManage ? 'Add the owner first, then any tenant or family members.' : 'Nobody is assigned to this flat yet.'}
          action={addButton}
        />
      ) : (
        <Table caption={`Residents of ${flatLabel}${includeEnded ? ', including ended occupancies' : ''}`}>
          <TableHead>
            <TableRow>
              <TableHeaderCell>Name</TableHeaderCell>
              <TableHeaderCell>Relation</TableHeaderCell>
              <TableHeaderCell>Status</TableHeaderCell>
              <TableHeaderCell>Since</TableHeaderCell>
              <TableHeaderCell>Ended</TableHeaderCell>
              <TableHeaderCell>
                <span className="sr-only">Actions</span>
              </TableHeaderCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {list.map((r) => {
              const parent = r.parentAssociationId ? list.find((p) => p.id === r.parentAssociationId) : undefined;
              return (
                <TableRow key={r.id}>
                  <TableCell>
                    <span className="font-medium">{residentName(r)}</span>
                    {r.email && r.fullName && (
                      <span className="block text-xs text-[var(--color-text-secondary)]">{r.email}</span>
                    )}
                  </TableCell>
                  <TableCell>
                    {RELATION_LABELS[r.relation]}
                    {parent && (
                      <span className="block text-xs text-[var(--color-text-secondary)]">of {residentName(parent)}</span>
                    )}
                  </TableCell>
                  <TableCell>{r.active ? 'Active' : 'Ended'}</TableCell>
                  <TableCell className="tabular-nums">{formatDateIst(r.startAt)}</TableCell>
                  <TableCell className="tabular-nums">{r.endAt ? formatDateIst(r.endAt) : '—'}</TableCell>
                  <TableCell className="text-right">
                    {canEnd(r) && (
                      <Button
                        variant="ghost"
                        size="sm"
                        aria-label={`End occupancy for ${residentName(r)}`}
                        onClick={() => setEnding(r)}
                      >
                        End occupancy
                      </Button>
                    )}
                  </TableCell>
                </TableRow>
              );
            })}
          </TableBody>
        </Table>
      )}

      {canAdd && (
        <ResidentFormDialog
          open={formOpen}
          onOpenChange={setFormOpen}
          flatId={flatId}
          flatLabel={flatLabel}
          relations={canManage ? ALL_RELATIONS : ['FAMILY']}
          households={canManage ? households : ownHouseholds}
        />
      )}
      <ConfirmDialog
        open={ending !== null}
        onOpenChange={(open) => !open && setEnding(null)}
        title={`End occupancy for ${ending ? residentName(ending) : 'resident'}?`}
        description={
          ending && ending.relation !== 'FAMILY'
            ? 'The association is marked as ended today and kept in history. Family members of this household are ended too.'
            : 'The association is marked as ended today and kept in history.'
        }
        confirmLabel="End occupancy"
        onConfirm={confirmEnd}
        isPending={end.isPending}
      />
    </section>
  );
}
