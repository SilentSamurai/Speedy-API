package com.github.silent.samurai.speedy.types;

import com.github.silent.samurai.speedy.entity.TaskDifficulty;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter
public class DifficultyPointsConverter implements AttributeConverter<TaskDifficulty, Short> {

    @Override
    public Short convertToDatabaseColumn(TaskDifficulty difficulty) {
        return difficulty == null ? null : (short) ((difficulty.ordinal() + 1) * 10);
    }

    @Override
    public TaskDifficulty convertToEntityAttribute(Short points) {
        return points == null ? null : TaskDifficulty.values()[points / 10 - 1];
    }
}
