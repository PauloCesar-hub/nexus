package com.nexus.api.project.infrastructure.persistence;

import com.nexus.api.project.domain.valueobject.ProjectKey;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class ProjectKeyAttributeConverter implements AttributeConverter<ProjectKey, String> {

    @Override
    public String convertToDatabaseColumn(ProjectKey attribute) {
        return attribute == null ? null : attribute.value();
    }

    @Override
    public ProjectKey convertToEntityAttribute(String dbData) {
        return dbData == null ? null : ProjectKey.of(dbData);
    }
}
