package com.nexus.api.identity.infrastructure.persistence;

import com.nexus.api.identity.domain.valueobject.Email;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * Maps {@code Email} <-> the {@code varchar} {@code email} column. Marked
 * {@code autoApply} so entity fields typed {@code Email} are transparently
 * converted, including in Spring Data derived query parameters
 * (e.g. {@code findByEmail(Email email)} in {@code UserJpaRepository}).
 */
@Converter(autoApply = true)
public class EmailAttributeConverter implements AttributeConverter<Email, String> {

    @Override
    public String convertToDatabaseColumn(Email attribute) {
        return attribute == null ? null : attribute.value();
    }

    @Override
    public Email convertToEntityAttribute(String dbData) {
        return dbData == null ? null : Email.of(dbData);
    }
}
