package com.github.silent.samurai.speedy.interfaces.query;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/// A reference to a variable, written {@code ${name}}.
public record VariableRef(String name) implements Expression {

    private static final Pattern SYNTAX = Pattern.compile("^\\$\\{([^}]+)}$");

    /// The reference {@code text} consists of, or empty if it is ordinary text.
    public static Optional<VariableRef> parse(String text) {
        Matcher matcher = SYNTAX.matcher(text);
        return matcher.matches() ? Optional.of(new VariableRef(matcher.group(1))) : Optional.empty();
    }
}
