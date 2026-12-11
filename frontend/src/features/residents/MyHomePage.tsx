import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { PageHeader } from '@/components/PageHeader';
import {
  EmptyState,
  ErrorState,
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
import { RELATION_LABELS, useMyResidencies } from './api';

/**
 * "My household": the flats the signed-in member lives in, each linking to the flat's resident
 * list where owners and tenants manage their family members (Req 5.3, 5.7). The server decides
 * who may add or end family members; the link text only reflects FAMILY_MEMBER_MANAGE.
 */
export function MyHomePage(): JSX.Element {
  const { has } = usePermissions();
  const canManageFamily = has('FAMILY_MEMBER_MANAGE');
  const mine = useMyResidencies();
  const list = mine.data ?? [];

  useEffect(() => {
    document.title = 'My household \u00B7 Societix';
  }, []);

  return (
    <section aria-labelledby="my-home-heading" className="mx-auto max-w-4xl">
      <PageHeader
        headingId="my-home-heading"
        title="My household"
        description={
          canManageFamily
            ? 'Your flats. Open a flat to add or remove family members.'
            : 'The flats you are associated with.'
        }
      />
      {mine.isLoading ? (
        <SkeletonText lines={3} label={'Loading your flats\u2026'} />
      ) : mine.isError ? (
        <ErrorState description="We could not load your household." onRetry={() => void mine.refetch()} />
      ) : list.length === 0 ? (
        <EmptyState
          title="No flat yet"
          description="You are not associated with a flat. Ask your society administrator to add you."
        />
      ) : (
        <Table caption="Your flats">
          <TableHead>
            <TableRow>
              <TableHeaderCell>Flat</TableHeaderCell>
              <TableHeaderCell>Your relation</TableHeaderCell>
              <TableHeaderCell>Since</TableHeaderCell>
              <TableHeaderCell>
                <span className="sr-only">Actions</span>
              </TableHeaderCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {list.map((r) => {
              const flatName = [r.buildingName, r.flatIdentifier].filter(Boolean).join(' \u00B7 ') || 'Flat';
              const linkState: FlatResidentsLinkState = {
                ...(r.flatIdentifier ? { flatIdentifier: r.flatIdentifier } : {}),
                ...(r.buildingName ? { buildingName: r.buildingName } : {}),
              };
              return (
                <TableRow key={r.id}>
                  <TableCell className="font-medium">{flatName}</TableCell>
                  <TableCell>{RELATION_LABELS[r.relation]}</TableCell>
                  <TableCell className="tabular-nums">{formatDateIst(r.startAt)}</TableCell>
                  <TableCell className="text-right">
                    <Link
                      to={`/flats/${r.flatId}/residents`}
                      state={linkState}
                      aria-label={`${canManageFamily ? 'Manage family for' : 'View residents of'} ${flatName}`}
                      className="font-medium text-[var(--color-accent)] hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
                    >
                      {canManageFamily ? 'Manage family' : 'View residents'}
                    </Link>
                  </TableCell>
                </TableRow>
              );
            })}
          </TableBody>
        </Table>
      )}
    </section>
  );
}
