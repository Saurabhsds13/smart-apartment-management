# docs/

Project documentation for the Societix platform.

This directory is a placeholder for Architecture Decision Records (ADRs), operational
runbooks, and API notes.

The authoritative spec documents (requirements, design, tasks) live under
`.kiro/specs/societix-platform/`.

## Operations

- [deployment.md](deployment.md): environment variables, local run, production layout, `*IT` test note
- [backup-restore.md](backup-restore.md): encrypted backups, restore procedure, verification drill
- [release-rollback.md](release-rollback.md): release steps and compensating-forward-migration rollback
- Scripts and proxy config: `ops/backup/`, `ops/nginx/societix.conf`

## User documentation

- [admin-guide.md](admin-guide.md): administrator, accountant, facility, security and platform admin tasks
- [resident-guide.md](resident-guide.md): owner, tenant and family member guide
- [roles-and-permissions.md](roles-and-permissions.md): role and permission matrix summary

## Compliance and release

- [legal-review-checklist.md](legal-review-checklist.md): privacy/legal review checklist (LEGAL-REVIEW-PENDING)
- [release-checklist.md](release-checklist.md): pre-release checklist
- [known-limitations.md](known-limitations.md): known-limitations register
