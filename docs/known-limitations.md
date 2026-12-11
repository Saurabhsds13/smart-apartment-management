# Known-limitations register

Honest status of what has NOT been verified or is incomplete. Review before any launch.

## Verification gaps

| # | Limitation | Impact / action |
|---|------------|-----------------|
| L1 | Docker/Testcontainers integration tests (`*IT`) have never been run. | Behavior covered only by unit/property tests. Run on a Docker-enabled host. |
| L2 | Migrations V10-V26, JPQL queries, RLS policies, advisory locks and the exclusion constraint have never executed against a real Postgres. | Syntax or semantic errors may surface at first real run. |
| L3 | The failsafe profile was added but has never been run. | Confirm `mvn verify -P<profile>` executes the ITs. |
| L4 | Backup/restore scripts (`ops/backup/`) have never been run. | Run the verification drill in `backup-restore.md` before launch. |
| L5 | Manual accessibility checks are outstanding. | Screen reader, keyboard and contrast review needed. |

## Functional gaps

| # | Limitation | Impact / action |
|---|------------|-----------------|
| L6 | Dev-demo seed data (`db/devdata`) is not present. | No demo data out of the box. |
| L7 | Termination export/delete covers only the compliance module. Other modules do not implement `SocietyDataContributor`. | Society data export/deletion is incomplete. |
| L8 | Erasure leaves MFA and resident-flat data. | Erasure is not complete; relevant to DPDP obligations. |
| L9 | Files are never attached via `markAttached`. | Uploaded files may be treated as unattached (e.g. orphan cleanup). |

## Operational gaps

| # | Limitation | Impact / action |
|---|------------|-----------------|
| L10 | Rate limiter is in-memory. | Valid for a single instance only. Limits are not shared across instances. |
| L11 | Signing key defaults to a per-process key. | Tokens are invalidated on restart and differ across instances. Configure a persistent key. |

## Legal

| # | Limitation | Impact / action |
|---|------------|-----------------|
| L12 | DPDP items are **LEGAL-REVIEW-PENDING**. | See [legal-review-checklist.md](legal-review-checklist.md). |
