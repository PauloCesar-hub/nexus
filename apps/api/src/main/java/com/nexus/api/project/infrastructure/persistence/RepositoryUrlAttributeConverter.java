package com.nexus.api.project.infrastructure.persistence;

import com.nexus.api.project.domain.valueobject.RepositoryUrl;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class RepositoryUrlAttributeConverter implements AttributeConverter<RepositoryUrl, String> {

    @Override
    public String convertToDatabaseColumn(RepositoryUrl attribute) {
        return attribute == null ? null : attribute.value();
    }

    @Override
    public RepositoryUrl convertToEntityAttribute(String dbData) {
        return dbData == null ? null : RepositoryUrl.of(dbData);
    }
}
