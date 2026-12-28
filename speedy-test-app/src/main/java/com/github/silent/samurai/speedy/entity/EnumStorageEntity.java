package com.github.silent.samurai.speedy.entity;

import com.github.silent.samurai.speedy.types.DifficultyLetterConverter;
import com.github.silent.samurai.speedy.types.DifficultyPointsConverter;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.io.Serializable;

/// Enums without {@code @Enumerated}. What their columns hold depends on more than the field says.
@Getter
@Setter
@Table(name = "enum_storage")
@Entity
@IdClass(EnumStorageEntityId.class)
public class EnumStorageEntity implements Serializable {

    @Id
    @Column(name = "id", nullable = false, length = 100)
    private String id;

    @Id
    @Column(name = "key_priority", nullable = false)
    private TaskPriority keyPriority;

    /// Its position, the JPA default.
    @Column(name = "plain")
    private TaskDifficulty plain;

    /// Its name.
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "as_text")
    private TaskDifficulty asText;

    @Convert(converter = DifficultyLetterConverter.class)
    @Column(name = "as_letter")
    private TaskDifficulty asLetter;

    @Convert(converter = DifficultyPointsConverter.class)
    @Column(name = "as_points")
    private TaskDifficulty asPoints;

    /// {@code VisibilityConverter} applies itself, so nothing here shows that it is a boolean.
    @Column(name = "visibility")
    private Visibility visibility;
}
