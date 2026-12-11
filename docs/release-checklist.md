# Release checklist

Complete every item before a production release. See also [release-rollback.md](release-rollback.md) and [known-limitations.md](known-limitations.md).

## Verification
- [ ] Unit and property tests pass (`mvn test`).
- [ ] Integration tests (`*IT`) run on a Docker-enabled host and pass (L1, L3).
- [ ] All migrations (including V10-V26) apply cleanly to a real Postgres; RLS, advisory locks and the exclusion constraint verified (L2).
- [ ] Frontend build and tests pass.
- [ ] Manual accessibility checks done (L5).

## Configuration and security
- [ ] Persistent signing key configured (L11).
- [ ] Rate limiting suitable for the deployment, or a single instance (L10).
- [ ] All secrets come from env/vault. No defaults in production.
- [ ] TLS and proxy config (`ops/nginx/societix.conf`) reviewed.

## Data and operations
- [ ] Backup scripts run and a restore drill completed (L4, `backup-restore.md`).
- [ ] Rollback plan reviewed (compensating forward migrations).
- [ ] Migration backup taken before release.

## Legal
- [ ] Every item in [legal-review-checklist.md](legal-review-checklist.md) signed off (LEGAL-REVIEW-PENDING cleared).
- [ ] Known-limitations register reviewed and accepted by the owner.
