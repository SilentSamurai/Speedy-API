package com.github.silent.samurai.speedy.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

/// No column has a name here, so the naming strategy of the application decides: {@code home_town},
/// {@code main_category_id}.
@Getter
@Setter
@Table(name = "unnamed_columns")
@Entity
public class UnnamedColumnEntity {

    @Id
    private String id;

    @Column(nullable = false, length = 50)
    private String homeTown;

    private String nickName;

    private int visitCount;

    @ManyToOne
    @JoinColumn(nullable = false)
    private Category mainCategory;

    @ManyToOne
    private Category otherCategory;
}
