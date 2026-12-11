package com.societix.identity.internal;

import com.societix.identity.api.MembershipRole;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link UserSocietyMembership} (task 9.1).
 *
 * <p>Lives in {@code identity.internal}: internal persistence, not the module's public contract
 * (only {@code com.societix.identity.api} crosses the module boundary; ArchUnit enforces this).
 *
 * <p><strong>Tenant scoping (task 7.3 coordination).</strong> {@code user_society_memberships} is
 * tenant-owned. Once the shared {@code societyFilter} / base-repository predicate from task 7.3 is
 * in place, every query here is implicitly constrained to the resolved tenant. Until then, callers
 * that read across the membership table must pass the {@code society_id} explicitly; the finder
 * methods below take a {@code societyId} argument so the tenant predicate is always present.
 */
public interface UserSocietyMembershipRepository
        extends JpaRepository<UserSocietyMembership, UUID> {

    /**
     * Returns all memberships for a single user across the societies they belong to. Used at login
     * to assemble the user's roles. (A user is global; this spans societies by design.)
     *
     * @param userId the user's id
     * @return the user's memberships (possibly empty)
     */
    List<UserSocietyMembership> findByUserId(UUID userId);

    /**
     * Returns all memberships within one society that carry the given role — the tenant-first
     * authorization lookup backed by {@code ix_memberships_society_role}.
     *
     * @param societyId the society (tenant) id
     * @param role      the role to match
     * @return matching memberships (possibly empty)
     */
    List<UserSocietyMembership> findBySocietyIdAndRole(UUID societyId, MembershipRole role);

    /**
     * Resolves the single membership for a (user, society, role) triple, matching the
     * {@code uq_memberships_user_society_role} uniqueness rule.
     *
     * @param userId    the user's id
     * @param societyId the society (tenant) id
     * @param role      the role
     * @return the matching membership, if any
     */
    Optional<UserSocietyMembership> findByUserIdAndSocietyIdAndRole(
            UUID userId, UUID societyId, MembershipRole role);

    /** Whether an active account holds an active membership (any role) in the society (task 16.1). */
    @Query("select (count(m) > 0) from UserSocietyMembership m, User u "
            + "where u.id = m.userId and m.societyId = :societyId and m.userId = :userId "
            + "and m.status = :membershipStatus and u.status = :userStatus")
    boolean existsActiveMember(@Param("societyId") UUID societyId,
                               @Param("userId") UUID userId,
                               @Param("membershipStatus") MembershipStatus membershipStatus,
                               @Param("userStatus") UserStatus userStatus);

    /** Whether an active account holds an active membership with {@code role} in the society (task 20.1). */
    @Query("select (count(m) > 0) from UserSocietyMembership m, User u "
            + "where u.id = m.userId and m.societyId = :societyId and m.userId = :userId "
            + "and m.role = :role and m.status = :membershipStatus and u.status = :userStatus")
    boolean existsActiveMemberWithRole(@Param("societyId") UUID societyId,
                                       @Param("userId") UUID userId,
                                       @Param("role") MembershipRole role,
                                       @Param("membershipStatus") MembershipStatus membershipStatus,
                                       @Param("userStatus") UserStatus userStatus);

    /** Users among {@code userIds} that hold or held any membership in the society (task 16.1). */
    @Query("select u from User u where u.id in :userIds and exists ("
            + "select 1 from UserSocietyMembership m where m.userId = u.id and m.societyId = :societyId)")
    List<User> findMemberUsers(@Param("societyId") UUID societyId, @Param("userIds") Collection<UUID> userIds);

    /** Active members whose lower-cased name or email matches the LIKE pattern (task 16.1). */
    @Query("select distinct u.id from UserSocietyMembership m, User u "
            + "where u.id = m.userId and m.societyId = :societyId and m.status = :status "
            + "and (lower(u.fullName) like :pattern escape '\\' or lower(u.email) like :pattern escape '\\')")
    List<UUID> searchActiveMemberIds(@Param("societyId") UUID societyId,
                                     @Param("pattern") String pattern,
                                     @Param("status") MembershipStatus status,
                                     Pageable pageable);

    /** Active users with an active membership in the society whose lower-cased email is in the set (task 39.2). */
    @Query("select distinct u from UserSocietyMembership m, User u "
            + "where u.id = m.userId and m.societyId = :societyId and m.status = :membershipStatus "
            + "and u.status = :userStatus and lower(u.email) in :emails")
    List<User> findActiveMembersByLowerEmail(@Param("societyId") UUID societyId,
                                             @Param("emails") Collection<String> emails,
                                             @Param("membershipStatus") MembershipStatus membershipStatus,
                                             @Param("userStatus") UserStatus userStatus);}
