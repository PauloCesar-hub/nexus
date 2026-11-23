package com.nexus.api.organization.infrastructure.persistence;

import com.nexus.api.organization.domain.valueobject.Slug;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class SlugAttributeConverter implements AttributeConverter<Slug, String> {

    @Override
    public String convertToDatabaseColumn(Slug attribute) {
        return attribute == null ? null : attribute.value();
    }

    @Override
    public Slug convertToEntityAttribute(String dbData) {
        return dbData == null ? null : Slug.of(dbData);
    }
}
