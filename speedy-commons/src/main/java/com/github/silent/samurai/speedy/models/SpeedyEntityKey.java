package com.github.silent.samurai.speedy.models;

import com.github.silent.samurai.speedy.interfaces.metadata.EntityMetadata;
import com.github.silent.samurai.speedy.utils.EtagUtil;

import java.util.stream.Collectors;

public class SpeedyEntityKey extends SpeedyEntity {
    public SpeedyEntityKey(EntityMetadata entityMetadata) {
        super(entityMetadata);
    }

    /// Clients see this in messages, so it is made of their own terms: {@code Order{productId=7, supplierId=6}}.
    @Override
    public String toString() {
        return getMetadata().getKeyFields().stream()
                .filter(this::has)
                .map(field -> field.getOutputPropertyName() + "=" + EtagUtil.stringify(get(field)))
                .collect(Collectors.joining(", ", getMetadata().getName() + "{", "}"));
    }
}
