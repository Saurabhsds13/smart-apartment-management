import { useId, useState } from 'react';
import { Button } from '@/components/ui';
import { useBuilding } from '@/features/property/api';
import type { Announcement } from './api';

/** Bodies longer than this (or with many lines) start collapsed. */
export const PREVIEW_CHARS = 280;
const PREVIEW_LINES = 4;

/** A short preview of a long body, ending in an ellipsis. */
export function previewBody(body: string): string {
  const lines = body.split('\n');
  let text = lines.slice(0, PREVIEW_LINES).join('\n');
  if (text.length > PREVIEW_CHARS) {
    text = text.slice(0, PREVIEW_CHARS);
  }
  return text === body ? body : `${text.trimEnd()}…`;
}

/**
 * Who an announcement was sent to, in words (Req 6.4, 6.5). Building names are
 * resolved (one cached lookup per building); flats have no single-flat lookup, so
 * they are described generically.
 */
export function AudienceText({ announcement: a }: { announcement: Announcement }): JSX.Element {
  if (a.targetType === 'BUILDING' && a.targetId) {
    return <BuildingAudience buildingId={a.targetId} />;
  }
  if (a.targetType === 'FLAT') {
    return <>One flat</>;
  }
  return <>Whole society</>;
}

function BuildingAudience({ buildingId }: { buildingId: string }): JSX.Element {
  const building = useBuilding(buildingId);
  return <>{building.data ? `Building ${building.data.name}` : 'One building'}</>;
}

/** The announcement body, collapsed to a preview when long, with a disclosure toggle. */
export function ExpandableBody({ body, title }: { body: string; title: string }): JSX.Element | null {
  const id = useId();
  const [expanded, setExpanded] = useState(false);
  if (!body) {
    return null;
  }
  const preview = previewBody(body);
  const collapsible = preview !== body;
  return (
    <div className="mt-2">
      <p id={id} className="whitespace-pre-line break-words text-sm text-[var(--color-text-primary)]">
        {collapsible && !expanded ? preview : body}
      </p>
      {collapsible && (
        <Button
          variant="ghost"
          size="sm"
          className="mt-1 px-0"
          aria-expanded={expanded}
          aria-controls={id}
          onClick={() => setExpanded((v) => !v)}
        >
          {expanded ? 'Show less' : 'Show more'}
          <span className="sr-only">{` of "${title}"`}</span>
        </Button>
      )}
    </div>
  );
}
