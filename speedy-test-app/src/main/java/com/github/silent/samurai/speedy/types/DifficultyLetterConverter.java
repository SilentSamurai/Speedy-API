package com.github.silent.samurai.speedy.types;

import com.github.silent.samurai.speedy.entity.TaskDifficulty;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter
public class DifficultyLetterConverter implements AttributeConverter<TaskDifficulty, String> {

    @Override
    public String convertToDatabaseColumn(TaskDifficulty difficulty) {
        if (difficulty == null) return null;
        return switch (difficulty) {
            case EASY -> "e";
            case MEDIUM -> "m";
            case HARD -> "h";
        };
    }

    @Override
    public TaskDifficulty convertToEntityAttribute(String letter) {
        if (letter == null) return null;
        return switch (letter) {
            case "e" -> TaskDifficulty.EASY;
            case "m" -> TaskDifficulty.MEDIUM;
            case "h" -> TaskDifficulty.HARD;
            default -> throw new IllegalArgumentException("Unknown difficulty: " + letter);
        };
    }
}
