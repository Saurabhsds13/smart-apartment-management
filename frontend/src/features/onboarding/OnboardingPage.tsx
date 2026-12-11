import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { PageHeader } from '@/components/PageHeader';
import {
  Alert,
  Button,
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
import {
  type ImportKind,
  type ImportReport,
  type OnboardingStep,
  MAX_IMPORT_BYTES,
  MAX_IMPORT_ROWS,
  TEMPLATES,
  isCommittable,
  useCommitImport,
  useOnboardingProgress,
  usePreviewImport,
} from './api';

const STEP_LABELS: Record<OnboardingStep['key'], { title: string; to: string; link: string }> = {
  buildings: { title: 'Add buildings', to: '/buildings', link: 'Manage buildings' },
  flats: { title: 'Add flats', to: '/buildings', link: 'Manage flats' },
  residents: { title: 'Associate residents', to: '/residents', link: 'Manage residents' },
};

/**
 * Guided onboarding (task 39.2; Req 4.1, 13.1): a checklist of what is set up, plus bulk CSV
 * import of flats and resident associations with a validate-first preview. Gating here is a UX
 * affordance only; the server authorizes every request.
 */
export function OnboardingPage(): JSX.Element {
  const { has } = usePermissions();
  const canProperty = has('PROPERTY_STRUCTURE_MANAGE');
  const canResidents = has('RESIDENT_MANAGE');
  const progress = useOnboardingProgress();

  useEffect(() => {
    document.title = 'Set up your society \u00b7 Societix';
  }, []);

  return (
    <section aria-labelledby="onboarding-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="onboarding-heading"
        title="Set up your society"
        description="Add your buildings, flats, and residents. Import them from a spreadsheet or add them one at a time."
      />
      <h2 className="mb-2 text-lg font-semibold text-[var(--color-text-primary)]">Checklist</h2>
      {progress.isLoading ? (
        <SkeletonText lines={3} label={'Loading checklist\u2026'} />
      ) : progress.isError || !progress.data ? (
        <ErrorState description="We could not load the checklist." onRetry={() => void progress.refetch()} />
      ) : (
        <>
          <ol className="mb-6 space-y-2" aria-label="Onboarding steps">
            {progress.data.steps.map((step) => (
              <li key={step.key} className="flex items-center gap-3">
                <span aria-hidden="true">{step.done ? '\u2713' : '\u25cb'}</span>
                <span className="font-medium">{STEP_LABELS[step.key].title}</span>
                <span className="text-[var(--color-text-secondary)]">
                  {step.done ? `Done (${step.count})` : 'Not started'}
                </span>
                <Link to={STEP_LABELS[step.key].to} className="text-[var(--color-accent)] underline">
                  {STEP_LABELS[step.key].link}
                </Link>
              </li>
            ))}
          </ol>
          {progress.data.complete && (
            <Alert tone="success" title="Your society is set up">
              Buildings, flats, and residents are in place.
            </Alert>
          )}
        </>
      )}
      {canProperty && (
        <ImportPanel
          kind="FLATS"
          title="Import buildings and flats"
          description="Columns: building, flat, and optionally wing, floor, area_sq_ft. Buildings that do not exist yet are created."
        />
      )}
      {canResidents && (
        <ImportPanel
          kind="RESIDENTS"
          title="Import residents"
          description="Columns: building, flat, email, relation (OWNER or TENANT). Each person must already be a member of the society, and the flats must already exist."
        />
      )}
    </section>
  );
}

function ImportPanel({ kind, title, description }: { kind: ImportKind; title: string; description: string }): JSX.Element {
  const { toast } = useToast();
  const [file, setFile] = useState<File | null>(null);
  const [fileError, setFileError] = useState<string | undefined>();
  const [report, setReport] = useState<ImportReport | null>(null);
  const preview = usePreviewImport();
  const commit = useCommitImport();
  const headingId = `import-${kind.toLowerCase()}-heading`;

  const choose = (f: File | null): void => {
    setReport(null);
    preview.reset();
    commit.reset();
    if (f && f.size > MAX_IMPORT_BYTES) {
      setFile(null);
      setFileError('The file must be at most 1 MB.');
      return;
    }
    setFileError(undefined);
    setFile(f);
  };

  const runPreview = (): void => {
    if (!file) {
      setFileError('Choose a CSV file to upload.');
      return;
    }
    preview.mutate({ kind, file }, { onSuccess: setReport });
  };

  const runCommit = (): void => {
    if (!file) return;
    commit.mutate(
      { kind, file },
      {
        onSuccess: (result) => {
          toast({
            tone: 'success',
            description:
              kind === 'FLATS'
                ? `Imported ${result.createdRecords} flat(s) and ${result.createdBuildings} new building(s).`
                : `Imported ${result.createdRecords} resident association(s).`,
          });
          setReport(null);
          setFile(null);
        },
      },
    );
  };

  const template = `data:text/csv;charset=utf-8,${encodeURIComponent(TEMPLATES[kind])}`;

  return (
    <section aria-labelledby={headingId} className="mt-8 rounded border border-[var(--color-border)] p-4">
      <h2 id={headingId} className="text-lg font-semibold text-[var(--color-text-primary)]">
        {title}
      </h2>
      <p className="mt-1 text-[var(--color-text-secondary)]">{description}</p>
      <p className="mt-1 text-sm text-[var(--color-text-secondary)]">
        Up to {MAX_IMPORT_ROWS} rows and 1 MB per file, saved as UTF-8 CSV.{' '}
        <a href={template} download={`${kind.toLowerCase()}-template.csv`} className="text-[var(--color-accent)] underline">
          Download a template
        </a>
      </p>
      <div className="mt-4 flex flex-wrap items-end gap-3">
        <FormField label="CSV file" {...(fileError ? { error: fileError } : {})} className="max-w-sm">
          <Input
            type="file"
            accept=".csv,text/csv"
            onChange={(e) => choose(e.target.files?.[0] ?? null)}
          />
        </FormField>
        <Button variant="secondary" onClick={runPreview} isLoading={preview.isPending}>
          Check file
        </Button>
        {report && isCommittable(report) && (
          <Button onClick={runCommit} isLoading={commit.isPending}>
            Import {report.validRows} row(s)
          </Button>
        )}
      </div>
      {preview.isError && (
        <div className="mt-4">
          <Alert tone="danger" title="The file could not be checked">
            {describeApiError(preview.error)}
          </Alert>
        </div>
      )}
      {commit.isError && (
        <div className="mt-4">
          <Alert tone="danger" title="Nothing was imported">
            {describeApiError(commit.error)}
          </Alert>
        </div>
      )}
      {report && <ReportView report={report} />}
    </section>
  );
}

function ReportView({ report }: { report: ImportReport }): JSX.Element {
  if (isCommittable(report)) {
    return (
      <div className="mt-4">
        <Alert tone="info" title="Ready to import">
          {report.kind === 'FLATS'
            ? `${report.willCreateRecords} flat(s) will be added and ${report.willCreateBuildings} new building(s) created.`
            : `${report.willCreateRecords} resident association(s) will be added.`}
        </Alert>
      </div>
    );
  }
  if (report.totalRows === 0) {
    return (
      <div className="mt-4">
        <Alert tone="warning" title="The file has no data rows" />
      </div>
    );
  }
  return (
    <div className="mt-4">
      <Alert tone="warning" title="Fix these problems and check the file again">
        {report.validRows} of {report.totalRows} row(s) are valid. Nothing is imported until every row is valid.
        {report.errorsTruncated && ' Only the first problems are listed.'}
      </Alert>
      <Table caption="Problems found in the file">
        <TableHead>
          <TableRow>
            <TableHeaderCell>Line</TableHeaderCell>
            <TableHeaderCell>Column</TableHeaderCell>
            <TableHeaderCell>Problem</TableHeaderCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {report.errors.map((e, i) => (
            <TableRow key={`${e.row}-${e.column}-${i}`}>
              <TableCell className="tabular-nums">{e.row}</TableCell>
              <TableCell>{e.column}</TableCell>
              <TableCell>{e.message}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </div>
  );
}
