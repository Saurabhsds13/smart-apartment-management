import { useRef, useState } from 'react';
import { Alert, Button } from '@/components/ui';
import { UPLOAD_ACCEPT, type UploadedFile, useUploadFile, validateUpload } from '@/features/files/api';
import { describeApiError } from '@/lib';

/**
 * Reusable single-file upload control backed by POST /api/v1/files. It checks size and type before
 * sending (the server re-checks), shows progress state, and reports the stored file through
 * `onUploaded` so the owning form can send the file id with its own request. Uploads stay
 * temporary until the owning module claims them, so abandoning the form leaves nothing attached.
 */
export function FileUpload({
  label,
  onUploaded,
  onCleared,
  disabled = false,
}: {
  label: string;
  onUploaded: (file: UploadedFile) => void;
  onCleared?: () => void;
  disabled?: boolean;
}): JSX.Element {
  const upload = useUploadFile();
  const input = useRef<HTMLInputElement>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const [uploaded, setUploaded] = useState<UploadedFile | null>(null);

  const choose = (file: File | undefined): void => {
    if (!file) return;
    const invalid = validateUpload(file);
    setProblem(invalid);
    if (invalid) {
      if (input.current) input.current.value = '';
      return;
    }
    upload.mutate(file, {
      onSuccess: (stored) => {
        setUploaded(stored);
        onUploaded(stored);
      },
    });
  };

  const clear = (): void => {
    setUploaded(null);
    setProblem(null);
    upload.reset();
    if (input.current) input.current.value = '';
    onCleared?.();
  };

  const inputId = 'file-upload-' + label.toLowerCase().replace(/[^a-z0-9]+/g, '-');

  return (
    <div className="flex flex-col gap-2">
      <label htmlFor={inputId} className="text-sm font-medium text-[var(--color-text-primary)]">
        {label}
      </label>
      <input
        ref={input}
        id={inputId}
        type="file"
        accept={UPLOAD_ACCEPT}
        disabled={disabled || upload.isPending}
        onChange={(e) => choose(e.target.files?.[0])}
        className="text-sm file:mr-3 file:rounded-md file:border file:border-[var(--color-border-strong)] file:bg-[var(--color-surface)] file:px-3 file:py-1.5 file:text-sm focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
      />
      <p className="text-sm text-[var(--color-text-secondary)]">JPEG, PNG, or PDF, up to 5 MB.</p>
      {upload.isPending && (
        <p role="status" className="text-sm text-[var(--color-text-secondary)]">
          {'Uploading\u2026'}
        </p>
      )}
      {problem && <Alert tone="danger">{problem}</Alert>}
      {upload.isError && <Alert tone="danger">{describeApiError(upload.error)}</Alert>}
      {uploaded && (
        <div className="flex items-center gap-3 text-sm">
          <span>
            Uploaded: <span className="font-medium">{uploaded.originalName}</span>
          </span>
          <Button variant="ghost" size="sm" onClick={clear}>
            Remove
          </Button>
        </div>
      )}
    </div>
  );
}
