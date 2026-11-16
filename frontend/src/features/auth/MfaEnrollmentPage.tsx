import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { z } from 'zod';
import { AuthLayout } from '@/components/AuthLayout';
import { Alert, Button, FormField, Input } from '@/components/ui';
import { beginMfaEnrollment, confirmMfaEnrollment, logout, serverFieldErrors, zodResolver } from '@/lib';
import type { MfaEnrollment } from '@/lib';
import { SESSION_QUERY_KEY } from '@/app/auth-context';

const schema = z.object({
  code: z.string().trim().regex(/^\d{6}$/, 'Enter the 6-digit code from your authenticator app.'),
});
type FormValues = z.infer<typeof schema>;

/**
 * Required MFA enrollment for privileged roles (Req 24.1, 24.2, 24.9). The
 * server blocks every other operation until enrollment completes, so this is
 * the only screen shown. The secret and recovery codes are displayed once.
 */
export function MfaEnrollmentPage(): JSX.Element {
  const queryClient = useQueryClient();
  const [enrollment, setEnrollment] = useState<MfaEnrollment | null>(null);
  const begin = useMutation({ mutationFn: beginMfaEnrollment, onSuccess: setEnrollment });

  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm<FormValues>({ resolver: zodResolver(schema), defaultValues: { code: '' } });

  const onConfirm = handleSubmit(async ({ code }) => {
    try {
      const session = await confirmMfaEnrollment(code);
      queryClient.setQueryData(SESSION_QUERY_KEY, session);
    } catch (error) {
      setError('code', { message: serverFieldErrors(error).code ?? 'That code was not accepted. Try again.' });
    }
  });

  const onSignOut = async (): Promise<void> => {
    await logout();
    queryClient.clear();
    queryClient.setQueryData(SESSION_QUERY_KEY, null);
  };

  return (
    <AuthLayout>
      <div className="rounded-xl border border-[var(--color-border)] bg-[var(--color-surface)] p-6 shadow-sm sm:p-8">
        <h1 className="text-2xl font-semibold text-[var(--color-text-primary)]">Set up two-step verification</h1>
        <p className="mt-1 text-sm text-[var(--color-text-secondary)]">
          Your role can manage sensitive society data, so an authenticator app is required before you continue.
        </p>

        {!enrollment ? (
          <div className="mt-6 flex flex-col gap-4">
            {begin.isError && <Alert tone="danger">We could not start setup. Please try again.</Alert>}
            <Button onClick={() => begin.mutate()} isLoading={begin.isPending}>
              Start setup
            </Button>
          </div>
        ) : (
          <form className="mt-6 flex flex-col gap-4" onSubmit={onConfirm} noValidate>
            <ol className="list-decimal space-y-3 pl-5 text-sm text-[var(--color-text-primary)]">
              <li>
                In your authenticator app, add an account using this setup key:
                <code className="mt-1 block break-all rounded-md bg-[var(--color-surface-sunken)] px-3 py-2 font-mono text-sm">
                  {enrollment.secret}
                </code>
              </li>
              <li>
                Save these one-time recovery codes somewhere safe. They will not be shown again.
                <ul className="mt-2 grid grid-cols-2 gap-1 font-mono text-sm" aria-label="Recovery codes">
                  {enrollment.recoveryCodes.map((c) => (
                    <li key={c} className="rounded bg-[var(--color-surface-sunken)] px-2 py-1">
                      {c}
                    </li>
                  ))}
                </ul>
              </li>
              <li>Enter the 6-digit code your app now shows.</li>
            </ol>
            <FormField label="Authentication code" error={errors.code?.message} required>
              <Input inputMode="numeric" autoComplete="one-time-code" {...register('code')} />
            </FormField>
            <Button type="submit" isLoading={isSubmitting}>
              Verify and continue
            </Button>
          </form>
        )}

        <button
          type="button"
          onClick={() => void onSignOut()}
          className="mt-4 rounded-sm text-sm font-medium text-[var(--color-accent)] hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
        >
          Sign out
        </button>
      </div>
    </AuthLayout>
  );
}
