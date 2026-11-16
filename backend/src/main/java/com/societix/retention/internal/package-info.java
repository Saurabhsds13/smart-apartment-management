/**
 * Internal implementation of the <strong>retention</strong> module (task 35.1).
 *
 * <p>Entities ({@code RetentionPolicy}, {@code RetentionJobRun}), repositories, the policy
 * resolver, the per-run recorder, the category purge dispatcher, the retention service, and the
 * scheduled runner live here and are not part of the module's public contract. Only
 * {@code com.societix.retention.api} is public; ArchUnit tests enforce this boundary.
 */
package com.societix.retention.internal;
