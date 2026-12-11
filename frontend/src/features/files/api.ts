import { useMutation } from '@tanstack/react-query';
import { apiClient } from '@/lib';

/**
 * Secure file upload (Req 1.11, 1.12, 17.6, 17.7). Mirrors FileUploadPolicy on the server, which
 * stays authoritative: 5 MB maximum and JPEG, PNG, or PDF only. A new upload is "temporary" until
 * the owning module claims it (FileService.markAttached); unclaimed uploads expire.
 */
export const MAX_UPLOAD_BYTES = 5 * 1024 * 1024;
export const ALLOWED_UPLOAD_TYPES: ReadonlyArray<string> = ['image/jpeg', 'image/png', 'application/pdf'];
export const UPLOAD_ACCEPT = ALLOWED_UPLOAD_TYPES.join(',');

/** Mirrors the backend FileView. */
export interface UploadedFile {
  id: string;
  originalName: string;
  contentType: string;
  sizeBytes: number;
  attached: boolean;
  uploadedByUserId: string;
  createdAt: string;
}

/** Client-side pre-check so obvious problems are caught before the upload; null means acceptable. */
export function validateUpload(file: Pick<File, 'size' | 'type'>): string | null {
  if (file.size <= 0) return 'The file is empty.';
  if (file.size > MAX_UPLOAD_BYTES) return 'The file is too large. Choose a file of 5 MB or less.';
  if (!ALLOWED_UPLOAD_TYPES.includes(file.type)) return 'Choose a JPEG, PNG, or PDF file.';
  return null;
}

export function useUploadFile() {
  return useMutation({
    mutationFn: (file: File) => {
      const form = new FormData();
      form.append('file', file);
      return apiClient.post<UploadedFile>('/files', form);
    },
  });
}

/** Mirrors the backend FileDownloadLink; `path` is a same-origin API path with expiry and signature. */
export interface FileDownloadLink {
  fileId: string;
  path: string;
  expiresAt: string;
}

/** Asks the server for a short-lived signed download link (the server authorizes the file first). */
export function requestDownloadLink(fileId: string): Promise<FileDownloadLink> {
  return apiClient.post<FileDownloadLink>(`/files/${encodeURIComponent(fileId)}/download-link`);
}
