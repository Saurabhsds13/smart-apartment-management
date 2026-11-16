package com.societix.facilitybooking.internal;

import com.societix.facilitybooking.api.ApprovalPolicy;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Maps {@link ApprovalPolicy} to the lowercase tokens of ck_facilities_approval_policy. */
@Converter
class ApprovalPolicyConverter implements AttributeConverter<ApprovalPolicy, String> {

    @Override
    public String convertToDatabaseColumn(ApprovalPolicy policy) {
        return policy == null ? null : policy.code();
    }

    @Override
    public ApprovalPolicy convertToEntityAttribute(String value) {
        return value == null ? null : ApprovalPolicy.fromCode(value);
    }
}
