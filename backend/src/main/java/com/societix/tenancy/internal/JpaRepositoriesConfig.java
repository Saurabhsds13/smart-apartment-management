package com.societix.tenancy.internal;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

import com.societix.tenancy.api.TenantScopedRepository;

/**
 * Registers Spring Data repositories in two groups (ADR-2; Req 1.4, 1.8):
 * <ul>
 *   <li><strong>tenant-owned</strong> repositories (interfaces extending
 *       {@link TenantScopedRepository}) are backed by {@link TenantScopedRepositoryImpl}, which arms
 *       tenant scoping before every inherited read/delete;</li>
 *   <li><strong>platform-level</strong> repositories (users, societies, tokens, audit, ...) use the
 *       standard base class. Giving them the tenant-scoped base would make sign-in and other
 *       pre-tenant lookups throw.</li>
 * </ul>
 * Declaring these replaces Spring Boot's repository auto-configuration.
 */
@Configuration
public class JpaRepositoriesConfig {

    @Configuration
    @EnableJpaRepositories(
            basePackages = "com.societix",
            repositoryBaseClass = TenantScopedRepositoryImpl.class,
            includeFilters = @ComponentScan.Filter(
                    type = FilterType.ASSIGNABLE_TYPE, classes = TenantScopedRepository.class))
    static class TenantScopedRepositories {
    }

    @Configuration
    @EnableJpaRepositories(
            basePackages = "com.societix",
            excludeFilters = @ComponentScan.Filter(
                    type = FilterType.ASSIGNABLE_TYPE, classes = TenantScopedRepository.class))
    static class PlatformRepositories {
    }
}
