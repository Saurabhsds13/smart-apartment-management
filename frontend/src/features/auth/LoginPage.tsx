import { useEffect, useRef, useState } from 'react';
import { useForm } from 'react-hook-form';
import { useQueryClient } from '@tanstack/react-query';
import { z } from 'zod';
import { AuthLayout } from '@/components/AuthLayout';
import { Alert, Button, FormField, Input } from '@/components/ui';
import { ApiError, login, requestPasswordReset, serverFieldErrors, zodResolver } from '@/lib';
import { SESSION_QUERY_KEY } from '@/app/auth-context';

const schema = z.object({
  email: z.string().trim().min(1, 'Enter your email address.').email('Enter a valid email address.'),
  password: z.string().min(1, 'Enter your password.'),
  mfaCode: z.string().trim().optional(),
});
type FormValues = z.infer<typeof schema>;

/**
 * Sign-in screen. Two steps: credentials, then (only if the account has MFA)
 * a 6-digit authenticator or recovery code. Every failure shows one generic
 * message, matching the server's enumeration-safe behavior (Req 2.2, 2.9).
 */
export function LoginPage({ serverUnavailable = false }: { serverUnavailable?: boolean }): JSX.Element {
  const queryClient = useQueryClient();
  const [step, setStep] = useState<'credentials' | 'mfa'>('credentials');
  const [formError, setFormError] = useState<string | null>(null);
  const [resetNotice, setResetNotice] = useState<string | null>(null);
  const codeRef = useRef<HTMLInputElement | null>(null);

  const {
    register,
    handleSubmit,
    getValues,
    setError,
    formState: { errors, isSubmitting },
  } = useForm<FormValues>({ resolver: zodResolver(schema), defaultValues: { email: '', password: '', mfaCode: '' } });

  useEffect(() => {
    if (step === 'mfa') {
      codeRef.current?.focus();
    }
  }, [step]);

  const onSubmit = handleSubmit(async (values) => {
    setFormError(null);
    setResetNotice(null);
    if (step === 'mfa' && !values.mfaCode) {
      setError('mfaCode', { message: 'Enter the code from your authenticator app.' });
      return;
    }
    try {
      const result = await login({
        email: values.email,
        password: values.password,
        ...(step === 'mfa' && values.mfaCode ? { mfaCode: values.mfaCode } : {}),
      });
      if (result.status === 'MFA_REQUIRED') {
        setStep('mfa');
        return;
      }
      queryClient.setQueryData(SESSION_QUERY_KEY, result.session);
    } catch (error) {
      const fields = serverFieldErrors(error);
      if (fields.societyId) {
        setFormError(fields.societyId);
      } else if (error instanceof ApiError && (error.status === 401 || error.status === 400)) {
        setFormError(
          step === 'mfa'
            ? 'That code was not accepted. Check your authenticator app and try again.'
            : 'The email or password is incorrect, or the account is temporarily locked. Try again in a few minutes.',
        );
      } else {
        setFormError('We could not sign you in right now. Please try again.');
      }
    }
  });

  const onForgotPassword = async (): Promise<void> => {
    const email = getValues('email').trim();
    if (!email) {
      setError('email', { message: 'Enter your email address first, then choose "Forgot password".' });
      return;
    }
    try {
      await requestPasswordReset(email);
    } finally {
      // Same message whether or not the account exists (no enumeration).
      setResetNotice('If an account exists for that email, a reset code is on its way.');
    }
  };

  const mfaField = register('mfaCode');

  return (
    <AuthLayout>
      <div className="rounded-xl border border-[var(--color-border)] bg-[var(--color-surface)] p-6 shadow-sm sm:p-8">
        <h1 className="text-2xl font-semibold text-[var(--color-text-primary)]">Sign in</h1>
        <p className="mt-1 text-sm text-[var(--color-text-secondary)]">
          {step === 'credentials'
            ? 'Use the email your society registered for you.'
            : 'Enter the 6-digit code from your authenticator app, or a recovery code.'}
        </p>

        <form className="mt-6 flex flex-col gap-4" onSubmit={onSubmit} noValidate>
          {serverUnavailable && !formError && (
            <Alert tone="warning">We can&apos;t reach the Societix server right now. You can still try to sign in.</Alert>
          )}
          {formError && <Alert tone="danger">{formError}</Alert>}
          {resetNotice && <Alert tone="info">{resetNotice}</Alert>}

          <FormField label="Email" error={errors.email?.message} required>
            <Input type="email" autoComplete="username" disabled={step === 'mfa'} {...register('email')} />
          </FormField>
          <FormField label="Password" error={errors.password?.message} required>
            <Input type="password" autoComplete="current-password" disabled={step === 'mfa'} {...register('password')} />
          </FormField>

          {step === 'mfa' && (
            <FormField label="Authentication code" error={errors.mfaCode?.message} required>
              <Input
                inputMode="numeric"
                autoComplete="one-time-code"
                {...mfaField}
                ref={(el) => {
                  mfaField.ref(el);
                  codeRef.current = el;
                }}
              />
            </FormField>
          )}

          <Button type="submit" isLoading={isSubmitting} className="mt-2 w-full">
            {step === 'mfa' ? 'Verify and sign in' : 'Sign in'}
          </Button>

          {step === 'credentials' ? (
            <button
              type="button"
              onClick={() => void onForgotPassword()}
              className="self-start rounded-sm text-sm font-medium text-[var(--color-accent)] hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
            >
              Forgot password?
            </button>
          ) : (
            <button
              type="button"
              onClick={() => {
                setStep('credentials');
                setFormError(null);
              }}
              className="self-start rounded-sm text-sm font-medium text-[var(--color-accent)] hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
            >
              Use a different account
            </button>
          )}
        </form>
      </div>
    </AuthLayout>
  );
}
