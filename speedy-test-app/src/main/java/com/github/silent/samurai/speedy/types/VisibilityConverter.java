package com.github.silent.samurai.speedy.types;

import com.github.silent.samurai.speedy.entity.Visibility;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = true)
public class VisibilityConverter implements AttributeConverter<Visibility, Boolean> {

    @Override
    public Boolean convertToDatabaseColumn(Visibility visibility) {
        return visibility == null ? null : visibility == Visibility.PUBLIC;
    }

    @Override
    public Visibility convertToEntityAttribute(Boolean isPublic) {
        if (isPublic == null) return null;
        return isPublic ? Visibility.PUBLIC : Visibility.PRIVATE;
    }
}
